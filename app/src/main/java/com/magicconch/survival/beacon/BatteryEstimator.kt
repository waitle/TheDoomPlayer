package com.magicconch.survival.beacon

import android.content.Context
import androidx.annotation.StringRes
import com.magicconch.survival.R

/** 화면에 보일 잔여 시간 문장. 순수 계산이 문자열을 만들지 않도록 리소스 id 와 인자만 담는다. */
data class BatteryText(@StringRes val res: Int, val args: List<Int>) {
    fun resolve(ctx: Context): String = ctx.getString(res, *args.toTypedArray())
}

/**
 * 배터리 잔여 시간 추정. 안드로이드는 방전 남은 시간을 알려주지 않아서, 퍼센트가 바뀐 시각을 모아
 * 최근의 줄어드는(충전 중이면 늘어나는) 속도로 계산한다. 순수 계산이라 시계를 바깥에서 받는다.
 */
class BatteryEstimator(
    private val windowMs: Long = 2 * 60 * 60_000L,
    private val minSpanMs: Long = 8 * 60_000L,
) {
    data class Sample(val t: Long, val pct: Int)

    private val samples = ArrayList<Sample>()
    private var charging = false

    /** 보관된 표본을 저장용 문자열로. */
    fun dump(): String = (listOf(if (charging) "C" else "D") + samples.map { "${it.t}:${it.pct}" }).joinToString(";")

    fun restore(raw: String?, now: Long) {
        samples.clear()
        if (raw.isNullOrBlank()) return
        val parts = raw.split(';')
        charging = parts.firstOrNull() == "C"
        parts.drop(1).forEach { s ->
            val (t, p) = s.split(':').takeIf { it.size == 2 } ?: return@forEach
            val tt = t.toLongOrNull() ?: return@forEach
            val pp = p.toIntOrNull() ?: return@forEach
            // 시계가 되감겼거나 너무 오래된 표본은 믿지 않는다.
            if (tt in (now - windowMs)..now) samples += Sample(tt, pp)
        }
    }

    /** 퍼센트나 충전 상태가 바뀔 때만 표본으로 남긴다. */
    fun add(now: Long, pct: Int, isCharging: Boolean) {
        if (pct < 0) return
        if (isCharging != charging) {
            samples.clear()
            charging = isCharging
        }
        val last = samples.lastOrNull()
        // 방전 중인데 퍼센트가 올랐거나 충전 중인데 내렸다면 기준이 바뀐 것이므로 새로 시작한다.
        if (last != null && ((!isCharging && pct > last.pct) || (isCharging && pct < last.pct))) samples.clear()
        if (samples.lastOrNull()?.pct != pct) samples += Sample(now, pct)
        samples.removeAll { it.t < now - windowMs }
    }

    /** 방전 중이면 꺼질 때까지, 충전 중이면 가득 찰 때까지 남은 분. 아직 계산할 수 없으면 null. */
    fun remainingMinutes(now: Long, pct: Int, isCharging: Boolean): Int? {
        if (pct < 0 || samples.size < 2 || isCharging != charging) return null
        // 첫 표본은 켜자마자 잰 값이라 그 퍼센트가 언제 시작됐는지 모른다. 바뀐 순간이 확실한 두 번째부터 쓴다.
        val first = samples[1.coerceAtMost(samples.size - 1)]
        val last = samples.last()
        val span = last.t - first.t
        val moved = if (isCharging) last.pct - first.pct else first.pct - last.pct
        if (moved <= 0 || span < minSpanMs) return null
        val perMs = moved.toDouble() / span
        val left = if (isCharging) 100 - pct else pct
        if (left <= 0) return null
        val minutes = left / perMs / 60_000.0
        return minutes.toInt().coerceIn(1, MAX_MINUTES)
    }

    companion object {
        const val MAX_MINUTES = 99 * 60

        /** 현재 전류로 계산한 대략값. 기기마다 단위·부호가 달라 범위를 벗어나면 버린다. */
        fun fromCurrent(chargeCounterUah: Long, currentNowUa: Long): Int? {
            if (chargeCounterUah <= 0 || currentNowUa == 0L) return null
            var ua = kotlin.math.abs(currentNowUa)
            // 일부 기기는 mA로 보고한다. 휴대폰이 20mA 이하로 쓰는 일은 거의 없다.
            if (ua < 20_000) ua *= 1000
            val minutes = chargeCounterUah.toDouble() / ua * 60.0
            return minutes.toInt().takeIf { it in 5..MAX_MINUTES }
        }

        fun format(minutes: Int?, charging: Boolean): BatteryText? {
            if (minutes == null) return null
            val h = minutes / 60
            val m = minutes % 60
            return when {
                h == 0 -> BatteryText(if (charging) R.string.hm_batt_full_m else R.string.hm_batt_left_m, listOf(minutes))
                h >= 10 || m < 5 -> BatteryText(if (charging) R.string.hm_batt_full_h else R.string.hm_batt_left_h, listOf(h))
                else -> BatteryText(if (charging) R.string.hm_batt_full_hm else R.string.hm_batt_left_hm, listOf(h, m / 5 * 5))
            }
        }
    }
}
