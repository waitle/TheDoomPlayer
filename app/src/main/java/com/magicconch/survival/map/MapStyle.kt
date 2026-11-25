package com.magicconch.survival.map

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/** CSS 색 문자열(#rgb, #rrggbb, rgb(), rgba(), hsl(), hsla())을 읽고 쓴다. */
internal object CssColor {
    private val FUNC = Regex("^(rgb|rgba|hsl|hsla)\\(([^)]*)\\)$")

    /** [r, g, b, a] (0..1). 색이 아니면 null. */
    fun parse(text: String): FloatArray? {
        val s = text.trim().lowercase()
        if (s.startsWith("#")) {
            val h = s.substring(1)
            if (!h.all { it in "0123456789abcdef" }) return null
            return when (h.length) {
                3, 4 -> FloatArray(4) { i -> if (i < h.length) h.substring(i, i + 1).repeat(2).toInt(16) / 255f else 1f }
                6, 8 -> FloatArray(4) { i -> if (i * 2 < h.length) h.substring(i * 2, i * 2 + 2).toInt(16) / 255f else 1f }
                else -> null
            }
        }
        val m = FUNC.matchEntire(s) ?: return null
        val p = m.groupValues[2].split(',').map { it.trim() }
        if (p.size < 3) return null
        fun num(t: String) = t.removeSuffix("%").toFloatOrNull()
        val a = if (p.size > 3) (num(p[3]) ?: return null) else 1f
        return if (m.groupValues[1].startsWith("rgb")) {
            floatArrayOf((num(p[0]) ?: return null) / 255f, (num(p[1]) ?: return null) / 255f, (num(p[2]) ?: return null) / 255f, a)
        } else {
            val rgb = hslToRgb((num(p[0]) ?: return null), (num(p[1]) ?: return null) / 100f, (num(p[2]) ?: return null) / 100f)
            floatArrayOf(rgb[0], rgb[1], rgb[2], a)
        }
    }

    fun format(c: FloatArray): String {
        fun ch(v: Float) = (v.coerceIn(0f, 1f) * 255f).roundToInt()
        val a = (c[3].coerceIn(0f, 1f) * 1000f).roundToInt() / 1000f
        return "rgba(${ch(c[0])},${ch(c[1])},${ch(c[2])},$a)"
    }

    fun hslToRgb(h: Float, s: Float, l: Float): FloatArray {
        val hh = ((h % 360f) + 360f) % 360f
        val c = (1f - kotlin.math.abs(2f * l - 1f)) * s
        val x = c * (1f - kotlin.math.abs((hh / 60f) % 2f - 1f))
        val m = l - c / 2f
        val (r, g, b) = when {
            hh < 60f -> Triple(c, x, 0f)
            hh < 120f -> Triple(x, c, 0f)
            hh < 180f -> Triple(0f, c, x)
            hh < 240f -> Triple(0f, x, c)
            hh < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        return floatArrayOf(r + m, g + m, b + m)
    }
}

/**
 * MapLibre 스타일(JSON)을 만든다. 앱에 든 바탕 스타일(assets/map/style.json, OpenMapTiles 스키마)을
 * 설치된 지도 파일마다 한 벌씩 펼치고, 표시 설정(어두운 지도·부드러운 색·글자 크기·이름 언어·숨긴 범례·음영기복)을 입힌다.
 */
object MapStyle {
    /** 설치된 지도 파일 하나. [url] 은 MapLibre 가 읽는 주소(pmtiles://file://…). */
    class Source(val url: String)

    /** 고도 타일. [tiles] 는 {z}/{x}/{y} 가 든 주소, [bounds] 는 타일이 있는 범위(서, 남, 동, 북). */
    class Dem(val tiles: String, val minZoom: Int, val maxZoom: Int, val bounds: DoubleArray? = null)

    const val DEM_SOURCE = "dem"
    const val HILLS_LAYER = "hills"

    /**
     * 앱에 든 거친 세계 바탕(Natural Earth 50m 바다·국경·국가 이름, 공공 영역). 받지 않은 곳이 빈 땅으로 보이지 않게 한다.
     * 해안선이 거칠어 낮은 배율에서만 그리고, 그 위로는 받은 지역 지도가 맡는다.
     */
    const val WORLD_SOURCE = "world"
    const val WORLD_DATA = "asset://map/world.geojson"
    const val WORLD_OCEAN = "world_ocean"
    const val WORLD_BORDER = "world_border"
    const val WORLD_LABEL = "world_country"
    private const val WORLD_FADE_FROM = 6
    private const val WORLD_FADE_TO = 8
    private const val WORLD_WATER = "rgb(158,189,255)"
    private const val SOFT_FILL = 0.25f
    private const val SOFT_LINE = 0.40f
    private const val SOFT_OUTLINE = 0.65f
    private const val SOFT_DEEP_LINE = 0.25f
    private const val SOFT_DEEP_OUTLINE = 0.35f

    fun sourceId(i: Int) = "m$i"

    fun build(
        template: String, sources: List<Source>, display: MapDisplay, hidden: Set<LegendItem>, lang: String, dem: Dem? = null,
    ): String {
        val style = JSONObject(template)
        val srcs = JSONObject()
        sources.forEachIndexed { i, s -> srcs.put(sourceId(i), JSONObject().put("type", "vector").put("url", s.url)) }
        if (dem != null && display.hills) {
            srcs.put(
                DEM_SOURCE,
                JSONObject().put("type", "raster-dem").put("tiles", JSONArray().put(dem.tiles)).put("tileSize", 256)
                    .put("encoding", "terrarium").put("minzoom", dem.minZoom).put("maxzoom", dem.maxZoom)
                    .also { o -> dem.bounds?.let { b -> o.put("bounds", JSONArray().put(b[0]).put(b[1]).put(b[2]).put(b[3])) } },
            )
        }
        srcs.put(WORLD_SOURCE, JSONObject().put("type", "geojson").put("data", WORLD_DATA).put("maxzoom", WORLD_FADE_FROM))
        style.put("sources", srcs)

        val template0 = style.getJSONArray("layers")
        val all = MapExtras.insert((0 until template0.length()).map { template0.getJSONObject(it) }, display.buildings3d)
        val bg = all.firstOrNull { it.getString("type") == "background" }
            ?.optJSONObject("paint")?.optString("background-color")?.let(CssColor::parse) ?: floatArrayOf(0.97f, 0.96f, 0.94f, 1f)
        val water = all.firstOrNull { it.optString("source-layer") == "water" && it.getString("type") == "fill" }
            ?.optJSONObject("paint")?.opt("fill-color") as? String ?: WORLD_WATER
        val poiFilter = PoiClasses.hiddenFilter(hidden)
        val dropped = PoiClasses.hiddenLayers(hidden)
        val out = JSONArray()
        var hillsPlaced = false
        var worldPlaced = false
        for (layer in all) {
            val type = layer.getString("type")
            // 세계 바탕은 바탕색 바로 위, 받은 지도의 모든 레이어 아래에 깐다.
            if (!worldPlaced && type != "background") {
                for (w in worldGround(water)) { restyle(w, w.getString("type"), display, bg, lang); out.put(w) }
                worldPlaced = true
            }
            // 음영기복은 땅 색 위, 선·글자 아래(첫 선 레이어 앞)에 둔다.
            if (!hillsPlaced && srcs.has(DEM_SOURCE) && type != "background" && type != "fill") {
                out.put(hillsLayer(display.dark)); hillsPlaced = true
            }
            if (layer.optString("source-layer") in dropped) continue
            restyle(layer, type, display, bg, lang)
            if (!layer.has("source")) { out.put(layer); continue }
            if (layer.optString("source-layer") == "poi" && poiFilter != null) {
                layer.put("filter", if (layer.has("filter")) JSONArray().put("all").put(layer.get("filter")).put(poiFilter) else poiFilter)
            }
            val text = layer.toString()
            for (s in sources.indices) {
                out.put(JSONObject(text).put("id", layer.getString("id") + "@" + s).put("source", sourceId(s)))
            }
        }
        if (!worldPlaced) for (w in worldGround(water)) { restyle(w, w.getString("type"), display, bg, lang); out.put(w) }
        if (!hillsPlaced && srcs.has(DEM_SOURCE)) out.put(hillsLayer(display.dark))
        // 나라 이름은 맨 위에 둔다. 받은 지도에도 같은 이름이 있으면 겹침 검사로 한쪽만 보인다.
        worldLabel().let { restyle(it, "symbol", display, bg, lang); out.put(it) }
        style.put("layers", out)
        return style.toString()
    }

    private fun kind(k: String) = JSONArray().put("==").put(JSONArray().put("get").put("k")).put(k)

    /** 배율 [WORLD_FADE_FROM] 에서 [WORLD_FADE_TO] 사이에 [from] 에서 0 으로 옅어진다. */
    private fun fade(from: Double) = JSONArray().put("interpolate").put(JSONArray().put("linear")).put(JSONArray().put("zoom"))
        .put(WORLD_FADE_FROM).put(from).put(WORLD_FADE_TO).put(0)

    private fun worldGround(water: String) = listOf(
        JSONObject().put("id", WORLD_OCEAN).put("type", "fill").put("source", WORLD_SOURCE).put("maxzoom", WORLD_FADE_TO)
            .put("filter", kind("o"))
            .put("paint", JSONObject().put("fill-color", water).put("fill-antialias", false).put("fill-opacity", fade(1.0))),
        JSONObject().put("id", WORLD_BORDER).put("type", "line").put("source", WORLD_SOURCE).put("maxzoom", WORLD_FADE_TO)
            .put("filter", kind("b"))
            .put("layout", JSONObject().put("line-join", "round"))
            .put("paint", JSONObject().put("line-color", "hsl(248,1%,41%)").put("line-width", 0.8).put("line-opacity", fade(0.6))),
    )

    private fun worldLabel() = JSONObject().put("id", WORLD_LABEL).put("type", "symbol").put("source", WORLD_SOURCE)
        .put("maxzoom", WORLD_FADE_TO - 1).put("filter", kind("c"))
        .put(
            "layout",
            JSONObject().put("text-field", JSONArray().put("get").put("name")).put("text-font", JSONArray().put("NotoSans-Bold"))
                .put("text-size", JSONArray().put("interpolate").put(JSONArray().put("linear")).put(JSONArray().put("zoom")).put(1).put(9).put(6).put(15))
                .put("text-max-width", 6.25).put("symbol-sort-key", JSONArray().put("get").put("r")),
        )
        .put("paint", JSONObject().put("text-color", "#333").put("text-halo-color", "#fff").put("text-halo-width", 1).put("text-halo-blur", 1))

    private fun hillsLayer(dark: Boolean) = JSONObject().put("id", HILLS_LAYER).put("type", "hillshade").put("source", DEM_SOURCE).put(
        "paint",
        JSONObject().put("hillshade-exaggeration", if (dark) 0.35 else 0.45)
            .put("hillshade-shadow-color", if (dark) "rgba(0,0,0,0.9)" else "rgba(60,50,40,0.9)")
            .put("hillshade-highlight-color", if (dark) "rgba(255,255,255,0.25)" else "rgba(255,255,255,0.6)"),
    )

    private fun restyle(layer: JSONObject, type: String, display: MapDisplay, bg: FloatArray, lang: String) {
        val layout = layer.optJSONObject("layout")
        if (layout != null) {
            if (display.textScale != 1f && layout.has("text-size")) layout.put("text-size", scaled(layout.get("text-size"), display.textScale))
            // 장소 이름은 기기 언어 이름이 있으면 그것을, 없으면 현지 이름을 쓴다(도로 번호 같은 다른 글자는 그대로).
            if (layout.has("text-field")) layout.put("text-field", localized(layout.get("text-field"), lang))
        }
        val paint = layer.optJSONObject("paint") ?: return
        if (!display.dark && !display.soft) return
        val softBg = if (display.dark) DarkTheme.rgb(bg, display.deep) else bg
        for (key in paint.keys().asSequence().toList()) {
            if (!key.endsWith("color")) continue
            val line = type == "line" || key == "fill-outline-color"
            val mix = when {
                !display.soft -> 0f
                type == "fill" && key == "fill-color" -> SOFT_FILL
                // 완전 검정 지도는 이미 대비가 낮아 선을 바탕 쪽으로 덜 푼다. 많이 풀면 도로·윤곽이 사라진다.
                type == "fill" -> if (display.deep) SOFT_DEEP_OUTLINE else SOFT_OUTLINE
                type == "line" -> if (display.deep) SOFT_DEEP_LINE else SOFT_LINE
                else -> 0f
            }
            // 바꿀 것이 없는 색(밝은 지도의 글자·기호)은 원래 표기 그대로 둔다.
            if (!display.dark && mix == 0f) continue
            paint.put(key, recolor(paint.get(key), display, mix, softBg, line))
        }
    }

    /** 글자 식에서 이름을 꺼내는 부분만 기기 언어 이름으로 바꾼다. 높이·도로 번호 같은 나머지는 그대로 둔다. */
    internal fun localized(v: Any, lang: String): Any {
        if (v !is JSONArray) return v
        val op = v.optString(0)
        val isName = (op == "get" && v.length() == 2 && v.optString(1) == "name") ||
            ((op == "case" || op == "coalesce") && v.toString().let { "name:nonlatin" in it || "name_en" in it })
        if (isName) return JSONArray().put("coalesce").put(JSONArray().put("get").put("name:$lang")).put(JSONArray().put("get").put("name"))
        return JSONArray().also { o -> for (i in 0 until v.length()) o.put(localized(v.get(i), lang)) }
    }

    private fun recolor(v: Any, display: MapDisplay, mix: Float, bg: FloatArray, line: Boolean): Any = when (v) {
        is String -> CssColor.parse(v)?.let { c ->
            var o = if (display.dark) DarkTheme.rgb(c, display.deep, line) else c
            if (mix > 0f) o = SoftTheme.mix(o, bg, mix)
            if (display.mono != 0) o = DarkTheme.mono(o, display.mono)
            CssColor.format(floatArrayOf(o[0], o[1], o[2], c[3]))
        } ?: v
        is JSONArray -> JSONArray().also { a -> for (i in 0 until v.length()) a.put(recolor(v.get(i), display, mix, bg, line)) }
        is JSONObject -> JSONObject().also { o -> for (k in v.keys()) o.put(k, recolor(v.get(k), display, mix, bg, line)) }
        else -> v
    }

    /** 글자 크기 값(숫자, 배율별 보간식, 옛 stops 표기)의 크기를 [k] 배 한다. 배율 값은 건드리지 않는다. */
    internal fun scaled(v: Any, k: Float): Any {
        fun num(n: Number) = (n.toDouble() * k * 100).roundToInt() / 100.0
        return when (v) {
            is Number -> num(v)
            is JSONObject -> JSONObject(v.toString()).also { o ->
                val stops = o.optJSONArray("stops") ?: return@also
                val scaledStops = JSONArray()
                for (i in 0 until stops.length()) {
                    val s = stops.getJSONArray(i)
                    scaledStops.put(JSONArray().put(s.get(0)).put(scaled(s.get(1), k)))
                }
                o.put("stops", scaledStops)
            }
            is JSONArray -> {
                val op = v.optString(0)
                val out = JSONArray()
                when (op) {
                    // ["interpolate", 방식, 입력, 배율1, 값1, …] / ["step", 입력, 값0, 배율1, 값1, …]
                    "interpolate", "interpolate-hcl", "interpolate-lab" -> for (i in 0 until v.length()) out.put(if (i >= 4 && i % 2 == 0) scaled(v.get(i), k) else v.get(i))
                    "step" -> for (i in 0 until v.length()) out.put(if (i >= 2 && i % 2 == 0) scaled(v.get(i), k) else v.get(i))
                    else -> return v
                }
                out
            }
            else -> v
        }
    }
}
