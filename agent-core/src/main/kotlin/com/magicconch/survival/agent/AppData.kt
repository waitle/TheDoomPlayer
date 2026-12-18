package com.magicconch.survival.agent

/**
 * 앱이 그 순간 알고 있는 것을 안드로이드 타입 없이 옮긴 값. 앱은 저장소·센서에서, PC 실험실은 시나리오 파일에서 채운다.
 * 모델에게는 이 값을 통째로 주지 않는다. [AgentTurn] 이 질문에 필요한 줄만 골라 싣는다.
 */
data class AppSnapshot(
    /** "11월 6일 14:42" 처럼 사람이 읽는 현재 시각. */
    val time: String,
    val batteryPercent: Int? = null,
    val charging: Boolean = false,
    /** 지금 쓰는 속도로 남은 시간(분). 아직 계산 전이면 null. */
    val batteryMinutes: Int? = null,
    val coord: String? = null,
    val altitudeM: Int? = null,
    /** 위치를 잡은 지 몇 분 지났는지. 오래된 위치를 지금 위치처럼 말하지 않게 한다. */
    val fixAgeMinutes: Int? = null,
    val minutesToSunset: Int? = null,
    val minutesToSunrise: Int? = null,
    val dark: Boolean = false,
    /** 최근 3시간 기압 변화(hPa). 음수면 떨어지는 중. 센서가 없거나 기록이 모자라면 null. */
    val pressureDelta3h: Double? = null,
    val temperatureC: Double? = null,
    /** 재난 모드에서 고른 재난 종류 id. 모드가 꺼져 있으면 null. */
    val disasterId: String? = null,
    val supplies: List<SupplyItem> = emptyList(),
    val medical: Medical? = null,
    val places: List<NearbyPlace> = emptyList(),
    val devices: List<NearbyDevice> = emptyList(),
    /** 시작 지점(되돌아가기 기준)까지의 거리와 방향. 경로를 기록 중일 때만 있다. */
    val backtrack: String? = null,
    /** 기압으로 추정한 오르내림과 지면 기준 높이("지하 약 8 m, 내려가는 중"). 경로를 기록 중일 때만 있다. */
    val vertical: String? = null,
    /** 유통기한이 이 날수 안으로 들어오면 '임박'으로 적는다. 물품 화면에서 사용자가 고른 기준과 같아야 화면과 답이 어긋나지 않는다. */
    val expirySoonDays: Int = 30,
)

/** 생존 물품 한 줄. [category] 는 앱이 저장하는 한국어 분류 이름 그대로다. */
data class SupplyItem(
    val name: String,
    val category: String,
    val qty: Double,
    val unit: String,
    /** 사용자가 넣은 하루 소모량으로 계산한 남은 일수. 소모량을 모르면 null. */
    val days: Double? = null,
    val low: Boolean = false,
    /** 유통기한까지 남은 날. 지났으면 음수, 기한이 없으면 null. */
    val daysToExpiry: Int? = null,
    val location: String = "",
    val packs: Double? = null,
    val baseName: String? = null,
    /** Android supplies the configured usage rate. Standalone examples may use an explicit water default. */
    val allowWaterDefault: Boolean = true,
)

data class Medical(
    val blood: String = "",
    val allergies: String = "",
    val conditions: String = "",
    val meds: List<String> = emptyList(),
    val notes: String = "",
) {
    val isEmpty: Boolean get() = blood.isBlank() && allergies.isBlank() && conditions.isBlank() && meds.isEmpty() && notes.isBlank()
}

/** 장소 팩에서 찾은 가까운 시설. [kind] 는 "대피소", "병원" 같은 한국어 종류 이름이다. */
data class NearbyPlace(val kind: String, val name: String, val distanceM: Int, val direction: String)

/** 비콘으로 보인 주변 기기. 이름은 싣지 않는다. */
data class NearbyDevice(val sos: Boolean, val distanceM: Int?, val minutesAgo: Int)

object SupplyCategory {
    const val WATER = "식수"
    const val FOOD = "식량"
    const val MEDICINE = "의약품"
    const val GEAR = "장비"
    const val HYGIENE = "위생"
}
