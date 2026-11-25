package com.magicconch.survival.map

import com.magicconch.survival.location.Geo
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.tan

/** 지도에 늘 올려 두는 안전 시설 핀 하나. [minZoom] 은 이 핀이 보이기 시작하는 지도 배율(MapLibre 의 정수 배율)이다. */
class SafetyPin(val hit: PoiHit, val minZoom: Int)

/**
 * 핀이 겹쳐 쌓이지 않게 솎는다. 지도를 화면 칸으로 나눠, 한 칸에서는 가장 앞선 점 하나만 보인다.
 * 배율이 한 단계 오르면 칸이 절반 크기가 되어 더 많은 점이 보인다.
 *
 * 칸은 지도 전체에 고정된 격자라서, 어느 점이 보이는지는 지도를 어디로 옮겼는지와 상관없다.
 * 그래서 핀을 한 번 지도에 올려 두면 옮기거나 확대·축소할 때 다시 고를 필요가 없고, 다시 읽어도 보이던 핀이 바뀌지 않는다.
 */
object PinThin {
    /** MapLibre 배율 0 에서 세계 한 변의 길이(dp). 배율이 1 오를 때마다 두 배가 된다. */
    private const val WORLD_DP = 512.0

    /** 넣지 않을 점(읽어 둔 배율 범위에서는 보이지 않는다). */
    const val NEVER = Int.MAX_VALUE

    /** 경도 → 웹 메르카토르 가로 자리(0..1). */
    fun mercX(lon: Double): Double = (lon + 180.0) / 360.0

    /** 위도 → 웹 메르카토르 세로 자리(0..1, 북쪽이 0). */
    fun mercY(lat: Double): Double {
        val r = Math.toRadians(lat.coerceIn(-85.0511, 85.0511))
        return (1.0 - ln(tan(r) + 1.0 / kotlin.math.cos(r)) / PI) / 2.0
    }

    /**
     * 점마다 보이기 시작하는 배율. 점은 앞선 것이 이긴다(늘 같은 순서로 넣어야 결과가 같다).
     * 배율 z 에서 한 변이 [cellDp] 인 칸마다 가장 앞선 점 하나만 보이고, 한 번 보인 점은 더 확대해도 계속 보인다.
     * [fromZoom] 보다 낮은 배율에서 보일 점은 [fromZoom], [toZoom] 까지도 보이지 않는 점은 [NEVER] 다.
     */
    fun minZooms(lats: DoubleArray, lons: DoubleArray, cellDp: Double, fromZoom: Int, toZoom: Int): IntArray {
        val n = lats.size
        val out = IntArray(n) { NEVER }
        if (n == 0) return out
        val xs = DoubleArray(n) { mercX(lons[it]) }
        val ys = DoubleArray(n) { mercY(lats[it]) }
        val taken = HashSet<Long>(n * 2)
        var left = n
        for (z in fromZoom..toZoom) {
            if (left == 0) break
            val cells = WORLD_DP * 2.0.pow(z) / cellDp
            taken.clear()
            for (i in 0 until n) {
                val key = (floor(xs[i] * cells).toLong() shl 32) xor (floor(ys[i] * cells).toLong() and 0xFFFFFFFFL)
                // 칸에 처음 들어온 점이 그 칸의 주인이다. 낮은 배율에서 이미 보이던 점은 늘 자기 칸의 주인이다.
                if (taken.add(key) && out[i] == NEVER) { out[i] = z; left-- }
            }
        }
        return out
    }
}

/**
 * 지도에 늘 올리는 안전 시설 핀을 화면보다 넓게 한 번에 읽어 두기 위한 범위 계산.
 * 읽어 둔 범위 안에서는 지도를 옮기거나 확대·축소해도 다시 읽지 않는다(지도가 이미 가진 핀을 바로 그린다).
 */
object SafetyPins {
    /** 화면 반지름(그 배율 단계에서 가장 넓게 보일 때)의 몇 배까지 읽어 둘지. */
    const val LOAD_FACTOR = 2.0
    /** 읽어 둔 반지름의 이만큼을 옮기면 다시 읽는다. 화면이 읽어 둔 범위 끝에 닿기 전에 미리 읽는다. */
    const val RELOAD_SHIFT = 0.25

    /**
     * 한 단계 더 확대해야 보이는 핀을 담아 둘 범위(읽은 반지름에 대한 비율). 확대하면 화면이 절반으로 좁아지므로 그만큼만 담는다.
     * 화면 반지름은 읽은 반지름의 1/4 이하가 되고, 다시 읽기 전까지 중심이 1/4 까지 옮겨질 수 있어 절반이면 화면을 덮는다.
     */
    const val NEXT_LEVEL_REACH = 0.5

    /** 읽어 둔 범위. [zoom] 은 읽을 때의 MapLibre 정수 배율. */
    class Area(val center: LatLong, val radius: Double, val zoom: Int)

    fun zoomLevel(zoom: Double): Int = floor(zoom).toInt()

    /**
     * 읽을 반지름(미터). [viewRadius] 는 지금 화면의 반지름, [zoom] 은 MapLibre 배율(소수)이다.
     * 같은 배율 단계 안에서 축소하면 화면이 두 배까지 넓어지므로, 그 단계에서 가장 넓은 화면을 기준으로 잡는다.
     */
    fun loadRadius(viewRadius: Double, zoom: Double, maxMeters: Double): Double =
        (LOAD_FACTOR * viewRadius * 2.0.pow(zoom - floor(zoom))).coerceAtMost(maxMeters)

    /**
     * [center] 에서 [radius] 미터 안에서 읽은 자리마다, 지도에 보이기 시작할 배율. 올리지 않을 자리는 [PinThin.NEVER] 다.
     * 지금 배율 단계 [zoom] 의 한 단계 아래부터 한 단계 위까지 보일 자리를 담아, 확대·축소하면 다시 읽기를 기다리지 않고 보인다.
     * [from] 은 이 종류가 보이기 시작하는 배율로, 그보다 낮은 배율에서는 보이지 않는다.
     * 한 단계 확대해야 보이는 자리는 가까운 곳([NEXT_LEVEL_REACH])만 담는다. 확대한 화면은 좁아서 먼 곳은 쓸 일이 없다.
     */
    fun minZooms(lats: DoubleArray, lons: DoubleArray, center: LatLong, radius: Double, cellDp: Double, zoom: Int, from: Int): IntArray {
        val out = PinThin.minZooms(lats, lons, cellDp, zoom - 1, zoom + 1)
        val near = radius * NEXT_LEVEL_REACH
        for (i in out.indices) {
            if (out[i] == PinThin.NEVER) continue
            val z = maxOf(out[i], from)
            out[i] = when {
                z > zoom + 1 -> PinThin.NEVER
                z > zoom && Geo.distance(center.latitude, center.longitude, lats[i], lons[i]) > near -> PinThin.NEVER
                else -> z
            }
        }
        return out
    }

    /** 다시 읽어야 하는지. 읽어 둔 것이 없거나, 배율 단계가 바뀌었거나, 읽어 둔 범위의 가장자리로 다가갔을 때다. */
    fun stale(area: Area?, center: LatLong, zoom: Double): Boolean {
        if (area == null || zoomLevel(zoom) != area.zoom) return true
        return Geo.distance(area.center.latitude, area.center.longitude, center.latitude, center.longitude) > area.radius * RELOAD_SHIFT
    }
}
