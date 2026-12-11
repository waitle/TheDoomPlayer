package com.magicconch.survival.mesh

import org.bouncycastle.crypto.InvalidCipherTextException
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.security.MessageDigest
import java.security.SecureRandom

/** 메시 메신저가 쓰는 암호 기본 연산. 직접 구현하지 않고 Bouncy Castle 경량 API만 감싼다. */
object MeshCrypto {
    const val KEY_SIZE = 32
    const val NONCE_SIZE = 12
    const val TAG_SIZE = 16
    const val SIG_SIZE = 64
    const val PUB_SIZE = 32

    private val rng = SecureRandom()

    fun random(size: Int): ByteArray = ByteArray(size).also(rng::nextBytes)

    fun randomInt(bound: Int): Int = rng.nextInt(bound)

    fun sha256(vararg parts: ByteArray): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        parts.forEach(digest::update)
        return digest.digest()
    }

    fun hkdf(ikm: ByteArray, info: ByteArray, size: Int = KEY_SIZE): ByteArray {
        val generator = HKDFBytesGenerator(SHA256Digest())
        generator.init(HKDFParameters(ikm, null, info))
        return ByteArray(size).also { generator.generateBytes(it, 0, size) }
    }

    fun seal(key: ByteArray, nonce: ByteArray, aad: ByteArray, plain: ByteArray): ByteArray {
        val cipher = ChaCha20Poly1305()
        cipher.init(true, AEADParameters(KeyParameter(key), TAG_SIZE * 8, nonce, aad))
        val out = ByteArray(cipher.getOutputSize(plain.size))
        val written = cipher.processBytes(plain, 0, plain.size, out, 0)
        cipher.doFinal(out, written)
        return out
    }

    /** 키가 맞지 않거나 변조되었으면 null. */
    fun open(key: ByteArray, nonce: ByteArray, aad: ByteArray, sealed: ByteArray): ByteArray? {
        if (sealed.size < TAG_SIZE) return null
        return try {
            val cipher = ChaCha20Poly1305()
            cipher.init(false, AEADParameters(KeyParameter(key), TAG_SIZE * 8, nonce, aad))
            val out = ByteArray(cipher.getOutputSize(sealed.size))
            val written = cipher.processBytes(sealed, 0, sealed.size, out, 0)
            cipher.doFinal(out, written)
            out
        } catch (_: InvalidCipherTextException) {
            null
        }
    }

    fun sign(seed: ByteArray, message: ByteArray): ByteArray {
        val signer = Ed25519Signer()
        signer.init(true, Ed25519PrivateKeyParameters(seed, 0))
        signer.update(message, 0, message.size)
        return signer.generateSignature()
    }

    fun verify(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
        if (publicKey.size != PUB_SIZE || signature.size != SIG_SIZE) return false
        return runCatching {
            val signer = Ed25519Signer()
            signer.init(false, Ed25519PublicKeyParameters(publicKey, 0))
            signer.update(message, 0, message.size)
            signer.verifySignature(signature)
        }.getOrDefault(false)
    }
}

/** 기기의 장기 신원. 사용자 구분의 기준은 닉네임이 아니라 이 공개키다. */
class Identity(val seed: ByteArray) {
    val publicKey: ByteArray = Ed25519PrivateKeyParameters(seed, 0).generatePublicKey().encoded
    val publicHex: String = publicKey.hex()
    val userId: String = userIdOf(publicKey)
    val fingerprint: String = fingerprintOf(publicKey)

    fun sign(message: ByteArray): ByteArray = MeshCrypto.sign(seed, message)

    companion object {
        fun generate(): Identity = Identity(MeshCrypto.random(MeshCrypto.KEY_SIZE))
    }
}

fun userIdOf(publicKey: ByteArray): String = MeshCrypto.sha256(publicKey).copyOf(16).hex()

/** 사람이 눈으로 비교할 짧은 지문. */
fun fingerprintOf(publicKey: ByteArray): String =
    MeshCrypto.sha256(publicKey).copyOf(8).hex().uppercase().chunked(4).joinToString("-")

private val HEX_DIGITS = "0123456789abcdef".toCharArray()

/** 소문자 16진수. 스캔 결과와 패킷마다 여러 번 불리므로 포맷 문자열을 거치지 않고 표에서 바로 찾는다. */
fun ByteArray.hex(): String {
    val out = CharArray(size * 2)
    var at = 0
    for (b in this) {
        val v = b.toInt() and 0xFF
        out[at++] = HEX_DIGITS[v ushr 4]
        out[at++] = HEX_DIGITS[v and 0x0F]
    }
    return String(out)
}

fun String.unhex(): ByteArray {
    require(length % 2 == 0) { "odd hex length" }
    return ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
