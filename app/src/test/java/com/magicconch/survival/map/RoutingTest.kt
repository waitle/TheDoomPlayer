package com.magicconch.survival.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import com.magicconch.survival.location.Geo
import java.io.File
import java.util.concurrent.CancellationException

class RoutingTest {

    @Test fun projectionKeepsLongLastSegmentAndDoesNotArriveOffRoute() {
        val pts = listOf(LatLong(37.0, 127.0), LatLong(37.002, 127.0))
        val end = RouteStep(1, Turn.ARRIVE, 0, 0, pts.last())
        val tracker = RouteTracker(Route(TravelMode.WALK, pts, 222, 180, 0, listOf(end)))
        val middle = tracker.progress(37.0011, 127.0)
        assertEquals(100.0, middle.remaining, 0.5)
        assertEquals(middle.remaining, middle.toNext, 0.001)
        assertEquals(end, middle.next)
        assertFalse(middle.arrived)
        val side = tracker.progress(37.002, 127.001)
        assertTrue(side.offRoute > 80)
        assertFalse(side.arrived)
        assertTrue(tracker.progress(37.002, 127.0).arrived)
        assertFalse(tracker.progress(37.002, 127.0, LatLong(37.003, 127.0)).arrived)
    }

    @Test fun turnsStayAheadUntilTheProjectedPositionPassesThem() {
        val t = RouteTracker(lRoute())
        val p = t.progress(37.0096, 127.0)
        assertEquals(Turn.RIGHT, p.next?.turn)
        assertEquals(44.5, p.toNext, 0.5)
        assertEquals(Turn.ARRIVE, t.progress(37.01, 127.0001).next?.turn)
    }

    @Test fun navigationRequiresRecentAllowedLocation() {
        assertTrue(canNavigate(true, true, 60_000L))
        assertFalse(canNavigate(true, true, 60_001L))
        assertFalse(canNavigate(false, true, 0L))
        assertFalse(canNavigate(true, false, 0L))
        assertFalse(canNavigate(true, true, null))
    }

    @Test fun tileNamesFollowSouthWestCorner() {
        assertEquals("E125_N35", RouteSegments.tileName(37.56, 126.97))
        assertEquals("W5_N50", RouteSegments.tileName(51.5, -0.12))
        assertEquals("E150_S35", RouteSegments.tileName(-33.86, 151.2))
        assertEquals("W75_S15", RouteSegments.tileName(-12.04, -73.0))
        assertEquals("E0_N0", RouteSegments.tileName(0.0, 0.0))
    }

    @Test fun boxCoversEveryTouchedTile() {
        // 대한민국 지도 범위는 북위 33~39, 동경 124~132 → 칸 4개(E120/E125/E130 × N30/N35 중 걸치는 것).
        val tiles = RouteSegments.tilesFor(33.0, 124.5, 38.9, 131.9)
        assertEquals(setOf("E120_N30", "E125_N30", "E130_N30", "E120_N35", "E125_N35", "E130_N35"), tiles.toSet())
    }

    @Test fun missingTilesAreReportedBeforeRouting() {
        val empty = kotlin.io.path.createTempDirectory("seg").toFile()
        try {
            val out = OfflineRouter(empty, profiles()).route(LatLong(37.5663, 126.9779), LatLong(37.5796, 126.977), TravelMode.WALK)
            assertEquals(RouteOutcome.NoData(listOf("E125_N35")), out)
        } finally { empty.deleteRecursively() }
    }

    @Test fun cancellationBeforeTheEngineStartsIsHonored() {
        val router = OfflineRouter(File("missing-segments"), profiles())
        router.cancel()
        assertThrows(CancellationException::class.java) {
            router.route(LatLong(37.5663, 126.9779), LatLong(37.5796, 126.977), TravelMode.WALK)
        }
    }

    /** 실제 길찾기 데이터로 서울시청 → 경복궁. 환경변수 BROUTER_SEGMENTS=<.rd5 폴더> 가 있을 때만 돈다. */
    @Test fun routesThroughSeoulWithRealSegments() {
        val dir = System.getenv("BROUTER_SEGMENTS")?.let(::File)
        assumeTrue(dir != null && File(dir, "E125_N35.rd5").isFile)
        val router = OfflineRouter(dir!!, profiles())
        for (mode in TravelMode.entries) {
            val out = router.route(LatLong(37.5663, 126.9779), LatLong(37.5796, 126.9770), mode)
            assertTrue("$mode: $out", out is RouteOutcome.Found)
            val r = (out as RouteOutcome.Found).route
            println("$mode ${r.meters}m ${r.seconds}s points=${r.points.size} steps=${r.steps.map { "${it.turn}@${it.meters}" }}")
            // 직선거리 약 1.5 km. 길로는 그보다 길고, 터무니없이 돌아가지 않는다.
            assertTrue("$mode ${r.meters}", r.meters in 1400..6000)
            assertTrue(r.seconds > 0)
            assertEquals(Turn.ARRIVE, r.steps.last().turn)
            assertTrue(Geo.distance(r.points.first().latitude, r.points.first().longitude, 37.5663, 126.9779) < 200)
            assertTrue(Geo.distance(r.points.last().latitude, r.points.last().longitude, 37.5796, 126.977) < 200)
        }
    }

    @Test fun backupRouteTakesDifferentRoadsInSeoul() {
        val dir = System.getenv("BROUTER_SEGMENTS")?.let(::File)
        assumeTrue(dir != null && File(dir, "E125_N35.rd5").isFile)
        val router = OfflineRouter(dir!!, profiles())
        val from = LatLong(37.5663, 126.9779)
        val to = LatLong(37.5796, 126.9770)
        val main = (router.route(from, to, TravelMode.WALK) as RouteOutcome.Found).route
        val other = requireNotNull(router.backupRoute(main))
        assertTrue(other.route.points != main.points && other.overlap in 0..94)
        assertTrue(other.route.meters <= main.meters * 2)
        assertTrue(other.route.steps.last().turn == Turn.ARRIVE)
        println("Backup: ${main.meters}m, ${other.route.meters}m, shared ${other.overlap}%")
    }

    @Test fun reportsIntersectTheRemainingRouteBetweenWaypoints() {
        val points = listOf(LatLong(37.0, 127.0), LatLong(37.002, 127.0), LatLong(37.004, 127.0))
        assertTrue(routeEntersAvoidance(points, LatLong(37.001, 127.0001)))
        assertFalse(routeEntersAvoidance(points, LatLong(37.001, 127.0001), startIndex = 1))
        assertFalse(routeEntersAvoidance(points, LatLong(37.001, 127.001)))
    }

    @Test fun routeAvoidsAnObstructionOnTheOriginalSeoulWalk() {
        val dir = System.getenv("BROUTER_SEGMENTS")?.let(::File)
        assumeTrue(dir != null && File(dir, "E125_N35.rd5").isFile)
        val router = OfflineRouter(dir!!, profiles())
        val start = LatLong(37.5663, 126.9779)
        val end = LatLong(37.5796, 126.9770)
        val original = router.route(start, end, TravelMode.WALK) as RouteOutcome.Found
        val point = original.route.points[original.route.points.size / 2]
        assertTrue(routeEntersAvoidance(original.route.points, point))
        val alternate = router.route(start, end, TravelMode.WALK, avoid = point)
        assertTrue("$alternate", alternate is RouteOutcome.Found)
        assertFalse(routeEntersAvoidance((alternate as RouteOutcome.Found).route.points, point))
        assertTrue(router.route(start, end, TravelMode.WALK, avoid = end) is RouteOutcome.NotFound)
    }

    @Test fun shelterSearchRecognizesSeparateFacilityTypes() {
        val localized = mapOf(
            ShelterType.QUAKE to "지진 대피소",
            ShelterType.CIVIL_DEFENSE to "민방위 대피시설",
            ShelterType.TSUNAMI to "해일 대피소",
            ShelterType.DISPLACED to "이재민 대피소",
        )
        fun match(text: String) = ShelterType.matching(text) { localized.getValue(it) }
        assertEquals(ShelterType.QUAKE, match("지진 대피소"))
        assertEquals(ShelterType.TSUNAMI, match("지진해일 긴급대피장소"))
        assertEquals(ShelterType.CIVIL_DEFENSE, match("민방위대피시설"))
        assertEquals(null, match("대피소"))
    }

    private fun profiles(): File = listOf(File("src/main/assets/brouter"), File("app/src/main/assets/brouter")).first { it.isDirectory }

    /** 북쪽으로 약 1.1 km 간 뒤 오른쪽(동쪽)으로 꺾는 경로. */
    private fun lRoute(): Route {
        val pts = (0..10).map { LatLong(37.0 + it * 0.001, 127.0) } + (1..10).map { LatLong(37.01, 127.0 + it * 0.001) }
        return Route(TravelMode.WALK, pts, 2000, 1500, 0, listOf(
            RouteStep(3, Turn.STRAIGHT, 0, 0, pts[3]),
            RouteStep(10, Turn.RIGHT, 0, 0, pts[10]),
            RouteStep(pts.lastIndex, Turn.ARRIVE, 0, 0, pts.last()),
        ))
    }

    @Test fun progressSkipsStraightAndCountsDistanceToNextTurn() {
        val t = RouteTracker(lRoute())
        val p = t.progress(37.002, 127.0)
        assertEquals(2, p.index)
        assertEquals(Turn.RIGHT, p.next?.turn)
        assertEquals(8 * 111.2, p.toNext, 5.0)
        assertTrue(p.offRoute < 1.0)
        // 꺾은 뒤에는 도착이 다음 안내다.
        val q = t.progress(37.01, 127.005)
        assertEquals(Turn.ARRIVE, q.next?.turn)
        assertEquals(q.remaining, q.toNext, 0.001)
    }

    @Test fun offRouteMeasuresDistanceToTheLineNotThePoints() {
        val t = RouteTracker(lRoute())
        // 두 점 사이, 선에서 동쪽으로 약 50 m.
        val p = t.progress(37.0055, 127.0 + 50 / (111_320.0 * Math.cos(Math.toRadians(37.0055))))
        assertEquals(50.0, p.offRoute, 2.0)
        assertTrue(p.offRoute > RouteTracker.offRouteLimit(TravelMode.WALK, 5.0))
        assertTrue(p.offRoute < RouteTracker.offRouteLimit(TravelMode.CAR, 5.0))
    }
}
