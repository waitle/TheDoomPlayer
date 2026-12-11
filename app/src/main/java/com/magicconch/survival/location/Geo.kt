package com.magicconch.survival.location

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.magicconch.survival.R
import com.magicconch.survival.ui.FixAge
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
    private const val EARTH_RADIUS_M = 6_371_000.0

    fun distance(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dp = p2 - p1
        val dl = Math.toRadians(lon2 - lon1)
        val a = sin(dp / 2).let { it * it } + cos(p1) * cos(p2) * sin(dl / 2).let { it * it }
        return 2 * EARTH_RADIUS_M * asin(sqrt(a))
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

    private val dirs = intArrayOf(
        R.string.hm_dir_n, R.string.hm_dir_nne, R.string.hm_dir_ne, R.string.hm_dir_ene,
        R.string.hm_dir_e, R.string.hm_dir_ese, R.string.hm_dir_se, R.string.hm_dir_sse,
        R.string.hm_dir_s, R.string.hm_dir_ssw, R.string.hm_dir_sw, R.string.hm_dir_wsw,
        R.string.hm_dir_w, R.string.hm_dir_wnw, R.string.hm_dir_nw, R.string.hm_dir_nnw,
    )

    @StringRes
    fun cardinalRes(deg: Double): Int = dirs[(((deg % 360 + 360) % 360 + 11.25) / 22.5).toInt() % 16]

    /** 방위 이름. 한국어는 "북동"처럼 "쪽" 없이 돌려주므로 문장은 호출하는 쪽 리소스에서 만든다. */
    fun cardinal(ctx: Context, deg: Double): String = ctx.getString(cardinalRes(deg))

    /** Composable 안에서 쓰는 방위 이름. */
    @Composable
    fun cardinal(deg: Double): String = stringResource(cardinalRes(deg))

    fun formatCoord(lat: Double, lon: Double, dms: Boolean): String {
        val ns = if (lat >= 0) "N" else "S"
        val ew = if (lon >= 0) "E" else "W"
        return if (!dms) {
            "%.5f° %s, %.5f° %s".format(java.util.Locale.US, abs(lat), ns, abs(lon), ew)
        } else "${toDms(abs(lat))} $ns, ${toDms(abs(lon))} $ew"
    }

    private fun toDms(v: Double): String {
        val d = floor(v).toInt()
        val mFull = (v - d) * 60
        val m = floor(mFull).toInt()
        val s = (mFull - m) * 60
        return "%d°%02d'%04.1f\"".format(java.util.Locale.US, d, m, s)
    }

    class RescuePart(@StringRes val res: Int, val args: List<Any> = emptyList())

    /**
     * 119 상황요원에게 그대로 읽어줄 위치 문장을 문장 단위로 돌려준다.
     * [fixAge] 는 오래된 위치일 때의 경과 시간. 지금 위치인 것처럼 읽히지 않게 첫 문장에 넣는다.
     */
    fun rescueParts(lat: Double, lon: Double, accuracyM: Float?, altitudeM: Double?, fixAge: FixAge? = null): List<RescuePart> = buildList {
        val la = "%.5f".format(java.util.Locale.US, lat)
        val lo = "%.5f".format(java.util.Locale.US, lon)
        add(
            if (fixAge == null) RescuePart(R.string.hm_rescue_now, listOf(la, lo)) else when (fixAge.res) {
                R.string.hm_ago_min -> RescuePart(R.string.hm_rescue_stale_min, listOf(la, lo, fixAge.value))
                R.string.hm_ago_hour -> RescuePart(R.string.hm_rescue_stale_hour, listOf(la, lo, fixAge.value))
                else -> RescuePart(R.string.hm_rescue_stale_day, listOf(la, lo, fixAge.value))
            },
        )
        // 한국 119·산악구조대는 국가지점번호판 번호로도 위치를 찾는다.
        GridRef.toKoreanGrid(lat, lon)?.let { add(RescuePart(R.string.hm_rescue_grid, listOf(it))) }
        if (altitudeM != null && altitudeM != 0.0) add(RescuePart(R.string.hm_rescue_alt, listOf(altitudeM.toInt())))
        if (accuracyM != null) add(RescuePart(R.string.hm_rescue_acc, listOf(accuracyM.toInt())))
    }

    fun rescueSentence(ctx: Context, lat: Double, lon: Double, accuracyM: Float?, altitudeM: Double?, fixAge: FixAge? = null): String =
        rescueParts(lat, lon, accuracyM, altitudeM, fixAge).joinToString(" ") { ctx.getString(it.res, *it.args.toTypedArray()) }

    // ---- 일출/일몰 (NOAA 간이 알고리즘, 오차 ±1~2분) ----
    data class SunTimes(val sunrise: String?, val sunset: String?, @StringRes val polar: Int?)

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
        if (cosH > 1) return SunTimes(null, null, R.string.hm_polar_night)
        if (cosH < -1) return SunTimes(null, null, R.string.hm_polar_day)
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

    /** 지금이 해 뜨기 전이거나 해 진 뒤인지. 극야는 밤, 백야는 낮으로 본다. 해 뜨고 지는 시각을 구할 수 없으면 null 이다. */
    fun isDark(lat: Double, lon: Double, cal: Calendar = Calendar.getInstance(TimeZone.getDefault())): Boolean? {
        val st = sunTimes(lat, lon, cal)
        when (st.polar) {
            R.string.hm_polar_night -> return true
            R.string.hm_polar_day -> return false
        }
        fun minutes(t: String) = t.split(":").let { it[0].toInt() * 60 + it[1].toInt() }
        val rise = minutes(st.sunrise ?: return null)
        val set = minutes(st.sunset ?: return null)
        val now = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        // 고위도 여름에는 해가 자정을 넘겨 지므로(예: 00:04 일몰, 02:55 일출) 시각 순서가 뒤집힌다.
        return if (rise < set) now < rise || now >= set else now in set until rise
    }

    fun minutesUntilSunset(lat: Double, lon: Double): Int? {
        val cal = Calendar.getInstance(TimeZone.getDefault())
        val st = sunTimes(lat, lon, cal).sunset ?: return null
        val (h, m) = st.split(":").map { it.toInt() }
        val now = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        return h * 60 + m - now
    }
}
