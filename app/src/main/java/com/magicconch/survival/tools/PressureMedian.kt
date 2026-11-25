package com.magicconch.survival.tools

/**
 * 기압 센서의 날값을 [windowMs] 동안 모아 중앙값을 낸다. 한두 번 튀는 값(문 여닫기, 바람, 센서 잡음)이 평균과 달리
 * 결과에 섞이지 않는다.
 *
 * 끊김 없이 [windowMs] 를 다 채우기 전에는 값을 내지 않는다. 측정이 [GAP_MS] 넘게 비면 처음부터 다시 모은다.
 * 그래야 띄엄띄엄 들어온 한두 개의 값이 중앙값 행세를 하지 않는다.
 */
class PressureMedian(private val windowMs: Long = WINDOW_MS) {
    private val times = ArrayDeque<Long>()
    private val values = ArrayDeque<Float>()
    private var startMs = 0L
    private var arrivedMs = 0L

    @Synchronized
    fun reset() {
        times.clear()
        values.clear()
    }

    /**
     * [ms] 는 센서가 그 값을 잰 시각, [arrivedMs] 는 앱이 받은 시각(부팅 후 경과 ms)이다. 화면이 꺼져 있으면 센서가
     * 모아 둔 값을 한꺼번에 넘기므로 둘이 다르다. 창은 잰 시각으로 채우고, 묵었는지는 받은 시각으로 가린다.
     * [ms] 는 값끼리의 간격만 쓰므로 기준이 [arrivedMs] 와 달라도 된다.
     */
    @Synchronized
    fun add(ms: Long, hPa: Float, arrivedMs: Long = ms) {
        if (!(hPa > 0f)) return
        val last = times.lastOrNull()
        if (last != null && (ms - last > GAP_MS || ms < last)) reset()
        if (times.isEmpty()) startMs = ms
        times.addLast(ms)
        values.addLast(hPa)
        this.arrivedMs = arrivedMs
        while (ms - times.first() > windowMs) {
            times.removeFirst()
            values.removeFirst()
        }
    }

    /** 최근 [windowMs] 동안 잰 값의 중앙값(hPa). 아직 그만큼 재지 못했거나 마지막으로 받은 지 [STALE_MS] 가 넘었으면 null. */
    @Synchronized
    fun median(nowMs: Long): Float? {
        val last = times.lastOrNull() ?: return null
        if (nowMs - arrivedMs > STALE_MS || last - startMs < windowMs) return null
        val sorted = values.toFloatArray().also { it.sort() }
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2f
    }

    companion object {
        const val WINDOW_MS = 5_000L
        /** 이어진 두 측정 사이가 이보다 벌어지면 지속 측정이 끊긴 것으로 본다. */
        const val GAP_MS = 2_000L
        /** 마지막으로 값을 받은 지 이보다 오래됐으면 지금의 기압으로 보지 않는다. */
        const val STALE_MS = 10_000L
    }
}
