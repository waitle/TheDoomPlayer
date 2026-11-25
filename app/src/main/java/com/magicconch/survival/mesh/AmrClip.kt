package com.magicconch.survival.mesh

/**
 * AMR-NB 파일("#!AMR\n" + 20ms 프레임들)을 다루는 순수 함수.
 * 기기에 따라 4.75 kbps 요청을 무시하고 12.2 kbps 로 녹음하기도 해서, 보내기 전에 프레임 단위로 잘라 한도에 맞춘다.
 */
object AmrClip {
    val MAGIC = "#!AMR\n".toByteArray(Charsets.US_ASCII)
    const val FRAME_MS = 20

    /** 모드(TOC 바이트의 FT)별 프레임 전체 길이(TOC 1바이트 포함). 0 은 쓰지 않는 모드. */
    private val FRAME_BYTES = intArrayOf(13, 14, 16, 18, 20, 21, 27, 32, 6, 0, 0, 0, 0, 0, 0, 1)

    private fun frameSize(toc: Byte): Int = FRAME_BYTES[(toc.toInt() shr 3) and 0x0F]

    /** 온전한 프레임 경계들의 끝 위치. 파일이 아니거나 깨진 프레임을 만나면 그 앞까지만. */
    private fun frameEnds(data: ByteArray): List<Int> {
        if (!PhotoFormat.isAmr(data)) return emptyList()
        val ends = mutableListOf<Int>()
        var p = MAGIC.size
        while (p < data.size) {
            val n = frameSize(data[p])
            if (n == 0 || p + n > data.size) break
            p += n
            ends += p
        }
        return ends
    }

    /** 프레임 수 × 20ms. */
    fun durationMs(data: ByteArray): Long = frameEnds(data).size.toLong() * FRAME_MS

    /** [maxBytes] 안에 들어가는 만큼만 앞에서부터 프레임 단위로 남긴다. 프레임이 하나도 없으면 null. */
    fun fit(data: ByteArray, maxBytes: Int): ByteArray? {
        val end = frameEnds(data).lastOrNull { it <= maxBytes } ?: return null
        return data.copyOf(end)
    }

    /** "0:14" 처럼 보여 줄 길이. */
    fun label(ms: Long): String {
        val s = ((ms + 500) / 1000).coerceAtLeast(1)
        // 상대에게 글로 가므로 기기 언어의 숫자 모양에 기대지 않는다.
        return String.format(java.util.Locale.ROOT, "%d:%02d", s / 60, s % 60)
    }
}
