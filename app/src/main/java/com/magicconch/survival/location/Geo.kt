package com.magicconch.survival.location

import java.util.Calendar; import kotlin.math.*

object Geo {
    private const val R = 6_371_000.0
    fun distance(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val (p1, p2) = Math.toRadians(lat1) to Math.toRadians(lat2)
        return 2 * R * asin(sqrt(sin((p2 - p1) / 2).pow(2) + cos(p1) * cos(p2) * sin(Math.toRadians(lon2 - lon1) / 2).pow(2)))
    }
    fun bearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val (p1, p2, dl) = listOf(lat1, lat2, lon2 - lon1).map(Math::toRadians)
        return (Math.toDegrees(atan2(sin(dl) * cos(p2), cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl))) + 360.0) % 360.0
    }
    fun formatDistance(m: Double): String = if (m < 1000) "${m.toInt()} m" else (if (m < 10_000) "%.2f km" else "%.1f km").format(m / 1000)
    private val dirs = arrayOf("북", "북북동", "북동", "동북동", "동", "동남동", "남동", "남남동", "남", "남남서", "남서", "서남서", "서", "서북서", "북서", "북북서")
    fun cardinal(deg: Double): String = dirs[(((deg % 360 + 360) % 360 + 11.25) / 22.5).toInt() % 16]
    fun formatCoord(lat: Double, lon: Double, dms: Boolean): String {
        fun f(v: Double, h: String) = abs(v).let { a ->
            val m = (a - floor(a)) * 60
            if (dms) "%d°%02d'%04.1f\" %s".format(floor(a).toInt(), floor(m).toInt(), (m - floor(m)) * 60, h) else "%.5f° %s".format(a, h)
        }
        return f(lat, if (lat >= 0) "N" else "S") + ", " + f(lon, if (lon >= 0) "E" else "W")
    }
    fun rescueSentence(lat: Double, lon: Double, accuracyM: Float?, altitudeM: Double?): String = buildString {
        append("현재 위치는 위도 ${"%.5f".format(lat)}, 경도 ${"%.5f".format(lon)} 입니다.")
        if (altitudeM != null && altitudeM != 0.0) append(" 고도 약 ${altitudeM.toInt()}미터.")
        if (accuracyM != null) append(" GPS 오차 약 ${accuracyM.toInt()}미터.")
    }
    data class SunTimes(val sunrise: String?, val sunset: String?, val polar: String?)
    fun sunTimes(lat: Double, lon: Double, cal: Calendar = Calendar.getInstance()): SunTimes {
        val g = 2 * PI / 365.0 * (cal.get(Calendar.DAY_OF_YEAR) - 1)
        val eqTime = 229.18 * (0.000075 + 0.001868 * cos(g) - 0.032077 * sin(g) - 0.014615 * cos(2 * g) - 0.040849 * sin(2 * g))
        val decl = 0.006918 - 0.399912 * cos(g) + 0.070257 * sin(g) - 0.006758 * cos(2 * g) + 0.000907 * sin(2 * g) -
            0.002697 * cos(3 * g) + 0.00148 * sin(3 * g)
        val latR = Math.toRadians(lat)
        val cosH = cos(Math.toRadians(90.833)) / (cos(latR) * cos(decl)) - tan(latR) * tan(decl)
        if (abs(cosH) > 1) return SunTimes(null, null, if (cosH > 1) "일출 없음(극야)" else "일몰 없음(백야)")
        val ha = Math.toDegrees(acos(cosH))
        val base = 720 - 4 * lon - eqTime + cal.timeZone.getOffset(cal.timeInMillis) / 60000.0
        fun fmt(min: Double) = ((min % 1440 + 1440) % 1440).toInt().let { "%02d:%02d".format(it / 60, it % 60) }
        return SunTimes(fmt(base - 4 * ha), fmt(base + 4 * ha), null)
    }
    fun minutesUntilSunset(lat: Double, lon: Double): Int? {
        val cal = Calendar.getInstance()
        val (h, m) = (sunTimes(lat, lon, cal).sunset ?: return null).split(":").map { it.toInt() }
        return h * 60 + m - cal.get(Calendar.HOUR_OF_DAY) * 60 - cal.get(Calendar.MINUTE)
    }
}
