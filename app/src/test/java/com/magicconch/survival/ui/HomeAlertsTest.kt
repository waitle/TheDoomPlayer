package com.magicconch.survival.ui

import com.magicconch.survival.R
import com.magicconch.survival.location.Geo
import com.magicconch.survival.mesh.ChatMessage
import com.magicconch.survival.mesh.Room
import com.magicconch.survival.mesh.RoomKind
import com.magicconch.survival.mesh.RoomSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeAlertsTest {
    private val sos = SosSignal("room1", 1, "등산객", "다리 다침", 2, "410 m 북동", trusted = false)

    @Test
    fun quietWhenNothingIsWrong() {
        assertEquals(emptyList<HomeAlert>(), homeAlerts(HomeSnapshot(minutesToSunset = 120)))
    }

    @Test
    fun receivedSosOutranksEverythingAndLimitIsTwo() {
        val alerts = homeAlerts(
            HomeSnapshot(sos = sos, batteryPercent = 5, minutesToSunset = 10, unreadMessages = 3, modelMissing = true, expiringSupplies = 1),
        )
        assertEquals(listOf("mesh/room/room1", "article/battery"), alerts.map { it.route })
        assertEquals(AlertLevel.DANGER, alerts[0].level)
    }

    @Test
    fun priorityOrderBelowSos() {
        val all = homeAlerts(
            HomeSnapshot(batteryPercent = 20, minutesToSunset = 30, unreadMessages = 1, mapMissing = true, expiringSupplies = 2),
            limit = 10,
        )
        assertEquals(listOf("article/battery", "article/shelter-site", "tool/mesh", "settings/data/maps", "tool/supplies/view/expiring"), all.map { it.route })
    }

    @Test
    fun suppliesUseOneSlotAndExpiryComesBeforeShortage() {
        val low = homeAlerts(HomeSnapshot(lowSupplies = 3))
        assertEquals(listOf(R.string.hm_alert_supplies_low), low.map { it.titleRes })
        assertEquals(3, low[0].titleArg)
        assertEquals("tool/supplies/view/low", low[0].route)
        val both = homeAlerts(HomeSnapshot(expiringSupplies = 2, lowSupplies = 3), limit = 10)
        assertEquals(listOf(R.string.hm_alert_supplies), both.map { it.titleRes })
        assertEquals(2, both[0].titleArg)
    }

    @Test
    fun strangerSosIsMarkedUnverifiedAndContactIsNot() {
        val unverified = SosMeta.Res(R.string.hm_sos_unverified)
        assertTrue(unverified in sosMeta(homeAlerts(HomeSnapshot(sos = sos))[0].sos!!))
        assertFalse(unverified in sosMeta(homeAlerts(HomeSnapshot(sos = sos.copy(trusted = true)))[0].sos!!))
    }

    @Test
    fun batteryAlertSkipsChargingAndUnknownLevels() {
        assertTrue(homeAlerts(HomeSnapshot(batteryPercent = 10, charging = true)).isEmpty())
        assertTrue(homeAlerts(HomeSnapshot(batteryPercent = -1)).isEmpty())
        assertTrue(homeAlerts(HomeSnapshot(batteryPercent = 21)).isEmpty())
    }

    @Test
    fun sunsetAlertOnlyInTheLastThirtyMinutes() {
        assertTrue(homeAlerts(HomeSnapshot(minutesToSunset = 31)).isEmpty())
        assertTrue(homeAlerts(HomeSnapshot(minutesToSunset = -1)).isEmpty())
        assertEquals(1, homeAlerts(HomeSnapshot(minutesToSunset = 0)).size)
    }

    @Test
    fun recentFixIsTrustedAndOldFixReportsItsAge() {
        val now = 1_000_000_000L
        assertEquals(null, staleFixAge(now - 119_000L, now))
        assertEquals(null, staleFixAge(now + 5_000L, now))
        assertEquals(FixAge(R.string.hm_ago_min, 2), staleFixAge(now - 120_000L, now))
        assertEquals(FixAge(R.string.hm_ago_hour, 3), staleFixAge(now - 3 * 3_600_000L, now))
        assertEquals(FixAge(R.string.hm_ago_day, 2), staleFixAge(now - 48 * 3_600_000L, now))
    }

    @Test
    fun rescueSentenceDoesNotCallAnOldFixCurrent() {
        assertEquals(R.string.hm_rescue_now, Geo.rescueParts(37.5, 127.0, 5f, 0.0).first().res)
        val old = Geo.rescueParts(37.5, 127.0, 5f, 0.0, FixAge(R.string.hm_ago_min, 3))
        assertEquals(R.string.hm_rescue_stale_min, old.first().res)
        assertEquals(3, old.first().args[2])
        assertFalse(old.any { it.res == R.string.hm_rescue_now })
    }

    @Test
    fun meshCellDoesNotShowZeroWhenRadioIsBroken() {
        assertEquals(MeshCell(R.string.hm_mesh_off), meshCellValue(enabled = false, links = 0, problem = null, ready = true))
        assertEquals(MeshCell(R.string.hm_mesh_links, 0), meshCellValue(enabled = true, links = 0, problem = null, ready = true))
        assertEquals(MeshCell(R.string.hm_mesh_links, 2), meshCellValue(enabled = true, links = 2, problem = null, ready = true))
        assertEquals(MeshCell(R.string.hm_mesh_problem), meshCellValue(enabled = true, links = 0, problem = "블루투스가 꺼져 있습니다", ready = true))
        // 광고만 못 하는 기기처럼 문제가 있어도 연결된 기기가 있으면 그 수가 더 쓸모 있다.
        assertEquals(MeshCell(R.string.hm_mesh_links, 1), meshCellValue(enabled = true, links = 1, problem = "광고 미지원", ready = true))
        assertEquals(MeshCell(R.string.hm_mesh_off), meshCellValue(enabled = false, links = 0, problem = "블루투스가 꺼져 있습니다", ready = true))
        assertEquals(MeshCell(R.string.hm_mesh_unknown), meshCellValue(enabled = false, links = 0, problem = null, ready = false))
        assertEquals(MeshCell(R.string.hm_mesh_problem), meshCellValue(enabled = false, links = 0, problem = "읽지 못했습니다", ready = false))
    }

    private fun sosRoom(unread: Int) = RoomSummary(Room("sos", RoomKind.SOS, "비상", ByteArray(32)), null, unread)
    private fun msg(id: String, mine: Boolean, nick: String, time: Long = 0L) =
        ChatMessage(id, "sos", "pub", nick, time, 0, 0, "text-$id", mine = mine)

    @Test
    fun ownMessageDoesNotHideReceivedSos() {
        val messages = mapOf("sos" to listOf(msg("a", false, "등산객"), msg("b", true, "나")))
        val signal = unreadSos(listOf(sosRoom(1)), messages, 0L) { _, _ -> null }
        assertEquals("등산객", signal?.sender)
        assertEquals("text-a", signal?.text)
    }

    @Test
    fun sosSignalNeedsUnreadMessageFromSomeoneElse() {
        val messages = mapOf("sos" to listOf(msg("a", false, "등산객")))
        assertEquals(null, unreadSos(listOf(sosRoom(0)), messages, 0L) { _, _ -> null })
        assertEquals(null, unreadSos(listOf(sosRoom(1)), mapOf("sos" to listOf(msg("b", true, "나"))), 0L) { _, _ -> null })
    }

    @Test
    fun missingModelAndMapShareOneAlert() {
        val alerts = homeAlerts(HomeSnapshot(modelMissing = true, mapMissing = true), limit = 10)
        assertEquals(listOf(R.string.hm_alert_missing_both), alerts.map { it.titleRes })
        assertEquals("tool/readiness", alerts.single().route)
    }

    @Test
    fun missingItemTitleUsesTheRightParticle() {
        assertEquals(listOf(R.string.hm_alert_missing_model), homeAlerts(HomeSnapshot(modelMissing = true)).map { it.titleRes })
        assertEquals(listOf(R.string.hm_alert_missing_map), homeAlerts(HomeSnapshot(mapMissing = true)).map { it.titleRes })
    }
}
