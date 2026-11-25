package com.magicconch.survival.game.nest

import com.magicconch.survival.game.net.NestRules

/**
 * 게임이 화면에 내놓는 순수 데이터. 안드로이드를 몰라서 JVM 에서 시험할 수 있고,
 * 하나의 범용 화면([NestRunner])이 이것을 그려 서른 종이 넘는 게임이 같은 화면 코드를 쓴다.
 * 글은 언어에 묶이지 않도록 기호·숫자는 [UCell.text] 로, 문장은 [Lbl] 코드로 낸다.
 */
class Lbl(val code: Int, val a: Int = 0, val b: Int = 0, val s: String = "")

/** 문장 코드. 글자는 화면 쪽 리소스가 정한다. */
object Msg {
    const val NONE = 0
    const val TURN = 1        // a = 자리
    const val YOUR_TURN = 2
    const val WIN = 3         // a = 자리
    const val DRAW = 4
    const val OVER = 5
    const val WAIT = 6        // 남의 차례(또는 동시 게임에서 남을 기다림)
    const val CHOOSE = 7      // 고르세요
    const val PLAY_SEL = 8    // 고른 것 내기
    const val PASS = 9
    const val ROUND = 10      // a = 라운드
    const val SCORE = 11      // a = 자리, b = 점수
    const val DONE = 12       // 나는 끝냈다. 다른 사람을 기다림
    const val TEXT = 13       // s = 그대로 보여 줄 글
    const val LOSE = 14
    const val HAND = 15
    const val TABLE = 16
    const val DRAW_CARD = 17
    const val TARGET = 18     // 대상을 고르세요
    const val OUT = 19        // a = 자리 탈락
    const val ENEMY = 20      // 상대 바다
    const val FLEET = 21      // 내 함대
    const val TRUTH = 22      // a = 질문 번호
    const val DARE = 23       // a = 미션 번호
    const val RES = 24        // a = 문자열 리소스 id, b = 그 문구의 %d 값
}

/** 칸 색조. 팔레트는 화면이 정한다. */
object Tone {
    const val NORMAL = 0
    const val P0 = 1
    const val P1 = 2
    const val P2 = 3
    const val P3 = 4
    const val HI = 5      // 강조(고른 것, 마지막 수)
    const val DIM = 6
    const val GOOD = 7
    const val BAD = 8
    const val WARN = 9
    fun player(seat: Int) = P0 + seat % 4
}

/** 칸 배경. */
object Bg {
    const val NONE = 0
    const val DARK = 1
    const val LIGHT = 2
    const val HI = 3
    const val GREEN = 4
    const val WATER = 5
}

/**
 * 화면의 한 칸. 누르면
 *  - [move] 가 있으면 그 수를 보내고,
 *  - [tog] 가 0 이상이면 고른 묶음([Ui] 의 sel)에서 그 비트를 켜고 끄고,
 *  - [one] 이 0 이상이면 그 비트 하나만 고른 것으로 바꾼다.
 */
class UCell(
    val text: String,
    val tone: Int = Tone.NORMAL,
    val bg: Int = Bg.NONE,
    val move: ByteArray? = null,
    val tog: Int = -1,
    val one: Int = -1,
    /** 방금 바뀐 칸이면 움직임 효과(절전 중에는 꺼짐)를 준다. */
    val fresh: Boolean = false,
    val wide: Boolean = false,
    /** 스크린리더가 읽을 설명. 없으면 [text] 를 읽는다. */
    val desc: String? = null,
) {
    val tappable: Boolean get() = move != null || tog >= 0 || one >= 0
}

/** [cols] 가 0 이면 줄바꿈하며 이어 붙이는 한 줄(손패·버튼), 아니면 정사각 칸 격자. */
class Section(val title: Lbl?, val cols: Int, val cells: List<UCell>)

class Ui(val status: Lbl, val sections: List<Section>)

/** 규칙 + 화면. [viewer] 는 화면을 보는 자리(숨은 정보는 이 자리 것만 보여 준다), [sel] 은 고른 칸 비트. */
interface NestGame<S> : NestRules<S> {
    /** 한 폰을 돌려 쓰면 남의 패가 보이므로 그 모드를 막는다. */
    val hidden: Boolean get() = false
    /** 컴퓨터가 한 수 두기 전에 기다리는 시간(ms). 경주형 게임은 느리게 해서 사람이 이길 수 있게 한다. */
    val botPace: Long get() = 350L
    /** 수를 둔 뒤에도 고른 것을 지우지 않는다(연속 배치의 방향 등). */
    val keepSel: Boolean get() = false
    fun ui(s: S, viewer: Int, sel: Long, players: Int): Ui
}

fun cellMove(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }
