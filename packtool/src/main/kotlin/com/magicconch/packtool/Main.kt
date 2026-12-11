package com.magicconch.packtool

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.driver.bundled.SQLITE_OPEN_READONLY
import androidx.sqlite.driver.bundled.SQLITE_OPEN_URI
import androidx.sqlite.execSQL
import com.magicconch.survival.kb.pack.PackBuilder
import com.magicconch.survival.kb.pack.PackFormat
import com.magicconch.survival.kb.pack.PackLibrary
import com.magicconch.survival.kb.pack.PackMeta
import com.magicconch.survival.kb.pack.PackStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import kotlin.system.exitProcess

private const val USAGE = """
packtool - 마법의 소라고동 자료 팩(.kbpack) 도구

  build  --id <id> --out <file|stem> [옵션] <입력 파일·폴더...>
         md/txt 를 팩으로 만든다. 입력이 크면 --shard-bytes 단위로 여러 파일로 나누고 <stem>.json 매니페스트를 쓴다.
         pdf/html 도 읽는다(글자 층 없는 스캔 PDF 는 알리고 건너뜀). 입력 폴더 아래 폴더 구조가 분류 경로가 된다.
         --title <제목>           팩 이름(기본: id)
         --lang <코드>            글 언어(기본: ko)
         --version <문자열>       팩 버전(기본: 1)
         --description <설명>  --source <출처>  --license <라이선스>
         --shard-bytes <크기>     샤드 하나에 넣는 원문 크기(기본 700M; 팩 파일은 원문의 2~2.5배가 된다)
         --level <1-22>           zstd 압축 수준(기본 19)
         --max-chunk-chars <n>    `## ` 절이 이보다 길면 문단 경계에서 나눈다(기본 1200)
  info   <file.kbpack...>        메타와 통계를 보여준다.
  search <file.kbpack...> -q "<질문>" [-k 5]   앱과 같은 방식으로 검색해 결과를 보여준다.
  eval   <file.kbpack...> --tsv <질문\t문서키[,대안키]> [-k 3]   recall@1, recall@k 를 잰다.
  drugs-fetch  --dir <폴더> [--only pill,permit,easy,docs]   식약처 낱알식별·허가정보·e약은요를 받아 JSON 으로 저장한다(환경 변수 MFDS_API_KEY 필요).
               docs(허가정보 상세의 효능·용법·주의 문서, 1 GB 이상)는 --only 에 적을 때만 받는다.
  drugs-build  --dir <폴더> --out <file.drugpack> [--title <제목>] [--date <기준일>] [--with-docs true]   받은 JSON 으로 약 팩을 만든다.
               낱알식별에 없는 허가 품목도 이름·성분 검색용으로 넣는다. --with-docs true 면 허가 문서 설명서도 넣는다(수백 MB).
  drugs-search <file.drugpack> -q "<각인·제품명>" [-k 10]   앱과 같은 방식으로 약을 찾는다.
  drugs-images-fetch --dir <폴더> --out <사진 폴더> [--threads 4]   받아 둔 낱알식별 JSON 의 사진 주소에서 원본 사진을 받는다.
  drugs-images-build --dir <사진 폴더> --out <file.drugimg> [--max-px 0] [--quality 0.72] [--date <기준일>]   사진을 약 사진 팩으로 묶는다(기본 원본 그대로, --max-px N 이면 긴 변 N 으로 줄임).
  drugs-docs-build --dir <폴더> --out <file.drugdoc> [--date <기준일>]   받아 둔 e약은요·허가 문서를 일반·전문의약품 설명서 팩(내려받기용)으로 묶는다.
               팩 옆에 docs-manifest.json(format·version·file·bytes·sha256·count)도 쓴다.
  places-build --csv <file.csv> --kind <shelter|aed|water|hospital|other> --out <file.placepack>
               --name-col <열> --lat-col <열> --lon-col <열> [--address-col <열>] [--note-col <열,열>]
               [--encoding MS949] [--delimiter tab] [--append true] [--title <제목>] [--source <출처>] [--date <기준일>]
         좌표가 든 CSV 로 위치 팩을 만든다. --append true 로 여러 CSV 를 한 팩에 묶는다.
  places-fetch --dir <폴더> [--only aed,quake,temp,tsunami,water,civil-defense] [--reuse true] [--date <기준일>] [--rev <판>] [--title <제목>]
         재난안전데이터 공유플랫폼에서 AED·지진옥외대피소·이재민 임시주거시설·지진해일 대피장소·비상급수시설을 받아
         places-<기준일>.placepack 과 서버에 올릴 manifest.json 을 만든다.
         환경 변수 SAFETY_KEY_AED, SAFETY_KEY_QUAKE, SAFETY_KEY_TEMP, SAFETY_KEY_TSUNAMI, SAFETY_KEY_WATER 가 필요하다(없는 자료는 건너뜀).
         원본은 <폴더>/raw/ 에 남긴다. --reuse true 면 받아 둔 원본으로 팩만 다시 만든다(키마다 하루 호출 한도가 있다).
         <폴더>/raw/civil-defense.csv 가 있으면 행정안전부 전국민방위대피시설표준데이터도 넣는다.
  guide-build  [--dir tools/field_guide] [--out <file.fieldguide>] [--date <기준일>]
         field_guide 의 종 목록·검수 통과 사진을 도감 팩으로 묶고 옆에 manifest.json 을 쓴다(docs/FIELD_GUIDE.md).
  places-near  <file.placepack> [--lat <위도> --lon <경도>] [--kind <종류>] [-k 10]   팩 정보와 가까운 곳을 보여준다.
"""

fun main(args: Array<String>) {
    if (args.isEmpty() || args[0] in setOf("-h", "--help", "help")) {
        println(USAGE.trim())
        exitProcess(if (args.isEmpty()) 2 else 0)
    }
    val rest = args.drop(1)
    try {
        when (args[0]) {
            "build" -> build(Args(rest))
            "info" -> info(Args(rest))
            "search" -> search(Args(rest))
            "eval" -> eval(Args(rest))
            "drugs-fetch" -> drugsFetch(Args(rest))
            "drugs-build" -> drugsBuild(Args(rest))
            "drugs-search" -> drugsSearch(Args(rest))
            "drugs-images-fetch" -> drugsImagesFetch(Args(rest))
            "drugs-images-build" -> drugsImagesBuild(Args(rest))
            "drugs-docs-build" -> drugsDocsBuild(Args(rest))
            "places-build" -> placesBuild(Args(rest))
            "places-fetch" -> placesFetch(Args(rest))
            "places-near" -> placesNear(Args(rest))
            "guide-build" -> guideBuild(Args(rest))
            else -> { System.err.println("unknown command: ${args[0]}\n"); println(USAGE.trim()); exitProcess(2) }
        }
    } catch (e: UsageException) {
        System.err.println("error: ${e.message}\n")
        println(USAGE.trim())
        exitProcess(2)
    }
}

class UsageException(message: String) : RuntimeException(message)

/** `--key value` 옵션과 위치 인자를 나눈다. `-k` 처럼 짧은 이름도 같은 규칙이다. */
class Args(raw: List<String>) {
    val options = HashMap<String, String>()
    val positionals = ArrayList<String>()

    init {
        var i = 0
        while (i < raw.size) {
            val a = raw[i]
            if (a.startsWith("-") && a.length > 1 && !a[1].isDigit()) {
                val eq = a.indexOf('=')
                if (eq > 0) options[a.substring(0, eq)] = a.substring(eq + 1)
                else { options[a] = raw.getOrNull(i + 1) ?: throw UsageException("$a 뒤에 값이 없습니다"); i++ }
            } else positionals += a
            i++
        }
    }

    fun get(vararg names: String): String? = names.firstNotNullOfOrNull { options[it] }
    fun require(vararg names: String): String = get(*names) ?: throw UsageException("${names.first()} 가 필요합니다")
}

private fun parseSize(s: String): Long {
    val m = Regex("(\\d+)([kKmMgG]?)").matchEntire(s.trim()) ?: throw UsageException("크기 형식이 틀립니다: $s")
    val n = m.groupValues[1].toLong()
    return when (m.groupValues[2].lowercase()) { "k" -> n shl 10; "m" -> n shl 20; "g" -> n shl 30; else -> n }
}

private fun openRead(file: File): PackStore {
    val conn = BundledSQLiteDriver().open(PackFormat.readOnlyUri(file.absolutePath), SQLITE_OPEN_READONLY or SQLITE_OPEN_URI)
    return PackStore(conn, file.absolutePath, file.length())
}

private fun packFiles(a: Args): List<File> {
    val files = a.positionals.map(::File)
    if (files.isEmpty()) throw UsageException("팩 파일을 적어 주세요")
    files.firstOrNull { !it.isFile }?.let { throw UsageException("파일이 없습니다: $it") }
    return files
}

internal fun sha256(file: File): String {
    val md = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { ins ->
        val buf = ByteArray(1 shl 20)
        while (true) { val n = ins.read(buf); if (n < 0) break; md.update(buf, 0, n) }
    }
    return md.digest().joinToString("") { "%02x".format(it) }
}

private fun human(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "%.2f GB".format(bytes / (1024.0 * 1024 * 1024))
    bytes >= 1L shl 20 -> "%.1f MB".format(bytes / (1024.0 * 1024))
    bytes >= 1L shl 10 -> "%.0f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}

// ---------------------------------------------------------------- build

private class Shard(val index: Int, val file: File, val builder: PackBuilder, val conn: androidx.sqlite.SQLiteConnection) {
    var docs = 0L
    fun finish(): PackBuilder.Stats {
        val s = builder.finish()
        builder.close()
        conn.close()
        return s
    }
}

private fun build(a: Args) {
    val id = a.require("--id")
    if (!PackFormat.isValidId(id)) throw UsageException("--id 는 소문자·숫자·_·- 만 쓸 수 있습니다: $id")
    val outArg = a.require("--out")
    val stem = File(if (outArg.endsWith(".${PackFormat.EXTENSION}")) outArg.removeSuffix(".${PackFormat.EXTENSION}") else outArg).absoluteFile
    val meta = PackMeta(
        id = id,
        title = a.get("--title") ?: id,
        lang = a.get("--lang") ?: "ko",
        version = a.get("--version") ?: "1",
        description = a.get("--description", "--desc") ?: "",
        source = a.get("--source") ?: "",
        license = a.get("--license") ?: "",
    )
    val shardBytes = parseSize(a.get("--shard-bytes") ?: "700M")
    val level = (a.get("--level") ?: "19").toInt()
    val maxChunk = (a.get("--max-chunk-chars") ?: "1200").toInt()
    val inputs = a.positionals.map(::File)
    if (inputs.isEmpty()) throw UsageException("입력 파일이나 폴더를 적어 주세요")
    inputs.firstOrNull { !it.exists() }?.let { throw UsageException("입력이 없습니다: $it") }
    stem.parentFile?.mkdirs()

    val shards = ArrayList<Shard>()
    val stats = ArrayList<PackBuilder.Stats>()
    var current: Shard? = null
    var total = 0L
    val started = System.currentTimeMillis()
    fun open(): Shard {
        val idx = shards.size + 1
        val file = File("${stem.path}-$idx.${PackFormat.EXTENSION}")
        file.delete()
        val conn = BundledSQLiteDriver().open(file.absolutePath)
        val s = Shard(idx, file, PackBuilder(conn, meta.copy(shard = idx), level), conn)
        shards += s
        return s
    }
    for ((article, source) in Inputs.articles(inputs, maxChunk)) {
        val bytes = article.body.toByteArray(Charsets.UTF_8).size
        var s = current
        if (s == null || (s.docs > 0 && s.builder.rawSize + bytes > shardBytes)) {
            if (s != null) { println("  shard ${s.index} 마무리 중..."); stats += s.finish() }
            s = open()
            current = s
            println("shard ${s.index}: ${s.file.name}")
        }
        s.builder.add(article, source)
        s.docs++
        total++
        if (total % 1000 == 0L) println("  ${total} 문서, 원문 ${human(s.builder.rawSize)}")
    }
    val last = current ?: throw UsageException("입력에서 문서를 하나도 찾지 못했습니다")
    println("  shard ${last.index} 마무리 중...")
    stats += last.finish()

    // 샤드가 하나면 접미사 없는 이름으로 두고, 여럿이면 각 파일에 전체 수를 적는다.
    val files: List<File> = if (shards.size == 1) {
        val single = File("${stem.path}.${PackFormat.EXTENSION}")
        single.delete()
        if (!shards[0].file.renameTo(single)) throw IllegalStateException("rename failed: ${shards[0].file}")
        listOf(single)
    } else {
        shards.forEach { s ->
            val c = BundledSQLiteDriver().open(s.file.absolutePath)
            c.execSQL("UPDATE meta SET value='${shards.size}' WHERE key='${PackFormat.Meta.SHARD_COUNT}'")
            c.close()
        }
        shards.map { it.file }
    }

    val manifest = JSONObject()
        .put("format", PackFormat.VERSION)
        .put("id", meta.id).put("title", meta.title).put("lang", meta.lang).put("version", meta.version)
        .put("description", meta.description).put("source", meta.source).put("license", meta.license)
        .put("docs", stats.sumOf { it.docs }).put("chunks", stats.sumOf { it.chunks })
        .put("bytes", files.sumOf { it.length() })
        .put("files", JSONArray().also { arr ->
            files.forEachIndexed { i, f ->
                arr.put(JSONObject().put("name", f.name).put("bytes", f.length()).put("sha256", sha256(f)).put("shard", i + 1))
            }
        })
    val manifestFile = File("${stem.path}.json")
    manifestFile.writeText(manifest.toString(2) + "\n", Charsets.UTF_8)

    val secs = (System.currentTimeMillis() - started) / 1000.0
    println()
    println("완료: ${files.size} 파일, ${stats.sumOf { it.docs }} 문서, ${stats.sumOf { it.chunks }} 청크, 원문 ${human(stats.sumOf { it.rawBytes })} → 팩 ${human(files.sumOf { it.length() })} (%.1fs)".format(secs))
    files.forEach { println("  ${it.name}  ${human(it.length())}") }
    println("  ${manifestFile.name}  (내려받기용 매니페스트)")
}

// ---------------------------------------------------------------- info

private fun info(a: Args) {
    for (f in packFiles(a)) {
        val store = openRead(f)
        val i = store.info
        println("${f.name}  ${human(i.bytes)}")
        println("  id=${i.id} title=${i.title} lang=${i.lang} version=${i.version} created=${i.created} shard=${i.shard}/${i.shardCount}")
        println("  docs=${i.docCount} chunks=${i.chunkCount} avgLen=%.1f".format(i.avgLen))
        if (i.description.isNotEmpty()) println("  ${i.description}")
        if (i.source.isNotEmpty()) println("  source: ${i.source}")
        if (i.license.isNotEmpty()) println("  license: ${i.license}")
        store.close()
    }
}

// ---------------------------------------------------------------- search

private fun search(a: Args) {
    val q = a.require("-q", "--query")
    val k = (a.get("-k") ?: "5").toInt()
    val lib = PackLibrary().also { l -> l.replace(packFiles(a).map(::openRead)) }
    val t0 = System.nanoTime()
    val gated = lib.retrieve(q, k)
    val t1 = System.nanoTime()
    val all = lib.search(q, k)
    println("질문: $q   (대화용 ${gated.size}건 %.1fms)".format((t1 - t0) / 1e6))
    println("-- 대화 근거(관문 통과) --")
    gated.forEach { h -> println("  %.3f  %s > %s\n         %s".format(h.score, h.chunk.article.title, h.chunk.heading, h.chunk.text.replace('\n', ' ').take(160))) }
    println("-- 점수순(관문 없음) --")
    all.forEach { h -> println("  %.3f  %s > %s".format(h.score, h.chunk.article.title, h.chunk.heading)) }
    lib.close()
}

// ---------------------------------------------------------------- eval

private fun eval(a: Args) {
    val tsv = File(a.require("--tsv"))
    val k = (a.get("-k") ?: "3").toInt()
    val stores = packFiles(a).map(::openRead)
    val lib = PackLibrary().also { it.replace(stores) }
    val keyOf = HashMap<String, String>()
    fun key(articleId: String): String = keyOf.getOrPut(articleId) {
        val (pid, shard, doc) = PackFormat.parseArticleId(articleId) ?: return@getOrPut articleId
        stores.firstOrNull { it.info.id == pid && it.info.shard == shard }?.docKey(doc) ?: articleId
    }
    var n = 0; var at1 = 0; var atK = 0; var empty = 0
    val misses = ArrayList<String>()
    tsv.readLines(Charsets.UTF_8).filter { it.isNotBlank() && !it.startsWith("#") }.forEach { line ->
        val p = line.split('\t')
        if (p.size < 2) return@forEach
        val q = p[0].trim()
        val expected = p[1].split(',').map { it.trim() }.toSet()
        val got = lib.retrieve(q, k).map { key(it.chunk.article.id) }
        n++
        if (got.isEmpty()) empty++
        if (got.firstOrNull() in expected) at1++
        if (got.any { it in expected }) atK++ else misses += "$q → ${got.ifEmpty { listOf("(없음)") }} (기대 $expected)"
    }
    println("질문 $n 개: recall@1=%.3f recall@$k=%.3f 빈 결과 $empty".format(at1.toDouble() / n, atK.toDouble() / n))
    misses.forEach { println("  miss: $it") }
    lib.close()
}
