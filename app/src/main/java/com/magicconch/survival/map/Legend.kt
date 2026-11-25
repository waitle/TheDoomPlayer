package com.magicconch.survival.map

import androidx.annotation.StringRes
import com.magicconch.survival.R
import org.json.JSONArray

/** "key=a,b,c" 목록을 [OSM 키 → 값 집합] 으로 바꾼다. 값 "*" 는 그 키가 있으면 무엇이든. */
private fun tg(vararg spec: Pair<String, String>): Map<String, Set<String>> =
    spec.associate { (k, v) -> k to v.split(',').toSet() }

/**
 * 지도 그림에 나오는 범례(기호) 한 종류. 설정에서 켜고 끄고, 지도 검색에서 이름으로 찾는다.
 * [tags] 의 값은 지도 파일의 장소 종류(subclass)와 검색어에 쓴다. 지도 파일에서 쓰는 이름은 [PoiClasses] 가 맞춘다.
 * 이름은 기기에 저장되는 값이므로 바꾸지 않는다.
 */
enum class LegendItem(
    val emoji: String,
    @StringRes val labelRes: Int,
    val tags: Map<String, Set<String>>,
    /** false 면 검색 대상이 아니다(신호등·벤치처럼 너무 많고 찾을 일이 없는 것). */
    val searchable: Boolean = true,
) {
    FUEL("⛽", R.string.lg_fuel, tg("amenity" to "fuel")),
    FOOD("🍴", R.string.lg_food, tg("amenity" to "restaurant,fast_food,biergarten,cafe,pub,bar,food_court,ice_cream")),
    MART("🏪", R.string.lg_mart, tg("shop" to "supermarket,department_store,mall,convenience,general,kiosk", "amenity" to "marketplace")),
    SHOP("🛍️", R.string.lg_shop, tg("shop" to "*")),
    PHARMACY("💊", R.string.lg_pharmacy, tg("amenity" to "pharmacy")),
    HOSPITAL("🏥", R.string.lg_hospital, tg("amenity" to "hospital,clinic,doctors", "building" to "hospital,clinic")),
    POLICE("🚓", R.string.lg_police, tg("amenity" to "police,embassy", "building" to "embassy")),
    FIRE("🚒", R.string.lg_fire, tg("amenity" to "fire_station", "building" to "fire_station")),
    SHELTER("🛖", R.string.lg_shelter, tg("amenity" to "shelter", "tourism" to "alpine_hut")),
    /** 공공 데이터의 재난 대피소(이재민·지진·지진해일). 지도 파일에는 없고 위치 팩에서만 찾는다. 종류는 [ShelterType]. */
    EVAC("🛡️", R.string.lg_evac, emptyMap()),
    AED("💓", R.string.lg_aed, tg("emergency" to "defibrillator")),
    CAMP("🏕️", R.string.lg_camp, tg("tourism" to "camp_site,caravan_site")),
    LODGING("🏨", R.string.lg_lodging, tg("tourism" to "hostel,hotel,guest_house,motel,chalet", "building" to "hotel")),
    WATER("🚰", R.string.lg_water, tg("amenity" to "drinking_water")),
    TOILET("🚻", R.string.lg_toilet, tg("amenity" to "toilets")),
    PARKING("🅿️", R.string.lg_parking, tg("amenity" to "parking")),
    BUS("🚌", R.string.lg_bus, tg("highway" to "bus_stop", "amenity" to "bus_station")),
    RAIL("🚆", R.string.lg_rail, tg("railway" to "station,halt,tram_stop", "building" to "train_station", "station" to "light_rail,subway")),
    AIR("✈️", R.string.lg_air, tg("aeroway" to "aerodrome,airport,helipad")),
    BANK("🏧", R.string.lg_bank, tg("amenity" to "atm,bank")),
    POST("📮", R.string.lg_post, tg("amenity" to "post_office,post_box")),
    PHONE("☎️", R.string.lg_phone, tg("amenity" to "telephone")),
    SCHOOL("🏫", R.string.lg_school, tg("amenity" to "school,kindergarten,university,college,library", "building" to "school,university,library")),
    WORSHIP("⛪", R.string.lg_worship, tg("amenity" to "place_of_worship", "building" to "church,cathedral,chapel")),
    TOURISM("🗺️", R.string.lg_tourism, tg("tourism" to "viewpoint,attraction,information,zoo,museum,picnic_site", "amenity" to "cinema,theatre", "building" to "museum")),
    HISTORIC("🏛️", R.string.lg_historic, tg("historic" to "*", "building" to "castle,ruins", "man_made" to "lighthouse,windmill")),
    SPORT("⚽", R.string.lg_sport, tg("sport" to "*", "leisure" to "stadium,playground,golf_course,water_park")),
    NATURE("⛰️", R.string.lg_nature, tg("natural" to "peak,volcano,cave_entrance,saddle", "mountain_pass" to "yes", "waterway" to "weir")),
    TRAFFIC("🚦", R.string.lg_traffic, tg("highway" to "traffic_signals", "railway" to "crossing,level_crossing", "barrier" to "*"), searchable = false),
    OTHER("🪑", R.string.lg_other, tg("amenity" to "bench,recycling,bicycle_rental", "leisure" to "slipway"), searchable = false);

    /** 검색어와 맞춰 볼 영어 태그 값(pharmacy, fuel …). */
    val keywords: List<String> by lazy {
        tags.values.flatten().filter { it != "*" }.map { it.replace('_', ' ') }
    }
}

/** 설정에 저장되는 지도 표시 항목의 이름들. 범례는 [LegendItem] 이름을 그대로 쓴다. */
object MapLayerKey {
    const val BEACON = "BEACON"
    const val WAYPOINT = "WAYPOINT"
    const val TRACK = "TRACK"
    const val DRAWING = "DRAWING"
}

/** 검색으로 찾은 장소를 저장할 때 붙이는 장소 종류(저장 값은 한국어 그대로). */
fun LegendItem?.waypointType(): String = when (this) {
    LegendItem.WATER -> "물"
    LegendItem.CAMP, LegendItem.SHELTER, LegendItem.EVAC -> "캠프"
    LegendItem.HOSPITAL, LegendItem.AED, LegendItem.PHARMACY, LegendItem.POLICE, LegendItem.FIRE -> "구조·도움"
    LegendItem.PARKING -> "차량·집"
    else -> "기본"
}

/** 저장된 숨김 이름에서 숨길 범례만 뽑는다(모르는 이름은 무시). */
fun hiddenLegend(names: Set<String>): Set<LegendItem> = LegendItem.entries.filter { it.name in names }.toSet()

/**
 * 지도 파일(OpenMapTiles 스키마)의 장소 → 범례. 장소는 poi 레이어에 class(묶음)·subclass(OSM 값)로 들어 있고,
 * 산봉우리와 공항은 따로 된 레이어에 있다. 검색과 기호 숨기기가 같은 표를 쓴다.
 */
object PoiClasses {
    const val POI = "poi"
    const val PEAK = "mountain_peak"
    const val AIRPORT = "aerodrome_label"
    /** 장소가 든 레이어. 검색이 읽는다. */
    val LAYERS = setOf(POI, PEAK, AIRPORT)
    /** [RawPoi.tags] 에 레이어 이름을 적어 두는 키. */
    const val LAYER_KEY = "@layer"

    /** [LegendItem.tags] 의 값 말고 지도 파일에서 쓰는 subclass 이름들. */
    private val extra: Map<LegendItem, Set<String>> = mapOf(
        LegendItem.POLICE to setOf("diplomatic"),
        LegendItem.SHOP to setOf("books", "car", "car_repair", "car_parts", "art"),
        LegendItem.LODGING to setOf("bed_and_breakfast", "dormitory"),
        LegendItem.TOURISM to setOf("aquarium", "theme_park"),
        LegendItem.HISTORIC to setOf("monument", "fort", "memorial"),
        LegendItem.SPORT to setOf("sports_centre", "pitch", "swimming_pool", "ice_rink"),
        LegendItem.TRAFFIC to setOf("bollard", "border_control", "cycle_barrier", "gate", "lift_gate", "sally_port", "stile", "toll_booth"),
    )

    /** class 만 맞으면 되는 범례(상점은 종류가 너무 많아 subclass 를 다 적지 않는다). */
    private val wild: Map<LegendItem, Set<String>> = mapOf(
        LegendItem.SHOP to setOf("shop", "grocery", "clothing_store", "alcohol_shop", "music", "laundry"),
        LegendItem.RAIL to setOf("railway"),
    )

    /** 다른 범례와 같은 묶음(class)에 들어 있지만 그 범례가 아닌 것(충전소는 주유소가 아니다). */
    private val ignored = setOf("charging_station")

    /** subclass → 범례. 여러 범례에 든 값은 먼저 적힌 범례 것으로 본다. */
    private val bySubclass: Map<String, LegendItem> = HashMap<String, LegendItem>().also { m ->
        for (item in LegendItem.entries) {
            for (v in item.tags.values.flatten() + extra[item].orEmpty()) if (v != "*") m.putIfAbsent(v, item)
        }
    }
    private val byClass: Map<String, LegendItem> = wild.flatMap { (item, cs) -> cs.map { it to item } }.toMap()

    /**
     * subclass 가 아는 값이면 그것으로, 아니면 class 로 고른다. 종교 시설·운동장·안내판처럼
     * subclass 에 종교·종목·안내 종류가 들어 있는 장소는 class 가 장소 종류다.
     */
    fun item(layer: String, cls: String?, subclass: String?): LegendItem? = when {
        layer == PEAK -> LegendItem.NATURE
        layer == AIRPORT -> LegendItem.AIR
        subclass in ignored -> null
        subclass in bySubclass -> bySubclass[subclass]
        else -> byClass[cls] ?: bySubclass[cls]
    }

    fun itemOf(tags: Map<String, String>): LegendItem? = item(tags[LAYER_KEY] ?: POI, tags["class"], tags["subclass"])

    /** 숨긴 범례 때문에 통째로 그리지 않을 레이어(source-layer 이름). */
    fun hiddenLayers(hidden: Set<LegendItem>): Set<String> = buildSet {
        if (LegendItem.NATURE in hidden) add(PEAK)
        if (LegendItem.AIR in hidden) add(AIRPORT)
    }

    /** poi 레이어에서 [hidden] 범례를 빼는 스타일 필터([item] 과 같은 순서로 고른다). 뺄 것이 없으면 null. */
    fun hiddenFilter(hidden: Set<LegendItem>): JSONArray? {
        val subs = bySubclass.filterValues { it in hidden }.keys.sorted()
        val classes = (byClass + bySubclass.filterKeys { it !in byClass }).filterValues { it in hidden }.keys.sorted()
        if (subs.isEmpty() && classes.isEmpty()) return null
        /** [prop] 값이 [values] 에 들면 [yes], 아니면 그 반대. */
        fun among(prop: String, values: List<String>, yes: Boolean): Any =
            if (values.isEmpty()) !yes
            else JSONArray().put("match").put(JSONArray().put("get").put(prop)).put(JSONArray(values)).put(yes).put(!yes)
        return JSONArray().put("case")
            .put(among("subclass", (bySubclass.keys + ignored).sorted(), true))
            .put(among("subclass", subs, false))
            .put(among("class", classes, false))
    }
}

/** 검색어와 맞는 범례. 이름(번역된 라벨) 또는 영어 태그 값에 검색어가 들어 있으면 맞다. */
fun matchLegend(query: String, label: (LegendItem) -> String): List<LegendItem> {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return emptyList()
    return LegendItem.entries.filter { it.searchable && (label(it).lowercase().contains(q) || (q.length >= 2 && it.keywords.any { k -> k.contains(q) })) }
}
