package com.magicconch.survival.map

import org.json.JSONArray
import org.json.JSONObject

/**
 * 바탕 스타일(OSM Liberty)이 그리지 않지만 지도 파일(OpenMapTiles 스키마)에는 들어 있는 것을 더한다.
 * 군사 지역·공업/상업 지역·채석장, 농경지·암석 지대, 비포장도로, 여객선 항로, 케이블카·리프트, 마르는 하천, 번지, 입체 건물.
 * 더한 레이어도 바탕 레이어처럼 지도 파일마다 펼쳐지고 어두운 지도·부드러운 색이 입혀진다.
 */
internal object MapExtras {
    /** 바탕 스타일의 벡터 소스 이름. [MapStyle.build] 가 설치된 지도 파일마다 바꿔 넣는다. */
    private const val SRC = "openmaptiles"

    const val BUILDING_3D = "building_3d"

    /**
     * [layers] 에 더할 레이어를 기준 레이어 옆에 끼워 넣은 새 목록. 기준 레이어가 없는 묶음은 넣지 않는다
     * (자리를 모르면 길·글자를 가릴 수 있다). 실제 바탕 스타일에 기준이 다 있는지는 MapExtrasTest 가 본다.
     */
    fun insert(layers: List<JSONObject>, buildings3d: Boolean): List<JSONObject> {
        val after = mapOf(
            "landcover_wetland" to ground(),
            "landuse_school" to military(),
            "water" to listOf(ferry()),
            "road_motorway" to listOf(unpaved()),
            "bridge_transit_rail_hatching" to listOf(aerialway()),
            // 입체 건물은 늘 넣어 두고 꺼져 있으면 숨긴다. 두 손가락으로 기울이면 스타일을 다시 만들지 않고 바로 켤 수 있다.
            "building" to listOf(building3d(buildings3d)),
        )
        val before = mapOf("poi_r20" to listOf(housenumber()))
        // 축소한 지도에도 생존에 먼저 필요한 곳부터 기호를 보인다. 바탕의 장소 레이어(poi_r1)와 같은 모양으로 그린다.
        val poiTemplate = layers.firstOrNull { it.optString("id") == SURVIVAL_TEMPLATE }
        val after2 = if (poiTemplate == null) after else after + (SURVIVAL_TEMPLATE to survivalTiers(poiTemplate))
        val out = ArrayList<JSONObject>()
        for (l in layers) {
            val id = l.optString("id")
            before[id]?.let { out += it }
            out += splitIntermittent(BASE_POI_ZOOMS[id]?.let { z -> JSONObject(l.toString()).put("minzoom", z) } ?: l)
            after2[id]?.let { out += it }
        }
        return out
    }

    /** 생존 우선순위 단계 기호를 본뜰 바탕 레이어. */
    const val SURVIVAL_TEMPLATE = "poi_r1"
    const val SURVIVAL_PREFIX = "poi_survival_"

    /** 바탕 스타일이 장소 기호를 모두 그리기 시작하는 배율. 그 아래에서만 [SURVIVAL_TIERS] 가 맡는다. */
    const val FULL_POI_ZOOM = 13

    /**
     * 바탕 장소 레이어가 보이기 시작하는 배율. 바탕 스타일(15·15·16)보다 두 단계 일찍, 순위가 높은 것부터 차례로 보인다.
     * 지도 파일은 대부분의 장소를 배율 14 조각에만 담으므로, 14 아래에서는 조각에 든 것(역 등)만 보인다.
     */
    val BASE_POI_ZOOMS: Map<String, Double> = mapOf(SURVIVAL_TEMPLATE to FULL_POI_ZOOM.toDouble(), "poi_r7" to 13.5, "poi_r20" to 14.0)

    /**
     * 축소했을 때 보일 장소의 단계. 먼저 적힌 단계일수록 더 축소해도 보이고, 겹치면 먼저 자리를 잡는다.
     * 1) 의료·구조·대피·식수 2) 약국·연료·화장실 3) 식료품·야영·교통 거점 4) 먹을 곳·묵을 곳·학교(대피소로 쓰임)·현금.
     * 값은 지도 파일(OpenMapTiles)의 장소 subclass 이다.
     */
    val SURVIVAL_TIERS: List<Pair<Double, List<String>>> = listOf(
        10.0 to listOf("hospital", "fire_station", "police", "shelter", "alpine_hut", "drinking_water"),
        11.0 to listOf("clinic", "doctors", "pharmacy", "fuel", "toilets"),
        11.5 to listOf("supermarket", "convenience", "marketplace", "camp_site", "caravan_site", "bus_station", "station"),
        12.2 to listOf("restaurant", "fast_food", "food_court", "hostel", "hotel", "guest_house", "motel", "school", "university", "atm", "bank", "post_office", "telephone"),
    )

    /**
     * [template] 을 본떠 단계마다 레이어를 만든다. 각 단계는 자기 배율부터 [FULL_POI_ZOOM] 전까지만 그리고,
     * 그 뒤로는 바탕의 장소 레이어가 맡는다. 우선순위가 높은 단계를 뒤(위)에 두어 겹칠 때 먼저 자리를 잡게 한다.
     */
    private fun survivalTiers(template: JSONObject): List<JSONObject> = SURVIVAL_TIERS.mapIndexed { i, (minZoom, subs) ->
        val point = JSONArray().put("match").put(JSONArray().put("geometry-type")).put(JSONArray().put("MultiPoint").put("Point")).put(true).put(false)
        JSONObject(template.toString())
            .put("id", SURVIVAL_PREFIX + (i + 1))
            .put("minzoom", minZoom).put("maxzoom", FULL_POI_ZOOM)
            .put("filter", JSONArray().put("all").put(point).put(among("subclass", *subs.toTypedArray())))
    }.reversed()

    private fun get(k: String) = JSONArray().put("get").put(k)
    private fun eq(k: String, v: Any) = JSONArray().put("==").put(get(k)).put(v)
    private fun among(k: String, vararg v: String) =
        JSONArray().put("match").put(get(k)).put(JSONArray(v.toList())).put(true).put(false)
    private fun zoomed(vararg stops: Number): JSONArray =
        JSONArray().put("interpolate").put(JSONArray().put("exponential").put(1.2)).put(JSONArray().put("zoom")).also { a -> stops.forEach { a.put(it) } }
    private fun dash(vararg v: Number) = JSONArray().also { a -> v.forEach { a.put(it) } }

    private fun layer(id: String, type: String, sourceLayer: String, filter: JSONArray, paint: JSONObject, minZoom: Int? = null, layout: JSONObject? = null) =
        JSONObject().put("id", id).put("type", type).put("source", SRC).put("source-layer", sourceLayer).put("filter", filter)
            .put("paint", paint).also { o -> minZoom?.let { o.put("minzoom", it) }; layout?.let { o.put("layout", it) } }

    /** 농경지·암석 지대(landcover), 공업·상업 지역·채석장(landuse). 숲·풀밭 위, 길 아래. */
    private fun ground() = listOf(
        layer("landcover_farmland", "fill", "landcover", eq("class", "farmland"),
            JSONObject().put("fill-color", "hsla(60,55%,80%,0.5)").put("fill-antialias", false)),
        layer("landcover_rock", "fill", "landcover", eq("class", "rock"),
            JSONObject().put("fill-color", "hsla(30,8%,62%,0.4)").put("fill-antialias", false)),
        layer("landuse_industrial", "fill", "landuse", among("class", "industrial", "garages", "railway"),
            JSONObject().put("fill-color", "hsla(280,25%,80%,0.35)"), minZoom = 10),
        layer("landuse_commercial", "fill", "landuse", among("class", "commercial", "retail"),
            JSONObject().put("fill-color", "hsla(0,60%,85%,0.3)"), minZoom = 10),
        layer("landuse_quarry", "fill", "landuse", eq("class", "quarry"),
            JSONObject().put("fill-color", "hsla(30,10%,70%,0.5)"), minZoom = 10),
    )

    /** 군사 지역: 붉은 면과 점선 테두리. 들어가면 안 되는 곳이라 다른 땅 위에 눈에 띄게 그린다. */
    private fun military() = listOf(
        layer("landuse_military", "fill", "landuse", eq("class", "military"),
            JSONObject().put("fill-color", "hsla(0,75%,60%,0.13)"), minZoom = 8),
        layer("landuse_military_outline", "line", "landuse", eq("class", "military"),
            JSONObject().put("line-color", "hsla(0,70%,50%,0.75)").put("line-width", zoomed(8, 0.6, 16, 2)).put("line-dasharray", dash(3, 2)),
            minZoom = 8),
    )

    /** 여객선 항로: 물 위의 파란 점선. */
    private fun ferry() = layer("ferry", "line", "transportation", eq("class", "ferry"),
        JSONObject().put("line-color", "hsla(215,70%,45%,0.7)").put("line-width", zoomed(7, 0.6, 16, 1.8)).put("line-dasharray", dash(4, 3)),
        minZoom = 7, layout = JSONObject().put("line-join", "round"))

    /** 비포장도로: 흰 길 가운데에 흙빛 점선을 덧그린다(차가 다니기 어려운 길). */
    private fun unpaved() = layer(
        "road_unpaved", "line", "transportation",
        JSONArray().put("all").put(eq("surface", "unpaved"))
            .put(JSONArray().put("match").put(get("brunnel")).put(JSONArray().put("bridge").put("tunnel")).put(false).put(true)),
        JSONObject().put("line-color", "hsla(30,45%,45%,0.85)").put("line-width", zoomed(12, 0.6, 16, 1.6, 20, 4)).put("line-dasharray", dash(2, 1.5)),
        minZoom = 12, layout = JSONObject().put("line-join", "round"),
    )

    /** 케이블카·곤돌라·리프트: 짙은 회색 가는 선. 다리 위까지 덮도록 길 레이어 뒤에 그린다. */
    private fun aerialway() = layer("aerialway", "line", "transportation", eq("class", "aerialway"),
        JSONObject().put("line-color", "hsl(0,0%,35%)").put("line-width", zoomed(12, 0.8, 18, 2)).put("line-dasharray", dash(6, 1)),
        minZoom = 12)

    /** 번지: 건물 자리에 작은 숫자. 지도 파일에는 14 배율에 들어 있고, 글자가 너무 많아 17 부터 보인다. */
    private fun housenumber() = layer(
        "housenumber", "symbol", "housenumber", JSONArray().put("has").put("housenumber"),
        JSONObject().put("text-color", "hsl(30,10%,45%)").put("text-halo-color", "hsla(0,0%,100%,0.8)").put("text-halo-width", 1),
        minZoom = 17,
        layout = JSONObject().put("text-field", get("housenumber")).put("text-font", JSONArray().put("NotoSans-Regular"))
            .put("text-size", 10).put("symbol-placement", "point").put("text-padding", 2),
    )

    /** 입체 건물. 높이는 지도 파일의 render_height(OSM 높이·층수에서 계산, 없으면 기본값)를 쓴다. */
    private fun building3d(visible: Boolean) = layer(
        BUILDING_3D, "fill-extrusion", "building", JSONArray().put("!=").put(get("hide_3d")).put(true),
        JSONObject().put("fill-extrusion-color", "hsl(35,8%,82%)")
            .put("fill-extrusion-height", get("render_height")).put("fill-extrusion-base", get("render_min_height"))
            .put("fill-extrusion-opacity", 0.8),
        minZoom = 14, layout = JSONObject().put("visibility", if (visible) "visible" else "none"),
    )

    /**
     * 물길 레이어를 늘 흐르는 것과 마르는 것(intermittent=1)으로 나눈다. 마르는 물길은 점선이다.
     * 선 점선은 속성에 따라 바꿀 수 없어서 레이어를 둘로 나눈다. 물길 선이 아니면 그대로 돌려준다.
     */
    private fun splitIntermittent(l: JSONObject): List<JSONObject> {
        if (l.optString("source-layer") != "waterway" || l.optString("type") != "line" || l.optJSONObject("paint")?.has("line-dasharray") == true) return listOf(l)
        val notDry = JSONArray().put("!=").put(get("intermittent")).put(1)
        val dry = eq("intermittent", 1)
        fun withFilter(f: JSONArray) = if (l.has("filter")) JSONArray().put("all").put(l.get("filter")).put(f) else f
        val perennial = JSONObject(l.toString()).put("filter", withFilter(notDry))
        val seasonal = JSONObject(l.toString()).put("id", l.optString("id") + "_intermittent").put("filter", withFilter(dry))
        seasonal.getJSONObject("paint").put("line-dasharray", dash(2, 1.5))
        return listOf(perennial, seasonal)
    }
}
