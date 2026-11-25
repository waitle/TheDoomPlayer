package com.magicconch.packtool

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.driver.bundled.SQLITE_OPEN_READONLY
import androidx.sqlite.driver.bundled.SQLITE_OPEN_URI
import com.magicconch.survival.kb.pack.PackFormat
import com.magicconch.survival.kb.place.Csv
import com.magicconch.survival.kb.place.PlaceFormat
import com.magicconch.survival.kb.place.PlacePackBuilder
import com.magicconch.survival.kb.place.PlaceRecord
import com.magicconch.survival.kb.place.PlaceStore
import java.io.File
import java.nio.charset.Charset
import java.time.LocalDate

/**
 * 좌표가 든 CSV 한 개를 위치 팩(.placepack)에 넣는다. 공공 데이터마다 열 이름이 달라 이름·위도·경도 열을 직접 지정한다.
 * 같은 --out 에 --append 로 여러 번 돌리면 대피소·AED·급수 시설을 한 팩으로 묶을 수 있다.
 */
fun placesBuild(a: Args) {
    val csv = File(a.require("--csv"))
    if (!csv.isFile) throw UsageException("파일이 없습니다: $csv")
    val kind = a.require("--kind")
    if (kind !in PlaceFormat.KINDS) throw UsageException("--kind 는 ${PlaceFormat.KINDS.joinToString("|")} 중 하나여야 합니다: $kind")
    val out = File(a.require("--out")).absoluteFile
    val append = a.get("--append")?.lowercase() in setOf("true", "1", "yes")
    val charset = runCatching { Charset.forName(a.get("--encoding") ?: "UTF-8") }.getOrElse { throw UsageException("모르는 인코딩입니다: ${a.get("--encoding")}") }
    val delimiter = (a.get("--delimiter") ?: ",").let { if (it == "tab" || it == "\\t") '\t' else it.first() }

    val rows = Csv.parse(csv.readText(charset), delimiter)
    if (rows.size < 2) throw UsageException("CSV 에 자료 줄이 없습니다: $csv")
    val header = rows.first().map { it.trim() }
    fun col(option: String, required: Boolean): Int? {
        val name = a.get(option) ?: if (required) throw UsageException("$option 가 필요합니다. 열: ${header.joinToString(", ")}") else return null
        val i = header.indexOf(name.trim())
        if (i < 0) throw UsageException("$option \"$name\" 열이 없습니다. 열: ${header.joinToString(", ")}")
        return i
    }
    val nameCol = col("--name-col", true)!!
    val latCol = col("--lat-col", true)!!
    val lonCol = col("--lon-col", true)!!
    val addrCol = col("--address-col", false)
    val noteCols = a.get("--note-col")?.split(',')?.map { n ->
        header.indexOf(n.trim()).also { if (it < 0) throw UsageException("--note-col \"$n\" 열이 없습니다. 열: ${header.joinToString(", ")}") }
    }.orEmpty()

    if (append && !out.isFile) throw UsageException("--append 인데 팩이 없습니다: $out")
    if (!append) { out.parentFile?.mkdirs(); out.delete() }
    val conn = BundledSQLiteDriver().open(out.path)
    var added = 0
    var skipped = 0
    val total = try {
        PlacePackBuilder(conn, a.get("--title") ?: "대피소·AED·급수 위치", a.get("--source").orEmpty(), a.get("--date") ?: LocalDate.now().toString(), append).use { b ->
            for (r in rows.drop(1)) {
                fun cell(i: Int?) = i?.let { r.getOrNull(it) }.orEmpty().trim()
                val lat = cell(latCol).toDoubleOrNull()
                val lon = cell(lonCol).toDoubleOrNull()
                val note = noteCols.mapNotNull { i -> cell(i).takeIf { it.isNotEmpty() }?.let { "${header[i]}: $it" } }.joinToString(" · ")
                if (lat != null && lon != null && b.add(PlaceRecord(kind, cell(nameCol), lat, lon, cell(addrCol), note))) added++ else skipped++
            }
            b.finish()
        }
    } finally {
        conn.close()
    }
    println("줄 ${rows.size - 1}, 넣음 $added, 건너뜀(좌표 없음·중복) $skipped, 팩 전체 $total 곳, 파일 ${out.length()} bytes → $out")
    if (added == 0) System.err.println("경고: 한 곳도 넣지 못했습니다. 위도·경도 열과 인코딩(--encoding MS949 등)을 확인하세요.")
}

private fun openPlaces(file: File): PlaceStore =
    PlaceStore(BundledSQLiteDriver().open(PackFormat.readOnlyUri(file.absolutePath), SQLITE_OPEN_READONLY or SQLITE_OPEN_URI))

/** 앱과 같은 방식으로 가까운 곳을 찾아 보여 준다. 좌표 없이 부르면 팩 정보만 보여 준다. */
fun placesNear(a: Args) {
    val file = File(a.positionals.firstOrNull() ?: throw UsageException("팩 파일을 적어 주세요"))
    if (!file.isFile) throw UsageException("파일이 없습니다: $file")
    openPlaces(file).use { store ->
        val info = store.info
        println("${info.title} · ${info.dataDate} · ${info.count}곳 · ${info.kinds} · ${info.source}")
        val lat = a.get("--lat")?.toDoubleOrNull() ?: return
        val lon = a.get("--lon")?.toDoubleOrNull() ?: throw UsageException("--lon 이 필요합니다")
        store.nearest(lat, lon, a.get("--kind"), a.get("-k")?.toIntOrNull() ?: 10).forEach { h ->
            println("%7.0f m  [%s] %s  %s  %s".format(h.meters, h.place.kind, h.place.name, h.place.address, h.place.note))
        }
    }
}
