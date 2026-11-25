package com.magicconch.survival.beacon

import com.magicconch.survival.tools.MedContact
import com.magicconch.survival.tools.MedicalCard
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.Inflater

/** SOS 비콘이 함께 내보내는 의료 정보 카드. 광고 한 번에 다 못 담아 압축한 뒤 조각으로 나눠 돌려 보낸다. */
object MedicalBeaconCodec {
    const val MAGIC = 0xC9

    /** 헤더: 매직 1 + 비콘 ID 4 + 카드 판 1 + (조각 번호<<4 | 조각 수) 1. */
    private const val HEADER = 7
    private const val DATA = 16
    const val MAX_CHUNKS = 15
    private const val MAX_BYTES = DATA * MAX_CHUNKS

    class Chunk(val id: Int, val version: Int, val index: Int, val total: Int, val data: ByteArray)

    /** 카드를 광고 조각들로 만든다. 비었거나 아무리 줄여도 안 들어가면 null. */
    fun encode(id: Int, card: MedicalCard): List<ByteArray>? {
        if (card.isEmpty) return null
        val body = fit(card) ?: return null
        val version = (body.fold(17) { h, b -> h * 31 + b } and 0xFF)
        val total = (body.size + DATA - 1) / DATA
        return (0 until total).map { i ->
            val part = body.copyOfRange(i * DATA, minOf(body.size, (i + 1) * DATA))
            ByteArray(HEADER + part.size).also { out ->
                out[0] = MAGIC.toByte()
                for (k in 0..3) out[1 + k] = (id ushr (24 - 8 * k)).toByte()
                out[5] = version.toByte()
                out[6] = ((i shl 4) or total).toByte()
                part.copyInto(out, HEADER)
            }
        }
    }

    /** 중요한 것부터 남기며 크기에 맞는 가장 긴 표현을 고른다. */
    private fun fit(card: MedicalCard): ByteArray? {
        val tries = listOf(
            card,
            card.copy(notes = ""),
            card.copy(notes = "", meds = card.meds.take(4)),
            card.copy(notes = "", meds = emptyList(), conditions = card.conditions.take(60)),
            card.copy(notes = "", meds = emptyList(), conditions = "", birth = "", contacts = card.contacts.take(1)),
        )
        for (t in tries) {
            val bytes = compress(serialize(t))
            if (bytes.size <= MAX_BYTES) return bytes
        }
        return null
    }

    private fun serialize(c: MedicalCard): String = listOf(
        clean(c.name), clean(c.birth), clean(c.blood), clean(c.allergies), clean(c.conditions),
        c.meds.joinToString(SEP2) { clean(it) },
        clean(c.notes),
        c.contacts.joinToString(SEP2) { listOf(clean(it.name), clean(it.phone), clean(it.relation)).joinToString(SEP3) },
    ).joinToString(SEP1)

    private fun clean(s: String) = s.replace(SEP1, " ").replace(SEP2, " ").replace(SEP3, " ")

    private fun parse(text: String): MedicalCard {
        val f = text.split(SEP1)
        fun at(i: Int) = f.getOrElse(i) { "" }
        return MedicalCard(
            name = at(0), birth = at(1), blood = at(2), allergies = at(3), conditions = at(4),
            meds = at(5).split(SEP2).filter { it.isNotBlank() },
            notes = at(6),
            contacts = at(7).split(SEP2).filter { it.isNotBlank() }.map { c ->
                val p = c.split(SEP3)
                MedContact(p.getOrElse(0) { "" }, p.getOrElse(1) { "" }, p.getOrElse(2) { "" })
            },
        )
    }

    fun decodeChunk(raw: ByteArray?): Chunk? {
        if (raw == null || raw.size <= HEADER || (raw[0].toInt() and 0xFF) != MAGIC) return null
        val total = raw[6].toInt() and 0x0F
        val index = (raw[6].toInt() and 0xFF) ushr 4
        if (total == 0 || index >= total) return null
        var id = 0
        for (k in 0..3) id = (id shl 8) or (raw[1 + k].toInt() and 0xFF)
        return Chunk(id, raw[5].toInt() and 0xFF, index, total, raw.copyOfRange(HEADER, raw.size))
    }

    /** 조각이 다 모였으면 카드로 합친다. 빠진 조각이 있거나 깨졌으면 null. */
    fun assemble(parts: List<ByteArray?>): MedicalCard? {
        if (parts.isEmpty() || parts.any { it == null }) return null
        val all = ByteArrayOutputStream().also { o -> parts.forEach { o.write(it!!) } }.toByteArray()
        return runCatching { parse(String(decompress(all), Charsets.UTF_8)) }.getOrNull()
    }

    private fun compress(text: String): ByteArray {
        val d = Deflater(Deflater.BEST_COMPRESSION, true)
        d.setInput(text.toByteArray(Charsets.UTF_8))
        d.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(256)
        while (!d.finished()) out.write(buf, 0, d.deflate(buf))
        d.end()
        return out.toByteArray()
    }

    private fun decompress(bytes: ByteArray): ByteArray {
        val inf = Inflater(true)
        inf.setInput(bytes)
        val out = ByteArrayOutputStream()
        val buf = ByteArray(512)
        while (!inf.finished()) {
            val n = inf.inflate(buf)
            if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break
            out.write(buf, 0, n)
            if (out.size() > 4096) break
        }
        inf.end()
        return out.toByteArray()
    }

    private const val SEP1 = "\u001F"
    private const val SEP2 = "\u001E"
    private const val SEP3 = "\u001D"
}
