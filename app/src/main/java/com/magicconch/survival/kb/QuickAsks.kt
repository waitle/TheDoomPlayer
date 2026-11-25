package com.magicconch.survival.kb

import androidx.annotation.StringRes
import com.magicconch.survival.R

/**
 * 채팅 첫 화면의 빠른 질문. 화면과 AI 에는 번역된 문구를 쓰지만, 내장 문서가 한국어이므로 검색과 응급 감지는 한국어 원문으로 한다.
 * 번역 문구로 검색하면 언어에 따라 문서를 찾지 못해 근거 없는 일상 대화 답변이 나온다.
 */
data class QuickAsk(@param:StringRes val labelRes: Int, val searchKey: String)

object QuickAsks {
    val all = listOf(
        QuickAsk(R.string.ch_quick_1, "길을 잃었어요"),
        QuickAsk(R.string.ch_quick_2, "출혈이 멈추지 않아요"),
        QuickAsk(R.string.ch_quick_3, "물을 어떻게 정수하죠?"),
        QuickAsk(R.string.ch_quick_4, "저체온증 증상과 대처"),
        QuickAsk(R.string.ch_quick_5, "뱀에 물렸어요"),
        QuickAsk(R.string.ch_quick_6, "불을 피우는 방법"),
        QuickAsk(R.string.ch_quick_7, "지진이 났어요"),
        QuickAsk(R.string.ch_quick_8, "구조 신호 보내는 법"),
    )
}
