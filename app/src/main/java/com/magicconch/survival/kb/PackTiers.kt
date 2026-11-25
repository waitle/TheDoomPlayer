package com.magicconch.survival.kb

import org.json.JSONObject

/**
 * 서버의 자료 팩 레벨 목록(tiers.json). 레벨은 저장 공간 크기(8·16·32·64·128GB)에 맞춘 팩 묶음이고, 높은 레벨은 낮은 레벨의 팩을 모두 포함한다.
 * 규격은 docs/PACKAGING.md 6.3.
 */
object PackTiers {
    /** 레벨에 든 팩 하나. [manifest] 는 tiers.json 기준 상대 경로의 팩 매니페스트다. */
    data class Pack(val id: String, val manifest: String, val version: String, val lang: String, val bytes: Long)

    /** 레벨 하나. [limit] 은 이 레벨이 맞춘 저장 공간 크기(바이트)다. 팩이 비어 있으면 아직 준비되지 않은 레벨이다. */
    data class Tier(val id: String, val title: String, val limit: Long, val packs: List<Pack>) {
        val bytes: Long get() = packs.sumOf { it.bytes }
        val gigabytes: Int get() = (limit / GB).toInt()
    }

    data class Catalog(val updated: String, val tiers: List<Tier>)

    private const val GB = 1_000_000_000L
    const val FORMAT = 1

    /** 서버에 목록이 아직 없을 때도 화면에 보여 줄 레벨 크기(GB). */
    val LEVELS_GB = listOf(8, 16, 32, 64, 128)

    /** tiers.json 을 읽는다. 형식이 다르거나, 레벨이 목록에 없는 팩을 가리키거나, 매니페스트 경로가 상대 경로가 아니면 던진다. */
    fun parse(text: String): Catalog {
        val o = JSONObject(text)
        require(o.getInt("format") == FORMAT) { "unsupported tiers format" }
        require(o.optString("kind") == "collection") { "not a collection" }
        val packsJson = o.getJSONObject("packs")
        val packs = HashMap<String, Pack>()
        for (id in packsJson.keys()) {
            val p = packsJson.getJSONObject(id)
            val manifest = p.getString("manifest")
            require(relativeJson(manifest)) { "bad manifest path: $manifest" }
            packs[id] = Pack(id, manifest, p.optString("version"), p.optString("lang"), p.optLong("bytes", 0).coerceAtLeast(0))
        }
        val arr = o.getJSONArray("tiers")
        val tiers = (0 until arr.length()).map { i ->
            val t = arr.getJSONObject(i)
            val ids = t.getJSONArray("packs")
            val list = (0 until ids.length()).map { j -> ids.getString(j) }.distinct().map { requireNotNull(packs[it]) { "unknown pack: $it" } }
            val limit = t.getLong("limit")
            require(limit >= GB) { "bad limit" }
            Tier(t.getString("id"), t.optString("title"), limit, list)
        }.sortedBy { it.limit }
        return Catalog(o.optString("updated"), tiers)
    }

    private fun relativeJson(path: String): Boolean =
        path.endsWith(".json", ignoreCase = true) && !path.contains("://") && !path.startsWith("/") && !path.contains('\\') &&
            path.split('/').none { it.isEmpty() || it == ".." || it == "." }

    /** [tier] 의 팩 중 아직 받아야 하는 것. [installed] 는 설치된 팩의 id → version 이고, id 와 version 이 같으면 건너뛴다. */
    fun pending(tier: Tier, installed: Map<String, String>): List<Pack> = tier.packs.filter { installed[it.id] != it.version }
}
