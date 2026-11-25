package com.magicconch.survival.location

import kotlin.math.max
import kotlin.math.sqrt

/**
 * 경로 기록용 위치 보정. GPS 가 튀어 생기는 가시를 기록에 남기지 않는다.
 *
 * 1. 정확도가 나쁘거나 오래된 위치는 버린다.
 * 2. GPS 가 잡히는 동안에는 기지국/와이파이(네트워크) 위치를 쓰지 않는다. 튀는 점 대부분이 여기서 나온다.
 * 3. 직전 위치에서 그 시간 안에 갈 수 없는 거리로 뛴 점은 버린다. 다만 그렇게 먼 점이 두 번 연달아
 *    서로 맞게 들어오면(터널을 나왔거나 차를 탔을 때) 실제로 옮긴 것으로 보고 그 자리부터 다시 잇는다.
 * 4. 받아들인 점은 정확도로 가중한 칼만 필터로 다듬어 제자리에서 지그재그로 흔들리는 것을 줄인다.
 */
class TrackFilter(
    private val maxSpeedMps: Double = 45.0,
    private val maxAccuracyM: Float = 60f,
    private val minProcessNoiseMps: Double = 3.0,
    private val networkGraceMs: Long = 30_000L,
    private val maxAgeMs: Long = 30_000L,
) {
    private var lat = 0.0
    private var lon = 0.0
    /** 추정 위치의 분산(m²). 음수면 아직 시작 전. */
    private var variance = -1.0
    private var lastMs = 0L
    private var lastGpsMs = Long.MIN_VALUE / 2
    private var candidate: Fix? = null

    fun reset() {
        variance = -1.0
        candidate = null
        lastGpsMs = Long.MIN_VALUE / 2
    }

    /** 보정한 (위도, 경도)를 돌려준다. 버린 점이면 null. [nowMs]는 부팅 후 경과 시각. */
    fun accept(f: Fix, nowMs: Long): Pair<Double, Double>? {
        if (f.accuracy < 0f || f.accuracy > maxAccuracyM) return null
        val t = if (f.elapsedMs > 0L) f.elapsedMs else return null
        if (nowMs - t > maxAgeMs) return null
        if (f.provider == "gps") lastGpsMs = t
        else if (t - lastGpsMs < networkGraceMs) return null

        val acc = max(f.accuracy.toDouble(), 1.0)
        if (variance < 0) return init(f, t, acc)
        if (t <= lastMs) return null
        val dt = (t - lastMs) / 1000.0

        val jump = Geo.distance(lat, lon, f.lat, f.lon)
        if (jump > maxSpeedMps * dt + acc + sqrt(variance)) {
            val c = candidate
            if (c != null && c.elapsedMs < t) {
                val dtc = (t - c.elapsedMs) / 1000.0
                if (Geo.distance(c.lat, c.lon, f.lat, f.lon) <= maxSpeedMps * dtc + c.accuracy + acc) {
                    return init(f, t, acc)
                }
            }
            candidate = f
            return null
        }
        candidate = null

        val q = max(minProcessNoiseMps, f.speed.toDouble())
        variance += dt * q * q
        val k = variance / (variance + acc * acc)
        lat += k * (f.lat - lat)
        lon += k * (f.lon - lon)
        variance *= (1 - k)
        lastMs = t
        return lat to lon
    }

    private fun init(f: Fix, t: Long, acc: Double): Pair<Double, Double> {
        lat = f.lat
        lon = f.lon
        variance = acc * acc
        lastMs = t
        candidate = null
        return lat to lon
    }
}
