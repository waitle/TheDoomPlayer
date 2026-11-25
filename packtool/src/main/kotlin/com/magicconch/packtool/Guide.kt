package com.magicconch.packtool

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.magicconch.survival.kb.guide.FieldGuideBuilder
import com.magicconch.survival.kb.guide.FieldGuideFormat
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

private const val GUIDE_SOURCE = "iNaturalist · Wikimedia Commons (CC0 / CC BY / CC BY-SA), 국명·위험도: tools/field_guide"
private val GUIDE_CATS = listOf(
    FieldGuideFormat.Cat.MUSHROOM, FieldGuideFormat.Cat.PLANT_EDIBLE, FieldGuideFormat.Cat.PLANT_TOXIC,
    FieldGuideFormat.Cat.SNAKE, FieldGuideFormat.Cat.HAZARD,
)

/**
 * tools/field_guide 의 species_full.json(종 목록)과 photos/credits.json(검수 통과 사진·출처)을 도감 팩(.fieldguide)으로 묶고,
 * 옆에 서버에 올릴 manifest.json 을 쓴다. 규격은 docs/FIELD_GUIDE.md.
 * --vectors 폴더(기본 tools/field_guide/.cache/embed)에 vision_export.py 가 만든 vectors.json·vectors.bin 이 있으면 사진 검색 벡터도 넣는다.
 */
fun guideBuild(a: Args) {
    val dir = File(a.get("--dir") ?: "tools/field_guide")
    val date = a.get("--date") ?: LocalDate.now().toString()
    val out = File(a.get("--out") ?: "dist/fieldguide-$date.${FieldGuideFormat.EXTENSION}").absoluteFile
    val data = JSONObject(File(dir, "species_full.json").readText(Charsets.UTF_8))
    val credits = JSONObject(File(dir, "photos/credits.json").readText(Charsets.UTF_8))
    val vecDir = File(a.get("--vectors") ?: File(dir, ".cache/embed").path)
    var vectors = 0
    out.parentFile?.mkdirs()
    out.delete()
    var badImages = 0
    val conn = BundledSQLiteDriver().open(out.path)
    val (species, photos) = try {
        FieldGuideBuilder(conn, GUIDE_SOURCE, date, 500).use { b ->
            for (cat in GUIDE_CATS) {
                val list = data.getJSONArray(cat)
                for (i in 0 until list.length()) {
                    val e = list.getJSONObject(i)
                    val key = "$cat/${e.getString("id")}"
                    b.addSpecies(key, cat, e.optString("ko"), e.getString("sci"), e.getString("danger"), e.optString("group"), e.optString("note"), i)
                    val c = credits.optJSONObject(key) ?: continue
                    val ps = c.getJSONArray("photos")
                    var idx = 0
                    for (j in 0 until ps.length()) {
                        val p = ps.getJSONObject(j)
                        val bytes = File(dir, "photos/" + p.getString("file")).takeIf { it.isFile }?.readBytes()
                        if (bytes == null || !isImage(bytes)) { badImages++; continue }
                        b.addPhoto(key, idx++, bytes, p.getString("license"), p.optString("attribution"), p.optString("observation"))
                    }
                }
            }
            // 매듭은 사진 없이 이름·쓰임만(영어 이름을 sci 칸에 둔다).
            val knots = data.getJSONArray(FieldGuideFormat.Cat.KNOT)
            for (i in 0 until knots.length()) {
                val k = knots.getJSONObject(i)
                b.addSpecies("knot/${k.getString("id")}", FieldGuideFormat.Cat.KNOT, k.optString("ko"), k.optString("en"), "", "", k.optString("use"), i)
            }
            vectors = addVectors(b, vecDir)
            b.finish()
        }
    } finally {
        conn.close()
    }
    val manifest = JSONObject()
        .put("format", FieldGuideFormat.VERSION)
        .put("version", date)
        .put("file", out.name)
        .put("bytes", out.length())
        .put("sha256", sha256(out))
        .put("count", species)
        .put("photos", photos)
    val manifestFile = File(out.parentFile, "manifest.json")
    manifestFile.writeText(manifest.toString(2) + "\n", Charsets.UTF_8)
    println("종 $species, 사진 $photos 장, 사진 검색 벡터 $vectors, 읽지 못한 사진 $badImages, 파일 ${out.length()} bytes → $out\n  ${manifestFile.name} → $manifestFile")
}

/** vectors.json 의 rows 순서대로 vectors.bin 에서 dim 개씩 읽어 넣는다. 파일이 없으면 0. */
private fun addVectors(b: FieldGuideBuilder, vecDir: File): Int {
    val index = File(vecDir, "vectors.json")
    val bin = File(vecDir, "vectors.bin")
    if (!index.isFile || !bin.isFile) return 0
    val j = JSONObject(index.readText(Charsets.UTF_8))
    val dim = j.getInt("dim")
    val rows = j.getJSONArray("rows")
    val buf = java.nio.ByteBuffer.wrap(bin.readBytes()).order(java.nio.ByteOrder.LITTLE_ENDIAN)
    require(buf.remaining() == rows.length() * dim * 4) { "vectors.bin size does not match vectors.json" }
    b.setEmbedding(j.getString("model"), dim)
    for (i in 0 until rows.length()) {
        val r = rows.getJSONObject(i)
        b.addVector(r.getString("key"), r.getString("kind"), r.getInt("idx"), FloatArray(dim) { buf.getFloat() })
    }
    return rows.length()
}

private fun isImage(b: ByteArray): Boolean = b.size > 8 && (
    (b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte()) ||
        (b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte() && b[3] == 'G'.code.toByte())
    )
