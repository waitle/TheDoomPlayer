package com.magicconch.survival.widget

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickToolsTest {
    @Test
    fun acceptsOnlyWidgetRoutes() {
        listOf("tool/sos", "locate", "tool/compass", "tool/cpr").forEach { assertTrue(it, QuickTools.isRoute(it)) }
        // 다른 앱이 보낸 임의 경로로 화면 내부에 들어오면 안 된다.
        listOf(null, "", "settings", "transfer", "mesh/pair", "tool/sos/", "TOOL/SOS").forEach { assertFalse("$it", QuickTools.isRoute(it)) }
    }

    @Test
    fun everyRouteIsRegisteredInNavigation() {
        val nav = File("src/main/java/com/magicconch/survival/MainActivity.kt").readText()
        val registeredRoutes = Regex("""composable\s*\(\s*"([^"]+)"""")
            .findAll(nav)
            .map { it.groupValues[1].substringBefore('?') }
            .toSet()
        QuickTools.all.forEach { assertTrue(it.route, it.route in registeredRoutes) }
    }

    @Test
    fun cellsAreDistinct() {
        assertEquals(QuickTools.all.size, QuickTools.all.map { it.cell }.distinct().size)
        assertEquals(QuickTools.all.size, QuickTools.all.map { it.labelView }.distinct().size)
    }

    @Test
    fun widgetTextIsTranslatedInEveryLocale() {
        val res = File("src/main/res")
        val locales = res.listFiles { f -> f.isDirectory && f.name.startsWith("values") && File(f, "strings_home.xml").exists() }!!
        assertTrue(locales.size > 1)
        locales.forEach { dir ->
            val text = File(dir, "strings_widget.xml").readText()
            listOf("widget_quick_tools_name", "widget_quick_tools_desc").forEach { assertTrue("${dir.name}: $it", text.contains("name=\"$it\"")) }
        }
    }

    @Test
    fun toolsSkippedOnHomeReallyHaveTheirOwnButtonThere() {
        // 빠른 도구에서 빼는 이유가 "홈에 이미 있다" 이므로, 홈에서 버튼이 사라지면 그 도구는 홈에서 아예 못 열게 된다.
        val home = File("src/main/java/com/magicconch/survival/ui/Home.kt").readText()
        com.magicconch.survival.tools.ToolMenu.onHomeAlready.forEach { assertTrue(it, home.contains("onNav(\"$it\")")) }
    }

    @Test
    fun manifestDeclaresTheWidgetWithoutExportingIt() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        val receiver = Regex("""<receiver[^>]*\.widget\.QuickToolsWidget[\s\S]*?</receiver>""").find(manifest)?.value
        assertTrue("위젯 receiver 가 없다", receiver != null)
        assertTrue(receiver!!.contains("android:exported=\"false\""))
        assertTrue(receiver.contains("android.appwidget.action.APPWIDGET_UPDATE"))
        assertTrue(receiver.contains("@xml/widget_quick_tools_info"))
    }
}
