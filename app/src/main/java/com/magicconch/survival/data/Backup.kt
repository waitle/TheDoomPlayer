package com.magicconch.survival.data

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class BackupException(message: String) : Exception(message)
internal class RestoreRecoveryException(cause: Exception) : Exception(cause)

/**
 * 사용자가 직접 만든 기록(일기·지점·경로·지도 메모·물품·의료 카드·체크리스트·즐겨찾기)을 zip 한 개로 묶고 되돌린다.
 * 지도·모델·팩처럼 다시 받을 수 있는 큰 파일과, 기기마다 달라야 하는 메시 신원·키는 넣지 않는다.
 */
object BackupLogic {
    const val FORMAT = "magicconch-backup"
    const val VERSION = 1
    const val MANIFEST = "backup.json"
    const val PREFS = "prefs.json"
    const val MIME = "application/zip"

    /** filesDir 바로 아래의 기록 파일. */
    val FILES = listOf("diary.json", "waypoints.json", "drawings.json", "supplies.json", "medical.json",
        "supply_log.json", "supply_formula.json")

    /** filesDir 아래 통째로 넣는 폴더(하위 폴더는 넣지 않는다). */
    val DIRS = listOf("tracks")

    const val MAX_ENTRIES = 5_000
    const val MAX_BYTES = 200L * 1024 * 1024

    private val PREF_KEYS = setOf(
        "bookmarks", "em_country", "cpr_voice", "coord_dms", "theme_mode", "black_theme", "text_scale",
        "tool_order", "tool_hidden", "map_hidden", "map_dark", "map_hills", "map_text_scale", "family_plan_v1",
    )
    // Saved routes may use localized titles, spaces and a duplicate suffix such as " (2)".
    private fun safeTrackName(name: String): Boolean =
        name.isNotBlank() && name != "." && name != ".." && name.toByteArray().size <= 255 &&
            name.none { it.isISOControl() || it in "/\\:*?\"<>|" }

    /** 백업에 넣고 되돌려도 되는 설정 키. 모델·GPU 상태, 귀환 확인 진행 상태, 메시 신원은 기기에 남긴다. */
    fun prefAllowed(key: String): Boolean = key in PREF_KEYS || key.startsWith("chk_") || key.startsWith("home_layout_")

    /**
     * zip 안의 이름이 우리가 만든 구조와 정확히 맞을 때만 참. 경로 탈출(..), 절대 경로, 모르는 파일을 모두 거른다.
     */
    fun entryAllowed(name: String): Boolean {
        if (name == MANIFEST || name == PREFS || name in FILES) return true
        val parts = name.split('/')
        return parts.size == 2 && parts[0] in DIRS && safeTrackName(parts[1])
    }

    fun encodePrefs(all: Map<String, *>): String {
        val o = JSONObject()
        all.toSortedMap().forEach { (k, v) ->
            if (!prefAllowed(k)) return@forEach
            val e = JSONObject()
            when (v) {
                is String -> e.put("t", "s").put("v", v)
                is Boolean -> e.put("t", "b").put("v", v)
                is Int -> e.put("t", "i").put("v", v)
                is Long -> e.put("t", "l").put("v", v)
                is Float -> e.put("t", "f").put("v", v.toDouble())
                is Set<*> -> e.put("t", "set").put("v", JSONArray(v.filterIsInstance<String>().sorted()))
                else -> return@forEach
            }
            o.put(k, e)
        }
        return o.toString()
    }

    /** 허용된 키만, 형이 맞는 값만 돌려준다. 손댄 파일이어도 다른 설정을 덮어쓰지 못한다. */
    fun decodePrefs(text: String): Map<String, Any> {
        val o = JSONObject(text)
        val out = LinkedHashMap<String, Any>()
        for (k in o.keys()) {
            if (!prefAllowed(k)) continue
            val e = o.optJSONObject(k) ?: continue
            val v: Any? = when (e.optString("t")) {
                "s" -> e.opt("v") as? String
                "b" -> e.opt("v") as? Boolean
                "i" -> (e.opt("v") as? Number)?.toInt()
                "l" -> (e.opt("v") as? Number)?.toLong()
                "f" -> (e.opt("v") as? Number)?.toFloat()
                "set" -> e.optJSONArray("v")?.let { a -> (0 until a.length()).mapNotNull { a.opt(it) as? String }.toSet() }
                else -> null
            }
            if (v != null) out[k] = v
        }
        return out
    }

    /** [filesDir] 의 기록과 설정을 [out] 에 zip 으로 쓴다. 넣은 기록 파일 수를 돌려준다. */
    @Synchronized
    fun write(out: OutputStream, filesDir: File, prefs: Map<String, *>, appVersion: String, now: Long): Int {
        var count = 0
        ZipOutputStream(out).use { zip ->
            fun put(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
            val names = ArrayList<String>()
            FILES.forEach { n ->
                val f = File(filesDir, n)
                if (f.isFile) { put(n, f.readBytes()); names += n; count++ }
            }
            DIRS.forEach { d ->
                File(filesDir, d).listFiles()?.filter { it.isFile && safeTrackName(it.name) }?.sortedBy { it.name }?.forEach { f ->
                    put("$d/${f.name}", f.readBytes()); names += "$d/${f.name}"; count++
                }
            }
            put(PREFS, encodePrefs(prefs).toByteArray())
            val manifest = JSONObject().put("format", FORMAT).put("version", VERSION).put("app", appVersion)
                .put("created", now).put("files", JSONArray(names))
            put(MANIFEST, manifest.toString().toByteArray())
        }
        return count
    }

    class Extracted(val files: List<String>, val prefs: Map<String, Any>, val created: Long)

    /**
     * zip 을 [staging] 에만 푼다. 모르는 이름은 건너뛰고, 형식 표시가 없거나 기록 파일이 JSON 이 아니면 실패한다.
     * 실제 자료는 건드리지 않으므로 실패해도 원래 기록은 그대로다.
     */
    fun extract(input: InputStream, staging: File): Extracted {
        staging.deleteRecursively()
        staging.mkdirs()
        val root = staging.canonicalFile
        val files = ArrayList<String>()
        var manifest: String? = null
        var prefs: String? = null
        val names = HashSet<String>()
        var entries = 0
        var total = 0L
        ZipInputStream(input).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (++entries > MAX_ENTRIES) throw BackupException("too many entries")
                if (e.isDirectory || !entryAllowed(e.name)) continue
                if (!names.add(e.name)) throw BackupException("duplicate file")
                val target = File(staging, e.name).canonicalFile
                if (!target.path.startsWith(root.path + File.separator)) continue
                target.parentFile?.mkdirs()
                target.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = zip.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_BYTES) throw BackupException("too large")
                        out.write(buf, 0, n)
                    }
                }
                when (e.name) {
                    MANIFEST -> manifest = target.readText()
                    PREFS -> prefs = target.readText()
                    else -> files += e.name
                }
            }
        }
        val m = try { JSONObject(manifest ?: throw BackupException("no manifest")) } catch (t: org.json.JSONException) { throw BackupException("bad manifest") }
        if (m.optString("format") != FORMAT) throw BackupException("not a backup")
        if (m.optInt("version", 0) !in 1..VERSION) throw BackupException("unsupported version")
        if (m.has("files")) {
            val declared = m.optJSONArray("files") ?: throw BackupException("bad file list")
            val expected = (0 until declared.length()).map { declared.opt(it) as? String ?: throw BackupException("bad file name") }
                .filter { entryAllowed(it) && it != MANIFEST && it != PREFS }
            if (expected.size != files.size || expected.toSet() != files.toSet()) throw BackupException("incomplete backup")
        }
        files.forEach { name ->
            try {
                validateRecord(name, File(staging, name))
            } catch (_: Exception) {
                throw BackupException("damaged: $name")
            }
        }
        val decoded = try { prefs?.let(::decodePrefs).orEmpty() }
            catch (_: org.json.JSONException) { throw BackupException("damaged settings") }
        return Extracted(files, decoded, m.optLong("created", 0L))
    }

    private fun validateRecord(name: String, file: File) {
        if (name.startsWith("tracks/") && name.endsWith(".csv")) {
            file.useLines { lines ->
                lines.filter { it.isNotBlank() }.forEach {
                    require(com.magicconch.survival.location.parseTrackLine(it)?.alt?.isFinite() == true)
                }
            }
            return
        }
        if (!name.endsWith(".json")) return
        val text = file.readText()
        val parser = JSONTokener(text)
        val root = parser.nextValue()
        require(parser.nextClean() == '\u0000')
        when (name) {
            "diary.json" -> com.magicconch.survival.diary.DiaryJson.decode(text)
            "supply_formula.json" -> com.magicconch.survival.tools.SupplyFormula.fromJson(text)
            "medical.json" -> {
                require(root is JSONObject)
                root.optJSONArray("contacts")?.let { list -> repeat(list.length()) { list.getJSONObject(it) } }
            }
            "waypoints.json", "drawings.json", "supplies.json", "supply_log.json" -> {
                require(root is JSONArray)
                repeat(root.length()) { index ->
                    val row = root.getJSONObject(index)
                    if (name != "supply_log.json") require(row.getString("id").isNotBlank())
                    when (name) {
                        "waypoints.json" -> {
                            row.getString("name")
                            require(row.getDouble("lat") in -90.0..90.0 && row.getDouble("lon") in -180.0..180.0)
                        }
                        "supplies.json" -> {
                            row.getString("name")
                            if (row.has("qty")) require(row.getDouble("qty").isFinite())
                        }
                        "drawings.json" -> {
                            row.getInt("c")
                            val points = row.getJSONArray("p")
                            repeat(points.length()) {
                                val point = points.getJSONArray(it)
                                require(point.getDouble(0) in -90.0..90.0 && point.getDouble(1) in -180.0..180.0)
                            }
                        }
                    }
                }
            }
            else -> require(root is JSONObject || root is JSONArray)
        }
    }

    /** 설정과 보조 디바이스 복원 모두 임시 폴더와 완료 처리를 공유한다. */
    @Synchronized
    fun restore(filesDir: File, cacheDir: File, prefs: Prefs, open: () -> InputStream) {
        val staging = Files.createTempDirectory(cacheDir.toPath(), "restore-").toFile()
        try {
            val extracted = open().use { extract(it, staging) }
            apply(staging, filesDir, extracted.files, prefs, extracted.prefs)
        } finally {
            staging.deleteRecursively()
        }
    }

    private const val PREPARED = ".backup-restore-prepared"
    private const val PENDING = ".backup-restore-pending"
    private const val FINISHED = ".backup-restore-finished"
    private const val JOURNAL = "journal.json"

    /** 복원 도중 프로세스가 끝난 경우, 기록을 읽기 전에 이전 상태로 돌린다. */
    @Synchronized
    fun recover(filesDir: File, prefs: Prefs? = null) {
        val pending = File(filesDir, PENDING)
        val finished = File(filesDir, FINISHED)
        if (finished.exists() && !finished.deleteRecursively()) throw BackupException("cannot clean completed restore")
        if (pending.exists()) {
            val journal = JSONObject(File(pending, JOURNAL).readText())
            val files = journal.getJSONArray("files")
            for (i in 0 until files.length()) {
                val entry = files.getJSONObject(i)
                val name = entry.getString("path")
                val original = File(filesDir, name)
                val saved = File(pending, "old/$name")
                if (saved.isFile) {
                    move(saved, original)
                } else if (!entry.getBoolean("existed")) {
                    Files.deleteIfExists(original.toPath())
                }
            }
            val dirs = journal.getJSONArray("createdDirs")
            for (i in 0 until dirs.length()) {
                val dir = File(filesDir, dirs.getString(i))
                if (dir.list()?.isEmpty() == true) Files.deleteIfExists(dir.toPath())
            }
            if (journal.has("oldPrefs")) {
                val before = decodePrefs(journal.getString("oldPrefs"))
                val keys = journal.getJSONArray("prefKeys")
                val clear = (0 until keys.length()).map(keys::getString).filterNot(before::containsKey)
                checkNotNull(prefs).restore(before, clear)
            }
            move(pending, finished)
            finished.deleteRecursively()
        }
        File(filesDir, PREPARED).deleteRecursively()
    }

    /**
     * 새 기록을 모두 같은 파일시스템에 쓴 뒤 교체한다. 교체 중 실패하면 남겨 둔 원본을 이름 변경만으로 복구한다.
     * 대기 폴더를 완료로 바꾸는 한 번의 이름 변경이 복원 완료를 표시한다.
     */
    @JvmOverloads
    @Synchronized
    fun apply(
        staging: File,
        filesDir: File,
        files: List<String>,
        prefs: Prefs? = null,
        settings: Map<String, Any> = emptyMap(),
    ) {
        recover(filesDir, prefs)
        val prepared = File(filesDir, PREPARED)
        val pending = File(filesDir, PENDING)
        val finished = File(filesDir, FINISHED)
        val incoming = files.toSet()
        require(incoming.all { entryAllowed(it) && it != MANIFEST && it != PREFS })
        val dirNames = DIRS.filter { dir -> incoming.any { it.startsWith("$dir/") } }

        val affected = incoming + dirNames.flatMap { dir ->
            val destination = File(filesDir, dir)
            require(!destination.exists() || destination.isDirectory)
            if (!destination.exists()) emptyList()
            else checkNotNull(destination.listFiles()).filter(File::isFile).map { "$dir/${it.name}" }
        }
        val prior = affected.associateWith { name ->
            val file = File(filesDir, name)
            require(!file.exists() || file.isFile)
            file.isFile
        }

        try {
            check(prepared.mkdir())
            for (name in incoming) {
                val next = File(prepared, "new/$name")
                next.parentFile?.mkdirs()
                File(staging, name).inputStream().use { input ->
                    FileOutputStream(next).use { output ->
                        input.copyTo(output)
                        output.fd.sync()
                    }
                }
            }
            for (name in affected) File(prepared, "old/$name").parentFile?.mkdirs()
            val journal = JSONObject()
                .put("files", JSONArray(prior.map { (name, exists) ->
                    JSONObject().put("path", name).put("existed", exists)
                }))
                .put("createdDirs", JSONArray(dirNames.filterNot { File(filesDir, it).exists() }))
            if (settings.isNotEmpty()) {
                val before = checkNotNull(prefs).all().filterKeys(settings::containsKey)
                journal.put("oldPrefs", encodePrefs(before)).put("prefKeys", JSONArray(settings.keys.toList()))
            }
            SafeFile.writeAtomic(File(prepared, JOURNAL), journal.toString())
            move(prepared, pending)

            dirNames.forEach { File(filesDir, it).mkdirs() }
            for ((name, existed) in prior) {
                val target = File(filesDir, name)
                if (existed) move(target, File(pending, "old/$name"))
                if (name in incoming) move(File(pending, "new/$name"), target)
            }
            if (settings.isNotEmpty()) checkNotNull(prefs).restore(settings)
            move(pending, finished)
        } catch (failure: Exception) {
            try {
                recover(filesDir, prefs)
            } catch (rollback: Exception) {
                failure.addSuppressed(rollback)
                if (pending.exists()) throw RestoreRecoveryException(failure)
            }
            throw failure
        }
        finished.deleteRecursively()
        staging.deleteRecursively()
    }

    private fun move(from: File, to: File) {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }
}
