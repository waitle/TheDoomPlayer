package com.magicconch.survival.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BackupTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun zip(vararg entries: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> entries.forEach { (n, t) -> z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } }
        return out.toByteArray()
    }

    private val manifest = BackupLogic.MANIFEST to """{"format":"magicconch-backup","version":1}"""

    @Test fun backupIncludesLocalizedMeetingRouteNames() {
        val source = tmp.newFolder("plan")
        val name = "tracks/집결지 사이 도보 경로 (2).csv"
        val track = File(source, name)
        track.parentFile!!.mkdir()
        track.writeText("37.4,126.6,0.0,12000")
        val bytes = ByteArrayOutputStream()
        assertEquals(1, BackupLogic.write(bytes, source, emptyMap<String, Any>(), "0.3.1", 20L))
        val unpacked = BackupLogic.extract(bytes.toByteArray().inputStream(), tmp.newFolder("unpack"))
        assertEquals(listOf(name), unpacked.files)
    }

    @Test fun damagedSettingsAndRecordsAreRejectedBeforeReplacement() {
        val stage = tmp.newFolder("bad-backup")
        val incomplete = BackupLogic.MANIFEST to """{"format":"magicconch-backup","version":1,"files":["tracks/a.csv","tracks/b.csv"]}"""
        val track = "tracks/a.csv" to "37.4,126.6,0.0,12000"
        for (archive in listOf(
            zip(incomplete, track),
            zip(manifest, "prefs.json" to "{"),
            zip(manifest, "waypoints.json" to """[{"id":"a","name":"b","lat":93,"lon":127}]"""),
            zip(manifest, "supplies.json" to """[{"id":"a"}]"""),
            zip(manifest, "tracks/a.csv" to "unreadable"),
            zip(manifest, "diary.json" to "[] trailing"),
        )) {
            assertThrows(BackupException::class.java) { BackupLogic.extract(archive.inputStream(), stage) }
        }
    }

    @Test
    fun `쓴 백업을 다른 기기 폴더로 그대로 되돌린다`() {
        val src = tmp.newFolder("src")
        File(src, "diary.json").writeText("""[{"id":"1","text":"첫날"}]""")
        File(src, "medical.json").writeText("""{"name":"홍길동"}""")
        File(src, "tracks").mkdirs()
        File(src, "tracks/a.json").writeText("[1,2]")
        File(src, "secret.txt").writeText("넣지 않는다")
        val prefs = mapOf("chk_home" to setOf("water", "food"), "em_country" to "JP", "text_scale" to 1.2f, "gpu_broken" to true, "bookmarks" to setOf("cpr"))
        val out = ByteArrayOutputStream()
        assertEquals(3, BackupLogic.write(out, src, prefs, "0.1.0", 1234L))

        val dst = tmp.newFolder("dst")
        File(dst, "tracks").mkdirs()
        File(dst, "tracks/old.json").writeText("[]")
        File(dst, "supplies.json").writeText("[]")
        val staging = File(tmp.root, "stage")
        val x = BackupLogic.extract(ByteArrayInputStream(out.toByteArray()), staging)
        assertEquals(setOf("diary.json", "medical.json", "tracks/a.json"), x.files.toSet())
        assertEquals(1234L, x.created)
        assertEquals(setOf("water", "food"), x.prefs["chk_home"])
        assertEquals("JP", x.prefs["em_country"])
        assertEquals(1.2f, x.prefs["text_scale"])
        assertFalse(x.prefs.containsKey("gpu_broken"))

        BackupLogic.apply(staging, dst, x.files)
        assertEquals("""[{"id":"1","text":"첫날"}]""", File(dst, "diary.json").readText())
        assertEquals("[1,2]", File(dst, "tracks/a.json").readText())
        assertFalse(File(dst, "tracks/old.json").exists())
        // 백업에 없던 기록은 건드리지 않는다.
        assertEquals("[]", File(dst, "supplies.json").readText())
        assertFalse(File(dst, "secret.txt").exists())
        assertFalse(staging.exists())
    }

    @Test
    fun `경로를 벗어나는 이름과 모르는 파일은 풀지 않는다`() {
        listOf("../evil.json", "/etc/passwd", "tracks/../../x.json", "tracks/a/b.json", "tracks/..", "shared_prefs/x.xml", "tracks\\x.json", "other/a.json", "").forEach {
            assertFalse(it, BackupLogic.entryAllowed(it))
        }
        listOf("diary.json", "tracks/2025-01-01_a.json", BackupLogic.MANIFEST, BackupLogic.PREFS).forEach { assertTrue(it, BackupLogic.entryAllowed(it)) }

        val staging = File(tmp.root, "stage")
        val x = BackupLogic.extract(ByteArrayInputStream(zip(manifest, "../evil.json" to "[]", "tracks/../../up.json" to "[]", "diary.json" to "[]")), staging)
        assertEquals(listOf("diary.json"), x.files)
        assertFalse(File(tmp.root, "evil.json").exists())
        assertFalse(File(tmp.root, "up.json").exists())
        assertEquals(setOf(BackupLogic.MANIFEST, "diary.json"), staging.walkTopDown().filter { it.isFile }.map { it.name }.toSet())
    }

    @Test
    fun `두 번째 새 경로를 읽지 못해도 원래 경로 두 개가 남는다`() {
        val device = tmp.newFolder("device")
        File(device, "tracks").mkdir()
        File(device, "tracks/old-a.gpx").writeText("original A")
        File(device, "tracks/old-b.gpx").writeText("original B")
        val staging = tmp.newFolder("staging")
        File(staging, "tracks").mkdir()
        File(staging, "tracks/new-a.gpx").writeText("replacement A")

        assertThrows(java.io.IOException::class.java) {
            BackupLogic.apply(staging, device, listOf("tracks/new-a.gpx", "tracks/new-b.gpx"))
        }

        assertEquals(mapOf("old-a.gpx" to "original A", "old-b.gpx" to "original B"),
            File(device, "tracks").listFiles()!!.associate { it.name to it.readText() })
        assertFalse(File(device, ".backup-restore-pending").exists())
    }

    @Test
    fun `복원 중 앱이 종료되면 이전에 없던 파일을 빼고 옮긴 원본을 되돌린다`() {
        val device = tmp.newFolder("device")
        File(device, "tracks").mkdir()
        File(device, "tracks/replaced.gpx").writeText("new content")
        File(device, "tracks/created.gpx").writeText("new track")
        File(device, "tracks/untouched.gpx").writeText("old untouched")
        val pending = File(device, ".backup-restore-pending")
        File(pending, "old/tracks").mkdirs()
        File(pending, "old/tracks/replaced.gpx").writeText("old replaced")
        File(pending, "old/tracks/removed.gpx").writeText("old removed")
        File(pending, "journal.json").writeText("""{
            "files": [
                {"path":"tracks/replaced.gpx","existed":true},
                {"path":"tracks/created.gpx","existed":false},
                {"path":"tracks/removed.gpx","existed":true},
                {"path":"tracks/untouched.gpx","existed":true}
            ],
            "createdDirs":[]
        }""")

        BackupLogic.recover(device)
        BackupLogic.recover(device)

        assertEquals(mapOf("replaced.gpx" to "old replaced", "removed.gpx" to "old removed", "untouched.gpx" to "old untouched"),
            File(device, "tracks").listFiles()!!.associate { it.name to it.readText() })
        assertFalse(pending.exists())
    }

    @Test
    fun `백업이 아니거나 깨진 파일은 거절한다`() {
        val staging = File(tmp.root, "stage")
        assertThrows(BackupException::class.java) { BackupLogic.extract(ByteArrayInputStream(zip("diary.json" to "[]")), staging) }
        assertThrows(BackupException::class.java) { BackupLogic.extract(ByteArrayInputStream(zip(BackupLogic.MANIFEST to """{"format":"x","version":1}""")), staging) }
        assertThrows(BackupException::class.java) { BackupLogic.extract(ByteArrayInputStream(zip(BackupLogic.MANIFEST to """{"format":"magicconch-backup","version":99}""")), staging) }
        assertThrows(BackupException::class.java) { BackupLogic.extract(ByteArrayInputStream(zip(manifest, "diary.json" to "not json")), staging) }
        assertThrows(BackupException::class.java) { BackupLogic.extract(ByteArrayInputStream("zip 이 아님".toByteArray()), staging) }
    }

    @Test
    fun `설정은 허용한 키와 맞는 형만 되돌린다`() {
        val text = """{"chk_a":{"t":"set","v":["x",3]},"em_country":{"t":"s","v":5},"llm_init_pending":{"t":"b","v":true},"coord_dms":{"t":"b","v":true},"text_scale":{"t":"zzz","v":1}}"""
        assertEquals(mapOf("chk_a" to setOf("x"), "coord_dms" to true), BackupLogic.decodePrefs(text))
        assertTrue(BackupLogic.prefAllowed("chk_bugout"))
        assertFalse(BackupLogic.prefAllowed("ci_due"))
        assertFalse(BackupLogic.prefAllowed("beacon_id"))
    }
}
