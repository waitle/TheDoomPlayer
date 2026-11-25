package com.magicconch.survival.data

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SafeFileTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun parse(text: String): List<Int> = JSONArray(text).let { a -> (0 until a.length()).map { a.getInt(it) } }
    private fun file() = File(tmp.root, "list.json")

    @Test fun writeReplacesContentAndLeavesNoTempFile() {
        val f = file()
        SafeFile.writeAtomic(f, "[1]")
        SafeFile.writeAtomic(f, "[1,2]")
        assertEquals("[1,2]", f.readText())
        assertEquals(listOf("list.json"), tmp.root.list()!!.toList())
    }

    @Test fun interruptedWriteLeavesOriginalReadable() {
        val f = file()
        SafeFile.writeAtomic(f, "[1,2]")
        // 임시 파일을 쓰다가 프로세스가 죽은 상태
        File(tmp.root, "list.json.tmp").writeText("[1,")
        assertEquals(listOf(1, 2), SafeFile.loadList(f, ::parse))
        SafeFile.writeAtomic(f, "[3]")
        assertEquals(listOf(3), SafeFile.loadList(f, ::parse))
    }

    @Test fun missingFileIsEmptyAndCreatesNothing() {
        assertEquals(emptyList<Int>(), SafeFile.loadList(file(), ::parse))
        assertEquals(0, tmp.root.list()!!.size)
    }

    @Test fun unreadableFileIsKeptAndNotOverwrittenByNextSave() {
        val f = file()
        f.writeText("[1,2")
        assertEquals(emptyList<Int>(), SafeFile.loadList(f, ::parse))
        assertFalse(f.exists())
        SafeFile.writeAtomic(f, "[9]")
        val kept = tmp.root.listFiles()!!.single { it.name.startsWith("list.json.broken-") }
        assertEquals("[1,2", kept.readText())
        assertTrue(f.readText() == "[9]")
    }
}
