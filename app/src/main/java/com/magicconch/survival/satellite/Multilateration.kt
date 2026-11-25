package com.magicconch.survival.satellite

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * 여러 기준점(주인·위성)이 들은 비콘 세기로 비콘 위치를 어림한다.
 *
 * RSSI 는 몸·벽·자세에 따라 ±6dB 쯤 흔들려 거리로 바꾸면 오차가 크다. 그래서 정밀 측위가 아니라
 * "어느 쪽, 대략 몇십 m" 를 알려 주는 용도다. 로그 거리 감쇠 모형으로 거리를 어림하고,
 * 거리의 역제곱 가중 중심에서 시작해 가중 최소제곱(가우스-뉴턴)으로 다듬는다.
 */
object Multilateration {
    data class Reading(val lat: Double, val lon: Double, val rssi: Int)
    data class Estimate(val lat: Double, val lon: Double, val radiusM: Double, val anchors: Int)

    /** 1m 에서의 세기와 감쇠 지수. 야외 사람 키 높이 기준 어림값. */
    const val RSSI_1M = -59.0
    const val PATH_LOSS_N = 2.5
    private const val EARTH_M_PER_DEG = 111_320.0
    private const val MAX_STEP_M = 40.0

    fun distanceM(rssi: Int, rssi1m: Double = RSSI_1M, n: Double = PATH_LOSS_N): Double =
        10.0.pow((rssi1m - rssi) / (10.0 * n)).coerceIn(0.5, 2000.0)

    /** 같은 자리에서 여러 번 들은 값은 호출하는 쪽이 평균 내어 하나로 넘긴다. 기준점이 둘 이상이어야 한다. */
    fun solve(readings: List<Reading>): Estimate? {
        // 거의 같은 자리의 기준점은 정보가 겹쳐 하나로 친다.
        val anchors = mergeClose(readings)
        if (anchors.size < 2) return null
        val lat0 = anchors.map { it.lat }.average()
        val lon0 = anchors.map { it.lon }.average()
        val kx = EARTH_M_PER_DEG * cos(Math.toRadians(lat0))
        val ky = EARTH_M_PER_DEG
        val pts = anchors.map { Triple((it.lon - lon0) * kx, (it.lat - lat0) * ky, distanceM(it.rssi)) }

        // 가중 중심: 가까운(센) 기준점 쪽으로 당긴다.
        var wsum = 0.0
        var x = 0.0
        var y = 0.0
        pts.forEach { (px, py, d) ->
            val w = 1.0 / (d * d)
            x += w * px; y += w * py; wsum += w
        }
        x /= wsum; y /= wsum

        // 셋 이상이면 거리 잔차를 줄이도록 다듬는다. 둘이면 해가 두 갈래라 가중 중심에 둔다.
        if (pts.size >= 3) {
            for (iter in 0 until 30) {
                var a11 = 0.0; var a12 = 0.0; var a22 = 0.0; var b1 = 0.0; var b2 = 0.0
                pts.forEach { (px, py, d) ->
                    val dx = x - px
                    val dy = y - py
                    val r = sqrt(dx * dx + dy * dy).coerceAtLeast(0.1)
                    val res = r - d
                    val w = 1.0 / (d * d)
                    val jx = dx / r
                    val jy = dy / r
                    a11 += w * jx * jx; a12 += w * jx * jy; a22 += w * jy * jy
                    b1 += w * jx * res; b2 += w * jy * res
                }
                val det = a11 * a22 - a12 * a12
                if (abs(det) < 1e-12) break
                val sx = (a22 * b1 - a12 * b2) / det
                val sy = (a11 * b2 - a12 * b1) / det
                // 한 걸음이 크게 튀면(기준점이 거의 한 줄일 때) 줄여서 발산을 막는다.
                val step = sqrt(sx * sx + sy * sy)
                val scale = if (step > MAX_STEP_M) MAX_STEP_M / step else 1.0
                x -= sx * scale; y -= sy * scale
                if (abs(sx) + abs(sy) < 0.05) break
            }
        }

        // 오차 반경: 거리 잔차의 가중 RMS 와 가장 가까운 거리의 절반 중 큰 값.
        var e = 0.0
        var ew = 0.0
        pts.forEach { (px, py, d) ->
            val r = sqrt((x - px).pow(2) + (y - py).pow(2))
            val w = 1.0 / (d * d)
            e += w * (r - d).pow(2); ew += w
        }
        val nearest = pts.minOf { it.third }
        val radius = maxOf(sqrt(e / ew), nearest * 0.5, 5.0)
        return Estimate(lat0 + y / ky, lon0 + x / kx, radius, pts.size)
    }

    private fun mergeClose(list: List<Reading>): List<Reading> {
        val out = mutableListOf<MutableList<Reading>>()
        list.forEach { r ->
            val g = out.firstOrNull { g ->
                val a = g.first()
                val dy = (a.lat - r.lat) * EARTH_M_PER_DEG
                val dx = (a.lon - r.lon) * EARTH_M_PER_DEG * cos(Math.toRadians(a.lat))
                dx * dx + dy * dy < 4.0
            }
            if (g != null) g += r else out += mutableListOf(r)
        }
        return out.map { g -> Reading(g.map { it.lat }.average(), g.map { it.lon }.average(), g.map { it.rssi }.average().toInt()) }
    }
}
