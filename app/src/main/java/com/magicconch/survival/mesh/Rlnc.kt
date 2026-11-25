package com.magicconch.survival.mesh

/**
 * GF(2^8) 위의 무작위 선형 네트워크 부호(RLNC).
 *
 * 패킷 하나(세대)를 [Rlnc.blockSize] 바이트 블록 k개로 나누고, 블록들의 선형 결합(심볼)을 보낸다.
 * 받는 쪽은 서로 독립인 심볼 k개를 어느 기기에서 받든 원래 패킷을 되살린다. 그래서 여러 기기가
 * 각자 일부만 들어도 합치면 풀 수 있고(패킷 단위 공간 다이버시티), 키 없는 중계기도 받은 심볼을
 * 다시 섞어 보낼 수 있다. 암호문 위에서 동작하므로 내용은 보지 못한다.
 *
 * 계수는 보내지 않고 4바이트 시드로 만든다. 시드가 k 미만이면 그 블록 하나(체계적 심볼)다.
 */
object Rlnc {
    private val exp = IntArray(512)
    private val log = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            exp[i] = x
            log[x] = i
            x = x shl 1
            if (x and 0x100 != 0) x = x xor 0x11D
        }
        for (i in 255 until 512) exp[i] = exp[i - 255]
    }

    fun mul(a: Int, b: Int): Int = if (a == 0 || b == 0) 0 else exp[log[a] + log[b]]
    fun inv(a: Int): Int {
        require(a != 0)
        return exp[255 - log[a]]
    }

    /** 시드에서 계수 k개를 만든다. 보내는 쪽과 받는 쪽이 같은 값을 얻는다. */
    fun coefficients(seed: Int, k: Int): IntArray {
        val c = IntArray(k)
        if (seed in 0 until k) {
            c[seed] = 1
            return c
        }
        // 이웃한 시드끼리도 계수가 서로 얽히지 않도록 칸마다 비선형 해시(murmur3 마무리)를 쓴다.
        for (i in 0 until k) {
            var h = seed * -0x61c88647 + i * 0x27d4eb2f
            h = h xor (h ushr 16); h *= -0x7a143595
            h = h xor (h ushr 13); h *= -0x3d4d51cb
            h = h xor (h ushr 16)
            c[i] = h and 0xFF
        }
        if (c.all { it == 0 }) c[0] = 1
        return c
    }

    fun blocks(data: ByteArray, blockSize: Int): Int = maxOf(1, (data.size + blockSize - 1) / blockSize)

    /** [data] 를 블록으로 나눠 [seed] 계수로 섞은 심볼 하나. */
    fun encode(data: ByteArray, blockSize: Int, seed: Int): ByteArray {
        val k = blocks(data, blockSize)
        val coef = coefficients(seed, k)
        val out = ByteArray(blockSize)
        for (j in 0 until k) {
            val c = coef[j]
            if (c == 0) continue
            val base = j * blockSize
            for (i in 0 until blockSize) {
                val idx = base + i
                if (idx >= data.size) break
                out[i] = (out[i].toInt() xor mul(c, data[idx].toInt() and 0xFF)).toByte()
            }
        }
        return out
    }

    /**
     * 받은 심볼을 모아 가우스-조르당 소거로 푼다. 들어올 때마다 바로 소거해 두므로
     * 쓸모없는(이미 가진 것의 결합인) 심볼은 [add] 가 false 를 돌려 이웃에게 다시 나누지 않는다.
     */
    class Decoder(val k: Int, val blockSize: Int) {
        private val rows = arrayOfNulls<IntArray>(k) // 피벗 열 → 계수
        private val payloads = arrayOfNulls<ByteArray>(k)
        var rank = 0
            private set
        val isComplete: Boolean get() = rank == k

        fun add(seed: Int, payload: ByteArray): Boolean = addRow(coefficients(seed, k), payload)

        fun addRow(coefIn: IntArray, payloadIn: ByteArray): Boolean {
            if (isComplete || coefIn.size != k || payloadIn.size != blockSize) return false
            val coef = coefIn.copyOf()
            val pay = payloadIn.copyOf()
            for (p in 0 until k) {
                val f = coef[p]
                val row = rows[p] ?: continue
                if (f != 0) axpy(coef, pay, f, row, payloads[p]!!)
            }
            val pivot = coef.indexOfFirst { it != 0 }
            if (pivot < 0) return false
            val s = inv(coef[pivot])
            scale(coef, pay, s)
            // 새 피벗 열을 기존 행에서 지워 늘 기약 행 사다리꼴을 유지한다.
            for (p in 0 until k) {
                val row = rows[p] ?: continue
                val f = row[pivot]
                if (f != 0) axpy(row, payloads[p]!!, f, coef, pay)
            }
            rows[pivot] = coef
            payloads[pivot] = pay
            rank++
            return true
        }

        /** 다 모였으면 원래 데이터(길이 [length])를 돌려준다. */
        fun decode(length: Int): ByteArray? {
            if (!isComplete) return null
            val out = ByteArray(k * blockSize)
            for (p in 0 until k) payloads[p]!!.copyInto(out, p * blockSize)
            return out.copyOf(length)
        }

        /** 가진 심볼들을 무작위로 다시 섞은 심볼. 키 없는 중계기가 다 풀기 전에도 새 정보를 퍼뜨릴 수 있다. */
        fun recode(random: (Int) -> Int): Pair<IntArray, ByteArray>? {
            if (rank == 0) return null
            val coef = IntArray(k)
            val pay = ByteArray(blockSize)
            for (p in 0 until k) {
                val row = rows[p] ?: continue
                val f = 1 + random(255)
                axpy(coef, pay, f, row, payloads[p]!!)
            }
            return coef to pay
        }

        private fun scale(c: IntArray, pay: ByteArray, s: Int) {
            for (i in c.indices) c[i] = mul(c[i], s)
            for (i in pay.indices) pay[i] = mul(pay[i].toInt() and 0xFF, s).toByte()
        }

        /** dst -= f * src (GF(2^8)에서는 더하기와 빼기가 같다). */
        private fun axpy(dc: IntArray, dp: ByteArray, f: Int, sc: IntArray, sp: ByteArray) {
            for (i in dc.indices) if (sc[i] != 0) dc[i] = dc[i] xor mul(f, sc[i])
            for (i in dp.indices) {
                val v = sp[i].toInt() and 0xFF
                if (v != 0) dp[i] = (dp[i].toInt() xor mul(f, v)).toByte()
            }
        }
    }
}
