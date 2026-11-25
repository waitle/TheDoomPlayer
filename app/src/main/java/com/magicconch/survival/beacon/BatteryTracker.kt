package com.magicconch.survival.beacon

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.magicconch.survival.data.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class BatteryState(val percent: Int, val charging: Boolean, val remainingMin: Int?) {
    /** "약 5시간 20분 남음" 같은 표시. 계산 전이면 null. 화면에서 [BatteryText.resolve] 로 문자열로 바꾼다. */
    val remainingText: BatteryText? get() = BatteryEstimator.format(remainingMin, charging)

    companion object {
        val UNKNOWN = BatteryState(-1, false, null)
    }
}

/** 앱이 살아 있는 동안 배터리 변화를 모아 잔여 시간을 계산한다. 표본은 재시작 뒤에도 이어 쓰도록 저장한다. */
class BatteryTracker(private val ctx: Context, private val prefs: Prefs) {
    private val estimator = BatteryEstimator()
    private val _state = MutableStateFlow(BatteryState.UNKNOWN)
    val state: StateFlow<BatteryState> = _state

    private val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager

    /** 마지막으로 저장한 표본. 같은 내용을 다시 쓰지 않으려고 둔다. */
    private var saved: String? = null

    fun start() {
        saved = prefs.getString(KEY)
        estimator.restore(saved, System.currentTimeMillis())
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) = update(intent)
        }
        // 앱 전체 수명 동안 쓰는 수신기라 해제하지 않는다.
        val sticky = ctx.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (sticky != null) update(sticky)
    }

    private fun update(intent: Intent) {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val pct = if (level >= 0 && scale > 0) level * 100 / scale else -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val now = System.currentTimeMillis()
        estimator.add(now, pct, charging)
        // 배터리 방송은 전압·온도만 바뀌어도 자주 온다. 표본은 퍼센트나 충전 상태가 바뀔 때만 달라지므로 그때만 저장한다.
        val dump = estimator.dump()
        if (dump != saved) {
            prefs.putString(KEY, dump)
            saved = dump
        }
        var remaining = if (charging) chargeTimeRemaining(pct) else null
        if (remaining == null) remaining = estimator.remainingMinutes(now, pct, charging)
        if (remaining == null && pct >= 0) remaining = fromCurrentNow(pct, charging)
        _state.value = BatteryState(pct, charging, remaining)
    }

    /** 충전 중이면 시스템이 계산한 완충까지 남은 시간을 먼저 쓴다. 기기가 모르면 null. */
    private fun chargeTimeRemaining(pct: Int): Int? {
        if (pct >= 100) return null
        val ms = bm?.computeChargeTimeRemaining() ?: return null
        if (ms <= 0) return null
        return (ms / 60_000L).toInt().coerceIn(1, BatteryEstimator.MAX_MINUTES)
    }

    /** 변화 표본이 쌓이기 전에는 현재 전류로 임시 값을 낸다. 충전 중이면 채울 양을 전류로 나눈다. */
    private fun fromCurrentNow(pct: Int, charging: Boolean): Int? {
        val m = bm ?: return null
        val counter = m.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        val current = m.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        if (counter == Long.MIN_VALUE || current == Long.MIN_VALUE || pct <= 0) return null
        if (!charging) return BatteryEstimator.fromCurrent(counter, current)
        if (pct >= 100) return null
        return BatteryEstimator.fromCurrent(counter * (100 - pct) / pct, current)
    }

    private companion object {
        const val KEY = "battery_samples"
    }
}
