package com.magicconch.survival.agent

import org.junit.Assert.assertEquals
import org.junit.Test

/** 답보다 먼저 쓰게 한 판단 메모(<판단> … </판단>)를 화면과 이전 대화에서 가린다. */
class MemoTest {
    private val memo = "<판단>\n일: 기름에 팔을 데었다\n못 쓰는 것: 흐르는 물\n묻는 것: 어떻게 식히나\n자료: (1) 화상\n결정: 받아 둔 깨끗한 물로 식힌다\n</판단>"

    @Test fun onlyWhatFollowsTheMemoIsTheAnswer() {
        assertEquals("받아 둔 물로 덴 곳을 식히세요.\n1. 10분 넘게 식힙니다.", AgentOutput.withoutMemo("$memo\n받아 둔 물로 덴 곳을 식히세요.\n1. 10분 넘게 식힙니다.", done = true))
        assertEquals("메모를 쓰지 않은 답은 그대로다", "덴 곳을 식히세요.", AgentOutput.withoutMemo("덴 곳을 식히세요.", done = true))
        assertEquals("앞에 빈 줄이 있어도 같다", "식히세요.", AgentOutput.withoutMemo("\n\n$memo\n\n식히세요.", done = true))
    }

    @Test fun whileTheMemoIsBeingWrittenNothingIsShown() {
        assertEquals("", AgentOutput.withoutMemo("", done = false))
        assertEquals("여는 표시를 쓰는 중이다", "", AgentOutput.withoutMemo("<판", done = false))
        assertEquals("", AgentOutput.withoutMemo("<판단>\n일: 기름에 팔을", done = false))
        assertEquals("", AgentOutput.withoutMemo("$memo\n", done = false))
        assertEquals("받아 둔", AgentOutput.withoutMemo("$memo\n받아 둔", done = false))
        assertEquals("메모 없이 바로 답하면 그대로 보인다", "덴 곳을", AgentOutput.withoutMemo("덴 곳을", done = false))
    }

    @Test fun aMemoThatNeverClosedStillLeavesAnAnswer() {
        // 닫는 표시를 빼먹고 답을 이어 썼다. 메모의 줄만 뗀다.
        assertEquals(
            "받아 둔 물로 식히세요.\n1. 10분 넘게 식힙니다.",
            AgentOutput.withoutMemo("<판단>\n일: 데었다\n못 쓰는 것: 흐르는 물\n결정: 받아 둔 물로 식힌다\n받아 둔 물로 식히세요.\n1. 10분 넘게 식힙니다.", done = true),
        )
        // 메모만 쓰고 끝났다. 빈 답을 내느니 메모의 결정을 답으로 쓴다.
        assertEquals("받아 둔 깨끗한 물로 식힌다", AgentOutput.withoutMemo(memo, done = true))
        assertEquals("받아 둔 물로 식힌다", AgentOutput.withoutMemo("<판단>\n일: 데었다\n결정: 받아 둔 물로 식힌다", done = true))
        assertEquals("결정도 없으면 남는 것이 없다", "", AgentOutput.withoutMemo("<판단>\n일: 데었다", done = true))
    }

    @Test fun aMemoWrittenOutOfShapeIsStillTakenOff() {
        // 작은 모델은 닫는 표시부터 쓴다.
        assertEquals("받아 둔 물로 식히세요.", AgentOutput.withoutMemo("</판단>\n받아 둔 물로 식히세요.", done = true))
        assertEquals("닫는 표시를 쓰는 중이다", "", AgentOutput.withoutMemo("</판", done = false))
        // 표시와 같은 줄에 답을 이어 썼다.
        assertEquals("받아 둔 물로 식히세요.", AgentOutput.withoutMemo("<판단>\n일: 데었다\n결정: 받아 둔 물로 식힌다\n</판단> 받아 둔 물로 식히세요.", done = true))
        // 여는 표시 없이 머리말부터 썼다.
        assertEquals("받아 둔 물로 식히세요.", AgentOutput.withoutMemo("일: 데었다\n못 쓰는 것: 흐르는 물\n결정: 받아 둔 물로 식힌다\n</판단>\n받아 둔 물로 식히세요.", done = true))
        // 답 가운데에 나온 머리말 같은 줄은 답이다. 맨 앞의 줄들만 메모다.
        assertEquals("식히세요.\n결정: 물집은 터뜨리지 않습니다.", AgentOutput.withoutMemo("$memo\n식히세요.\n결정: 물집은 터뜨리지 않습니다.", done = true))
    }

    @Test fun onceTheMemoIsClosedNothingBeforeTheCloseIsShown() {
        val a = "받아 둔 물로 식히세요."
        // 머리말을 꾸몄다(굵은 글씨, 글머리표, 전각 쌍점).
        assertEquals(a, AgentOutput.withoutMemo("<판단>\n**일:** 데었다\n- 못 쓰는 것: 흐르는 물\n결정： 받아 둔 물로 식힌다\n</판단>\n$a", done = true))
        // 칸의 값이 다음 줄로 넘어갔다.
        assertEquals(a, AgentOutput.withoutMemo("<판단>\n일: 기름에 팔을\n데었다\n결정: 받아 둔 물로 식힌다\n</판단>\n$a", done = true))
        // 여는 표시 앞에 말을 붙였다.
        assertEquals(a, AgentOutput.withoutMemo("네, 알겠습니다.\n<판단>\n일: 데었다\n</판단>\n$a", done = true))
        // 쓰는 동안: 여는 표시로 시작했으면 닫을 때까지 아무것도 보이지 않는다.
        assertEquals("", AgentOutput.withoutMemo("<판단>\n**일:** 데었다\n데인 곳이 넓다", done = false))
        assertEquals("", AgentOutput.withoutMemo("<판단>\n일: 데었다\n결정: 식힌다\n</판", done = false))
        assertEquals("", AgentOutput.withoutMemo("<", done = false))
        // 닫지 않고 끝난 꾸민 메모도 맨 앞의 줄은 뗀다.
        assertEquals(a, AgentOutput.withoutMemo("**일:** 데었다\n**결정:** 받아 둔 물로 식힌다\n$a", done = true))
        assertEquals("꾸밈을 뗀 결정이 답이 된다", "받아 둔 물로 식힌다", AgentOutput.withoutMemo("<판단>\n**결정: 받아 둔 물로 식힌다**", done = true))
        // 메모를 건너뛰고 "일단"으로 시작한 답은 답이다.
        assertEquals("일단 식히세요.", AgentOutput.withoutMemo("일단 식히세요.", done = false))
    }

    @Test fun theMemoCanBeReadBackForTheLab() {
        assertEquals("일: 기름에 팔을 데었다 / 못 쓰는 것: 흐르는 물 / 묻는 것: 어떻게 식히나 / 자료: (1) 화상 / 결정: 받아 둔 깨끗한 물로 식힌다", AgentOutput.memoOf("$memo\n식히세요."))
        assertEquals("", AgentOutput.memoOf("식히세요."))
    }
}
