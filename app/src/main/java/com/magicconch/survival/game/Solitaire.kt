package com.magicconch.survival.game

import kotlin.random.Random

/** 카드는 0..51. 무늬 = c/13(0 ♠, 1 ♥, 2 ♦, 3 ♣), 끗수 = c%13(0 = A, 12 = K). */
object Card {
    fun suit(c: Int) = c / 13
    fun rank(c: Int) = c % 13
    fun red(c: Int) = suit(c) == 1 || suit(c) == 2
}

sealed interface SolSource {
    data object Waste : SolSource
    data class Foundation(val suit: Int) : SolSource
    data class Column(val col: Int, val index: Int) : SolSource
}

sealed interface SolTarget {
    data object Foundation : SolTarget
    data class Column(val col: Int) : SolTarget
}

/** 권하는 이동 하나. [src] 가 null 이면 스톡을 넘기라는 뜻이다. */
data class SolHint(val src: SolSource?, val dst: SolTarget?)

/** 클론다이크(한 장씩 뽑기, 다시 넘기기 무제한). [down] 은 열마다 뒤집힌 카드 수이며 열 앞쪽부터 센다. */
data class Solitaire(
    val stock: List<Int>,
    val waste: List<Int>,
    val foundations: List<List<Int>>,
    val columns: List<List<Int>>,
    val down: List<Int>,
) {
    val won: Boolean get() = foundations.all { it.size == 13 }

    /** 뒤집힌 카드가 없으면 남은 카드는 항상 파운데이션으로 모을 수 있다. */
    val canFinish: Boolean get() = !won && down.all { it == 0 }

    /** 스톡을 한 장 넘긴다. 스톡이 비면 웨이스트를 다시 쌓는다. 둘 다 비면 null. */
    fun draw(): Solitaire? = when {
        stock.isNotEmpty() -> copy(stock = stock.dropLast(1), waste = waste + stock.last())
        waste.isNotEmpty() -> copy(stock = waste.reversed(), waste = emptyList())
        else -> null
    }

    /** [src] 에서 옮길 수 있는 카드들(뒤집힌 카드나 빈 자리는 null). */
    fun cardsAt(src: SolSource): List<Int>? = when (src) {
        SolSource.Waste -> waste.lastOrNull()?.let { listOf(it) }
        is SolSource.Foundation -> foundations[src.suit].lastOrNull()?.let { listOf(it) }
        is SolSource.Column -> columns[src.col].takeIf { src.index in down[src.col] until it.size }?.drop(src.index)
    }

    fun canMove(src: SolSource, dst: SolTarget): Boolean {
        val cards = cardsAt(src) ?: return false
        return when (dst) {
            SolTarget.Foundation -> src !is SolSource.Foundation && cards.size == 1 &&
                foundations[Card.suit(cards[0])].size == Card.rank(cards[0])
            is SolTarget.Column -> {
                if (src is SolSource.Column && src.col == dst.col) return false
                val top = columns[dst.col].lastOrNull()
                if (top == null) Card.rank(cards[0]) == 12
                else Card.rank(top) == Card.rank(cards[0]) + 1 && Card.red(top) != Card.red(cards[0])
            }
        }
    }

    /** 규칙에 어긋나면 null. 카드를 옮겨 열의 맨 위가 뒤집혀 있으면 앞면으로 돌린다. */
    fun move(src: SolSource, dst: SolTarget): Solitaire? {
        if (!canMove(src, dst)) return null
        val cards = cardsAt(src) ?: return null
        val cols = columns.toMutableList()
        val found = foundations.toMutableList()
        val downs = down.toMutableList()
        var wasteNext = waste
        when (src) {
            SolSource.Waste -> wasteNext = waste.dropLast(1)
            is SolSource.Foundation -> found[src.suit] = found[src.suit].dropLast(1)
            is SolSource.Column -> {
                cols[src.col] = cols[src.col].take(src.index)
                downs[src.col] = minOf(downs[src.col], maxOf(cols[src.col].size - 1, 0))
            }
        }
        when (dst) {
            SolTarget.Foundation -> Card.suit(cards[0]).let { found[it] = found[it] + cards[0] }
            is SolTarget.Column -> cols[dst.col] = cols[dst.col] + cards
        }
        return copy(waste = wasteNext, foundations = found, columns = cols, down = downs)
    }

    /** 다시 눌렀을 때 자동으로 옮길 곳. 파운데이션, 카드가 있는 열, 빈 열 순서로 찾는다. */
    fun autoTarget(src: SolSource): SolTarget? {
        if (canMove(src, SolTarget.Foundation)) return SolTarget.Foundation
        val legal = columns.indices.filter { canMove(src, SolTarget.Column(it)) }
        val col = legal.firstOrNull { columns[it].isNotEmpty() } ?: legal.firstOrNull() ?: return null
        return SolTarget.Column(col)
    }

    /**
     * 가능한 이동 하나를 고른다. 파운데이션, 뒤집힌 카드를 여는 이동, 웨이스트, 열을 비우는 이동, 스톡 순서다.
     * 스톡을 돌려도 놓을 카드가 없으면 null.
     */
    fun hint(): SolHint? {
        if (won) return null
        val tops = buildList<SolSource> {
            if (waste.isNotEmpty()) add(SolSource.Waste)
            columns.forEachIndexed { c, cards -> if (cards.isNotEmpty()) add(SolSource.Column(c, cards.size - 1)) }
        }
        tops.firstOrNull { canMove(it, SolTarget.Foundation) }?.let { return SolHint(it, SolTarget.Foundation) }
        val reveal = columns.indices.filter { down[it] > 0 }.map { SolSource.Column(it, down[it]) }
        val clear = columns.indices.filter { down[it] == 0 && columns[it].isNotEmpty() && Card.rank(columns[it][0]) != 12 }.map { SolSource.Column(it, 0) }
        for (src in reveal + SolSource.Waste + clear) autoTarget(src)?.let { return SolHint(src, it) }
        val playable = (stock + waste.dropLast(1)).any { c ->
            foundations[Card.suit(c)].size == Card.rank(c) || columns.any { col ->
                val top = col.lastOrNull()
                if (top == null) Card.rank(c) == 12 else Card.rank(top) == Card.rank(c) + 1 && Card.red(top) != Card.red(c)
            }
        }
        return if (playable) SolHint(null, null) else null
    }

    /** 모든 카드가 앞면일 때 파운데이션으로 모은다. 그럴 수 없는 상태면 null. */
    fun finish(): Solitaire? {
        if (!canFinish) return null
        var s = this
        var idleDraws = 0
        while (!s.won) {
            val sources = buildList<SolSource> {
                add(SolSource.Waste)
                s.columns.forEachIndexed { c, cards -> if (cards.isNotEmpty()) add(SolSource.Column(c, cards.size - 1)) }
            }
            val moved = sources.firstNotNullOfOrNull { s.move(it, SolTarget.Foundation) }
            if (moved != null) {
                s = moved
                idleDraws = 0
            } else {
                s = s.draw() ?: return null
                if (++idleDraws > 2 * 52 + 2) return null
            }
        }
        return s
    }

    fun encode(): String = listOf(
        stock.joinToString(","),
        waste.joinToString(","),
        foundations.joinToString("/") { it.joinToString(",") },
        columns.joinToString("/") { it.joinToString(",") },
        down.joinToString(","),
    ).joinToString(";")

    companion object {
        fun deal(rnd: Random): Solitaire {
            val deck = (0 until 52).shuffled(rnd)
            var at = 0
            val columns = List(7) { c -> List(c + 1) { deck[at++] } }
            return Solitaire(deck.drop(at), emptyList(), List(4) { emptyList() }, columns, List(7) { it })
        }

        fun decode(s: String): Solitaire? {
            val p = s.split(";")
            if (p.size != 5) return null
            val stock = p[0].cards() ?: return null
            val waste = p[1].cards() ?: return null
            val found = p[2].split("/").map { it.cards() ?: return null }
            val cols = p[3].split("/").map { it.cards() ?: return null }
            val down = p[4].cards() ?: return null
            if (found.size != 4 || cols.size != 7 || down.size != 7) return null
            if ((stock + waste + found.flatten() + cols.flatten()).sorted() != (0 until 52).toList()) return null
            if (cols.indices.any { down[it] > maxOf(cols[it].size - 1, 0) }) return null
            if (found.withIndex().any { (suit, pile) -> pile.withIndex().any { (r, c) -> c != suit * 13 + r } }) return null
            return Solitaire(stock, waste, found, cols, down)
        }

        private fun String.cards(): List<Int>? =
            if (isEmpty()) emptyList() else split(",").map { it.toIntOrNull()?.takeIf { n -> n >= 0 } ?: return null }
    }
}
