package com.magicconch.survival.tools

import kotlin.math.ln
import kotlin.math.pow

/**
 * 생존 계산기의 계산식. 화면과 떼어 두어 단위 시험을 한다. AI 가 숫자를 틀리지 않도록 정해진 식으로만 계산한다.
 * 식과 출처는 각 함수 설명에 적었다.
 */
object SurvivalCalc {

    // ---------- 물 소독(염소) ----------

    /**
     * 가정용 무향 염소 표백제(락스)로 물을 소독할 때 넣을 방울 수.
     * 미국 CDC 기준표(농도 6% 에서 1갤런(3.785 L)에 8방울, 흐린 물은 두 배)를 농도에 반비례해 늘이고 줄인 값이다.
     * 한 방울은 약 0.05 mL 로 본다. 넣은 뒤 30분(흐린 물은 걸러서 넣고 60분) 기다린다.
     */
    fun bleachDrops(liters: Double, percent: Double, cloudy: Boolean): Int? {
        if (liters <= 0 || liters > 1000 || percent < 1 || percent > 15) return null
        val perLiterAt6 = 8.0 / 3.785
        val drops = liters * perLiterAt6 * (6.0 / percent) * (if (cloudy) 2 else 1)
        // CDC 표처럼 가까운 방울 수로 반올림한다(6% 1 L = 2방울, 8.25% 1갤런 = 6방울).
        return Math.round(drops).toInt().coerceAtLeast(1)
    }

    /** [drops] 방울의 대략적인 부피(mL). 많이 넣을 때는 계량스푼이 더 정확하다. */
    fun dropsToMl(drops: Int): Double = drops * 0.05

    /** 끓여서 소독할 때 펄펄 끓는 상태로 둘 시간(분). 해발 2000 m 이상은 3분(CDC). */
    fun boilMinutes(altitudeM: Double?): Int = if (altitudeM != null && altitudeM >= 2000) 3 else 1

    // ---------- 물·식량 준비량 ----------

    data class Stock(val waterL: Double, val kcal: Int)

    /**
     * [people] 명이 [days] 일 버틸 물과 열량. 물은 생존 물품의 추천 비상 물품과 같은 1인 하루 3 L(미국 FEMA 는 약 3.8 L),
     * 더운 날씨나 힘든 활동이면 1.5배로 넉넉히 잡는다(정해진 지침 값이 아니라 여유분). 열량은 1인 하루 2,000 kcal.
     */
    fun stock(people: Int, days: Int, hotOrActive: Boolean): Stock? {
        if (people !in 1..1000 || days !in 1..365) return null
        val water = people * days * 3.0 * (if (hotOrActive) 1.5 else 1.0)
        return Stock(water, people * days * 2000)
    }

    // ---------- 낙진 방사선(7-10 법칙) ----------

    /**
     * 핵폭발 낙진의 선량률은 폭발 후 시간 t 의 −1.2 제곱으로 준다(Way–Wigner 근사, 미 국방부 「Effects of Nuclear Weapons」).
     * 그래서 시간이 7배 지나면 선량률이 약 1/10 이 된다(7-10 법칙). [rateNow] 는 폭발 [hoursNow] 시간 뒤 잰 값이다.
     * 단위는 측정기에 나온 그대로(mSv/h, R/h 등) 돌려준다.
     */
    fun falloutRate(rateNow: Double, hoursNow: Double, hoursAt: Double): Double? {
        if (rateNow < 0 || hoursNow <= 0 || hoursAt <= 0) return null
        return rateNow * (hoursAt / hoursNow).pow(-1.2)
    }

    /** 폭발 [h1] 시간부터 [h2] 시간까지 같은 곳에 있을 때 쌓이는 선량(선량률 단위 × 시간). */
    fun falloutDose(rateNow: Double, hoursNow: Double, h1: Double, h2: Double): Double? {
        if (rateNow < 0 || hoursNow <= 0 || h1 <= 0 || h2 <= h1) return null
        // R(t) = R1·t^-1.2,  ∫ R dt = 5·R1·(h1^-0.2 − h2^-0.2)
        val r1 = rateNow * hoursNow.pow(1.2)
        return 5.0 * r1 * (h1.pow(-0.2) - h2.pow(-0.2))
    }

    /** 선량률이 [target] 아래로 떨어지는 폭발 후 시각(시간). 이미 아래면 [hoursNow]. */
    fun falloutHoursUntil(rateNow: Double, hoursNow: Double, target: Double): Double? {
        if (rateNow < 0 || hoursNow <= 0 || target <= 0) return null
        if (rateNow <= target) return hoursNow
        return hoursNow * kotlin.math.exp(ln(rateNow / target) / 1.2)
    }

    // ---------- 체감온도 ----------

    /**
     * 겨울 체감온도(°C). 미국 기상청·캐나다 환경청의 2001년 식. 기온 10 °C 이하, 바람 4.8 km/h 초과에서만 정의된다.
     * 범위 밖이면 null.
     */
    fun windChill(tempC: Double, windKmh: Double): Double? {
        if (tempC > 10 || windKmh <= 4.8 || windKmh > 200) return null
        val v = windKmh.pow(0.16)
        return 13.12 + 0.6215 * tempC - 11.37 * v + 0.3965 * tempC * v
    }

    enum class ColdRisk { LOW, FROSTBITE_30, FROSTBITE_10, FROSTBITE_5, FROSTBITE_2 }

    /** 캐나다 환경청 안내 기준: −28 이하 노출 피부 10~30분, −40 이하 5~10분, −48 이하 2~5분, −55 이하 2분 안에 동상. */
    fun coldRisk(windChillC: Double): ColdRisk = when {
        windChillC <= -55 -> ColdRisk.FROSTBITE_2
        windChillC <= -48 -> ColdRisk.FROSTBITE_5
        windChillC <= -40 -> ColdRisk.FROSTBITE_10
        windChillC <= -28 -> ColdRisk.FROSTBITE_30
        else -> ColdRisk.LOW
    }

    /**
     * 여름 열지수(°C). 미국 기상청 Rothfusz 회귀식과 그 보정. 기온 27 °C 미만이면 Steadman 의 간이식을 쓴다.
     * 습도는 0~100 %.
     */
    fun heatIndex(tempC: Double, rh: Double): Double? {
        if (rh < 0 || rh > 100 || tempC < -50 || tempC > 60) return null
        val t = tempC * 9 / 5 + 32
        val simple = 0.5 * (t + 61.0 + (t - 68.0) * 1.2 + rh * 0.094)
        val hiF = if ((simple + t) / 2 < 80) simple else {
            var hi = -42.379 + 2.04901523 * t + 10.14333127 * rh - 0.22475541 * t * rh -
                0.00683783 * t * t - 0.05481717 * rh * rh + 0.00122874 * t * t * rh +
                0.00085282 * t * rh * rh - 0.00000199 * t * t * rh * rh
            if (rh < 13 && t in 80.0..112.0) hi -= (13 - rh) / 4 * kotlin.math.sqrt((17 - kotlin.math.abs(t - 95)) / 17)
            if (rh > 85 && t in 80.0..87.0) hi += (rh - 85) / 10 * ((87 - t) / 5)
            hi
        }
        return (hiF - 32) * 5 / 9
    }

    enum class HeatRisk { LOW, CAUTION, EXTREME_CAUTION, DANGER, EXTREME_DANGER }

    /** 미국 기상청 열지수 단계(°F 80/90/103/124 를 °C 로 바꾼 값). */
    fun heatRisk(heatIndexC: Double): HeatRisk = when {
        heatIndexC >= 51.7 -> HeatRisk.EXTREME_DANGER
        heatIndexC >= 39.4 -> HeatRisk.DANGER
        heatIndexC >= 32.2 -> HeatRisk.EXTREME_CAUTION
        heatIndexC >= 26.7 -> HeatRisk.CAUTION
        else -> HeatRisk.LOW
    }

    /** 사용자가 쉼표로 쓴 소수도 받는다. */
    fun parse(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }
}
