package com.magicconch.survival.tools

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/**
 * 해·달의 위치와 뜨고 지는 시각. 저정밀 식(미국 천문력 Almanac 의 해 식, Meeus 47장을 줄인 달 식)이라
 * 해는 1분 안팎, 달은 몇 분까지 어긋날 수 있다. 안드로이드에 의존하지 않아 단위 시험을 한다.
 */
object Astro {
    private const val RAD = PI / 180
    const val SYNODIC_DAYS = 29.530588

    data class Equatorial(val raDeg: Double, val decDeg: Double)
    data class Horizontal(val azimuthDeg: Double, val altitudeDeg: Double)

    /** 2000년 1월 1일 12시(UTC)부터 지난 날 수. */
    fun daysSinceJ2000(epochMs: Long): Double = epochMs / 86_400_000.0 + 2440587.5 - 2451545.0

    private fun norm(deg: Double) = ((deg % 360) + 360) % 360

    private fun obliquity(d: Double) = 23.439 - 0.00000036 * d

    /** 해의 황경(도). */
    fun sunLongitude(d: Double): Double {
        val g = norm(357.529 + 0.98560028 * d) * RAD
        val q = norm(280.459 + 0.98564736 * d)
        return norm(q + 1.915 * sin(g) + 0.020 * sin(2 * g))
    }

    fun sunEquatorial(d: Double): Equatorial {
        val l = sunLongitude(d) * RAD
        val e = obliquity(d) * RAD
        val ra = atan2(cos(e) * sin(l), cos(l)) / RAD
        val dec = asin(sin(e) * sin(l)) / RAD
        return Equatorial(norm(ra), dec)
    }

    /** 달의 황경·황위(도). 주요 항만 남긴 식이라 0.3도 안팎의 오차가 있다. */
    fun moonEcliptic(d: Double): Pair<Double, Double> {
        val lp = norm(218.316 + 13.176396 * d)
        val mp = norm(134.963 + 13.064993 * d) * RAD
        val f = norm(93.272 + 13.229350 * d) * RAD
        val dd = norm(297.850 + 12.190749 * d) * RAD
        val m = norm(357.529 + 0.98560028 * d) * RAD
        val lon = lp + 6.289 * sin(mp) + 1.274 * sin(2 * dd - mp) + 0.658 * sin(2 * dd) +
            0.214 * sin(2 * mp) - 0.186 * sin(m) - 0.114 * sin(2 * f)
        val lat = 5.128 * sin(f) + 0.281 * sin(mp + f) + 0.278 * sin(mp - f) + 0.173 * sin(2 * dd - f)
        return norm(lon) to lat
    }

    fun moonEquatorial(d: Double): Equatorial {
        val (lonDeg, latDeg) = moonEcliptic(d)
        val l = lonDeg * RAD
        val b = latDeg * RAD
        val e = obliquity(d) * RAD
        val ra = atan2(sin(l) * cos(e) - tan(b) * sin(e), cos(l)) / RAD
        val dec = asin(sin(b) * cos(e) + cos(b) * sin(e) * sin(l)) / RAD
        return Equatorial(norm(ra), dec)
    }

    /** 적도 좌표를 그 자리의 방위(북쪽 0도, 시계 방향)와 고도로 바꾼다. */
    fun horizontal(eq: Equatorial, d: Double, lat: Double, lon: Double): Horizontal {
        val gmst = norm(280.46061837 + 360.98564736629 * d)
        val ha = (gmst + lon - eq.raDeg) * RAD
        val phi = lat * RAD
        val dec = eq.decDeg * RAD
        val alt = asin(sin(phi) * sin(dec) + cos(phi) * cos(dec) * cos(ha)) / RAD
        val az = atan2(sin(ha), cos(ha) * sin(phi) - tan(dec) * cos(phi)) / RAD + 180
        return Horizontal(norm(az), alt)
    }

    fun sunPosition(epochMs: Long, lat: Double, lon: Double): Horizontal {
        val d = daysSinceJ2000(epochMs)
        return horizontal(sunEquatorial(d), d, lat, lon)
    }

    fun moonPosition(epochMs: Long, lat: Double, lon: Double): Horizontal {
        val d = daysSinceJ2000(epochMs)
        return horizontal(moonEquatorial(d), d, lat, lon)
    }

    data class MoonPhase(
        /** 빛나는 면의 비율 0~1. */
        val illumination: Double,
        /** 삭(그믐) 뒤 지난 날 수 0~29.5. */
        val ageDays: Double,
        val waxing: Boolean,
        val phase: Phase,
    )

    enum class Phase { NEW, WAXING_CRESCENT, FIRST_QUARTER, WAXING_GIBBOUS, FULL, WANING_GIBBOUS, LAST_QUARTER, WANING_CRESCENT }

    fun moonPhase(epochMs: Long): MoonPhase {
        val d = daysSinceJ2000(epochMs)
        val (mLon, mLat) = moonEcliptic(d)
        val elong = norm(mLon - sunLongitude(d))
        val cosPsi = cos(mLat * RAD) * cos(elong * RAD)
        val illum = (1 - cosPsi) / 2
        val age = elong / 360 * SYNODIC_DAYS
        // 위상 이름은 이각 45도 단위로 나눈다(각 위상 앞뒤 22.5도).
        val phase = Phase.entries[(((elong + 22.5) % 360) / 45).toInt()]
        return MoonPhase(illum, age, elong < 180, phase)
    }

    data class Events(val rise: Long?, val set: Long?, val alwaysUp: Boolean, val alwaysDown: Boolean)

    /**
     * [dayStartMs] 부터 24시간 안에 [altitude] 함수가 [threshold] 를 위로/아래로 지나는 첫 시각.
     * 10분 간격으로 훑고 그 사이는 직선으로 보간한다. 달처럼 하루에 한 번 안 뜨는 날은 null 이다.
     */
    fun crossings(dayStartMs: Long, threshold: Double, altitude: (Long) -> Double): Events {
        val step = 10 * 60_000L
        var prevT = dayStartMs
        var prevA = altitude(prevT) - threshold
        var rise: Long? = null
        var set: Long? = null
        var anyUp = prevA > 0
        var anyDown = prevA <= 0
        var t = dayStartMs + step
        while (t <= dayStartMs + 86_400_000L) {
            val a = altitude(t) - threshold
            if (a > 0) anyUp = true else anyDown = true
            if (prevA <= 0 && a > 0 && rise == null) rise = prevT + ((t - prevT) * (-prevA / (a - prevA))).toLong()
            if (prevA > 0 && a <= 0 && set == null) set = prevT + ((t - prevT) * (prevA / (prevA - a))).toLong()
            prevT = t
            prevA = a
            t += step
        }
        return Events(rise, set, anyUp && !anyDown, anyDown && !anyUp)
    }

    /** 해가 뜨고 지는 기준(윗가장자리, 대기 굴절 포함). */
    const val SUN_HORIZON = -0.833
    const val CIVIL = -6.0
    const val NAUTICAL = -12.0
    const val ASTRONOMICAL = -18.0

    /** 달이 뜨고 지는 기준(지심 고도, 시차·굴절·반지름을 합친 표준값). */
    const val MOON_HORIZON = 0.125

    fun sunEvents(dayStartMs: Long, lat: Double, lon: Double, threshold: Double = SUN_HORIZON): Events =
        crossings(dayStartMs, threshold) { sunPosition(it, lat, lon).altitudeDeg }

    fun moonEvents(dayStartMs: Long, lat: Double, lon: Double): Events =
        crossings(dayStartMs, MOON_HORIZON) { moonPosition(it, lat, lon).altitudeDeg }

    /**
     * 막대 그림자로 방향을 잡을 때: 그림자가 가리키는 방위(해 반대쪽)와,
     * 그림자 방향에서 시계 방향으로 몇 도 돌면 진북인지. 해가 지평선 아래면 null.
     */
    data class Shadow(val shadowAzimuth: Double, val northFromShadowCw: Double)

    fun shadow(sun: Horizontal): Shadow? {
        if (sun.altitudeDeg <= 0) return null
        val shadowAz = norm(sun.azimuthDeg + 180)
        return Shadow(shadowAz, norm(360 - shadowAz))
    }

    /** 방위각을 8방위 이름표 순서(북, 북동, …)의 번호로. */
    fun compassIndex(az: Double): Int = (((norm(az) + 22.5) % 360) / 45).toInt()
}
