package com.magicconch.survival.map

// doomplayer.devset.uk 미러에서 제공하는 48개 지도: 고위험 국가·지역과 주요 국가.
// 경로는 maps/v6(PMTiles) 기준이다. 크기는 대한민국·코소보만 잰 값이고, 나머지는 예전 .map 크기의 1.4배로 어림했다
// (tools/maplibre/build_maps.py 가 끝에 적어 주는 값으로 맞춘다).

enum class MapGroup { ASIA, EUROPE, AFRICA, NA, CA, SA, OCEANIA }

/** [id] 는 설정 키, [path] 는 BASE 아래 경로, [isos] 는 국가명을 기기 언어로 바꾸는 데 쓴다(쉼표 구분). */
data class CatalogEntry(val id: String, val group: MapGroup, val path: String, val isos: String, val sub: String, val bytes: Long, val fallback: String)

/** 분쟁·정세 불안·재난 위험이 큰 지역(참고용, 상황은 바뀐다). */
internal val MAP_UNSTABLE: Set<String> = setOf("UA", "IL", "PS", "SY", "YE", "IQ", "IR", "AF", "LB", "MM", "SD", "SS", "SO", "LY", "CD", "CF", "ML", "NE", "BF", "ET", "TD", "CM", "NG", "ER", "HT", "KP", "PK", "MZ", "BY", "MD", "GE", "AM", "AZ", "XK", "TW")

internal val MAP_CATALOG: List<CatalogEntry> = listOf(
    CatalogEntry("afghanistan", MapGroup.ASIA, "asia/afghanistan.pmtiles", "AF", "", 190000000L, "Afghanistan"),
    CatalogEntry("armenia", MapGroup.ASIA, "asia/armenia.pmtiles", "AM", "", 63000000L, "Armenia"),
    CatalogEntry("azerbaijan", MapGroup.ASIA, "asia/azerbaijan.pmtiles", "AZ", "", 76000000L, "Azerbaijan"),
    CatalogEntry("india", MapGroup.ASIA, "asia/india.pmtiles", "IN", "", 2100000000L, "India"),
    CatalogEntry("indonesia", MapGroup.ASIA, "asia/indonesia.pmtiles", "ID", "", 2380000000L, "Indonesia"),
    CatalogEntry("iran", MapGroup.ASIA, "asia/iran.pmtiles", "IR", "", 409000000L, "Iran"),
    CatalogEntry("iraq", MapGroup.ASIA, "asia/iraq.pmtiles", "IQ", "", 140000000L, "Iraq"),
    CatalogEntry("israel-and-palestine", MapGroup.ASIA, "asia/israel-and-palestine.pmtiles", "IL,PS", "", 123000000L, "Israel And Palestine"),
    CatalogEntry("jp", MapGroup.ASIA, "asia/japan.pmtiles", "JP", "", 2240000000L, "Japan"),
    CatalogEntry("lebanon", MapGroup.ASIA, "asia/lebanon.pmtiles", "LB", "", 59000000L, "Lebanon"),
    CatalogEntry("myanmar", MapGroup.ASIA, "asia/myanmar.pmtiles", "MM", "", 440000000L, "Myanmar"),
    CatalogEntry("north-korea", MapGroup.ASIA, "asia/north-korea.pmtiles", "KP", "", 139000000L, "North Korea"),
    CatalogEntry("pakistan", MapGroup.ASIA, "asia/pakistan.pmtiles", "PK", "", 265000000L, "Pakistan"),
    CatalogEntry("ph", MapGroup.ASIA, "asia/philippines.pmtiles", "PH", "", 788000000L, "Philippines"),
    CatalogEntry("kr", MapGroup.ASIA, "asia/south-korea.pmtiles", "KR", "", 378201750L, "South Korea"),
    CatalogEntry("syria", MapGroup.ASIA, "asia/syria.pmtiles", "SY", "", 118000000L, "Syria"),
    CatalogEntry("tw", MapGroup.ASIA, "asia/taiwan.pmtiles", "TW", "", 340000000L, "Taiwan"),
    CatalogEntry("th", MapGroup.ASIA, "asia/thailand.pmtiles", "TH", "", 419000000L, "Thailand"),
    CatalogEntry("vn", MapGroup.ASIA, "asia/vietnam.pmtiles", "VN", "", 389000000L, "Vietnam"),
    CatalogEntry("yemen", MapGroup.ASIA, "asia/yemen.pmtiles", "YE", "", 84000000L, "Yemen"),
    CatalogEntry("belarus", MapGroup.EUROPE, "europe/belarus.pmtiles", "BY", "", 435000000L, "Belarus"),
    CatalogEntry("france", MapGroup.EUROPE, "europe/france.pmtiles", "FR", "", 4620000000L, "France"),
    CatalogEntry("georgia", MapGroup.EUROPE, "europe/georgia.pmtiles", "GE", "", 122000000L, "Georgia"),
    CatalogEntry("germany", MapGroup.EUROPE, "europe/germany.pmtiles", "DE", "", 4200000000L, "Germany"),
    CatalogEntry("great-britain", MapGroup.EUROPE, "europe/great-britain.pmtiles", "GB", "", 2100000000L, "Great Britain"),
    CatalogEntry("kosovo", MapGroup.EUROPE, "europe/kosovo.pmtiles", "XK", "", 35955458L, "Kosovo"),
    CatalogEntry("moldova", MapGroup.EUROPE, "europe/moldova.pmtiles", "MD", "", 116000000L, "Moldova"),
    CatalogEntry("ukraine", MapGroup.EUROPE, "europe/ukraine.pmtiles", "UA", "", 1166000000L, "Ukraine"),
    CatalogEntry("burkina-faso", MapGroup.AFRICA, "africa/burkina-faso.pmtiles", "BF", "", 123000000L, "Burkina Faso"),
    CatalogEntry("cameroon", MapGroup.AFRICA, "africa/cameroon.pmtiles", "CM", "", 365000000L, "Cameroon"),
    CatalogEntry("central-african-republic", MapGroup.AFRICA, "africa/central-african-republic.pmtiles", "CF", "", 217000000L, "Central African Republic"),
    CatalogEntry("chad", MapGroup.AFRICA, "africa/chad.pmtiles", "TD", "", 223000000L, "Chad"),
    CatalogEntry("congo-democratic-republic", MapGroup.AFRICA, "africa/congo-democratic-republic.pmtiles", "CD", "", 676000000L, "Congo Democratic Republic"),
    CatalogEntry("eritrea", MapGroup.AFRICA, "africa/eritrea.pmtiles", "ER", "", 50000000L, "Eritrea"),
    CatalogEntry("ethiopia", MapGroup.AFRICA, "africa/ethiopia.pmtiles", "ET", "", 237000000L, "Ethiopia"),
    CatalogEntry("libya", MapGroup.AFRICA, "africa/libya.pmtiles", "LY", "", 162000000L, "Libya"),
    CatalogEntry("mali", MapGroup.AFRICA, "africa/mali.pmtiles", "ML", "", 290000000L, "Mali"),
    CatalogEntry("mozambique", MapGroup.AFRICA, "africa/mozambique.pmtiles", "MZ", "", 374000000L, "Mozambique"),
    CatalogEntry("niger", MapGroup.AFRICA, "africa/niger.pmtiles", "NE", "", 160000000L, "Niger"),
    CatalogEntry("nigeria", MapGroup.AFRICA, "africa/nigeria.pmtiles", "NG", "", 1021000000L, "Nigeria"),
    CatalogEntry("somalia", MapGroup.AFRICA, "africa/somalia.pmtiles", "SO", "", 266000000L, "Somalia"),
    CatalogEntry("south-sudan", MapGroup.AFRICA, "africa/south-sudan.pmtiles", "SS", "", 223000000L, "South Sudan"),
    CatalogEntry("sudan", MapGroup.AFRICA, "africa/sudan.pmtiles", "SD", "", 356000000L, "Sudan"),
    CatalogEntry("us-midwest", MapGroup.NA, "north-america/us-midwest.pmtiles", "US", "Midwest", 2240000000L, "Us Midwest"),
    CatalogEntry("us-northeast", MapGroup.NA, "north-america/us-northeast.pmtiles", "US", "Northeast", 1540000000L, "Us Northeast"),
    CatalogEntry("us-south", MapGroup.NA, "north-america/us-south.pmtiles", "US", "South", 3920000000L, "Us South"),
    CatalogEntry("us-west", MapGroup.NA, "north-america/us-west.pmtiles", "US", "West", 2940000000L, "Us West"),
    CatalogEntry("haiti-and-domrep", MapGroup.CA, "central-america/haiti-and-domrep.pmtiles", "HT,DO", "", 108000000L, "Haiti And Domrep"),
)
