package com.magicconch.survival.power

import android.content.Context
import com.magicconch.survival.R
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 기능이 켜져 있는 동안 더 드는 전력의 고정 어림값(mW). 실시간으로 재지 않는다.
 * 부품 단가는 docs/SOURCES.md 5절의 대표값이고, 어느 값도 이 앱을 돌리며 잰 것이 아니다.
 * 코드의 주기·모드가 바뀌면 여기 계산도 함께 고친다.
 */
object PowerCost {
    // 부품 단가 (mW)
    private const val GPS = 232.0            // 1 Hz 위치. 주기가 10초 이하면 칩이 계속 켜져 있다
    private const val BLE_SCAN = 66.0        // 듀티 100%
    private const val BLE_ADV_MJ = 0.18      // 광고 1회 (mJ)
    private const val BLE_LINK = 3.0
    private const val BLE_STREAM = 36.0
    private const val UWB = 23.0
    private const val WIFI_LOW = 292.0
    private const val WIFI_HIGH = 1373.0
    private const val CPU_WAKE = 69.0
    private const val CPU_UI = 185.0
    private const val SCREEN = 486.0
    private const val SCREEN_FULL = 701.0
    private const val TORCH = 910.0
    private const val CAMERA = 3315.0
    private const val AUDIO = 100.0
    private const val SPEAKER_LOUD = 500.0
    private const val SENSOR_MOTION = 47.0
    private const val SENSOR_BARO = 1.0
    private const val SENSOR_ACCEL = 5.0

    // 스캔 창 ÷ 간격 (AOSP ScanManager)
    private const val SCAN_LOW_POWER = 140.0 / 1400.0
    private const val SCAN_BALANCED = 183.0 / 730.0

    /** 평상시: 화면을 켜고 앱을 보고 있을 때(화면 + UI CPU). 퍼센트의 기준이다. */
    val BASELINE_MW = (SCREEN + CPU_UI).roundToInt()

    private fun mw(v: Double) = v.roundToInt()

    /** 비콘 위치 측정: 평균 22초 창을 [restSec] 마다 한 번 여는 동안의 GPS·CPU 평균. */
    private fun beaconFix(restSec: Double) = (GPS + CPU_WAKE) * 22.0 / (22.0 + restSec)

    val MAP = mw(GPS + CPU_WAKE)
    val LOCATE = mw(GPS)
    val COMPASS = mw(SENSOR_MOTION + GPS)
    val ALTIMETER = mw(SENSOR_BARO + GPS)
    val TRACK = mw(GPS + CPU_WAKE + SENSOR_BARO)
    val DIARY = mw(GPS)
    val BEACON_TX = mw(BLE_ADV_MJ * 4 + beaconFix(600.0))       // 광고 250 ms, 위치 10분마다
    val BEACON_TX_SOS = mw(BLE_ADV_MJ * 4 + beaconFix(180.0))   // 위치 3분마다
    val BEACON_RX = mw(BLE_SCAN * SCAN_BALANCED)
    val FINDER = mw(BLE_SCAN + SENSOR_MOTION + GPS + UWB)
    val RADAR = mw(BLE_SCAN * SCAN_BALANCED + BLE_ADV_MJ * 4 + GPS + UWB)
    val MESH = mw(BLE_SCAN * SCAN_LOW_POWER + BLE_ADV_MJ * 4 * (1 + 4) + BLE_LINK * 2)  // Coded 광고는 전파 시간 4배
    // 말하는 동안 기준. 중심 기기 스캔은 LOW_POWER 로 30초 켜고 90초 쉬고, 광고는 400 ms Coded, 깨어 있도록 웨이크락을 잡는다.
    val WALKIE = mw(BLE_SCAN * SCAN_LOW_POWER * 30.0 / 120.0 + BLE_ADV_MJ * 2.5 * 4 + BLE_LINK + CPU_WAKE + BLE_STREAM + AUDIO)
    val RADIO = mw(WIFI_LOW + AUDIO)
    val TRANSFER = mw(WIFI_HIGH)
    val AI = 8500
    val GAMES = mw(CPU_WAKE)
    val SOS_TORCH = mw(TORCH * 15.0 / 34.0)             // SOS 한 바퀴 34단위 중 15단위 켜짐
    val SOS_SCREEN = mw(SCREEN_FULL)
    val SOS_SIREN = mw(SPEAKER_LOUD)
    val MORSE_RX = mw(CAMERA)
    val CPR = mw(AUDIO * 0.2)
    val PULSE = mw(CAMERA + TORCH)
    // 충격 감지를 켰을 때. 기본 가속도 센서는 CPU 를 깨우지 않아, SafetyService 가 지켜보는 동안 웨이크락으로 CPU 를 깨워 둔다.
    // 충격 감지를 끄면 알람만 걸어 두므로 더 드는 전력은 거의 없다.
    val CHECKIN = mw(SENSOR_ACCEL + CPU_WAKE)
    val READINESS = mw(GPS)

    /** 평상시 대비 늘어나는 비율(%). 100 이상은 10 단위로 맞춘다. */
    fun percent(mw: Int): Int {
        val p = mw * 100.0 / BASELINE_MW
        return if (p >= 100) (p / 10).roundToInt() * 10 else p.roundToInt().coerceAtLeast(1)
    }

    /** "15 mW", "0.23 W", "8.5 W" 꼴. */
    fun amount(mw: Int): String = when {
        mw < 100 -> "$mw mW"
        mw < 1000 -> String.format(Locale.US, "%.2f W", mw / 1000.0)
        else -> String.format(Locale.US, "%.1f W", mw / 1000.0)
    }

    /** 알림 등에 붙이는 한 줄: "배터리 사용 약 +15 mW (평상시 대비 +2%)". */
    fun sentence(ctx: Context, mw: Int): String = ctx.getString(R.string.pw_extra_battery, amount(mw), percent(mw))
}
