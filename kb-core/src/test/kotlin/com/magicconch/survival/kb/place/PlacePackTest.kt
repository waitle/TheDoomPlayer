package com.magicconch.survival.kb.place

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PlacePackTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val seoul = 37.5665 to 126.9780

    private fun build(file: File, records: List<PlaceRecord>, append: Boolean = false, source: String = "출처A"): Long {
        val conn = BundledSQLiteDriver().open(file.path)
        return try {
            PlacePackBuilder(conn, "시험 팩", source, "2025-01-01", append).use { b ->
                records.forEach { b.add(it) }
                b.finish()
            }
        } finally {
            conn.close()
        }
    }

    private fun open(file: File) = PlaceStore(BundledSQLiteDriver().open(file.path))

    @Test
    fun `가까운 순서로 돌려주고 종류로 거를 수 있다`() {
        val f = tmp.newFile("a.placepack").also { it.delete() }
        val total = build(f, listOf(
            PlaceRecord(PlaceFormat.SHELTER, "먼 대피소", 37.60, 126.98, "주소1"),
            PlaceRecord(PlaceFormat.SHELTER, "가까운 대피소", 37.567, 126.979),
            PlaceRecord(PlaceFormat.AED, "시청 AED", 37.5663, 126.9779, note = "1층 로비"),
            PlaceRecord(PlaceFormat.WATER, "부산 급수", 35.18, 129.07),
        ))
        assertEquals(4L, total)
        open(f).use { s ->
            assertEquals(4L, s.info.count)
            assertEquals(mapOf(PlaceFormat.SHELTER to 2L, PlaceFormat.AED to 1L, PlaceFormat.WATER to 1L), s.info.kinds)
            val all = s.nearest(seoul.first, seoul.second, limit = 3)
            assertEquals(listOf("시청 AED", "가까운 대피소", "먼 대피소"), all.map { it.place.name })
            assertTrue(all[0].meters < 50)
            assertTrue(all.zipWithNext().all { it.first.meters <= it.second.meters })
            assertEquals(listOf("가까운 대피소", "먼 대피소"), s.nearest(seoul.first, seoul.second, PlaceFormat.SHELTER).map { it.place.name })
            assertEquals("1층 로비", all[0].place.note)
        }
    }

    @Test
    fun `멀리 있는 곳은 상자를 넓혀 찾고 한도 밖은 버린다`() {
        val f = tmp.newFile("b.placepack").also { it.delete() }
        build(f, listOf(PlaceRecord(PlaceFormat.WATER, "부산 급수", 35.18, 129.07)))
        open(f).use { s ->
            val hit = s.nearest(seoul.first, seoul.second, maxKm = 400.0).single()
            assertTrue(hit.meters in 300_000.0..350_000.0)
            assertTrue(s.nearest(seoul.first, seoul.second, maxKm = 100.0).isEmpty())
            assertTrue(s.nearest(Double.NaN, 0.0).isEmpty())
        }
    }

    @Test
    fun `틀린 좌표와 중복은 넣지 않는다`() {
        val f = tmp.newFile("c.placepack").also { it.delete() }
        val conn = BundledSQLiteDriver().open(f.path)
        try {
            PlacePackBuilder(conn, "t", "s", "d").use { b ->
                assertTrue(b.add(PlaceRecord(PlaceFormat.AED, "A", 37.0, 127.0)))
                assertFalse(b.add(PlaceRecord(PlaceFormat.AED, " A ", 37.0, 127.0)))
                assertFalse(b.add(PlaceRecord(PlaceFormat.AED, "B", 0.0, 0.0)))
                assertFalse(b.add(PlaceRecord(PlaceFormat.AED, "C", 91.0, 127.0)))
                assertFalse(b.add(PlaceRecord(PlaceFormat.AED, "", 37.0, 127.0)))
                assertFalse(b.add(PlaceRecord("unknown", "D", 37.0, 127.0)))
                assertEquals(1L, b.finish())
            }
        } finally {
            conn.close()
        }
    }

    @Test
    fun `이어 넣으면 한 팩에 종류가 합쳐지고 출처가 이어진다`() {
        val f = tmp.newFile("d.placepack").also { it.delete() }
        build(f, listOf(PlaceRecord(PlaceFormat.SHELTER, "대피소", 37.5, 127.0)))
        assertEquals(2L, build(f, listOf(PlaceRecord(PlaceFormat.AED, "AED", 37.5, 127.0)), append = true, source = "출처B"))
        open(f).use { s ->
            assertEquals(2L, s.info.count)
            assertEquals("출처A · 출처B", s.info.source)
            assertEquals("시험 팩", s.info.title)
        }
    }

    @Test
    fun `같은 자리의 설명이 다른 곳은 따로 넣고 자리로 묶어 돌려준다`() {
        val f = tmp.newFile("spots.placepack").also { it.delete() }
        val total = build(f, listOf(
            PlaceRecord(PlaceFormat.AED, "시청", seoul.first, seoul.second, "세종대로 110", "지하 3층 로비"),
            PlaceRecord(PlaceFormat.AED, "시청", seoul.first, seoul.second, "세종대로 110", "1층 상황실 앞"),
            PlaceRecord(PlaceFormat.AED, "시청", seoul.first, seoul.second, "세종대로 110", "1층 상황실 앞"),
            PlaceRecord(PlaceFormat.AED, "갤러리", seoul.first, seoul.second, "세종대로 110", "안내데스크 옆"),
            PlaceRecord(PlaceFormat.SHELTER, "시청 광장", seoul.first, seoul.second),
            PlaceRecord(PlaceFormat.AED, "옆 건물", seoul.first + 0.001, seoul.second, "", "경비실"),
        ))
        assertEquals(5L, total)
        open(f).use { s ->
            val spots = s.nearestSpots(seoul.first, seoul.second, PlaceFormat.AED, 10)
            assertEquals(listOf(3, 1), spots.map { it.places.size })
            assertEquals(listOf("지하 3층 로비", "1층 상황실 앞", "안내데스크 옆"), spots[0].places.map { it.note })
            assertEquals("옆 건물", spots[1].places.single().name)
            // 한도는 자리 수로 센다. 한 자리에 여럿이 있어도 옆 자리가 밀려나지 않는다.
            assertEquals(1, s.nearestSpots(seoul.first, seoul.second, PlaceFormat.AED, 1).size)
            assertEquals(2, s.nearestSpots(seoul.first, seoul.second, null, 2).count { it.meters < 1.0 })
        }
    }

    @Test
    fun `범위 안의 자리를 좌표만으로 고르고 고른 자리의 내용을 읽는다`() {
        val f = tmp.newFile("refs.placepack").also { it.delete() }
        build(f, listOf(
            PlaceRecord(PlaceFormat.AED, "옆 건물", seoul.first + 0.001, seoul.second, "", "경비실"),
            PlaceRecord(PlaceFormat.AED, "시청", seoul.first, seoul.second, "세종대로 110", "지하 3층 로비"),
            PlaceRecord(PlaceFormat.AED, "시청", seoul.first, seoul.second, "세종대로 110", "1층 상황실 앞"),
            PlaceRecord(PlaceFormat.SHELTER, "시청 광장", seoul.first, seoul.second),
            PlaceRecord(PlaceFormat.AED, "3km 밖", seoul.first + 0.03, seoul.second),
            PlaceRecord(PlaceFormat.AED, "부산", 35.18, 129.07),
        ))
        open(f).use { s ->
            // 같은 자리는 하나로 묶이고, 다른 종류와 범위 밖은 빠진다. 순서는 넣은 순서(id)다.
            val refs = s.spotRefs(seoul.first, seoul.second, PlaceFormat.AED, 2.0)
            assertEquals(listOf(listOf(1L), listOf(2L, 3L)), refs.map { it.ids })
            assertEquals(seoul.first, refs[1].lat, 1e-9)
            assertEquals(3, s.spotRefs(seoul.first, seoul.second, PlaceFormat.AED, 5.0).size)
            assertEquals(4, s.spotRefs(seoul.first, seoul.second, PlaceFormat.AED, 400.0).size)
            assertEquals(listOf(listOf(4L)), s.spotRefs(seoul.first, seoul.second, PlaceFormat.SHELTER, 2.0).map { it.ids })
            assertTrue(s.spotRefs(seoul.first, seoul.second, "unknown", 2.0).isEmpty())
            assertTrue(s.spotRefs(Double.NaN, 0.0, PlaceFormat.AED, 2.0).isEmpty())

            // 내용은 받은 순서대로, 한 자리의 곳들은 id 순으로 돌려준다.
            val spots = s.spotsOf(refs.reversed(), seoul.first, seoul.second)
            assertEquals(listOf("시청", "옆 건물"), spots.map { it.places.first().name })
            assertEquals(listOf("지하 3층 로비", "1층 상황실 앞"), spots[0].places.map { it.note })
            assertTrue(spots[0].meters < 1.0)
            assertTrue(spots[1].meters in 100.0..120.0)
            // 가까운 곳 찾기와 같은 자리를 돌려준다.
            assertEquals(
                s.nearestSpots(seoul.first, seoul.second, PlaceFormat.AED, 10, 2.0).map { sp -> sp.places.map { it.id } },
                s.spotsOf(refs, seoul.first, seoul.second).sortedBy { it.meters }.map { sp -> sp.places.map { it.id } },
            )
            assertTrue(s.spotsOf(emptyList(), seoul.first, seoul.second).isEmpty())
        }
    }

    @Test
    fun `고른 자리가 많아도 모두 순서대로 읽는다`() {
        // 한 번에 묻는 수(500)를 넘는 1,203 곳. 10m 남짓씩 떨어져 있어 자리마다 따로다.
        val f = tmp.newFile("many.placepack").also { it.delete() }
        val n = 1203
        build(f, (0 until n).map { PlaceRecord(PlaceFormat.AED, "AED $it", seoul.first + 0.0001 * (it / 40), seoul.second + 0.0002 * (it % 40)) })
        open(f).use { s ->
            val refs = s.spotRefs(seoul.first, seoul.second, PlaceFormat.AED, 5.0)
            assertEquals((1L..n).toList(), refs.map { it.ids.single() })
            val picked = refs.reversed()
            val spots = s.spotsOf(picked, seoul.first, seoul.second)
            assertEquals(picked.map { it.ids }, spots.map { sp -> sp.places.map { it.id } })
            assertEquals("AED ${n - 1}", spots.first().places.single().name)
            assertEquals("AED 0", spots.last().places.single().name)
        }
    }

    @Test
    fun `거리는 알려진 값과 맞는다`() {
        // 서울시청 ↔ 부산시청 약 325km
        val d = PlaceFormat.distance(37.5665, 126.9780, 35.1796, 129.0756)
        assertTrue(d in 320_000.0..330_000.0)
        assertEquals(0.0, PlaceFormat.distance(37.0, 127.0, 37.0, 127.0), 1e-6)
    }

    @Test
    fun `CSV 는 따옴표 안의 쉼표와 줄바꿈을 지킨다`() {
        val text = "﻿이름,주소,위도\r\n\"학교, 체육관\",\"1층\n로비\",37.5\r\n\r\n\"말 \"\"따옴표\"\"\",,36\n"
        assertEquals(
            listOf(listOf("이름", "주소", "위도"), listOf("학교, 체육관", "1층\n로비", "37.5"), listOf("말 \"따옴표\"", "", "36")),
            Csv.parse(text),
        )
        assertEquals(listOf(listOf("a", "b")), Csv.parse("a\tb", '\t'))
        assertTrue(Csv.parse("").isEmpty())
    }
}
