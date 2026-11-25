package com.magicconch.survival.tools

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin

enum class RainLevel { LOW, POSSIBLE, LIKELY }

/** 지금부터 [fromH]시간 뒤 ~ [toH]시간 뒤 사이에 비가 올 확률 [p]. [base] 는 그 계절의 평소 비율, [skill] 은 검증 기술 점수(BSS). */
data class RainWindow(val fromH: Int, val toH: Int, val p: Float, val base: Float, val skill: Float)

/**
 * 한 시점의 강우 예측. [historyHours] 는 쓴 기압 기록 길이(1·3·6), [humid] 는 기온·습도를 함께 썼는지,
 * [moved] 는 최근 고도 변화를 기압 기록에서 걸러 냈는지.
 */
data class RainOutlook(val at: Long, val windows: List<RainWindow>, val historyHours: Int, val humid: Boolean, val moved: Boolean) {
    val level: RainLevel
        get() = when {
            windows.any { it.p >= RainForecast.LIKELY_P } -> RainLevel.LIKELY
            windows.any { it.p >= RainForecast.POSSIBLE_P && it.p >= it.base * 1.5f } -> RainLevel.POSSIBLE
            else -> RainLevel.LOW
        }
}

/** 기온(°C)·상대습도(%) 한 번의 측정. [manual] 이면 사용자가 직접 넣은 값이다. */
data class Ambient(val tempC: Float, val rh: Float, val at: Long, val manual: Boolean)

/**
 * 기압 기록(과 있으면 기온·습도)으로 앞으로 12시간의 강우 확률을 낸다. 계수는 [RainModelData] 에 있고
 * 국내 시간별 자료에 계절별로 맞춘 로지스틱 회귀다. 기기 안에서 따로 학습하지 않는다.
 */
object RainForecast {
    const val LIKELY_P = 0.5f
    const val POSSIBLE_P = 0.3f
    const val MANUAL_VALID_MS = 2 * 3_600_000L
    const val SENSOR_VALID_MS = 15 * 60_000L

    private const val HOUR_MS = 3_600_000L
    private const val BIN_MS = 5 * 60_000L
    private const val STALE_MS = 20 * 60_000L

    /** 이보다 빠른 기압 변화는 날씨가 아니라 오르내린 것으로 본다(hPa/시간). 8 hPa ≈ 고도 70 m. */
    private const val MOVE_RATE = 8f
    private const val MOVE_MIN_HPA = 0.7f
    private const val MOVE_MAX_GAP_MS = 30 * 60_000L
    private const val MOVED_NOTE_MS = 6 * HOUR_MS

    /** 고도 변화를 걸러 낸 5분 평균 기압 기록과, 마지막으로 걸러 낸 시각(없으면 null). */
    class Series(val points: List<Pair<Long, Float>>, val lastMove: Long?)

    /**
     * 기록을 5분 칸 평균으로 줄이고, 날씨로는 나올 수 없는 급한 변화(걷거나 차로 오르내림)를 계단으로 보고 빼낸다.
     * 그래야 산을 오르는 동안의 기압 하강을 저기압 접근으로 착각하지 않는다.
     */
    fun compensate(hist: List<Pair<Long, Float>>): Series {
        val bins = ArrayList<Pair<Long, Float>>()
        var key = Long.MIN_VALUE
        var sumT = 0.0
        var sumV = 0.0
        var n = 0
        fun flush() {
            if (n > 0) bins += (sumT / n).toLong() to (sumV / n).toFloat()
            sumT = 0.0; sumV = 0.0; n = 0
        }
        for ((t, v) in hist) {
            if (v <= 0f) continue
            val k = t / BIN_MS
            if (k != key) {
                flush()
                key = k
            }
            sumT += t; sumV += v; n++
        }
        flush()
        val out = ArrayList<Pair<Long, Float>>(bins.size)
        var offset = 0f
        var lastMove: Long? = null
        for (i in bins.indices) {
            if (i > 0) {
                val dt = bins[i].first - bins[i - 1].first
                val dp = bins[i].second - bins[i - 1].second
                if (dt in 1..MOVE_MAX_GAP_MS && abs(dp) > MOVE_MIN_HPA && abs(dp) / (dt / HOUR_MS.toFloat()) > MOVE_RATE) {
                    offset -= dp
                    lastMove = bins[i].first
                }
            }
            out += bins[i].first to bins[i].second + offset
        }
        return Series(out, lastMove)
    }

    /** [t] 시각의 기압. 앞뒤 기록 사이를 잇고, 가까운 기록이 없으면 null. */
    fun valueAt(points: List<Pair<Long, Float>>, t: Long): Float? {
        var lo = 0
        var hi = points.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (points[mid].first < t) lo = mid + 1 else hi = mid
        }
        val after = points.getOrNull(lo)
        val before = points.getOrNull(lo - 1)
        if (before != null && after != null && after.first - before.first <= 2 * STALE_MS) {
            val f = (t - before.first).toFloat() / (after.first - before.first).coerceAtLeast(1L)
            return before.second + (after.second - before.second) * f
        }
        val near = listOfNotNull(before, after).minByOrNull { abs(it.first - t) } ?: return null
        return near.second.takeIf { abs(near.first - t) <= STALE_MS }
    }

    /** 0 봄(3–5월) · 1 여름(6–8월) · 2 가을(9–11월) · 3 겨울. [month] 는 1–12. */
    fun season(month: Int): Int = when (month) {
        3, 4, 5 -> 0
        6, 7, 8 -> 1
        9, 10, 11 -> 2
        else -> 3
    }

    /** 기온 − 이슬점(°C). Magnus 식. */
    fun dewDepression(tempC: Float, rh: Float): Float {
        val g = ln(rh.coerceIn(1f, 100f) / 100.0) + 17.62 * tempC / (243.12 + tempC)
        return (tempC - 243.12 * g / (17.62 - g)).toFloat()
    }

    fun usable(a: Ambient?, now: Long): Ambient? = a?.takeIf {
        now - it.at in 0..(if (it.manual) MANUAL_VALID_MS else SENSOR_VALID_MS) && it.rh in 1f..100f && it.tempC in -40f..55f
    }

    /**
     * [hist] 는 (시각 ms, hPa) 기록, [month] 는 1–12, [hourOfDay] 는 현지 시각(0–24, 소수 가능).
     * 최근 기록이 없거나 1시간 전 기록이 없으면 null.
     */
    fun outlook(hist: List<Pair<Long, Float>>, now: Long, month: Int, hourOfDay: Float, ambient: Ambient?): RainOutlook? {
        val series = compensate(hist)
        val last = series.points.lastOrNull() ?: return null
        if (now - last.first > STALE_MS) return null
        val cur = last.second
        val d1 = valueAt(series.points, now - HOUR_MS)?.let { cur - it } ?: return null
        val d3 = valueAt(series.points, now - 3 * HOUR_MS)?.let { cur - it }
        val d6 = if (d3 != null) valueAt(series.points, now - 6 * HOUR_MS)?.let { cur - it } else null
        val tier = if (d6 != null) 2 else if (d3 != null) 1 else 0
        val amb = usable(ambient, now)
        val ang = 2 * PI * hourOfDay / 24.0
        val x = ArrayList<Double>(10)
        x += 1.0
        x += sin(ang); x += cos(ang); x += sin(2 * ang); x += cos(2 * ang)
        x += d1.toDouble()
        if (d3 != null) x += d3.toDouble()
        if (d6 != null) x += d6.toDouble()
        if (amb != null) {
            x += amb.rh / 100.0
            x += dewDepression(amb.tempC, amb.rh).toDouble()
        }
        val s = season(month)
        val h = if (amb != null) 1 else 0
        val windows = RainModelData.WINDOW_FROM.indices.map { w ->
            val c = RainModelData.COEF[h][tier][s][w]
            var z = 0.0
            for (i in c.indices) z += c[i] * x[i]
            RainWindow(
                RainModelData.WINDOW_FROM[w], RainModelData.WINDOW_TO[w],
                (1.0 / (1.0 + exp(-z.coerceIn(-30.0, 30.0)))).toFloat(),
                RainModelData.BASE[s][w].toFloat(), RainModelData.SKILL[h][tier][s][w].toFloat(),
            )
        }
        val moved = series.lastMove?.let { now - it <= MOVED_NOTE_MS } == true
        return RainOutlook(now, windows, RainModelData.TIERS[tier], amb != null, moved)
    }
}
