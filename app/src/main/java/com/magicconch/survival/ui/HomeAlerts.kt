package com.magicconch.survival.ui

import androidx.annotation.StringRes
import com.magicconch.survival.R
import com.magicconch.survival.mesh.ChatMessage
import com.magicconch.survival.mesh.RoomKind
import com.magicconch.survival.mesh.RoomSummary
import com.magicconch.survival.tools.SupplyFilter

enum class AlertLevel { DANGER, WARNING, INFO }

/**
 * 홈 경고 한 건. 문구는 리소스 id 와 인자로 들고 있다가 화면에서 푼다.
 * [sos] 가 있으면 본문은 [sosMeta] 로 만든다.
 */
data class HomeAlert(
    val level: AlertLevel,
    @StringRes val titleRes: Int,
    val route: String,
    val titleArg: Int? = null,
    @StringRes val detailRes: Int? = null,
    val sos: SosSignal? = null,
)

/** 경과 시간 표시용 리소스 id 와 값. */
data class FixAge(@StringRes val res: Int, val value: Int)

/** 메신저 상태 칸 표시. [count] 가 있으면 [res] 에 인자로 넘긴다. */
data class MeshCell(@StringRes val res: Int, val count: Int? = null)

sealed interface SosMeta {
    data class Literal(val text: String) : SosMeta
    data class Res(@StringRes val res: Int, val arg: Int? = null) : SosMeta
}

/** 아직 읽지 않은 비상채널 신호. 누구나 보낼 수 있으므로 [trusted] 가 아니면 미확인으로 표시한다. */
data class SosSignal(
    val roomId: String,
    val count: Int,
    val sender: String,
    val text: String,
    val agoMinutes: Long,
    val where: String?,
    val trusted: Boolean,
    /** 가장 최근 메시지의 시각(ms). 홈에서 치운 경고를 새 메시지가 오면 다시 띄우는 데 쓴다. */
    val lastAt: Long = 0L,
)

data class HomeSnapshot(
    val sos: SosSignal? = null,
    val batteryPercent: Int = 100,
    val charging: Boolean = false,
    val minutesToSunset: Int? = null,
    val unreadMessages: Int = 0,
    val modelMissing: Boolean = false,
    val mapMissing: Boolean = false,
    val expiringSupplies: Int = 0,
    val lowSupplies: Int = 0,
)

private const val LOW_BATTERY_PERCENT = 20
private const val SUNSET_SOON_MINUTES = 30
private const val STALE_FIX_MS = 2 * 60_000L

/**
 * 마지막 위치가 오래됐으면 경과 시간("3분 전")을, 아직 믿을 만하면 null 을 돌려준다.
 * 시작할 때 받는 마지막 위치는 며칠 전 것일 수 있고, 신호를 잃어도 값이 지워지지 않는다.
 */
fun staleFixAge(fixTime: Long, now: Long): FixAge? = staleFixAgeMs(now - fixTime)

/** [staleFixAge] 의 본체. 나이(ms)를 이미 아는 호출은 [com.magicconch.survival.location.Fix.ageMs] 로 구해 넘긴다. */
fun staleFixAgeMs(ms: Long): FixAge? {
    if (ms < STALE_FIX_MS) return null
    val minutes = (ms / 60_000L).toInt()
    return when {
        minutes < 60 -> FixAge(R.string.hm_ago_min, minutes)
        minutes < 24 * 60 -> FixAge(R.string.hm_ago_hour, minutes / 60)
        else -> FixAge(R.string.hm_ago_day, minutes / (24 * 60))
    }
}

/** 메신저 상태 칸의 값. 블루투스가 꺼진 상태를 "0대"로 보여 주면 주변에 아무도 없다고 오해한다. */
fun meshCellValue(enabled: Boolean, links: Int, problem: String?, ready: Boolean): MeshCell = when {
    enabled && links > 0 -> MeshCell(R.string.hm_mesh_links, links)
    problem != null && (enabled || !ready) -> MeshCell(R.string.hm_mesh_problem)
    !ready -> MeshCell(R.string.hm_mesh_unknown)
    enabled -> MeshCell(R.string.hm_mesh_links, 0)
    else -> MeshCell(R.string.hm_mesh_off)
}

/** 내가 보낸 메시지가 뒤에 있어도 받은 신호를 가리지 않도록, 남이 보낸 가장 최근 메시지를 고른다. */
fun unreadSos(
    rooms: List<RoomSummary>,
    messages: Map<String, List<ChatMessage>>,
    now: Long,
    whereOf: (Double, Double) -> String?,
): SosSignal? {
    val room = rooms.firstOrNull { it.room.kind == RoomKind.SOS && it.unread > 0 } ?: return null
    val m = messages[room.room.id]?.lastOrNull { !it.mine } ?: return null
    return SosSignal(
        roomId = room.room.id,
        count = room.unread,
        sender = m.senderNick,
        text = m.text,
        agoMinutes = ((now - m.timestamp) / 60_000L).coerceAtLeast(0),
        where = if (m.lat != null && m.lon != null) whereOf(m.lat, m.lon) else null,
        trusted = m.trusted,
        lastAt = m.timestamp,
    )
}

/** 홈 경고 칸에 띄울 내용을 위급한 순서로 고른다. 문제가 없으면 비어 있다. */
fun homeAlerts(s: HomeSnapshot, limit: Int = 2): List<HomeAlert> = buildList {
    s.sos?.let { add(sosAlert(it)) }
    if (s.batteryPercent in 0..LOW_BATTERY_PERCENT && !s.charging) {
        add(HomeAlert(AlertLevel.WARNING, R.string.hm_alert_battery, "article/battery", s.batteryPercent, R.string.hm_alert_battery_detail))
    }
    s.minutesToSunset?.takeIf { it in 0..SUNSET_SOON_MINUTES }?.let {
        add(HomeAlert(AlertLevel.WARNING, R.string.hm_alert_sunset, "article/shelter-site", it, R.string.hm_alert_sunset_detail))
    }
    if (s.unreadMessages > 0) {
        add(HomeAlert(AlertLevel.INFO, R.string.hm_alert_messages, "tool/mesh", s.unreadMessages, R.string.hm_alert_messages_detail))
    }
    val missing = when {
        s.modelMissing && s.mapMissing -> R.string.hm_alert_missing_both
        s.modelMissing -> R.string.hm_alert_missing_model
        s.mapMissing -> R.string.hm_alert_missing_map
        else -> null
    }
    if (missing != null) {
        // 하나만 빠졌으면 해당 다운로드를 열고, 둘 다면 출발 전 점검에서 준비할 항목을 고른다.
        val route = when (missing) {
            R.string.hm_alert_missing_model -> "settings/ai/model"
            R.string.hm_alert_missing_map -> "settings/data/maps"
            else -> "tool/readiness"
        }
        val detail = if (missing == R.string.hm_alert_missing_both) R.string.tool_readiness_sub
            else R.string.hm_alert_missing_detail
        add(HomeAlert(AlertLevel.INFO, missing, route, null, detail))
    }
    // 한 칸만 쓴다. 임박이 없을 때만 부족을 알린다. 누르면 알린 쪽(임박·부족)만 걸러 보여 준다.
    if (s.expiringSupplies > 0) {
        add(HomeAlert(AlertLevel.INFO, R.string.hm_alert_supplies, SupplyFilter.route(SupplyFilter.EXPIRING), s.expiringSupplies, R.string.hm_alert_supplies_detail))
    } else if (s.lowSupplies > 0) {
        add(HomeAlert(AlertLevel.INFO, R.string.hm_alert_supplies_low, SupplyFilter.route(SupplyFilter.LOW), s.lowSupplies, R.string.hm_alert_supplies_detail))
    }
}.take(limit)

/** 받은 SOS 의 보낸 사람·경과·위치·미확인 표시를 순서대로. 화면에서 " · " 로 이어 붙인다. */
fun sosMeta(s: SosSignal): List<SosMeta> = listOfNotNull(
    SosMeta.Literal(s.sender),
    if (s.agoMinutes < 1) SosMeta.Res(R.string.hm_ago_now) else SosMeta.Res(R.string.hm_ago_min, s.agoMinutes.toInt()),
    s.where?.let { SosMeta.Literal(it) },
    SosMeta.Res(R.string.hm_sos_unverified).takeUnless { s.trusted },
)

private fun sosAlert(s: SosSignal): HomeAlert =
    if (s.count > 1) HomeAlert(AlertLevel.DANGER, R.string.hm_alert_sos_many, "mesh/room/${s.roomId}", s.count, sos = s)
    else HomeAlert(AlertLevel.DANGER, R.string.hm_alert_sos, "mesh/room/${s.roomId}", sos = s)
