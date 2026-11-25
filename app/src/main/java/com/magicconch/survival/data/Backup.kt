package com.magicconch.survival.data

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class BackupException(message: String) : Exception(message)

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
        "tool_order", "tool_hidden", "map_hidden", "map_dark", "map_hills", "map_text_scale",
    )
    private val SAFE_NAME = Regex("[A-Za-z0-9._-]{1,120}")

    /** 백업에 넣고 되돌려도 되는 설정 키. 모델·GPU 상태, 귀환 확인 진행 상태, 메시 신원은 기기에 남긴다. */
    fun prefAllowed(key: String): Boolean = key in PREF_KEYS || key.startsWith("chk_") || key.startsWith("home_layout_")

    /**
     * zip 안의 이름이 우리가 만든 구조와 정확히 맞을 때만 참. 경로 탈출(..), 절대 경로, 모르는 파일을 모두 거른다.
     */
    fun entryAllowed(name: String): Boolean {
        if (name == MANIFEST || name == PREFS || name in FILES) return true
        val parts = name.split('/')
        return parts.size == 2 && parts[0] in DIRS && parts[1] != "." && parts[1] != ".." && SAFE_NAME.matches(parts[1])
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
                File(filesDir, d).listFiles()?.filter { it.isFile && SAFE_NAME.matches(it.name) }?.sortedBy { it.name }?.forEach { f ->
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
        var entries = 0
        var total = 0L
        ZipInputStream(input).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (++entries > MAX_ENTRIES) throw BackupException("too many entries")
                if (e.isDirectory || !entryAllowed(e.name)) continue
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
        files.filter { it.endsWith(".json") }.forEach { n ->
            try { JSONTokener(File(staging, n).readText()).nextValue().let { require(it is JSONObject || it is JSONArray) } } catch (t: Exception) { throw BackupException("damaged: $n") }
        }
        val decoded = try { prefs?.let(::decodePrefs).orEmpty() } catch (t: org.json.JSONException) { emptyMap() }
        return Extracted(files.distinct(), decoded, m.optLong("created", 0L))
    }

    /**
     * 풀어 둔 기록을 [filesDir] 로 옮긴다. 백업에 들어 있던 파일과 폴더만 바꾸고, 없던 것은 그대로 둔다.
     */
    fun apply(staging: File, filesDir: File, files: List<String>) {
        DIRS.filter { d -> files.any { it.startsWith("$d/") } }.forEach { d ->
            File(filesDir, d).listFiles()?.forEach { if (it.isFile) it.delete() }
        }
        files.forEach { n ->
            val to = File(filesDir, n)
            to.parentFile?.mkdirs()
            File(staging, n).copyTo(to, overwrite = true)
        }
        staging.deleteRecursively()
    }
}
