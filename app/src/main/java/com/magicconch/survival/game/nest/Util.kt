package com.magicconch.survival.game.nest

import com.magicconch.survival.game.net.Outcome
import kotlin.random.Random

/** 시드·번호로 만드는 결정적 난수. 기기마다 같은 값이 나오므로 동시에 두는 게임의 무작위(카드 뽑기, 새 타일)에 쓴다. */
internal fun mix(a: Int, b: Int = 0, c: Int = 0): Int {
    var x = a * -1640531527 + b * 0x27d4eb2d + c * 0x165667b1
    x = x xor (x ushr 15); x *= -2048144789
    x = x xor (x ushr 13); x *= -1028477387
    return x xor (x ushr 16)
}

internal fun pick(n: Int, a: Int, b: Int = 0, c: Int = 0): Int = Math.floorMod(mix(a, b, c), n)

/** 0 until n 을 시드로 섞은 순서. kotlin.random.Random(seed) 는 알고리즘이 정해져 있어 어느 기기에서나 같다. */
internal fun shuffledIdx(n: Int, seed: Int): IntArray {
    val a = IntArray(n) { it }
    val r = Random(seed)
    for (i in n - 1 downTo 1) { val j = r.nextInt(i + 1); val t = a[i]; a[i] = a[j]; a[j] = t }
    return a
}

/** 차례·결과로 상태 줄을 정하는 기본형. */
internal fun status(out: Outcome?, turn: Int, viewer: Int): Lbl = when {
    out != null -> if (out.winner >= 0) Lbl(Msg.WIN, out.winner) else Lbl(Msg.DRAW)
    turn == viewer -> Lbl(Msg.YOUR_TURN)
    turn >= 0 -> Lbl(Msg.TURN, turn)
    else -> Lbl(Msg.WAIT)
}

internal fun txt(s: String, tone: Int = Tone.NORMAL, bg: Int = Bg.NONE) = UCell(s, tone, bg)
internal fun btn(s: String, move: ByteArray?, tone: Int = Tone.HI) = UCell(s, tone, Bg.NONE, move = move)

internal fun <T> Array<T>.with(i: Int, v: T): Array<T> = copyOf().also { it[i] = v }

internal fun IntArray.with(i: Int, v: Int): IntArray = copyOf().also { it[i] = v }
