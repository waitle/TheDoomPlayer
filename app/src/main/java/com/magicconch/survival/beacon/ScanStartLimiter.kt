package com.magicconch.survival.beacon

/**
 * 안드로이드는 한 앱이 30초 안에 스캔을 5번 넘게 시작하면 그 뒤 스캔을 오류 없이 막아 결과가 오지 않게 한다.
 * 이 횟수는 앱 전체(메신저, 무전기 스캔 포함)로 세므로, 스캔을 시작하는 곳은 모두 [shared] 하나에 적는다.
 * 미룰 수 있는 스캔(비콘, 무전기 접속자 탐색)은 막힐 때 시작을 미뤘다가 창이 비면 다시 시작하고,
 * 미루면 안 되는 스캔(무전 연결, 메신저)은 적기만 한다. 여러 스레드에서 불린다.
 */
class ScanStartLimiter(private val max: Int = MAX_STARTS, private val windowMs: Long = WINDOW_MS) {
    private val starts = ArrayDeque<Long>()

    /**
     * 지금 시작해도 되면 0, 아니면 기다려야 하는 시간(ms).
     * 덜 급한 스캔은 [reserve]만큼 자리를 남겨 더 급한 스캔이 막히지 않게 한다.
     */
    @Synchronized
    fun waitMs(now: Long, reserve: Int = 0): Long {
        while (starts.isNotEmpty() && now - starts.first() >= windowMs) starts.removeFirst()
        val allowed = (max - reserve).coerceAtLeast(1)
        // 창 안의 시작이 allowed보다 적어지려면, 뒤에서 allowed번째 시작이 창을 벗어나야 한다.
        return if (starts.size < allowed) 0L else starts[starts.size - allowed] + windowMs - now + MARGIN_MS
    }

    @Synchronized
    fun record(now: Long) {
        starts.addLast(now)
        while (starts.size > KEPT) starts.removeFirst()
    }

    companion object {
        /** 앱 전체가 함께 쓰는 하나. 시각은 모두 SystemClock.elapsedRealtime()으로 적는다. */
        val shared = ScanStartLimiter()

        /** 미루지 않는 스캔이 몰려도 목록이 끝없이 자라지 않게 한다. */
        private const val KEPT = 16

        /** 시스템 한도 5회에서 다른 기능의 몫으로 하나를 남긴다. */
        const val MAX_STARTS = 4
        const val WINDOW_MS = 30_000L
        /** 시스템이 재는 시각과 조금 어긋나도 막히지 않게 둔 여유. */
        const val MARGIN_MS = 500L
    }
}
