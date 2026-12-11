package com.magicconch.survival.mesh

import org.bouncycastle.crypto.CryptoException
import org.bouncycastle.crypto.agreement.jpake.JPAKEParticipant
import org.bouncycastle.crypto.agreement.jpake.JPAKEPrimeOrderGroups
import org.bouncycastle.crypto.agreement.jpake.JPAKERound1Payload
import org.bouncycastle.crypto.agreement.jpake.JPAKERound2Payload
import org.bouncycastle.crypto.agreement.jpake.JPAKERound3Payload
import java.math.BigInteger

/** 일회용 초대 코드. 4자리 PIN과 QR(고엔트로피)이 같은 PAKE 흐름을 쓴다. */
object PairCodes {
    private const val QR_PREFIX = "MCMESH1:"
    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

    fun newPin(): String = "%04d".format(MeshCrypto.randomInt(10_000))

    fun newQrSecret(): String = buildString { repeat(26) { append(ALPHABET[MeshCrypto.randomInt(ALPHABET.length)]) } }

    fun qrPayload(secret: String): String = QR_PREFIX + secret

    fun parseQrPayload(text: String): String? {
        if (!text.startsWith(QR_PREFIX)) return null
        val secret = text.removePrefix(QR_PREFIX)
        return secret.takeIf { it.length == 26 && it.all(ALPHABET::contains) }
    }

    fun isPin(text: String): Boolean = text.length == 4 && text.all { it in '0'..'9' }
}

/** 초대 하나의 수명과 시도 횟수. 공격자가 임시 ID를 바꿔도 우회하지 못하도록 기기가 아니라 초대 단위로 센다. */
class PairingInvite(
    val pin: String,
    val qrSecret: String,
    val expiresAt: Long,
    private val clock: () -> Long,
) {
    private var attemptsLeft = MAX_ATTEMPTS

    var used = false
        private set

    /** 진행 중인 시도를 끝낼 수 있는 상태. 마지막 시도가 맞는 코드였다면 승인까지 갈 수 있어야 한다. */
    val isAlive: Boolean get() = !used && clock() < expiresAt

    /** 새 시도를 받을 수 있는 상태. */
    val isOpen: Boolean get() = isAlive && attemptsLeft > 0

    /** 세션을 시작할 때 호출한다. PIN 공격의 성공 확률은 초대당 3/10000을 넘지 않고, 세션을 붙들어 두는 것도 시도로 센다. */
    fun consumeAttempt(): Boolean {
        if (!isOpen) return false
        attemptsLeft--
        return true
    }

    fun markUsed() {
        used = true
    }

    companion object {
        const val MAX_ATTEMPTS = 3
        const val LIFETIME_MS = 120_000L

        fun create(clock: () -> Long) =
            PairingInvite(PairCodes.newPin(), PairCodes.newQrSecret(), clock() + LIFETIME_MS, clock)
    }
}

data class PairPeer(val publicKey: ByteArray, val nick: String, val supportsDirectChain: Boolean = false) {
    val fingerprint: String get() = fingerprintOf(publicKey)
}

data class PairResult(val peer: PairPeer, val dmKey: ByteArray)

enum class PairFailure { WRONG_CODE, EXPIRED, REJECTED, PROTOCOL, BUSY }

sealed class PairOut {
    class Send(val payload: ByteArray) : PairOut()
    class AwaitApproval(val peer: PairPeer) : PairOut()
    class Done(val result: PairResult) : PairOut()
    class Failed(val reason: PairFailure) : PairOut()
}

private object PairMsg {
    const val ROUND1 = 1
    const val ROUND2 = 2
    const val ROUND3 = 3
    const val IDENTITY = 4
    const val ABORT = 5
}

private const val ID_HOST = "mc-pair-host"
private const val ID_GUEST = "mc-pair-guest"
private const val MAX_INT_BYTES = 1024
private const val METHOD_PIN = 0
private const val METHOD_QR = 1

private fun ByteWriter.bigInt(v: BigInteger) = lp16(v.toByteArray())

private fun ByteReader.bigInt(): BigInteger {
    val raw = lp16()
    if (raw.isEmpty() || raw.size > MAX_INT_BYTES) throw WireException("bad integer")
    return BigInteger(raw)
}

private fun newParticipant(id: String, secret: String) =
    JPAKEParticipant(id, secret.toCharArray(), JPAKEPrimeOrderGroups.NIST_3072)

private fun encodeRound1(p: JPAKERound1Payload, method: Int): ByteArray {
    val w = ByteWriter().u8(PairMsg.ROUND1).u8(method).bigInt(p.gx1).bigInt(p.gx2)
    (p.knowledgeProofForX1 + p.knowledgeProofForX2).forEach { w.bigInt(it) }
    return w.toByteArray()
}

private fun decodeRound1(r: ByteReader, peerId: String) = JPAKERound1Payload(
    peerId, r.bigInt(), r.bigInt(),
    arrayOf(r.bigInt(), r.bigInt()),
    arrayOf(r.bigInt(), r.bigInt()),
)

private fun encodeRound2(p: JPAKERound2Payload): ByteArray {
    val w = ByteWriter().u8(PairMsg.ROUND2).bigInt(p.a)
    p.knowledgeProofForX2s.forEach { w.bigInt(it) }
    return w.toByteArray()
}

private fun decodeRound2(r: ByteReader, peerId: String) =
    JPAKERound2Payload(peerId, r.bigInt(), arrayOf(r.bigInt(), r.bigInt()))

private fun encodeRound3(p: JPAKERound3Payload) = ByteWriter().u8(PairMsg.ROUND3).bigInt(p.macTag).toByteArray()

private fun abortMessage() = ByteWriter().u8(PairMsg.ABORT).toByteArray()

/** 다른 기기와 페어링 중일 때 추가 요청을 거절하는 메시지. */
fun pairBusyMessage(): ByteArray = abortMessage()

fun isPairAbort(payload: ByteArray): Boolean = payload.size == 1 && payload[0].toInt() == PairMsg.ABORT

private class SessionKeys(keyingMaterial: BigInteger) {
    private val material = keyingMaterial.toByteArray()
    val session: ByteArray = MeshCrypto.hkdf(material, "mc-pair-session-v1".toByteArray())
    private val binding: ByteArray = MeshCrypto.hkdf(material, "mc-pair-bind-v1".toByteArray())

    fun dmKey(a: ByteArray, b: ByteArray): ByteArray {
        val (first, second) = sortedPubs(a, b)
        return MeshCrypto.hkdf(material, "mc-dm-key-v1".toByteArray() + first + second)
    }

    /** 공개키를 이번 PAKE 세션에 묶어, 남의 공개키를 자기 것이라 주장하지 못하게 한다. */
    fun identityMessage(role: String, self: Identity, nick: String): ByteArray {
        val nickBytes = sanitizeNick(nick).toByteArray(Charsets.UTF_8)
        val sig = self.sign(bindInput(role, self.publicKey, nickBytes))
        val plain = ByteWriter().bytes(self.publicKey).lp8(nickBytes).bytes(sig).u8(1).toByteArray()
        val nonce = MeshCrypto.random(MeshCrypto.NONCE_SIZE)
        val sealed = MeshCrypto.seal(session, nonce, role.toByteArray(), plain)
        return ByteWriter().u8(PairMsg.IDENTITY).bytes(nonce).bytes(sealed).toByteArray()
    }

    fun readIdentity(role: String, r: ByteReader): PairPeer? {
        val nonce = r.bytes(MeshCrypto.NONCE_SIZE)
        val plain = MeshCrypto.open(session, nonce, role.toByteArray(), r.rest()) ?: return null
        val inner = ByteReader(plain)
        val pub = inner.bytes(MeshCrypto.PUB_SIZE)
        val nickBytes = inner.lp8()
        val sig = inner.bytes(MeshCrypto.SIG_SIZE)
        if (nickBytes.size > InnerMessage.MAX_NICK_BYTES) return null
        if (!MeshCrypto.verify(pub, bindInput(role, pub, nickBytes), sig)) return null
        // Optional capability in the PAKE-authenticated envelope. Legacy peers ignore this suffix.
        return PairPeer(pub, nickBytes.toString(Charsets.UTF_8), inner.remaining > 0 && (inner.u8() and 1) != 0)
    }

    private fun bindInput(role: String, pub: ByteArray, nick: ByteArray) =
        ByteWriter().lp8(role.toByteArray()).bytes(binding).bytes(pub).lp8(nick).toByteArray()
}

/** 초대한 쪽 세션 하나(한 번의 시도). 사용자가 상대를 승인해야 완료된다. */
class PairingHostSession(
    private val invite: PairingInvite,
    private val self: Identity,
    private val nick: String,
) {
    private enum class State { WAIT_R1, WAIT_R2, WAIT_R3, WAIT_ID, WAIT_APPROVAL, DONE }

    private var state = State.WAIT_R1
    private var participantOrNull: JPAKEParticipant? = null
    private val participant: JPAKEParticipant get() = participantOrNull!!
    private var material: BigInteger? = null
    private var keys: SessionKeys? = null
    private var peer: PairPeer? = null

    fun onMessage(payload: ByteArray): List<PairOut> {
        if (state == State.DONE) return emptyList()
        return try {
            val r = ByteReader(payload)
            val type = r.u8()
            if (type == PairMsg.ABORT) return fail(PairFailure.REJECTED, notify = false)
            when {
                state == State.WAIT_R1 && type == PairMsg.ROUND1 -> onRound1(r)
                state == State.WAIT_R2 && type == PairMsg.ROUND2 -> onRound2(r)
                state == State.WAIT_R3 && type == PairMsg.ROUND3 -> onRound3(r)
                state == State.WAIT_ID && type == PairMsg.IDENTITY -> onIdentity(r)
                else -> fail(PairFailure.PROTOCOL)
            }
        } catch (_: WireException) {
            fail(PairFailure.PROTOCOL)
        } catch (_: CryptoException) {
            fail(PairFailure.WRONG_CODE)
        } catch (_: RuntimeException) {
            // 상대가 보낸 잘못된 값 때문에 서비스가 죽으면 안 된다.
            fail(PairFailure.PROTOCOL)
        }
    }

    private fun onRound1(r: ByteReader): List<PairOut> {
        val secret = when (r.u8()) {
            METHOD_PIN -> invite.pin
            METHOD_QR -> invite.qrSecret
            else -> return fail(PairFailure.PROTOCOL)
        }
        if (!invite.consumeAttempt()) return fail(PairFailure.EXPIRED)
        participantOrNull = newParticipant(ID_HOST, secret)
        val mine = participant.createRound1PayloadToSend()
        participant.validateRound1PayloadReceived(decodeRound1(r, ID_GUEST))
        state = State.WAIT_R2
        return listOf(PairOut.Send(encodeRound1(mine, METHOD_PIN)))
    }

    private fun onRound2(r: ByteReader): List<PairOut> {
        val mine = participant.createRound2PayloadToSend()
        participant.validateRound2PayloadReceived(decodeRound2(r, ID_GUEST))
        material = participant.calculateKeyingMaterial()
        state = State.WAIT_R3
        return listOf(PairOut.Send(encodeRound2(mine)))
    }

    private fun onRound3(r: ByteReader): List<PairOut> {
        val km = material ?: return fail(PairFailure.PROTOCOL)
        // Bouncy Castle은 검증 뒤의 생성을 막는다. 만들어 두되, 검증을 통과해야 보낸다.
        val mine = participant.createRound3PayloadToSend(km)
        participant.validateRound3PayloadReceived(JPAKERound3Payload(ID_GUEST, r.bigInt()), km)
        keys = SessionKeys(km)
        state = State.WAIT_ID
        return listOf(PairOut.Send(encodeRound3(mine)))
    }

    private fun onIdentity(r: ByteReader): List<PairOut> {
        val found = keys?.readIdentity(ID_GUEST, r) ?: return fail(PairFailure.PROTOCOL)
        if (found.publicKey.contentEquals(self.publicKey)) return fail(PairFailure.PROTOCOL)
        peer = found
        state = State.WAIT_APPROVAL
        return listOf(PairOut.AwaitApproval(found))
    }

    fun approve(): List<PairOut> {
        val k = keys
        val p = peer
        if (state != State.WAIT_APPROVAL || k == null || p == null) return emptyList()
        if (!invite.isAlive) return fail(PairFailure.EXPIRED)
        invite.markUsed()
        state = State.DONE
        return listOf(
            PairOut.Send(k.identityMessage(ID_HOST, self, nick)),
            PairOut.Done(PairResult(p, k.dmKey(self.publicKey, p.publicKey))),
        )
    }

    fun reject(): List<PairOut> = fail(PairFailure.REJECTED)

    private fun fail(reason: PairFailure, notify: Boolean = true): List<PairOut> {
        state = State.DONE
        return buildList {
            if (notify) add(PairOut.Send(abortMessage()))
            add(PairOut.Failed(reason))
        }
    }
}

/** 코드를 입력한 쪽 세션 하나. */
class PairingGuestSession(private val secret: String, private val self: Identity, private val nick: String) {
    private enum class State { WAIT_R1, WAIT_R2, WAIT_R3, WAIT_ID, DONE }

    private var state = State.WAIT_R1
    private val participant = newParticipant(ID_GUEST, secret)

    /** 코드에 의존하는 값을 상대에게 보냈는지. 이때부터 상대가 코드 하나를 맞혀 볼 수 있다. */
    var codeUsed = false
        private set
    private var material: BigInteger? = null
    private var keys: SessionKeys? = null

    fun start(): List<PairOut> {
        val method = if (PairCodes.isPin(secret)) METHOD_PIN else METHOD_QR
        return listOf(PairOut.Send(encodeRound1(participant.createRound1PayloadToSend(), method)))
    }

    fun onMessage(payload: ByteArray): List<PairOut> {
        if (state == State.DONE) return emptyList()
        return try {
            val r = ByteReader(payload)
            val type = r.u8()
            if (type == PairMsg.ABORT) {
                // 코드를 쓰기 전의 중단은 상대가 바쁘다는 뜻이고, 키 확인 후의 중단은 거절, 그 사이는 코드 불일치다.
                val reason = when (state) {
                    State.WAIT_R1 -> PairFailure.BUSY
                    State.WAIT_ID -> PairFailure.REJECTED
                    else -> PairFailure.WRONG_CODE
                }
                return fail(reason, notify = false)
            }
            when {
                state == State.WAIT_R1 && type == PairMsg.ROUND1 -> onRound1(r)
                state == State.WAIT_R2 && type == PairMsg.ROUND2 -> onRound2(r)
                state == State.WAIT_R3 && type == PairMsg.ROUND3 -> onRound3(r)
                state == State.WAIT_ID && type == PairMsg.IDENTITY -> onIdentity(r)
                else -> fail(PairFailure.PROTOCOL)
            }
        } catch (_: WireException) {
            fail(PairFailure.PROTOCOL)
        } catch (_: CryptoException) {
            fail(PairFailure.WRONG_CODE)
        } catch (_: RuntimeException) {
            // 상대가 보낸 잘못된 값 때문에 서비스가 죽으면 안 된다.
            fail(PairFailure.PROTOCOL)
        }
    }

    private fun onRound1(r: ByteReader): List<PairOut> {
        r.u8() // 초대 측 응답의 방식 값은 쓰지 않는다.
        participant.validateRound1PayloadReceived(decodeRound1(r, ID_HOST))
        codeUsed = true
        state = State.WAIT_R2
        return listOf(PairOut.Send(encodeRound2(participant.createRound2PayloadToSend())))
    }

    private fun onRound2(r: ByteReader): List<PairOut> {
        participant.validateRound2PayloadReceived(decodeRound2(r, ID_HOST))
        val km = participant.calculateKeyingMaterial()
        material = km
        state = State.WAIT_R3
        return listOf(PairOut.Send(encodeRound3(participant.createRound3PayloadToSend(km))))
    }

    private fun onRound3(r: ByteReader): List<PairOut> {
        val km = material ?: return fail(PairFailure.PROTOCOL)
        participant.validateRound3PayloadReceived(JPAKERound3Payload(ID_HOST, r.bigInt()), km)
        val k = SessionKeys(km)
        keys = k
        state = State.WAIT_ID
        return listOf(PairOut.Send(k.identityMessage(ID_GUEST, self, nick)))
    }

    private fun onIdentity(r: ByteReader): List<PairOut> {
        val k = keys ?: return fail(PairFailure.PROTOCOL)
        val found = k.readIdentity(ID_HOST, r) ?: return fail(PairFailure.PROTOCOL)
        if (found.publicKey.contentEquals(self.publicKey)) return fail(PairFailure.PROTOCOL)
        state = State.DONE
        return listOf(PairOut.Done(PairResult(found, k.dmKey(self.publicKey, found.publicKey))))
    }

    fun cancel(): List<PairOut> = fail(PairFailure.REJECTED)

    private fun fail(reason: PairFailure, notify: Boolean = true): List<PairOut> {
        state = State.DONE
        return buildList {
            if (notify) add(PairOut.Send(abortMessage()))
            add(PairOut.Failed(reason))
        }
    }
}
