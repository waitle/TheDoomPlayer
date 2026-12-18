package com.magicconch.survival.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DirectAnswerTest {
    private val snapshot = AppSnapshot("13:00", batteryPercent = 76, supplies = listOf(
        SupplyItem("즉석밥", "식량", 4.0, "개"),
        SupplyItem("에너지바", "식량", 3.0, "개"),
        SupplyItem("생수", "식수", 1.5, "L"),
    ))
    private val rice = "지금 즉석밥 몇 개 남았지?"
    private val split = "두 명이 똑같이 나누면 한 명당 몇 개야?"
    private val eaten = "방금 하나 먹었어. 이제 몇 개 남았어?"

    private fun ask(q: String, vararg said: String) = DirectAnswer.answer(q, snapshot, said.toList())

    @Test fun readsInventoryWithoutConfusingPhoneAndPowerBank() {
        assertEquals("배터리 76%입니다.", ask("지금 배터리 몇 퍼센트야?"))
        assertEquals("등록된 보조배터리 항목이 없습니다.", ask("보조배터리 몇 개 등록돼 있어?"))
        assertEquals("등록 재고 기준으로 즉석밥 4개, 에너지바 3개입니다.", ask("식량으로 등록해 둔 거 이름이랑 개수 알려줘."))
        assertEquals("등록 재고 기준으로 생수 1.5L입니다.", ask("물 얼마나 남았어?"))
        assertNull(DirectAnswer.answer("배터리 몇 %야?", snapshot.copy(batteryPercent = null), emptyList()))
    }

    @Test fun packageCountsAreAvailableWithAndWithoutTheSizeSuffix() {
        val packed = SupplyItem("즉석밥 210g", "식량", 0.84, "kg", packs = 4.0, baseName = "즉석밥")
        val items = snapshot.copy(supplies = listOf(packed))
        for (query in listOf(rice, "즉석밥 210g 몇 개 남았지?", "즉석밥 몇 팩 남았어?")) {
            val unit = if ("팩" in query) "팩" else "개"
            assertEquals("등록 재고 기준으로 즉석밥 210g 4$unit (총 0.84kg)입니다.",
                DirectAnswer.answer(query, items, emptyList()))
        }
        assertEquals("즉석밥 210g 기준으로 한 명당 2개씩입니다.", DirectAnswer.answer(split, items, listOf(rice)))
        assertNull(DirectAnswer.answer(split, items.copy(supplies = listOf(packed.copy(daysToExpiry = -1))), listOf(rice)))
    }

    @Test fun remainingDaysRespectExpiryAndDailyUsage() {
        val item = SupplyItem("즉석밥", "식량", 4.0, "개", days = 4.0 / 3)
        fun answer(expiry: Int?) = DirectAnswer.answer(rice, snapshot.copy(supplies = listOf(item.copy(daysToExpiry = expiry))), emptyList())
        assertEquals("등록 재고 기준으로 즉석밥 4개 (약 1.3일분)입니다.", answer(null))
        assertEquals("등록 재고 기준으로 즉석밥 4개 (약 1일분)입니다.", answer(0))
        assertEquals("등록 재고 기준으로 즉석밥 4개 (기한 경과)입니다.", answer(-1))
    }

    @Test fun distinguishesHypotheticalSharingAndActualUse() {
        assertEquals("등록 재고 기준으로 즉석밥 4개입니다.", ask(rice))
        assertEquals("즉석밥 기준으로 한 명당 2개씩입니다.", ask(split, rice))
        assertEquals("말씀하신 소비량을 빼면 즉석밥 3개가 남습니다.", ask(eaten, rice, split))
        val bars = "에너지바 남은 개수만."
        val first = "내가 한 개 먹었어. 몇 개 남았어?"
        assertEquals("말씀하신 소비량을 빼면 에너지바 2개가 남습니다.", ask(first, bars))
        assertEquals("말씀하신 소비량을 빼면 에너지바 1개가 남습니다.",
            ask("정정할게. 한 개가 아니라 두 개를 먹은 거야. 몇 개 남아?", bars, first))
        assertEquals(4.0, snapshot.supplies.first().qty, 0.0)
    }

    @Test fun distinguishesAnEmptyRegisteredItemFromAMissingItem() {
        val empty = snapshot.copy(supplies = listOf(SupplyItem("즉석밥", "식량", 0.0, "개")))
        assertEquals(DirectAnswer.Result("등록 재고 기준으로 즉석밥 0개입니다.", true),
            DirectAnswer.resolve(rice, empty, emptyList()))
        assertEquals(DirectAnswer.Result("등록된 라면 항목이 없습니다.", true),
            DirectAnswer.resolve("라면 몇 개 남았어?", empty, emptyList()))
        assertEquals(DirectAnswer.Result("배터리 76%입니다.", false),
            DirectAnswer.resolve("지금 배터리 몇 퍼센트야?", empty, emptyList()))
    }

    @Test fun yieldsWhenAmbiguousOrNotJustALookup() {
        for (q in listOf("배터리가 터졌어", "배터리 몇 퍼센트야? 구조 요청해야 할까?", "즉석밥 먹어도 돼?",
            "즉석밥 몇 개 남았지? 며칠 버틸 수 있어?", "산불 때문에 식량이 부족해", "생수 몇 개 남았어?")) {
            assertNull(q, ask(q))
        }
        assertNull(ask("시간 얼마나 남았어?"))
        assertNull(ask("방금 한 개 먹었어 이제 몇 개 남았어?"))
        assertEquals("말씀하신 소비량을 빼면 즉석밥 3개가 남습니다.", ask("방금 한 개 먹었어 이제 몇 개 남았어?", rice))
        assertNull(ask(split))
        assertNull(ask(eaten, rice, "다른 얘기야"))
        assertNull(ask(eaten, "식량 얼마나 남았어?"))
        assertNull(ask(eaten, rice, eaten))
        assertNull(ask("다섯 개 먹었어. 몇 개 남았어?", rice))
        assertNull(ask("세 명이 나누면 한 명당 몇 개야?", rice))
    }
}
