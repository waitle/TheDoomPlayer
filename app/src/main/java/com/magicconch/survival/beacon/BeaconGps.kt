package com.magicconch.survival.beacon

import com.magicconch.survival.location.Fix
import kotlin.math.abs

/** 비콘이 GPS를 켜는 일정. 주기마다 잠깐만 켜고, 그 사이에는 마지막 위치를 계속 싣는다. */
object BeaconGps {
    /**
     * 광고를 다시 만드는 주기. 신호에 담기는 "위치 나이"와 배터리 값이 이 주기로 갱신된다.
     * 절전 중에는 [com.magicconch.survival.power.PowerPolicy.beaconTickMs] 가 이 값을 늘린다.
     */
    const val TICK_MS = 60_000L

    /** 위치를 찾는 동안의 갱신 주기. */
    const val SAMPLE_INTERVAL_MS = 1_000L

    private const val SAFE_PERIOD_MS = 10 * 60_000L
    private const val SOS_PERIOD_MS = 3 * 60_000L
    private const val WINDOW_MS = 60_000L
    private const val FIRST_FIX_WINDOW_MS = 180_000L // 인터넷 없이 처음 위치를 잡으면 오래 걸린다.
    private const val GOOD_ACCURACY_M = 30f
    private const val FRESH_MS = 30_000L
    private const val RECENT_FIX_MS = 30 * 60_000L

    fun periodMs(type: BeaconType, powerSaver: Boolean): Long =
        (if (type == BeaconType.SOS) SOS_PERIOD_MS else SAFE_PERIOD_MS) * (if (powerSaver) 2 else 1)

    /** 위치를 못 잡아도 GPS를 끄는 시한. */
    fun windowMs(hasFix: Boolean): Long = if (hasFix) WINDOW_MS else FIRST_FIX_WINDOW_MS

    /** GPS가 금방 다시 잡을 만큼 최근 위치인지. 시스템이 넘겨준 몇 시간 전 위치는 처음 잡는 것과 같다. */
    fun hasRecentFix(fix: Fix?, nowMs: Long): Boolean = fix != null && nowMs - fix.time <= RECENT_FIX_MS

    /** 측정을 시작한 뒤 들어온 새 위치가 충분히 정확하면 GPS를 일찍 끈다. */
    fun sampleDone(fix: Fix?, baseline: Fix?, nowMs: Long): Boolean =
        fix != null && fix != baseline && abs(nowMs - fix.time) <= FRESH_MS && fix.accuracy in 0f..GOOD_ACCURACY_M
}
