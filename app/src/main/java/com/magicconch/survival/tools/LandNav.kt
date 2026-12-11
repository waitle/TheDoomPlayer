package com.magicconch.survival.tools

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** 방위 단위와 역방위. 밀은 NATO 6400 밀(한 바퀴 = 6400). */
object Bearings {
    const val MILS_PER_TURN = 6400.0

    fun norm(deg: Double): Double = ((deg % 360) + 360) % 360

    fun back(deg: Double): Double = norm(deg + 180)

    fun toMils(deg: Double): Int = (norm(deg) / 360 * MILS_PER_TURN).roundToInt() % MILS_PER_TURN.toInt()

    fun fromMils(mils: Double): Double = norm(mils / MILS_PER_TURN * 360)

    /** 화면에 보이는 방위. 밀은 네 자리로 채운다(0320 mil). */
    fun format(deg: Double, mils: Boolean): String =
        if (mils) "%04d mil".format(toMils(deg)) else "${norm(deg).roundToInt() % 360}°"

    /** 자북 방위 → 진북 방위. 편차는 동쪽이 +. */
    fun magneticToTrue(mag: Double, declination: Double) = norm(mag + declination)
}

/** 아는 지점까지 잰 방위 하나. [bearingTrue] 는 내 자리에서 그 지점을 본 진북 방위. */
data class Sighting(val lat: Double, val lon: Double, val bearingTrue: Double)

data class ResectionResult(
    val lat: Double,
    val lon: Double,
    /** 방위선들이 추정 위치에서 벗어난 거리의 제곱평균(m). 두 줄이면 0 이다. */
    val residualM: Double,
    /** 가장 잘 엇갈린 두 방위선 사이의 각(0..90°). 30° 아래면 앞뒤로 크게 틀릴 수 있다. */
    val bestCrossDeg: Double,
    /** 1°를 잘못 쟀을 때 위치가 움직이는 대략의 거리(m). */
    val errorPerDegreeM: Double,
    /** 어떤 지점이 추정 위치의 뒤쪽에 놓였는지(방위를 반대로 쟀을 때). */
    val pointBehind: Boolean,
)

/**
 * 후방교회법: 아는 지점 2개 이상을 보고 잰 방위로 내 위치를 구한다.
 * 몇 km 안이면 평면으로 봐도 되므로 지점들 가운데를 원점으로 한 평면에서 방위선들까지의 수직 거리 제곱합이 가장 작은 점을 찾는다.
 */
object Resection {
    private const val R = 6_371_000.0

    fun solve(s: List<Sighting>): ResectionResult? {
        if (s.size < 2) return null
        val lat0 = s.map { it.lat }.average()
        val lon0 = s.map { it.lon }.average()
        val kx = R * PI / 180 * cos(Math.toRadians(lat0))
        val ky = R * PI / 180
        val px = s.map { (it.lon - lon0) * kx }
        val py = s.map { (it.lat - lat0) * ky }
        // 지점 P 를 방위 θ 로 보았다면 내 자리 X 는 P 를 지나고 방향이 (sinθ, cosθ) 인 직선 위에 있다. 법선 n = (cosθ, -sinθ).
        var a11 = 0.0; var a12 = 0.0; var a22 = 0.0; var b1 = 0.0; var b2 = 0.0
        val nx = s.map { cos(Math.toRadians(it.bearingTrue)) }
        val ny = s.map { -sin(Math.toRadians(it.bearingTrue)) }
        for (i in s.indices) {
            val c = nx[i] * px[i] + ny[i] * py[i]
            a11 += nx[i] * nx[i]; a12 += nx[i] * ny[i]; a22 += ny[i] * ny[i]
            b1 += nx[i] * c; b2 += ny[i] * c
        }
        val det = a11 * a22 - a12 * a12
        if (abs(det) < 1e-6) return null // 방위선이 모두 나란하다
        val x = (a22 * b1 - a12 * b2) / det
        val y = (a11 * b2 - a12 * b1) / det
        var sq = 0.0
        var behind = false
        var dist = 0.0
        for (i in s.indices) {
            val r = nx[i] * x + ny[i] * y - (nx[i] * px[i] + ny[i] * py[i])
            sq += r * r
            val t = sin(Math.toRadians(s[i].bearingTrue)) * (px[i] - x) + cos(Math.toRadians(s[i].bearingTrue)) * (py[i] - y)
            if (t < 0) behind = true
            dist = maxOf(dist, hypot(px[i] - x, py[i] - y))
        }
        var best = 0.0
        for (i in s.indices) for (j in i + 1 until s.size) {
            val d = abs(Bearings.norm(s[i].bearingTrue - s[j].bearingTrue)) % 180
            best = maxOf(best, if (d > 90) 180 - d else d)
        }
        val sinBest = sin(Math.toRadians(best)).coerceAtLeast(0.05)
        return ResectionResult(
            lat = lat0 + y / ky,
            lon = lon0 + x / kx,
            residualM = sqrt(sq / s.size),
            bestCrossDeg = best,
            errorPerDegreeM = dist * Math.toRadians(1.0) / sinBest,
            pointBehind = behind,
        )
    }
}

/**
 * 보폭 추측항법. 출발점에서 걸은 구간(방위·거리)을 쌓아 지금 자리를 어림한다.
 * 동·북 방향 m 로 쌓고, 출발점 좌표가 있으면 위경도로 바꾼다.
 */
class DeadReckoning(val startLat: Double?, val startLon: Double?) {
    var east = 0.0; private set
    var north = 0.0; private set
    var walkedM = 0.0; private set
    var steps = 0; private set

    fun add(bearingTrue: Double, meters: Double, stepCount: Int = 0) {
        if (meters <= 0) return
        val r = Math.toRadians(bearingTrue)
        east += meters * sin(r)
        north += meters * cos(r)
        walkedM += meters
        steps += stepCount
    }

    /** 출발점에서 떨어진 곧은 거리(m). */
    val offsetM get() = hypot(east, north)

    /** 출발점으로 돌아가는 진북 방위. 아직 움직이지 않았으면 null. */
    val homeBearing: Double? get() = if (offsetM < 0.5) null else Bearings.norm(Math.toDegrees(atan2(-east, -north)))

    /** 지금 자리의 어림 좌표. 출발점이 없으면 null. */
    fun position(): Pair<Double, Double>? {
        val lat0 = startLat ?: return null
        val lon0 = startLon ?: return null
        val lat = lat0 + Math.toDegrees(north / 6_371_000.0)
        val lon = lon0 + Math.toDegrees(east / (6_371_000.0 * cos(Math.toRadians(lat0))))
        return lat to lon
    }

    companion object {
        const val DEFAULT_STRIDE_M = 0.75

        /** 아는 거리를 걸은 걸음 수로 보폭(m)을 구한다. 보폭으로 볼 수 없는 값이면 null. */
        fun strideFrom(distanceM: Double, steps: Int): Double? {
            if (steps < 10 || distanceM <= 0) return null
            return (distanceM / steps).takeIf { it in 0.3..1.5 }
        }

        /** 100 m 에 드는 걸음 수(한 발 기준). */
        fun stepsPer100m(strideM: Double): Int = (100 / strideM).roundToInt()
    }
}
