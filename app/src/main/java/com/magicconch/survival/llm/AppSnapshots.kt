package com.magicconch.survival.llm

import kotlinx.coroutines.CancellationException
import android.os.SystemClock
import com.magicconch.survival.SurvivalApp
import com.magicconch.survival.agent.AppSnapshot
import com.magicconch.survival.agent.Medical
import com.magicconch.survival.agent.NearbyDevice
import com.magicconch.survival.agent.NearbyPlace
import com.magicconch.survival.agent.SupplyItem
import com.magicconch.survival.agent.Topic
import com.magicconch.survival.beacon.BeaconType
import com.magicconch.survival.kb.place.PlaceFormat
import com.magicconch.survival.location.Geo
import com.magicconch.survival.location.VerticalMove
import com.magicconch.survival.location.VerticalState
import com.magicconch.survival.location.VerticalText
import com.magicconch.survival.tools.Barometer
import com.magicconch.survival.tools.SupplyLogic
import com.magicconch.survival.tools.SupplyMath
import com.magicconch.survival.tools.SupplyUnits
import java.time.LocalDate
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 대화 한 턴에 쓸 앱 데이터를 그 순간의 값으로 모은다. 전부 이미 메모리에 있는 값이고, 파일을 읽는 것은 가까운 시설 찾기뿐이다.
 * 모델에게 줄 줄은 [com.magicconch.survival.agent.AgentTurn] 이 이 가운데서 다시 고른다.
 */
object AppSnapshots {
    private const val PLACES_PER_KIND = 2
    private const val MAX_PLACE_METERS = 30_000.0

    /** 비콘은 마지막으로 본 지 이 시간이 넘으면 근처에 있다고 말하지 않는다. */
    private const val DEVICE_FRESH_MS = 30 * 60_000L

    /** 지도·나침반 화면과 달리 모델에게 주는 글은 한국어로 고정이라 문자열 리소스를 쓰지 않는다. */
    private val DIRECTIONS = listOf("북", "북동", "동", "남동", "남", "남서", "서", "북서")

    fun direction(bearing: Double): String = DIRECTIONS[((((bearing % 360) + 360) % 360 + 22.5) / 45).toInt() % 8]

    suspend fun take(sa: SurvivalApp, topics: Set<Topic>, emergency: Boolean): AppSnapshot {
        val now = System.currentTimeMillis()
        val fix = sa.location.fix.value
        val battery = sa.battery.state.value.takeIf { it.percent >= 0 }
        val cal = Calendar.getInstance()
        val nowMinutes = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val sunrise = fix?.let { Geo.sunTimes(it.lat, it.lon).sunrise }?.split(":")?.let { it[0].toInt() * 60 + it[1].toInt() }
        val pressure = sa.altimeter.pressure.value
        val trend = Barometer.trend(sa.altimeter.history.value, now, pressure)

        val places = if (fix != null && (Topic.PLACE in topics || emergency)) {
            // 위급할 때는 병원·AED 가 먼저다. 어디로 갈지 묻는 질문에는 대피소와 급수 시설도 본다.
            val kinds = if (emergency) listOf(PlaceFormat.HOSPITAL, PlaceFormat.AED)
            else listOf(PlaceFormat.SHELTER, PlaceFormat.HOSPITAL, PlaceFormat.WATER)
            kinds.flatMap { kind ->
                try {
                    sa.places.nearest(fix.lat, fix.lon, kind, PLACES_PER_KIND)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
            }.filter { it.meters <= MAX_PLACE_METERS }.sortedBy { it.meters }.map {
                NearbyPlace(kindName(it.place.kind), it.place.name, it.meters.toInt(), direction(Geo.bearing(fix.lat, fix.lon, it.place.lat, it.place.lon)))
            }
        } else emptyList()

        val devices = sa.beacon.sightings.value.filter { now - it.lastSeen <= DEVICE_FRESH_MS }.map { s ->
            val lat = s.lat
            val lon = s.lon
            NearbyDevice(
                sos = s.type == BeaconType.SOS,
                distanceM = if (fix != null && lat != null && lon != null) Geo.distance(fix.lat, fix.lon, lat, lon).toInt() else null,
                minutesAgo = ((now - s.lastSeen) / 60_000L).toInt(),
            )
        }

        val card = sa.medical.card.value
        val today = LocalDate.now()
        val formula = sa.supplies.formula.value
        return AppSnapshot(
            time = SimpleDateFormat("M월 d일 HH:mm", Locale.KOREA).format(Date(now)),
            batteryPercent = battery?.percent,
            charging = battery?.charging ?: false,
            batteryMinutes = battery?.remainingMin,
            coord = fix?.let { Geo.formatCoord(it.lat, it.lon, false) },
            altitudeM = fix?.alt?.takeIf { it != 0.0 }?.toInt(),
            fixAgeMinutes = fix?.takeIf { it.elapsedMs > 0 }?.let { ((SystemClock.elapsedRealtime() - it.elapsedMs) / 60_000L).toInt().coerceAtLeast(0) },
            minutesToSunset = fix?.let { Geo.minutesUntilSunset(it.lat, it.lon) },
            minutesToSunrise = sunrise?.let { ((it - nowMinutes) + 24 * 60) % (24 * 60) },
            // 위치를 모르거나 극지방이면 해 뜨는 시각을 구할 수 없어 시계로 가늠한다.
            dark = fix?.let { Geo.isDark(it.lat, it.lon) } ?: cal.get(Calendar.HOUR_OF_DAY).let { it < 6 || it >= 19 },
            pressureDelta3h = trend?.let { (it.rate * 3).toDouble() },
            vertical = sa.tracks.vertical.value?.let(::verticalNote),
            disasterId = if (sa.disasterMode.active.value) sa.disasterState.type.value else null,
            supplies = sa.supplies.items.value.map {
                val batch = SupplyMath.batch(it, formula, today)
                SupplyItem(
                    name = it.name, category = it.category, qty = it.qty, unit = it.unit,
                    days = batch.days, low = SupplyLogic.isLow(it),
                    daysToExpiry = batch.daysToExpiry, location = it.location,
                    packs = SupplyUnits.packs(it), baseName = SupplyUnits.baseName(it), allowWaterDefault = false,
                )
            },
            expirySoonDays = sa.prefs.supplyExpiryDays,
            medical = Medical(card.blood, card.allergies, card.conditions, card.meds, card.notes).takeIf { !it.isEmpty },
            places = places,
            devices = devices,
        )
    }

    /** 경로 기록 중 기압으로 추정한 높이와 움직임. 지면에 가만히 있으면 말할 것이 없어 null. */
    internal fun verticalNote(v: VerticalState): String? {
        val m = abs(v.rel).roundToInt()
        val where = when {
            abs(v.rel) < VerticalText.LEVEL_M -> null
            v.grounded -> if (v.rel > 0) "지상 약 $m m" else "지하 약 $m m"
            else -> if (v.rel > 0) "기록을 시작한 곳보다 약 $m m 위" else "기록을 시작한 곳보다 약 $m m 아래"
        }
        val move = when (v.move) {
            VerticalMove.UP -> "올라가는 중"
            VerticalMove.DOWN -> "내려가는 중"
            VerticalMove.LEVEL -> null
        }
        return listOfNotNull(where, move).joinToString(", ").ifEmpty { null }
    }

    private fun kindName(kind: String): String = when (kind) {
        PlaceFormat.SHELTER -> "대피소"
        PlaceFormat.AED -> "AED"
        PlaceFormat.WATER -> "급수 시설"
        PlaceFormat.HOSPITAL -> "병원"
        else -> "시설"
    }
}
