package com.magicconch.survival.appearance

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class LauncherManifestTest {
    private fun Element.android(name: String) = getAttribute("android:$name")

    @Test
    fun launchersUseAnIsolatedEntryAndBothKeepQuickShortcuts() {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/AndroidManifest.xml"))
        // Play 는 activity-alias 를 실행 화면으로 보지 않아 앱 이름·아이콘을 못 읽는다. 런처는 실제 액티비티여야 한다.
        assertEquals(0, doc.getElementsByTagName("activity-alias").length)
        val activities = doc.getElementsByTagName("activity")
        val expected = mapOf(".NormalLauncher" to ("true" to "@mipmap/ic_launcher"),
            ".DisasterLauncher" to ("false" to "@mipmap/ic_launcher_disaster"))
        val launchers = (0 until activities.length).map { activities.item(it) as Element }
            .filter { it.android("name") in expected }
        assertEquals(2, launchers.size)
        for (launcher in launchers) {
            val (enabled, icon) = expected.getValue(launcher.android("name"))
            assertEquals("true", launcher.android("exported"))
            assertEquals(enabled, launcher.android("enabled"))
            assertEquals(icon, launcher.android("icon"))
            assertEquals("", launcher.android("taskAffinity"))
            assertEquals("true", launcher.android("noHistory"))
            assertEquals("true", launcher.android("excludeFromRecents"))
            assertEquals("@android:style/Theme.NoDisplay", launcher.android("theme"))
            val metadata = launcher.getElementsByTagName("meta-data")
            assertEquals(1, metadata.length)
            val shortcuts = metadata.item(0) as Element
            assertEquals("android.app.shortcuts", shortcuts.android("name"))
            assertEquals("@xml/shortcuts", shortcuts.android("resource"))
            val actions = launcher.getElementsByTagName("action")
            assertEquals("android.intent.action.MAIN", (actions.item(0) as Element).android("name"))
            val categories = launcher.getElementsByTagName("category")
            assertEquals("android.intent.category.LAUNCHER", (categories.item(0) as Element).android("name"))
        }
        val main = (0 until activities.length).map { activities.item(it) as Element }
            .single { it.android("name") == ".MainActivity" }
        assertFalse(main.android("enabled") == "false")
        val categories = main.getElementsByTagName("category")
        assertTrue((0 until categories.length).none {
            (categories.item(it) as Element).android("name") == "android.intent.category.LAUNCHER"
        })
    }
}
