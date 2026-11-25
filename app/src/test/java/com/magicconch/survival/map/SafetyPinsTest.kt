package com.magicconch.survival.map

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos

class SafetyPinsTest {
    private val seoul = LatLong(37.5665, 126.9780)

    /** 배율 [z] 에서 가로 [dp] 만큼 떨어진 경도 차이. */
    private fun lonOfDp(dp: Double, z: Int) = dp * 360.0 / (512.0 * (1 shl z))

    /** 서울에서 동쪽으로 [meters] 옮긴 곳. */
    private fun east(meters: Double) =
        LatLong(seoul.latitude, seoul.longitude + meters / (111_320.0 * cos(Math.toRadians(seoul.latitude))))

    @Test
    fun `메르카토르 자리는 알려진 값과 맞는다`() {
        assertEquals(0.5, PinThin.mercX(0.0), 1e-12)
        assertEquals(0.0, PinThin.mercX(-180.0), 1e-12)
        assertEquals(0.5, PinThin.mercY(0.0), 1e-12)
        assertEquals(0.0, PinThin.mercY(85.0511), 1e-6)
        assertEquals(1.0, PinThin.mercY(-90.0), 1e-6) // 극지는 지도 끝으로 잘라 낸다.
        assertTrue(PinThin.mercY(seoul.latitude) < 0.5) // 북반구는 위쪽
    }

    @Test
    fun `한 칸에는 앞선 점 하나만 보이고 확대하면 나머지가 차례로 보인다`() {
        // 배율 10 의 96dp 칸 하나 안에, 왼쪽 위 모서리에서 10·20·60dp 떨어진 세 점.
        val z = 10
        val cell = 96.0
        val cells = 512.0 * (1 shl z) / cell
        val lon0 = Math.floor((seoul.longitude + 180.0) / 360.0 * cells) / cells * 360.0 - 180.0
        val lons = doubleArrayOf(lon0 + lonOfDp(10.0, z), lon0 + lonOfDp(20.0, z), lon0 + lonOfDp(60.0, z))
        val lats = DoubleArray(3) { seoul.latitude }

        val zooms = PinThin.minZooms(lats, lons, cell, z, z + 4)
        // 배율 10: 셋이 한 칸 → 첫 점만. 배율 11(칸 48dp): 60dp 떨어진 점이 옆 칸. 배율 13(칸 12dp): 20dp 떨어진 점이 옆 칸.
        assertArrayEquals(intArrayOf(10, 13, 11), zooms)
    }

    @Test
    fun `시작 배율보다 먼저 보일 점은 시작 배율로, 끝까지 가려지는 점은 넣지 않는다`() {
        val lats = doubleArrayOf(seoul.latitude, seoul.latitude, seoul.latitude + 1.0)
        val lons = doubleArrayOf(seoul.longitude, seoul.longitude, seoul.longitude)
        // 같은 자리의 두 점은 아무리 확대해도 한 칸이다. 1도 떨어진 점은 배율 12 에서 이미 다른 칸이다.
        assertArrayEquals(intArrayOf(12, PinThin.NEVER, 12), PinThin.minZooms(lats, lons, 96.0, 12, 14))
        assertEquals(0, PinThin.minZooms(DoubleArray(0), DoubleArray(0), 96.0, 12, 14).size)
        // 범위가 비면 아무것도 넣지 않는다.
        assertArrayEquals(intArrayOf(PinThin.NEVER), PinThin.minZooms(doubleArrayOf(37.0), doubleArrayOf(127.0), 96.0, 5, 4))
    }

    @Test
    fun `보이는 점은 읽은 범위와 상관없이 같다`() {
        // 가로로 30dp(배율 12)씩 늘어선 40 곳. 같은 순서로 넣으면, 일부만 읽어도 두 범위에 다 든 점의 배율은 같다.
        val z = 12
        val lons = DoubleArray(40) { seoul.longitude + lonOfDp(30.0 * it, z) }
        val lats = DoubleArray(40) { seoul.latitude }
        val all = PinThin.minZooms(lats, lons, 96.0, z - 1, z + 1)
        val shown = all.indices.filter { all[it] <= z }
        assertTrue(shown.size in 10..14) // 1200dp 에 96dp 칸 → 12~13 곳
        // 칸 주인은 그 칸에서 가장 앞선 점이다. 칸이 통째로 든 범위(여기서는 칸 경계에서 자른 뒷부분)만 읽어도 같은 점이 보인다.
        val cells = 512.0 * (1 shl z) / 96.0
        val cut = (1 until 40).first { i ->
            Math.floor(PinThin.mercX(lons[i]) * cells) != Math.floor(PinThin.mercX(lons[i - 1]) * cells) &&
                Math.floor(PinThin.mercX(lons[i]) * cells / 2) != Math.floor(PinThin.mercX(lons[i - 1]) * cells / 2)
        }
        val part = PinThin.minZooms(lats.copyOfRange(cut, 40), lons.copyOfRange(cut, 40), 96.0, z - 1, z + 1)
        assertArrayEquals(all.copyOfRange(cut, 40), part)
    }

    @Test
    fun `더 확대해 읽어도 보이던 점은 계속 보인다`() {
        val z = 12
        val lons = DoubleArray(60) { seoul.longitude + lonOfDp(17.0 * it, z) }
        val lats = DoubleArray(60) { seoul.latitude + lonOfDp(11.0 * (it % 7), z) }
        val low = PinThin.minZooms(lats, lons, 72.0, z - 1, z + 1)
        val high = PinThin.minZooms(lats, lons, 72.0, z, z + 2)
        for (i in low.indices) {
            // 배율 z 에서 보이던 점은, 한 단계 확대해 다시 읽어도 배율 z+1 에서 보인다.
            if (low[i] <= z + 1) assertTrue("점 $i", high[i] <= z + 1)
            if (high[i] <= z + 1) assertTrue("점 $i", low[i] <= z + 1)
        }
    }

    @Test
    fun `읽을 범위는 그 배율 단계에서 가장 넓은 화면의 두 배이고 한도를 넘지 않는다`() {
        assertEquals(2_000.0, SafetyPins.loadRadius(1_000.0, 13.0, 20_000.0), 1e-6)
        // 13.5 에서 13.0 까지 축소하면 화면이 √2 배 넓어진다.
        assertEquals(2_000.0 * Math.sqrt(2.0), SafetyPins.loadRadius(1_000.0, 13.5, 20_000.0), 1e-6)
        assertEquals(20_000.0, SafetyPins.loadRadius(50_000.0, 8.2, 20_000.0), 1e-6)
        assertEquals(13, SafetyPins.zoomLevel(13.99))
        assertEquals(14, SafetyPins.zoomLevel(14.0))
    }

    @Test
    fun `읽어 둔 범위의 가장자리로 다가가거나 배율 단계가 바뀌면 다시 읽는다`() {
        assertTrue(SafetyPins.stale(null, seoul, 13.2))
        val area = SafetyPins.Area(seoul, 4_000.0, 13)
        assertFalse(SafetyPins.stale(area, seoul, 13.0))
        assertFalse(SafetyPins.stale(area, seoul, 13.99))
        assertFalse(SafetyPins.stale(area, east(900.0), 13.5))
        assertTrue(SafetyPins.stale(area, east(1_100.0), 13.5))
        assertTrue(SafetyPins.stale(area, seoul, 14.0))
        assertTrue(SafetyPins.stale(area, seoul, 12.99))
    }

    @Test
    fun `한도에 걸리면 화면이 읽어 둔 범위보다 넓어도 한도까지만 읽는다`() {
        // 많이 축소한 화면(반지름 60km)에서는 20km 까지만 읽는다. 그 밖의 화면 가장자리에는 핀이 없다.
        val radius = SafetyPins.loadRadius(60_000.0, 9.0, 20_000.0)
        assertEquals(20_000.0, radius, 1e-6)
        assertTrue(radius < 60_000.0)
        // 다시 읽는 기준도 한도에 맞춰 줄어든다(5km 를 옮기면 다시 읽는다).
        val area = SafetyPins.Area(seoul, radius, 9)
        assertFalse(SafetyPins.stale(area, east(4_900.0), 9.4))
        assertTrue(SafetyPins.stale(area, east(5_100.0), 9.4))
    }

    @Test
    fun `한 단계 확대해야 보이는 핀은 가까운 곳만 담는다`() {
        // 배율 12 의 96dp 칸 하나에 두 점씩, 가까운 곳(중심)과 먼 곳(동쪽 3km)에 둔다. 칸의 둘째 점은 배율 13 부터 보인다.
        val z = 12
        val cells = 512.0 * (1 shl z) / 96.0
        fun cellStart(lon: Double) = Math.floor((lon + 180.0) / 360.0 * cells) / cells * 360.0 - 180.0
        val nearLon = cellStart(seoul.longitude)
        val farLon = cellStart(east(3_000.0).longitude)
        val lons = doubleArrayOf(nearLon + lonOfDp(10.0, z), nearLon + lonOfDp(70.0, z), farLon + lonOfDp(10.0, z), farLon + lonOfDp(70.0, z))
        val lats = DoubleArray(4) { seoul.latitude }
        val center = LatLong(seoul.latitude, nearLon)

        // 읽은 반지름 4km: 지금 배율에서 보이는 점은 먼 곳도 담고, 확대해야 보이는 점은 2km 안의 것만 담는다.
        assertArrayEquals(intArrayOf(11, 13, 11, PinThin.NEVER), SafetyPins.minZooms(lats, lons, center, 4_000.0, 96.0, z, 0))
        // 반지름이 넉넉하면 먼 곳의 것도 담는다.
        assertArrayEquals(intArrayOf(11, 13, 11, 13), SafetyPins.minZooms(lats, lons, center, 12_000.0, 96.0, z, 0))
    }

    @Test
    fun `종류가 보이기 시작하는 배율보다 먼저 보이지 않는다`() {
        val z = 12
        val cells = 512.0 * (1 shl z) / 96.0
        val lon0 = Math.floor((seoul.longitude + 180.0) / 360.0 * cells) / cells * 360.0 - 180.0
        val lons = doubleArrayOf(lon0 + lonOfDp(10.0, z), lon0 + lonOfDp(70.0, z))
        val lats = DoubleArray(2) { seoul.latitude }
        val center = LatLong(seoul.latitude, lon0)
        // 배율 12 부터 보이는 종류: 더 낮은 배율에서 보일 점도 12 부터다.
        assertArrayEquals(intArrayOf(12, 13), SafetyPins.minZooms(lats, lons, center, 4_000.0, 96.0, z, 12))
        // 배율 13 부터 보이는 종류를 배율 12 에서 미리 읽으면 모두 13 부터 보이고, 먼 곳은 담지 않는다.
        assertArrayEquals(intArrayOf(13, 13), SafetyPins.minZooms(lats, lons, center, 4_000.0, 96.0, z, 13))
        assertArrayEquals(intArrayOf(PinThin.NEVER, PinThin.NEVER), SafetyPins.minZooms(lats, lons, east(5_000.0), 4_000.0, 96.0, z, 13))
        // 두 단계 넘게 확대해야 보이는 종류는 담지 않는다.
        assertArrayEquals(intArrayOf(PinThin.NEVER, PinThin.NEVER), SafetyPins.minZooms(lats, lons, center, 4_000.0, 96.0, z, 14))
    }
}
