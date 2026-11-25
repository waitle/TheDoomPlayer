package com.magicconch.survival.walkie

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * 비공개 무전방의 이름(채널 코드) 규칙. 이름은 비밀값에서 정해진 규칙으로 뽑은 10자리 해시값이다.
 *
 * 규칙(바꾸면 다른 버전과 같은 방에 못 들어가므로 고정한다):
 * ```
 * digest = SHA-256( UTF8("mc-walkie-private-v1|" + salt + "|") || secret )
 * 이름   = digest 앞 50비트를 5비트씩 끊어 [ALPHABET] 글자로 바꾼 10자
 * ```
 * - 채팅방: secret = 방의 비밀 키, salt = [ROOM_SALT]. 방 멤버는 같은 키를 가지므로 주고받지 않아도 같은 이름을 만든다.
 *   멤버를 내보내 키가 바뀌면 이름도 바뀐다.
 * - 새로 만드는 방: secret = 무작위 32바이트, salt = [NEW_SALT]. 만든 사람이 이름을 알려 주고, 받은 사람은 입력해서 들어간다.
 * - 암호로 여는 방: secret = 정규화한 암호의 UTF-8, salt = [PHRASE_SALT]. 같은 암호를 넣은 사람은 같은 이름을 얻으므로
 *   긴 코드를 불러 줄 필요 없이 짧은 낱말만 맞추면 된다. 정규화는 [normalizePhrase] (앞뒤 공백 제거, 공백 하나로, 소문자, NFC).
 *
 * 글자는 소문자 Crockford base32(헷갈리는 i, l, o, u를 뺐다)라 채널 코드 정규화([WalkieChannel.normalize])를 거쳐도 그대로다.
 * 이름이 곧 채널 코드이므로 무선으로 오가는 형식은 공개 채널과 같다. 이름을 모르는 사람은 이 방의 신호를 거르지 못해 목록에 보이지 않는다.
 * 비밀성은 50비트 이름의 추측 난이도만큼이다.
 */
object PrivateRoom {
    const val LENGTH = 10
    const val ALPHABET = "0123456789abcdefghjkmnpqrstvwxyz"
    const val ROOM_SALT = "room"
    const val NEW_SALT = "new"
    const val PHRASE_SALT = "phrase"
    /** 암호의 최소 글자 수. 너무 짧으면 남이 우연히 같은 방에 들어온다. */
    const val MIN_PHRASE = 2
    private const val BITS = 5
    private const val SECRET_BYTES = 32

    /** [secret]과 [salt]에서 10자리 이름을 만든다. 같은 입력이면 늘 같은 이름이다. */
    fun derive(secret: ByteArray, salt: String): String {
        val sha = MessageDigest.getInstance("SHA-256")
        sha.update("mc-walkie-private-v1|$salt|".toByteArray(Charsets.UTF_8))
        val digest = sha.digest(secret)
        val out = StringBuilder(LENGTH)
        for (i in 0 until LENGTH) {
            val bit = i * BITS
            // 5비트가 바이트 경계에 걸칠 수 있어 두 바이트를 이어 읽는다.
            val pair = ((digest[bit / 8].toInt() and 0xFF) shl 8) or (digest[bit / 8 + 1].toInt() and 0xFF)
            out.append(ALPHABET[(pair shr (16 - BITS - bit % 8)) and 0x1F])
        }
        return out.toString()
    }

    /** 채팅방의 비밀 키에서 그 방의 무전방 이름을 만든다. */
    fun forRoomKey(roomKey: ByteArray): String = derive(roomKey, ROOM_SALT)

    /** 사람이 넣은 암호를 비교할 꼴로. 대소문자·앞뒤 공백·겹친 공백·유니코드 조합 차이는 가리지 않는다. */
    fun normalizePhrase(phrase: String): String =
        java.text.Normalizer.normalize(phrase.trim().replace(Regex("\\s+"), " "), java.text.Normalizer.Form.NFC).lowercase(java.util.Locale.ROOT)

    /** 암호에서 비공개 방 이름을 만든다. 너무 짧으면 null. */
    fun fromPhrase(phrase: String): String? {
        val p = normalizePhrase(phrase)
        if (p.codePointCount(0, p.length) < MIN_PHRASE) return null
        return derive(p.toByteArray(Charsets.UTF_8), PHRASE_SALT)
    }

    /**
     * 입력 칸의 글을 방 이름으로. 받은 코드를 `K3M9P-2XQ7D` 꼴(가운데 하이픈)로 넣었으면 그 코드로 들어가고,
     * 그 밖의 글은 모두 암호로 보고 [fromPhrase] 로 바꾼다.
     */
    fun resolve(input: String): String? = asCode(input) ?: fromPhrase(input)

    /**
     * 받은 코드를 그대로 넣은 것인지. `K3M9P-2XQ7D` 나 `k3m9p2xq7d` 처럼 10자(가운데 하이픈은 있어도 없어도)가
     * 모두 코드 글자일 때만 코드로 본다. 코드에는 i, l, o, u 가 없으므로 `hello-world` 같은 암호는 코드로 잘못 읽지 않는다.
     */
    fun asCode(input: String): String? {
        val t = input.trim().lowercase(java.util.Locale.ROOT)
        val raw = if (t.length == LENGTH + 1 && t[LENGTH / 2] == '-') t.removeRange(LENGTH / 2, LENGTH / 2 + 1) else t
        return raw.takeIf { it.length == LENGTH && it.all { c -> c in ALPHABET } }
    }

    /** 새 비공개 방 이름. */
    fun create(random: SecureRandom = SecureRandom()): String = derive(ByteArray(SECRET_BYTES).also { random.nextBytes(it) }, NEW_SALT)

    /**
     * 사람이 입력한 이름을 정규 형태로 바꾼다. 대소문자, 공백, 하이픈은 가리지 않고
     * Crockford 규칙대로 o는 0, i·l은 1로 읽는다. 10자리 이름이 아니면 null.
     */
    fun parse(input: String): String? {
        val cleaned = buildString {
            for (c in input.trim().lowercase()) {
                when (c) {
                    ' ', '-' -> Unit
                    'o' -> append('0')
                    'i', 'l' -> append('1')
                    else -> append(c)
                }
            }
        }
        return cleaned.takeIf { it.length == LENGTH && it.all { c -> c in ALPHABET } }
    }

    /** 이 채널 코드가 비공개 방 이름 꼴인지. */
    fun isPrivate(code: String): Boolean {
        val c = WalkieChannel.normalize(code)
        return c.length == LENGTH && c.all { it in ALPHABET }
    }

    /** 읽고 불러 주기 쉽게 다섯 자씩 끊은 대문자. 예: `K3M9P-2XQ7D`. */
    fun pretty(code: String): String {
        val c = WalkieChannel.normalize(code).uppercase()
        return if (c.length == LENGTH) c.substring(0, LENGTH / 2) + "-" + c.substring(LENGTH / 2) else c
    }
}
