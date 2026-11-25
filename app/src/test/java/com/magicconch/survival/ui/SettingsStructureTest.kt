package com.magicconch.survival.ui

import com.magicconch.survival.map.LegendItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsStructureTest {
    @Test
    fun `범례는 빠짐없이 한 묶음에만 들어 있다`() {
        val grouped = LEGEND_GROUPS.flatMap { it.second }
        assertEquals(LegendItem.entries.toSet(), grouped.toSet())
        assertEquals(grouped.size, grouped.toSet().size)
    }

    @Test
    fun `뒤로 가기는 들어온 길을 거꾸로 되짚는다`() {
        // 오프라인 지도는 지도 설정과 외부 데이터 두 곳에서 들어온다. 어느 쪽이든 들어온 곳으로 돌아간다.
        val fromData = SettingsTrail.push(SettingsTrail.push("ROOT", SettingsPage.DATA), SettingsPage.MAPS)
        assertEquals(listOf(SettingsPage.ROOT, SettingsPage.DATA, SettingsPage.MAPS), SettingsTrail.pages(fromData))
        assertEquals(listOf(SettingsPage.ROOT, SettingsPage.DATA), SettingsTrail.pages(SettingsTrail.pop(fromData)!!))
        val fromMap = SettingsTrail.push(SettingsTrail.push("ROOT", SettingsPage.MAP), SettingsPage.MAPS)
        assertEquals(SettingsPage.MAP, SettingsTrail.pages(SettingsTrail.pop(fromMap)!!).last())
        // 바로 열어 들어온 첫 화면에서는 설정을 떠난다.
        assertNull(SettingsTrail.pop("DATA"))
    }

    @Test
    fun `외부 데이터 항목을 짚는 길`() {
        assertEquals("settings/data/fieldguide", dataRoute(DataKey.FIELD_GUIDE))
        // AI 모델은 외부 데이터가 아니라 AI 설정에 있다.
        assertEquals("settings/ai/model", dataRoute(DataKey.MODEL))
        assertEquals("settings/ai/decision", dataRoute(DataKey.DECISION))
        assertEquals(SettingsPage.DATA, SettingsPage.from("data"))
        assertEquals(SettingsPage.AI, SettingsPage.from("ai"))
    }

    @Test
    fun `경로 이름으로 소메뉴를 찾고 모르는 이름은 대메뉴로 간다`() {
        assertEquals(SettingsPage.MAPS, SettingsPage.from("maps"))
        assertEquals(SettingsPage.MODEL, SettingsPage.from("model"))
        assertEquals(SettingsPage.ROOT, SettingsPage.from("nope"))
        assertEquals(SettingsPage.ROOT, SettingsPage.from(null))
    }
}
