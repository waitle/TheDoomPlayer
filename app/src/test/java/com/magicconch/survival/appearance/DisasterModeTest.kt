package com.magicconch.survival.appearance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DisasterModeTest {
    @Test
    fun modeSwitchPersistsOnlyAfterIconChangesAndRestoresOnNextLaunch() {
        var stored = false
        val events = mutableListOf<String>()
        val mode = DisasterMode(stored, { events += "icon:$it" }, { stored = it; events += "save:$it" })

        assertTrue(mode.setEnabled(true))
        assertTrue(mode.active.value)
        assertTrue(stored)
        assertEquals(listOf("icon:true", "save:true"), events)

        val reopened = DisasterMode(stored, { events += "restore:$it" }, { stored = it })
        assertTrue(reopened.active.value)
        assertTrue(reopened.restoreIcon())
        assertEquals("restore:true", events.last())
        assertTrue(reopened.setEnabled(false))
        assertFalse(reopened.active.value)
        assertFalse(stored)
    }

    @Test
    fun failedIconSwitchKeepsPreviousStateAndCanBeRetried() {
        var fail = true
        var stored = false
        val applied = mutableListOf<Boolean>()
        val mode = DisasterMode(false, {
            applied += it
            if (it && fail) throw IllegalStateException("launcher unavailable")
        }, { stored = it })

        assertFalse(mode.setEnabled(true))
        assertFalse(mode.active.value)
        assertFalse(stored)
        assertEquals(listOf(true, false), applied)
        fail = false
        assertTrue(mode.setEnabled(true))
        assertTrue(mode.active.value)
        assertTrue(stored)
    }

    @Test
    fun failedSwitchOffDoesNotForgetDisasterMode() {
        val applied = mutableListOf<Boolean>()
        var saves = 0
        val mode = DisasterMode(true, {
            applied += it
            if (!it) throw IllegalStateException("launcher unavailable")
        }, { saves++ })

        assertFalse(mode.setEnabled(false))
        assertTrue(mode.active.value)
        assertEquals(0, saves)
        assertEquals(listOf(false, true), applied)
    }

    @Test
    fun failedSaveRollsIconBackWithoutChangingVisibleState() {
        val applied = mutableListOf<Boolean>()
        val mode = DisasterMode(false, { applied += it }, { throw IllegalStateException("storage unavailable") })
        assertFalse(mode.setEnabled(true))
        assertFalse(mode.active.value)
        assertEquals(listOf(true, false), applied)
    }

    @Test
    fun selectingSameModeDoesNotRewriteLauncherOrSettings() {
        var writes = 0
        val mode = DisasterMode(false, { writes++ }, { writes++ })
        repeat(3) { assertTrue(mode.setEnabled(false)) }
        assertEquals(0, writes)
    }

    @Test
    fun unavailableLauncherOnStartupDoesNotLoseSavedSelection() {
        val mode = DisasterMode(true, { throw IllegalStateException("launcher unavailable") }, { error("must not save") })
        assertFalse(mode.restoreIcon())
        assertTrue(mode.active.value)
    }
}
