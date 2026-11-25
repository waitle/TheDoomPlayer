package com.magicconch.survival.mesh

/**
 * 메시 BLE 링크의 PHY 선택 규칙. 안드로이드 API와 분리해 두어 단위 테스트로 확인한다.
 *
 * 기본은 LE Coded PHY(먼 거리)이고, 신호가 충분히 강하면 1M PHY(빠른 속도)로 올린다.
 * Coded는 1M보다 약 8~9dB 약한 신호까지 받으므로, 1M으로 올리는 기준은 1M 감도 한계(약 -95dBm)에서
 * 넉넉히 떨어진 값으로 잡고, 내리는 기준과는 15dB 벌려 경계에서 계속 바뀌지 않게 한다.
 */
internal object PhyPolicy {
    /** Coded 링크의 RSSI가 이 값 이상으로 유지되면 1M으로 올린다. */
    const val UP_RSSI = -70f

    /** 1M 링크의 RSSI가 이 값 이하로 유지되면 Coded로 내린다. */
    const val DOWN_RSSI = -85f

    /** 같은 방향의 판단이 이만큼 연속으로 나와야 전환한다. */
    const val CONFIRMATIONS = 2

    /** 전환을 요청한 뒤 다시 요청하기까지 기다리는 시간. 상대가 거부해도 요청이 몰리지 않게 한다. */
    const val COOLDOWN_MS = 30_000L

    /** 연결 전에 한 경로가 이만큼 연달아 실패하면 다른 경로를 먼저 시도한다. */
    const val PATH_FAILURE_LIMIT = 2

    /**
     * 같은 상대가 1M 광고와 Coded 광고로 모두 보일 때 어느 쪽으로 연결할지 정한다. true면 Coded.
     * 한쪽만 보이면 그쪽이다. 둘 다 보이면 Coded가 기본이고, 1M 신호가 강하면 처음부터 1M으로 건다.
     */
    fun connectViaCoded(
        codedFresh: Boolean,
        legacyFresh: Boolean,
        legacyRssi: Float,
        codedFailures: Int,
        legacyFailures: Int,
    ): Boolean {
        if (!codedFresh) return false
        if (!legacyFresh) return true
        val codedBad = codedFailures >= PATH_FAILURE_LIMIT
        val legacyBad = legacyFailures >= PATH_FAILURE_LIMIT
        if (codedBad != legacyBad) return legacyBad
        return legacyRssi < UP_RSSI
    }

    enum class Change { NONE, TO_1M, TO_CODED }

    /** 한 링크의 RSSI 추세를 보고 PHY를 바꿀지 정한다. 모든 호출은 같은 스레드에서 한다. */
    class Trend {
        private var average = 0f
        private var hasAverage = false
        private var strongVotes = 0
        private var weakVotes = 0
        private var requested = false
        private var lastRequestAt = 0L

        /** 현재 평균 RSSI. 아직 측정이 없으면 null. */
        val rssi: Float? get() = if (hasAverage) average else null

        /**
         * [rssi]는 `readRemoteRssi` 결과, [coded]는 지금 링크가 쓰는 PHY다.
         * 0 이상이거나 127이면 측정 실패이므로 무시한다.
         */
        fun onRssi(rssi: Int, coded: Boolean, now: Long): Change {
            if (rssi >= 0) return Change.NONE
            average = if (hasAverage) average * 0.6f + rssi * 0.4f else rssi.toFloat()
            hasAverage = true
            strongVotes = if (coded && average >= UP_RSSI) strongVotes + 1 else 0
            weakVotes = if (!coded && average <= DOWN_RSSI) weakVotes + 1 else 0
            if (requested && now - lastRequestAt < COOLDOWN_MS) return Change.NONE
            val change = when {
                strongVotes >= CONFIRMATIONS -> Change.TO_1M
                weakVotes >= CONFIRMATIONS -> Change.TO_CODED
                else -> Change.NONE
            }
            if (change != Change.NONE) {
                requested = true
                lastRequestAt = now
                strongVotes = 0
                weakVotes = 0
            }
            return change
        }
    }
}
