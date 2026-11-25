package com.magicconch.packtool

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.magicconch.survival.kb.drug.DrugDocBuilder
import com.magicconch.survival.kb.drug.DrugDocFormat
import com.magicconch.survival.kb.drug.DrugLeaflet
import com.magicconch.survival.kb.drug.DrugPackBuilder
import com.magicconch.survival.kb.drug.DrugRecord
import com.magicconch.survival.kb.drug.DrugStore
import com.magicconch.survival.kb.drug.DrugText
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.net.URLEncoder
import java.time.LocalDate

private const val PILL_URL = "https://apis.data.go.kr/1471000/MdcinGrnIdntfcInfoService03/getMdcinGrnIdntfcInfoList03"
private const val PERMIT_URL = "https://apis.data.go.kr/1471000/DrugPrdtPrmsnInfoService08/getDrugPrdtPrmsnInq08"
private const val EASY_URL = "https://apis.data.go.kr/1471000/DrbEasyDrugInfoService/getDrbEasyDrugList"
/** 허가정보 상세. 목록과 같은 품목마다 효능효과(EE)·용법용량(UD)·사용상의주의사항(NB) 문서 XML 이 붙어 온다. */
private const val PERMIT_DOCS_URL = "https://apis.data.go.kr/1471000/DrugPrdtPrmsnInfoService08/getDrugPrdtPrmsnDtlInq08"
private const val PILL_FILE = "pill_all.json"
private const val PERMIT_FILE = "permit_all.json"
private const val EASY_FILE = "easy_all.json"
/** 한 줄에 품목 하나인 JSON Lines. 전체가 1 GB 를 넘어 한 배열로 들고 있지 않는다. */
private const val PERMIT_DOCS_FILE = "permit_docs.jsonl"
private const val PAGE_ROWS = 100
private const val SOURCE = "식품의약품안전처 의약품 낱알식별 정보·의약품 제품 허가정보·의약품개요정보(e약은요) (공공데이터포털)"
private const val DOCS_SOURCE = "식품의약품안전처 의약품개요정보(e약은요)·의약품 제품 허가정보 상세(공공데이터포털)"

/** 허가정보 상세에서 설명서 문서로 쓰는 칸. 효능효과·용법용량·사용상의주의사항 순이다. */
private val PERMIT_DOC_FIELDS = listOf("EE_DOC_DATA", "UD_DOC_DATA", "NB_DOC_DATA")

/**
 * 공공데이터포털에서 낱알식별·허가정보·e약은요를 전부 받아 폴더에 JSON 으로 저장한다. 키는 환경 변수로만 받는다.
 * `--only pill,permit,easy,docs` 로 일부만 다시 받을 수 있다(나머지 파일은 그대로 둔다).
 * docs(허가정보 상세의 효능·용법·주의 문서, 1 GB 이상)는 크고 오래 걸려 `--only` 에 적을 때만 받는다.
 */
fun drugsFetch(a: Args) {
    val key = System.getenv("MFDS_API_KEY")?.takeIf { it.isNotBlank() } ?: throw UsageException("환경 변수 MFDS_API_KEY 가 필요합니다")
    val dir = File(a.require("--dir")).also { it.mkdirs() }
    val only = a.get("--only")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()
    only?.minus(setOf("pill", "permit", "easy", "docs"))?.takeIf { it.isNotEmpty() }?.let { throw UsageException("--only 에 모르는 값: $it") }
    fun want(name: String) = only == null || name in only
    if (want("pill")) File(dir, PILL_FILE).writeText(fetchAll(PILL_URL, key, "낱알식별").toString(), Charsets.UTF_8)
    if (want("permit")) File(dir, PERMIT_FILE).writeText(fetchAll(PERMIT_URL, key, "허가정보").toString(), Charsets.UTF_8)
    if (want("easy")) File(dir, EASY_FILE).writeText(fetchAll(EASY_URL, key, "e약은요").toString(), Charsets.UTF_8)
    if (only != null && "docs" in only) fetchPermitDocs(key, File(dir, PERMIT_DOCS_FILE))
}

/** 허가정보 상세를 쪽마다 받아 품목기준코드와 EE/UD/NB 문서만 한 줄씩 바로 쓴다. 다 받은 뒤에야 원래 이름으로 바꾼다. */
private fun fetchPermitDocs(key: String, out: File) {
    val part = File(out.path + ".part")
    var n = 0
    part.bufferedWriter(Charsets.UTF_8).use { w ->
        var page = 1
        while (true) {
            val body = fetchPage(PERMIT_DOCS_URL, key, page)
            val items = itemsOf(body)
            for (it in items) {
                w.write(permitDocsOnly(it).toString())
                w.newLine()
                n++
            }
            val total = body.getInt("totalCount")
            if (page % 20 == 0 || n >= total || items.isEmpty()) println("허가 문서 $n / $total")
            if (n >= total || items.isEmpty()) {
                check(n == total) { "허가 문서: 받은 건수($n)가 전체($total)와 다릅니다" }
                break
            }
            page++
        }
    }
    out.delete()
    check(part.renameTo(out)) { "이름을 바꾸지 못했습니다: $part" }
}

/** 상세 응답은 줄마다 수십 KB 라, 품목기준코드와 설명서 문서 칸만 남겨 저장한다. */
private fun permitDocsOnly(o: JSONObject): JSONObject = JSONObject().apply {
    put("ITEM_SEQ", o.text("ITEM_SEQ"))
    for (f in PERMIT_DOC_FIELDS) if (o.has(f) && !o.isNull(f)) put(f, o.optString(f))
}

/** e약은요 응답처럼 items 가 배열이 아니라 `{"item": [...]}` 이거나 한 건이면 객체 하나일 때도 같은 목록으로 읽는다. */
internal fun itemsOf(body: JSONObject): List<JSONObject> {
    val raw = body.opt("items")
    val inner = (raw as? JSONObject)?.opt("item") ?: raw
    return when (inner) {
        is JSONArray -> (0 until inner.length()).mapNotNull { inner.optJSONObject(it) }
        is JSONObject -> listOf(inner)
        else -> emptyList()
    }
}

private fun fetchAll(base: String, key: String, label: String, keep: (JSONObject) -> JSONObject = { it }): JSONArray {
    val all = JSONArray()
    var page = 1
    while (true) {
        val body = fetchPage(base, key, page)
        val items = itemsOf(body)
        for (it in items) all.put(keep(it))
        val total = body.getInt("totalCount")
        println("$label ${all.length()} / $total")
        if (all.length() >= total || items.isEmpty()) {
            check(all.length() == total) { "$label: 받은 건수(${all.length()})가 전체($total)와 다릅니다" }
            return all
        }
        page++
    }
}

private fun fetchPage(base: String, key: String, page: Int): JSONObject {
    val url = "$base?serviceKey=${URLEncoder.encode(key, "UTF-8")}&type=json&pageNo=$page&numOfRows=$PAGE_ROWS"
    var failure = ""
    repeat(4) { attempt ->
        try {
            val text = URI(url).toURL().openConnection().run {
                connectTimeout = 30_000
                readTimeout = 60_000
                getInputStream().use { it.readBytes().toString(Charsets.UTF_8) }
            }
            return JSONObject(text).getJSONObject("body")
        } catch (e: Exception) {
            // 예외 메시지에는 키가 든 주소가 들어갈 수 있어 종류만 남긴다.
            failure = e.javaClass.simpleName
            Thread.sleep(2_000L * (attempt + 1))
        }
    }
    throw IllegalStateException("page $page 받기 실패: $failure")
}

internal fun JSONObject.text(name: String): String = optString(name, "").takeUnless { isNull(name) }.orEmpty().trim().replace(Regex("\\s+"), " ")

private fun JSONObject.size(): String =
    listOf("LENG_LONG", "LENG_SHORT", "THICK").map { text(it).ifEmpty { "-" } }.takeUnless { p -> p.all { it == "-" } }?.joinToString(" × ").orEmpty()

private fun readArray(file: File): JSONArray {
    if (!file.isFile) throw UsageException("파일이 없습니다: $file")
    return JSONArray(file.readText(Charsets.UTF_8))
}

/** e약은요 한 줄을 설명서로 바꾼다. 경고(atpnWarn)는 주의사항 앞에 둔다. 남는 글이 없으면 null. */
internal fun easyLeaflet(o: JSONObject): DrugLeaflet? {
    fun f(name: String) = DrugText.clean(if (o.isNull(name)) null else o.optString(name))
    val precautions = listOfNotNull(f("atpnWarnQesitm"), f("atpnQesitm")).joinToString("\n\n").ifEmpty { null }
    return DrugLeaflet(
        efficacy = f("efcyQesitm"),
        usage = f("useMethodQesitm"),
        precautions = precautions,
        interactions = f("intrcQesitm"),
        sideEffects = f("seQesitm"),
        storage = f("depositMethodQesitm"),
        source = DrugLeaflet.EASY,
    ).takeUnless { it.isEmpty }
}

private val NB_INTERACTIONS = Regex("상호\\s*작용")
private val NB_SIDE_EFFECTS = Regex("이상\\s*반응|부작용")
private val NB_STORAGE = Regex("보관|취급")

/**
 * 허가정보 상세 한 줄의 EE/UD/NB 문서를 설명서로 바꾼다.
 * 사용상의주의사항(NB)은 조항 제목을 보고 상호작용·이상반응·보관 조항을 각 칸으로 옮기고, 나머지는 주의사항에 둔다.
 */
internal fun permitLeaflet(o: JSONObject): DrugLeaflet? {
    fun doc(f: String) = if (o.isNull(f)) null else o.optString(f)
    val nb = DrugText.permitArticles(doc("NB_DOC_DATA"))
    fun pick(r: Regex) = nb.filter { a -> a.title?.let(r::containsMatchIn) == true }
    val interactions = pick(NB_INTERACTIONS)
    val sideEffects = pick(NB_SIDE_EFFECTS) - interactions.toSet()
    val storage = pick(NB_STORAGE) - (interactions + sideEffects).toSet()
    val rest = nb - (interactions + sideEffects + storage).toSet()
    return DrugLeaflet(
        efficacy = DrugText.permitDoc(doc("EE_DOC_DATA")),
        usage = DrugText.permitDoc(doc("UD_DOC_DATA")),
        precautions = DrugText.join(rest),
        interactions = DrugText.join(interactions),
        sideEffects = DrugText.join(sideEffects),
        storage = DrugText.join(storage),
        source = DrugLeaflet.PERMIT,
    ).takeUnless { it.isEmpty }
}

private fun readLeaflets(file: File, parse: (JSONObject) -> DrugLeaflet?, seqField: String): Map<String, DrugLeaflet> {
    if (!file.isFile) return emptyMap()
    val out = HashMap<String, DrugLeaflet>()
    fun take(o: JSONObject) {
        val seq = o.text(seqField)
        if (seq.isNotEmpty()) parse(o)?.let { out.putIfAbsent(seq, it) }
    }
    if (file.name.endsWith(".jsonl")) {
        file.bufferedReader(Charsets.UTF_8).useLines { lines -> lines.filter { it.isNotBlank() }.forEach { take(JSONObject(it)) } }
    } else {
        val arr = readArray(file)
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let(::take)
    }
    return out
}

/** 받아 둔 JSON 을 품목기준코드로 합쳐 .drugpack 을 만든다. 사진 주소는 재배포 권리가 확인되지 않아 넣지 않는다. */
fun drugsBuild(a: Args) {
    val dir = File(a.require("--dir"))
    val out = File(a.require("--out")).absoluteFile
    out.parentFile?.mkdirs()
    out.delete()
    val permits = HashMap<String, JSONObject>()
    readArray(File(dir, PERMIT_FILE)).let { arr -> for (i in 0 until arr.length()) arr.getJSONObject(i).let { permits[it.text("ITEM_SEQ")] = it } }
    val pills = readArray(File(dir, PILL_FILE))
    // e약은요(쉬운 말, 주로 일반의약품)를 먼저 쓰고, 없을 때만 허가정보 문서로 채운다. 둘 다 없는 폴더면 설명서 없이 만든다.
    // 허가 문서는 4만 품목에 풀면 900 MB(압축해도 270 MB)라 앱에 넣는 팩에는 빼고, --with-docs true 일 때만 넣는다.
    val easy = readLeaflets(File(dir, EASY_FILE), ::easyLeaflet, "itemSeq")
    val docs = if (a.get("--with-docs") == "true") readLeaflets(File(dir, PERMIT_DOCS_FILE), ::permitLeaflet, "ITEM_SEQ") else emptyMap()
    println("설명서: e약은요 ${easy.size}, 허가 문서 ${docs.size}")
    val date = a.get("--date") ?: LocalDate.now().toString()
    val conn = BundledSQLiteDriver().open(out.path)
    var matched = 0
    var leaflets = 0
    var extra = 0
    val count = try {
        DrugPackBuilder(conn, a.get("--title") ?: "의약품 정보", SOURCE, date).use { b ->
            for (i in 0 until pills.length()) {
                val p = pills.getJSONObject(i)
                val permit = permits[p.text("ITEM_SEQ")]
                if (permit != null) matched++
                b.add(
                    DrugRecord(
                        itemSeq = p.text("ITEM_SEQ"),
                        name = p.text("ITEM_NAME"),
                        engName = p.text("ITEM_ENG_NAME"),
                        maker = p.text("ENTP_NAME"),
                        ingredient = permit?.text("ITEM_INGR_NAME").orEmpty(),
                        rx = p.text("ETC_OTC_NAME"),
                        status = permit?.text("CANCEL_NAME").orEmpty(),
                        form = p.text("FORM_CODE_NAME"),
                        shape = p.text("DRUG_SHAPE"),
                        colors = (p.text("COLOR_CLASS1").split(',') + p.text("COLOR_CLASS2").split(',')).map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
                        chart = p.text("CHART"),
                        className = p.text("CLASS_NAME"),
                        printFront = p.text("PRINT_FRONT").removeSuffix("-").trim(),
                        printBack = p.text("PRINT_BACK").removeSuffix("-").trim(),
                        size = p.size(),
                        leaflet = easy[p.text("ITEM_SEQ")] ?: docs[p.text("ITEM_SEQ")],
                    ),
                )
            }
            // 낱알식별에 없는 허가 품목(시럽·연고·주사·파스와 사진이 없는 정제 등)은 각인·모양 없이 이름·성분 검색용으로 넣는다.
            val pillSeqs = (0 until pills.length()).mapTo(HashSet()) { pills.getJSONObject(it).text("ITEM_SEQ") }
            for ((seq, permit) in permits.toSortedMap()) {
                if (seq.isEmpty() || seq in pillSeqs) continue
                val added = b.add(
                    DrugRecord(
                        itemSeq = seq,
                        name = permit.text("ITEM_NAME"),
                        engName = permit.text("ITEM_ENG_NAME"),
                        maker = permit.text("ENTP_NAME"),
                        ingredient = permit.text("ITEM_INGR_NAME"),
                        rx = permit.text("SPCLTY_PBLC"),
                        status = permit.text("CANCEL_NAME"),
                        className = permit.text("PRDUCT_TYPE").replace(PRODUCT_CODE, "").trim(),
                        leaflet = easy[seq] ?: docs[seq],
                    ),
                )
                if (added) extra++
            }
            leaflets = b.leafletCount
            b.finish()
        }
    } finally {
        conn.close()
    }
    println("낱알 줄 ${pills.length()}, 허가정보 결합 $matched, 낱알 외 허가 품목 $extra, 팩에 넣음 $count, 설명서 $leaflets 품목, 파일 ${out.length()} bytes → $out")
}

/** 허가정보 분류 앞의 코드. `[01140]해열.진통.소염제` 에서 `[01140]` 이다. 낱알식별 분류에는 없다. */
private val PRODUCT_CODE = Regex("^\\[[0-9A-Za-z]+]")

fun drugsSearch(a: Args) {
    val file = File(a.positionals.singleOrNull() ?: throw UsageException("팩 파일 하나를 적어 주세요"))
    val conn = BundledSQLiteDriver().open(file.path)
    DrugStore(conn).use { store ->
        val hits = store.search(a.require("-q"), limit = a.get("-k")?.toIntOrNull() ?: 10)
        println("${store.info.title} (${store.info.count}건, ${store.info.dataDate}): ${hits.size}건")
        for (h in hits) println("[${h.match}] ${h.drug.printFront}/${h.drug.printBack} ${h.drug.name} · ${h.drug.maker} · ${h.drug.ingredient} · ${h.drug.rx} · ${h.drug.status}")
        // 첫 결과의 설명서를 칸마다 앞부분만 보여 준다. 팩에 설명서가 제대로 들어갔는지 눈으로 확인하는 용도다.
        hits.firstOrNull()?.let { store.leaflet(it.drug.itemSeq) }?.let { l ->
            println("설명서(${l.source}) — ${hits.first().drug.name}")
            listOf("효능" to l.efficacy, "용법" to l.usage, "주의" to l.precautions, "상호작용" to l.interactions, "부작용" to l.sideEffects, "보관" to l.storage)
                .forEach { (k, v) -> if (v != null) println("  $k: ${v.replace('\n', '⏎').take(160)}") }
        }
    }
}

private const val IMAGE_SOURCE = "식품의약품안전처 의약품 낱알식별 정보 (공공데이터포털) 약 사진"

/** 낱알식별 JSON 의 ITEM_IMAGE 주소에서 원본 사진을 받아 `<품목기준코드>.<확장자>` 로 저장한다. 이미 받은 것은 건너뛴다. */
fun drugsImagesFetch(a: Args) {
    val dir = File(a.require("--dir"))
    val out = File(a.require("--out")).also { it.mkdirs() }
    val pills = readArray(File(dir, PILL_FILE))
    val jobs = (0 until pills.length()).map { pills.getJSONObject(it) }
        .mapNotNull { p -> p.text("ITEM_IMAGE").takeIf { it.startsWith("http") }?.let { p.text("ITEM_SEQ") to it } }
        .distinctBy { it.first }
    val done = java.util.concurrent.atomic.AtomicInteger()
    val failed = java.util.concurrent.atomic.AtomicInteger()
    val pool = java.util.concurrent.Executors.newFixedThreadPool(a.get("--threads")?.toIntOrNull() ?: 4)
    for ((seq, url) in jobs) pool.execute {
        // 식약처 주소(…/itemImageDownload/<번호>)에는 확장자가 없다. 마지막 경로 조각에서만 찾아야 도메인의 점을 확장자로 오인하지 않는다.
        val ext = url.substringBefore('?').substringAfterLast('/').substringAfterLast('.', "jpg").lowercase()
            .takeIf { it in setOf("jpg", "jpeg", "png", "gif", "bmp") } ?: "jpg"
        val file = File(out, "$seq.$ext")
        if (!file.isFile) {
            val ok = (0 until 3).any { n ->
                runCatching {
                    val bytes = URI(url).toURL().openConnection().run { connectTimeout = 20_000; readTimeout = 30_000; getInputStream().use { it.readBytes() } }
                    file.writeBytes(bytes)
                }.isSuccess.also { if (!it) Thread.sleep(1_000L * (n + 1)) }
            }
            if (!ok) failed.incrementAndGet()
        }
        val n = done.incrementAndGet()
        if (n % 500 == 0) println("사진 $n / ${jobs.size}")
    }
    pool.shutdown()
    pool.awaitTermination(24, java.util.concurrent.TimeUnit.HOURS)
    println("사진 대상 ${jobs.size}, 실패 ${failed.get()} → $out")
}

/**
 * 폴더의 `<품목기준코드>.<jpg|png|gif|bmp>` 를 .drugimg 로 묶는다. 기본은 원본 파일을 손대지 않고 그대로 넣는다(`max_px` = 0).
 * `--max-px N` 을 주면 긴 변 N 으로 줄여 JPEG 로 다시 부호화한다.
 */
fun drugsImagesBuild(a: Args) {
    val dir = File(a.require("--dir"))
    val out = File(a.require("--out")).absoluteFile
    val maxPx = a.get("--max-px")?.toIntOrNull() ?: 0
    val quality = a.get("--quality")?.toFloatOrNull() ?: 0.72f
    out.parentFile?.mkdirs()
    out.delete()
    val conn = BundledSQLiteDriver().open(out.path)
    var skipped = 0
    val count = try {
        com.magicconch.survival.kb.drug.DrugImageBuilder(conn, IMAGE_SOURCE, a.get("--date") ?: LocalDate.now().toString(), maxPx).use { b ->
            for (f in dir.listFiles().orEmpty().sortedBy { it.name }) {
                val bytes = when {
                    !f.isFile -> null
                    maxPx <= 0 -> originalImage(f)
                    else -> encodeThumb(f, maxPx, quality)
                }
                if (bytes == null) { skipped++; continue }
                b.add(f.nameWithoutExtension, bytes)
            }
            b.finish()
        }
    } finally {
        conn.close()
    }
    println("사진 $count 장, 건너뜀 $skipped, 파일 ${out.length()} bytes → $out")
}

/** 원본을 그대로 쓴다. 식약처 서버는 사진이 없을 때 오류 HTML 을 200 으로 주므로, 이미지로 읽히는 파일만 받는다. */
private fun originalImage(f: File): ByteArray? {
    val readable = runCatching {
        javax.imageio.ImageIO.createImageInputStream(f).use { iis ->
            val r = javax.imageio.ImageIO.getImageReaders(iis).asSequence().firstOrNull() ?: return@use false
            try { r.input = iis; r.getWidth(0) > 0 && r.getHeight(0) > 0 } finally { r.dispose() }
        }
    }.getOrDefault(false)
    return if (readable) f.readBytes() else null
}

private fun encodeThumb(f: File, maxPx: Int, quality: Float): ByteArray? {
    val src = runCatching { javax.imageio.ImageIO.read(f) }.getOrNull() ?: return null
    val scale = minOf(1.0, maxPx.toDouble() / maxOf(src.width, src.height))
    val w = maxOf(1, (src.width * scale).toInt())
    val h = maxOf(1, (src.height * scale).toInt())
    val img = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB)
    img.createGraphics().apply {
        setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        color = java.awt.Color.WHITE
        fillRect(0, 0, w, h)
        drawImage(src, 0, 0, w, h, null)
        dispose()
    }
    val writer = javax.imageio.ImageIO.getImageWritersByFormatName("jpeg").next()
    val bos = java.io.ByteArrayOutputStream()
    javax.imageio.ImageIO.createImageOutputStream(bos).use { ios ->
        writer.output = ios
        val p = writer.defaultWriteParam.apply { compressionMode = javax.imageio.ImageWriteParam.MODE_EXPLICIT; compressionQuality = quality }
        writer.write(null, javax.imageio.IIOImage(img, null, null), p)
    }
    writer.dispose()
    return bos.toByteArray()
}

/**
 * 받아 둔 e약은요(easy_all.json)와 허가 문서(permit_docs.jsonl)를 내려받기용 설명서 팩(.drugdoc)으로 묶고, 옆에 docs-manifest.json 을 쓴다.
 * 일반의약품·전문의약품 설명서를 모두 담는다. 앱은 앱에 든 설명서가 없는 품목을 이 팩에서 찾는다. 규격은 docs/DRUG_IMAGES.md.
 */
fun drugsDocsBuild(a: Args) {
    val dir = File(a.require("--dir"))
    val out = File(a.require("--out")).absoluteFile
    val date = a.get("--date") ?: LocalDate.now().toString()
    out.parentFile?.mkdirs()
    out.delete()
    // 일반의약품(e약은요, 쉬운 말)과 전문의약품까지 담은 허가 문서를 한 팩에 넣는다. 같은 품목은 e약은요를 쓴다.
    val easy = readLeaflets(File(dir, EASY_FILE), ::easyLeaflet, "itemSeq")
    val permit = readLeaflets(File(dir, PERMIT_DOCS_FILE), ::permitLeaflet, "ITEM_SEQ")
    val docs = permit + easy
    println("e약은요 ${easy.size}, 허가 문서 ${permit.size}, 합친 품목 ${docs.size}, 사전 학습과 압축 중…")
    val conn = BundledSQLiteDriver().open(out.path)
    val count = try {
        DrugDocBuilder(conn, DOCS_SOURCE, date).use { b ->
            for ((seq, l) in docs.toSortedMap()) if (seq.isNotEmpty()) b.add(seq, l)
            b.finish()
        }
    } finally {
        conn.close()
    }
    val manifest = JSONObject()
        .put("format", DrugDocFormat.VERSION)
        .put("version", date)
        .put("file", out.name)
        .put("bytes", out.length())
        .put("sha256", sha256(out))
        .put("count", count)
    val manifestFile = File(out.parentFile, "docs-manifest.json")
    manifestFile.writeText(manifest.toString(2) + "\n", Charsets.UTF_8)
    println("설명서 $count 품목, 파일 ${out.length()} bytes → $out\n  ${manifestFile.name} → $manifestFile")
}
