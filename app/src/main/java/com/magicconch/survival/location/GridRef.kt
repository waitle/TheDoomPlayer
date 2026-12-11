package com.magicconch.survival.location

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * 횡메르카토르(TM) 투영. Snyder, "Map Projections — A Working Manual"(1987) 8장의 급수식이라
 * 중앙 경선에서 몇 도 안쪽에서는 mm 수준으로 맞는다. 위경도는 WGS84 로 보고, UTM-K 의 GRS80 과의 차이(1 mm 미만)는 무시한다.
 */
class TransverseMercator(
    private val lat0Deg: Double,
    private val lon0Deg: Double,
    private val k0: Double,
    private val falseE: Double,
    private val falseN: Double,
) {
    private val a = 6_378_137.0
    private val f = 1 / 298.257222101
    private val e2 = f * (2 - f)
    private val ep2 = e2 / (1 - e2)
    private val m0 = meridian(Math.toRadians(lat0Deg))

    private fun meridian(phi: Double): Double {
        val e4 = e2 * e2
        val e6 = e4 * e2
        return a * (
            (1 - e2 / 4 - 3 * e4 / 64 - 5 * e6 / 256) * phi -
                (3 * e2 / 8 + 3 * e4 / 32 + 45 * e6 / 1024) * sin(2 * phi) +
                (15 * e4 / 256 + 45 * e6 / 1024) * sin(4 * phi) -
                (35 * e6 / 3072) * sin(6 * phi)
            )
    }

    /** 위경도 → (동距, 북距) m */
    fun forward(latDeg: Double, lonDeg: Double): Pair<Double, Double> {
        val phi = Math.toRadians(latDeg)
        val n = a / sqrt(1 - e2 * sin(phi).pow(2))
        val t = tan(phi).pow(2)
        val c = ep2 * cos(phi).pow(2)
        val aa = Math.toRadians(lonDeg - lon0Deg) * cos(phi)
        val x = k0 * n * (aa + (1 - t + c) * aa.pow(3) / 6 + (5 - 18 * t + t * t + 72 * c - 58 * ep2) * aa.pow(5) / 120)
        val y = k0 * (
            meridian(phi) - m0 + n * tan(phi) * (
                aa * aa / 2 + (5 - t + 9 * c + 4 * c * c) * aa.pow(4) / 24 +
                    (61 - 58 * t + t * t + 600 * c - 330 * ep2) * aa.pow(6) / 720
                )
            )
        return (falseE + x) to (falseN + y)
    }

    /** (동距, 북距) m → 위경도 */
    fun inverse(easting: Double, northing: Double): Pair<Double, Double> {
        val x = easting - falseE
        val m = m0 + (northing - falseN) / k0
        val e4 = e2 * e2
        val e6 = e4 * e2
        val mu = m / (a * (1 - e2 / 4 - 3 * e4 / 64 - 5 * e6 / 256))
        val e1 = (1 - sqrt(1 - e2)) / (1 + sqrt(1 - e2))
        val phi1 = mu + (3 * e1 / 2 - 27 * e1.pow(3) / 32) * sin(2 * mu) +
            (21 * e1 * e1 / 16 - 55 * e1.pow(4) / 32) * sin(4 * mu) +
            (151 * e1.pow(3) / 96) * sin(6 * mu) + (1097 * e1.pow(4) / 512) * sin(8 * mu)
        val c1 = ep2 * cos(phi1).pow(2)
        val t1 = tan(phi1).pow(2)
        val n1 = a / sqrt(1 - e2 * sin(phi1).pow(2))
        val r1 = a * (1 - e2) / (1 - e2 * sin(phi1).pow(2)).pow(1.5)
        val d = x / (n1 * k0)
        val phi = phi1 - (n1 * tan(phi1) / r1) * (
            d * d / 2 - (5 + 3 * t1 + 10 * c1 - 4 * c1 * c1 - 9 * ep2) * d.pow(4) / 24 +
                (61 + 90 * t1 + 298 * c1 + 45 * t1 * t1 - 252 * ep2 - 3 * c1 * c1) * d.pow(6) / 720
            )
        val lam = (d - (1 + 2 * t1 + c1) * d.pow(3) / 6 + (5 - 2 * c1 + 28 * t1 - 3 * c1 * c1 + 8 * ep2 + 24 * t1 * t1) * d.pow(5) / 120) / cos(phi1)
        return Math.toDegrees(phi) to lon0Deg + Math.toDegrees(lam)
    }
}

/** UTM 좌표. [band] 는 위도대 글자(C..X), 남반구 북距에는 10,000 km 가 더해져 있다. */
data class Utm(val zone: Int, val band: Char, val easting: Double, val northing: Double)

/**
 * 격자 좌표: UTM, MGRS(군사 격자), 국가지점번호(한국).
 * 출력은 모두 칸의 남서쪽 모서리로 자른 값이고(반올림하면 옆 칸 번호가 된다), 읽을 때는 그 칸의 가운데를 돌려준다.
 */
object GridRef {
    private const val BANDS = "CDEFGHJKLMNPQRSTUVWX"
    private val COL_SETS = arrayOf("STUVWXYZ", "ABCDEFGH", "JKLMNPQR") // zone % 3 == 0, 1, 2
    private const val ROWS = "ABCDEFGHJKLMNPQRSTUV"

    // ---- UTM ----

    fun utmZone(lat: Double, lon: Double): Int {
        var z = floor((lon + 180) / 6).toInt() + 1
        if (z > 60) z = 60
        // 노르웨이 남서부와 스발바르의 예외 구역
        if (lat >= 56 && lat < 64 && lon >= 3 && lon < 12) z = 32
        if (lat >= 72 && lat < 84) {
            z = when {
                lon >= 0 && lon < 9 -> 31
                lon >= 9 && lon < 21 -> 33
                lon >= 21 && lon < 33 -> 35
                lon >= 33 && lon < 42 -> 37
                else -> z
            }
        }
        return z
    }

    private fun bandOf(lat: Double): Char = BANDS[((lat + 80) / 8).toInt().coerceIn(0, BANDS.length - 1)]

    private fun utmProjection(zone: Int, south: Boolean) =
        TransverseMercator(0.0, zone * 6.0 - 183.0, 0.9996, 500_000.0, if (south) 10_000_000.0 else 0.0)

    /** 극지방(남위 80° 아래, 북위 84° 위)은 UPS 를 써야 하므로 null. */
    fun toUtm(lat: Double, lon: Double): Utm? {
        if (lat < -80 || lat > 84) return null
        val zone = utmZone(lat, lon)
        val (e, n) = utmProjection(zone, lat < 0).forward(lat, lon)
        return Utm(zone, bandOf(lat), e, n)
    }

    fun fromUtm(zone: Int, south: Boolean, easting: Double, northing: Double): Pair<Double, Double> =
        utmProjection(zone, south).inverse(easting, northing)

    fun formatUtm(u: Utm): String = "%d%c %d E %d N".format(java.util.Locale.US, u.zone, u.band, floor(u.easting).toLong(), floor(u.northing).toLong())

    // ---- MGRS ----

    /** 예: "52S CG 23495 59651". [digits] 는 동距·북距 자릿수(5 = 1 m, 4 = 10 m). */
    fun toMgrs(lat: Double, lon: Double, digits: Int = 5): String? {
        val u = toUtm(lat, lon) ?: return null
        val col = COL_SETS[u.zone % 3][(floor(u.easting / 100_000).toInt() - 1).coerceIn(0, 7)]
        val rowIdx = (floor(u.northing / 100_000).toInt() + if (u.zone % 2 == 0) 5 else 0) % 20
        val row = ROWS[rowIdx]
        val div = 10.0.pow(5 - digits)
        val e = floor((u.easting % 100_000) / div).toLong()
        val n = floor((u.northing % 100_000) / div).toLong()
        val fmt = "%0${digits}d"
        return "%d%c %c%c %s %s".format(java.util.Locale.US, u.zone, u.band, col, row, fmt.format(e), fmt.format(n))
    }

    private val MGRS = Regex("""^(\d{1,2})\s*([C-HJ-NP-X])\s*([A-HJ-NP-Z])([A-HJ-NP-V])\s*(\d+)\s*(\d*)$""")

    /** MGRS 를 읽는다. 동距·북距가 공백으로 나뉘거나 붙어 있어도 되고, 자릿수는 서로 같아야 한다. */
    fun parseMgrs(input: String): Pair<Double, Double>? {
        val m = MGRS.matchEntire(input.trim().uppercase().replace(Regex("\\s+"), " ")) ?: return null
        val zone = m.groupValues[1].toInt()
        if (zone !in 1..60) return null
        val band = m.groupValues[2][0]
        val col = m.groupValues[3][0]
        val row = m.groupValues[4][0]
        // 두 묶음으로 나눠 적었으면 길이가 같아야 한다("234 59651" 을 2345/9651 로 다시 나누지 않는다).
        if (m.groupValues[6].isNotEmpty() && m.groupValues[5].length != m.groupValues[6].length) return null
        val digits = (m.groupValues[5] + m.groupValues[6])
        if (digits.length % 2 != 0 || digits.length > 10) return null
        val half = digits.length / 2
        val colIdx = COL_SETS[zone % 3].indexOf(col)
        if (colIdx < 0) return null
        val rowIdx = ((ROWS.indexOf(row) - if (zone % 2 == 0) 5 else 0) + 20) % 20
        val cell = 10.0.pow(5 - half)
        val e = if (half == 0) 0.0 else digits.substring(0, half).toDouble() * cell
        val n = if (half == 0) 0.0 else digits.substring(half).toDouble() * cell
        val easting = (colIdx + 1) * 100_000.0 + e + cell / 2
        val south = band < 'N'
        // 행 글자는 2,000 km 마다 되풀이된다. 위도대 아래쪽 경계의 북距(중앙 경선에서 가장 작다)보다 크거나 같은 첫 값을 고른다.
        val bandLat = -80.0 + 8 * BANDS.indexOf(band)
        val minN = utmProjection(zone, south).forward(bandLat, zone * 6.0 - 183.0).second
        var northing = rowIdx * 100_000.0 + n + cell / 2
        while (northing < minN - 100_000) northing += 2_000_000.0
        val (lat, lon) = fromUtm(zone, south, easting, northing)
        if (bandOf(lat) != band && abs(lat - (bandLat + 4)) > 5) return null
        return lat to lon
    }

    // ---- 국가지점번호 ----
    // 도로명주소법 시행령 제37조: 기준점은 UTM-K 원점(동경 127.5°, 북위 38°, E 1,000 km, N 2,000 km)에서
    // 서쪽 300 km, 남쪽 700 km 지점. 100 km 격자마다 한글 한 자(가나다…), 그 안은 10 m 칸 4자리씩.

    private val utmK = TransverseMercator(38.0, 127.5, 0.9996, 1_000_000.0, 2_000_000.0)
    private const val HANGUL = "가나다라마바사아자차카타파하"
    private const val ORIGIN_E = 700_000.0
    private const val ORIGIN_N = 1_300_000.0

    /**
     * 대한민국 땅과 가까운 섬(대략 북위 33–38.7°, 동경 124.5–131.95°) 밖이면 null. 예: "다사 5390 5195".
     * 국가지점번호는 남한에만 매기므로 규슈·쓰시마(남동쪽 모서리)는 뺀다. 휴전선 근처 북한 땅 일부는 걸러지지 않는다.
     */
    fun inKoreaArea(lat: Double, lon: Double): Boolean {
        if (lat !in 33.0..38.7 || lon !in 124.5..131.95) return false
        if (lat < 34.55 && lon > 128.6) return false // 쓰시마 남부·규슈 북부·야마구치
        if (lat < 34.75 && lon in 129.1..129.6) return false // 쓰시마 북부
        return true
    }

    fun toKoreanGrid(lat: Double, lon: Double): String? {
        if (!inKoreaArea(lat, lon)) return null
        val (e, n) = utmK.forward(lat, lon)
        val xi = floor((e - ORIGIN_E) / 100_000).toInt()
        val yi = floor((n - ORIGIN_N) / 100_000).toInt()
        if (xi !in HANGUL.indices || yi !in HANGUL.indices) return null
        val x = floor(((e - ORIGIN_E) % 100_000) / 10).toInt()
        val y = floor(((n - ORIGIN_N) % 100_000) / 10).toInt()
        return "%c%c %04d %04d".format(HANGUL[xi], HANGUL[yi], x, y)
    }

    private val KGRID = Regex("""^([가-하])\s*([가-하])\s*(\d*)\s*(\d*)$""")

    /** "다사 5390 5195", "다사53905195", "다사 539 519"(100 m) 를 읽는다. */
    fun parseKoreanGrid(input: String): Pair<Double, Double>? {
        val m = KGRID.matchEntire(input.trim().replace(Regex("\\s+"), " ")) ?: return null
        val xi = HANGUL.indexOf(m.groupValues[1][0])
        val yi = HANGUL.indexOf(m.groupValues[2][0])
        if (xi < 0 || yi < 0) return null
        if (m.groupValues[4].isNotEmpty() && m.groupValues[3].length != m.groupValues[4].length) return null
        val digits = m.groupValues[3] + m.groupValues[4]
        // 숫자가 없으면 "바다"·"사자" 같은 낱말도 100 km 칸으로 읽히므로 적어도 한 자리씩은 있어야 한다.
        if (digits.length < 2 || digits.length % 2 != 0 || digits.length > 8) return null
        val half = digits.length / 2
        val cell = 10.0.pow(5 - half) // 4자리 = 10 m
        val x = if (half == 0) 0.0 else digits.substring(0, half).toDouble() * cell
        val y = if (half == 0) 0.0 else digits.substring(half).toDouble() * cell
        return utmK.inverse(ORIGIN_E + xi * 100_000 + x + cell / 2, ORIGIN_N + yi * 100_000 + y + cell / 2)
    }

    /** 위의 두 격자 중 하나로 읽는다. */
    fun parse(input: String): Pair<Double, Double>? = parseKoreanGrid(input) ?: parseMgrs(input)
}
