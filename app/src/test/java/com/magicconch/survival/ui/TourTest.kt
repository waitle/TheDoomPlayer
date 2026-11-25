package com.magicconch.survival.ui

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TourTest {
    @After
    fun tearDown() = Tour.stop()

    @Test
    fun `안내는 첫 장에서 시작해 마지막 장에서 더 넘어가지 않는다`() {
        assertFalse(Tour.active)
        Tour.start()
        assertEquals(0, Tour.step)
        // 첫 장은 환영 인사라 짚는 요소가 없다.
        assertNull(Tour.current)
        repeat(Tour.steps.size - 1) { assertTrue(Tour.next()) }
        assertEquals(Tour.steps.lastIndex, Tour.step)
        assertFalse(Tour.next())
        assertEquals(Tour.steps.lastIndex, Tour.step)
    }

    @Test
    fun `뒤로 가기는 앞 장으로 가고 첫 장에서는 멈춘다`() {
        Tour.start()
        assertFalse(Tour.back())
        Tour.next()
        Tour.next()
        assertTrue(Tour.back())
        assertEquals(1, Tour.step)
        assertEquals(TourTarget.STATUS, Tour.current)
    }

    @Test
    fun `끝내면 진행 상태가 지워지고 다시 보기는 홈으로 가자고 요청한다`() {
        Tour.start()
        Tour.next()
        Tour.stop()
        assertNull(Tour.step)
        assertFalse(Tour.next())
        assertFalse(Tour.back())
        Tour.replay()
        assertTrue(Tour.homeRequested)
        assertEquals(0, Tour.step)
        Tour.homeRequested = false
    }

    @Test
    fun `짚는 요소는 저마다 한 장에만 나온다`() {
        val targets = Tour.steps.mapNotNull { it.target }
        assertEquals(TourTarget.entries.toSet(), targets.toSet())
        assertEquals(targets.size, targets.toSet().size)
    }

    @Test
    fun `카드는 요소 아래에 자리가 있으면 아래에, 없으면 위에 둔다`() {
        // 화면 위쪽의 상태 줄: 아래에 둔다.
        assertEquals(212, TourLayout.cardTop(holeTop = 100, holeBottom = 200, cardHeight = 300, top = 50, bottom = 1900, gap = 12))
        // 화면 맨 아래의 탭: 아래에 자리가 없어 위에 둔다.
        assertEquals(1388, TourLayout.cardTop(holeTop = 1700, holeBottom = 1880, cardHeight = 300, top = 50, bottom = 1900, gap = 12))
    }

    @Test
    fun `카드가 위아래 어디에도 다 들어가지 않으면 넓은 쪽 끝에 붙인다`() {
        // 요소 아래가 더 넓다: 아래 끝에 붙인다.
        assertEquals(600, TourLayout.cardTop(holeTop = 200, holeBottom = 500, cardHeight = 400, top = 0, bottom = 1000, gap = 400))
        // 요소 위가 더 넓다: 위 끝에 붙인다.
        assertEquals(0, TourLayout.cardTop(holeTop = 500, holeBottom = 800, cardHeight = 400, top = 0, bottom = 1000, gap = 400))
        // 카드가 화면보다 커도 위쪽 여백 밖으로 나가지 않는다.
        assertEquals(40, TourLayout.cardTop(holeTop = 100, holeBottom = 200, cardHeight = 900, top = 40, bottom = 500, gap = 12))
    }

    @Test
    fun `짚는 요소가 없으면 카드를 가운데에 둔다`() {
        assertEquals(800, TourLayout.cardTop(null, null, cardHeight = 300, top = 50, bottom = 1850, gap = 12))
        assertEquals(240, TourLayout.cardLeft(null, cardWidth = 600, left = 40, right = 1040))
    }

    @Test
    fun `카드는 요소 가운데에 맞추되 화면 밖으로 나가지 않는다`() {
        assertEquals(200, TourLayout.cardLeft(centerX = 500, cardWidth = 600, left = 40, right = 1040))
        // 왼쪽 끝의 요소(태블릿 옆 레일)와 오른쪽 끝의 요소(마지막 탭).
        assertEquals(40, TourLayout.cardLeft(centerX = 60, cardWidth = 600, left = 40, right = 1040))
        assertEquals(440, TourLayout.cardLeft(centerX = 1000, cardWidth = 600, left = 40, right = 1040))
        // 카드가 화면보다 넓어도 왼쪽 여백에서 시작한다.
        assertEquals(40, TourLayout.cardLeft(centerX = 500, cardWidth = 2000, left = 40, right = 1040))
    }

    @Test
    fun `스크롤에 많이 잘린 요소는 짚지 않는다`() {
        assertTrue(TourLayout.visible(clippedArea = 1000f, fullArea = 1000f))
        assertTrue(TourLayout.visible(clippedArea = 600f, fullArea = 1000f))
        assertFalse(TourLayout.visible(clippedArea = 500f, fullArea = 1000f))
        assertFalse(TourLayout.visible(clippedArea = 0f, fullArea = 0f))
    }
}
