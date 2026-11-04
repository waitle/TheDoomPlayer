package com.magicconch.survival.location

import java.util.Calendar
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

object Geo {
    private const val R = 6_371_000.0

    fun distance(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dp = p2 - p1
        val dl = Math.toRadians(lon2 - lon1)
        val a = sin(dp / 2).let { it * it } + cos(p1) * cos(p2) * sin(dl / 2).let { it * it }
        return 2 * R * asin(sqrt(a))
    }

    /** 진북 기준 방위각 0..360 */
    fun bearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dl = Math.toRadians(lon2 - lon1)
        val y = sin(dl) * cos(p2)
        val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    fun formatDistance(m: Double): String = when {
        m < 1000 -> "${m.toInt()} m"
        m < 10_000 -> "%.2f km".format(m / 1000)
        else -> "%.1f km".format(m / 1000)
    }

    private val dirs = arrayOf("북", "북북동", "북동", "동북동", "동", "동남동", "남동", "남남동", "남", "남남서", "남서", "서남서", "서", "서북서", "북서", "북북서")
    fun cardinal(deg: Double): String = dirs[(((deg % 360 + 360) % 360 + 11.25) / 22.5).toInt() % 16]

    fun formatCoord(lat: Double, lon: Double, dms: Boolean): String {
        val ns = if (lat >= 0) "N" else "S"
        val ew = if (lon >= 0) "E" else "W"
        return if (!dms) {
            "%.5f° %s, %.5f° %s".format(abs(lat), ns, abs(lon), ew)
        } else "${toDms(abs(lat))} $ns, ${toDms(abs(lon))} $ew"
    }

    private fun toDms(v: Double): String {
        val d = floor(v).toInt()
        val mFull = (v - d) * 60
        val m = floor(mFull).toInt()
        val s = (mFull - m) * 60
        return "%d°%02d'%04.1f\"".format(d, m, s)
    }

    /** 119 상황요원에게 그대로 읽어줄 위치 문장 */
    fun rescueSentence(lat: Double, lon: Double, accuracyM: Float?, altitudeM: Double?): String =
        buildString {
            append("현재 위치는 위도 ${"%.5f".format(lat)}, 경도 ${"%.5f".format(lon)} 입니다.")
            if (altitudeM != null && altitudeM != 0.0) append(" 고도 약 ${altitudeM.toInt()}미터.")
            if (accuracyM != null) append(" GPS 오차 약 ${accuracyM.toInt()}미터.")
        }

    // ---- 일출/일몰 (NOAA 간이 알고리즘, 오차 ±1~2분) ----
    data class SunTimes(val sunrise: String?, val sunset: String?, val polar: String?)

    fun sunTimes(lat: Double, lon: Double, cal: Calendar = Calendar.getInstance()): SunTimes {
        val tz = cal.timeZone
        val dayOfYear = cal.get(Calendar.DAY_OF_YEAR)
        val year = cal.get(Calendar.YEAR)
        val gamma = 2 * PI / 365.0 * (dayOfYear - 1)
        val eqTime = 229.18 * (0.000075 + 0.001868 * cos(gamma) - 0.032077 * sin(gamma) -
            0.014615 * cos(2 * gamma) - 0.040849 * sin(2 * gamma))
        val decl = 0.006918 - 0.399912 * cos(gamma) + 0.070257 * sin(gamma) -
            0.006758 * cos(2 * gamma) + 0.000907 * sin(2 * gamma) -
            0.002697 * cos(3 * gamma) + 0.00148 * sin(3 * gamma)
        val latR = Math.toRadians(lat)
        val cosH = cos(Math.toRadians(90.833)) / (cos(latR) * cos(decl)) - tan(latR) * tan(decl)
        if (cosH > 1) return SunTimes(null, null, "일출 없음(극야)")
        if (cosH < -1) return SunTimes(null, null, "일몰 없음(백야)")
        val ha = Math.toDegrees(acos(cosH))
        val offsetMin = tz.getOffset(cal.timeInMillis) / 60000.0
        val sunriseMin = 720 - 4 * (lon + ha) - eqTime + offsetMin
        val sunsetMin = 720 - 4 * (lon - ha) - eqTime + offsetMin
        @Suppress("UNUSED_VARIABLE") val y = year
        fun fmt(min: Double): String {
            val m = ((min % 1440) + 1440) % 1440
            return "%02d:%02d".format(m.toInt() / 60, m.toInt() % 60)
        }
        return SunTimes(fmt(sunriseMin), fmt(sunsetMin), null)
    }

    fun minutesUntilSunset(lat: Double, lon: Double): Int? {
        val cal = Calendar.getInstance(TimeZone.getDefault())
        val st = sunTimes(lat, lon, cal).sunset ?: return null
        val (h, m) = st.split(":").map { it.toInt() }
        val now = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        return h * 60 + m - now
    }
}
