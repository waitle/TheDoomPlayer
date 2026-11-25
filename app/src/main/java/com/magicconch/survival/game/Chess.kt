package com.magicconch.survival.game

import kotlin.math.abs
import kotlin.random.Random

/** 칸 번호는 a1 = 0, h1 = 7, a8 = 56, h8 = 63. 기물은 백이 양수, 흑이 음수다. */
object Piece {
    const val PAWN = 1
    const val KNIGHT = 2
    const val BISHOP = 3
    const val ROOK = 4
    const val QUEEN = 5
    const val KING = 6
}

data class ChessMove(val from: Int, val to: Int, val promo: Int = 0)

private const val CASTLE_WK = 1
private const val CASTLE_WQ = 2
private const val CASTLE_BK = 4
private const val CASTLE_BQ = 8

/** 불변 국면. [ep] 는 앙파상으로 잡을 수 있는 칸(없으면 -1)이다. */
class ChessPos(
    val board: IntArray,
    val whiteToMove: Boolean,
    val castling: Int,
    val ep: Int,
    val halfmove: Int,
    val fullmove: Int,
) {
    fun isAttacked(sq: Int, byWhite: Boolean): Boolean = attacked(board, sq, byWhite)

    private fun attacked(board: IntArray, sq: Int, byWhite: Boolean): Boolean {
        val sign = if (byWhite) 1 else -1
        if (KNIGHT_TO[sq].any { board[it] == sign * Piece.KNIGHT }) return true
        if (KING_TO[sq].any { board[it] == sign * Piece.KING }) return true
        // 백 폰은 위로 공격하므로 공격받는 칸의 한 줄 아래에 있다.
        val pawnRank = sq / 8 - sign
        if (pawnRank in 0..7) {
            val file = sq % 8
            if (file > 0 && board[pawnRank * 8 + file - 1] == sign * Piece.PAWN) return true
            if (file < 7 && board[pawnRank * 8 + file + 1] == sign * Piece.PAWN) return true
        }
        for (dir in RAYS.indices) {
            for (to in RAYS[dir][sq]) {
                val p = board[to]
                if (p == 0) continue
                if (p * sign > 0) {
                    val kind = abs(p)
                    if (kind == Piece.QUEEN || kind == if (dir < 4) Piece.ROOK else Piece.BISHOP) return true
                }
                break
            }
        }
        return false
    }

    fun inCheck(white: Boolean): Boolean {
        val king = board.indexOf(if (white) Piece.KING else -Piece.KING)
        return king >= 0 && isAttacked(king, !white)
    }

    /**
     * 탐색이 국면마다 부르므로 수마다 새 국면을 만들지 않는다. 판의 사본 하나에서 수를 두어 보고 되돌린다.
     * [board] 자체는 화면도 함께 읽으므로 건드리지 않는다.
     */
    fun legalMoves(): List<ChessMove> {
        val scratch = board.copyOf()
        val sign = if (whiteToMove) 1 else -1
        val king = board.indexOf(sign * Piece.KING)
        return pseudoMoves().filter { leavesKingSafe(scratch, it, sign, king) }
    }

    /** [b] 에 [m] 을 두었을 때 둔 쪽 킹이 공격받지 않는지. 끝나면 [b] 를 원래대로 돌려놓는다. */
    private fun leavesKingSafe(b: IntArray, m: ChessMove, sign: Int, king: Int): Boolean {
        val moving = b[m.from]
        val taken = b[m.to]
        val kind = abs(moving)
        val epSq = if (kind == Piece.PAWN && m.to == ep) m.to - 8 * sign else -1
        val epPawn = if (epSq >= 0) b[epSq] else 0
        // 캐슬링한 룩은 킹 옆에서 같은 줄의 공격을 막으므로 함께 옮겨야 한다.
        val castle = kind == Piece.KING && abs(m.to - m.from) == 2
        val rookFrom = if (!castle) -1 else if (m.to > m.from) m.to + 1 else m.to - 2
        val rookTo = if (!castle) -1 else if (m.to > m.from) m.to - 1 else m.to + 1
        if (epSq >= 0) b[epSq] = 0
        b[m.from] = 0
        b[m.to] = moving
        if (castle) {
            b[rookTo] = b[rookFrom]
            b[rookFrom] = 0
        }
        val kingSq = if (kind == Piece.KING) m.to else king
        val safe = kingSq < 0 || !attacked(b, kingSq, sign < 0)
        if (castle) {
            b[rookFrom] = b[rookTo]
            b[rookTo] = 0
        }
        b[m.to] = taken
        b[m.from] = moving
        if (epSq >= 0) b[epSq] = epPawn
        return safe
    }

    private fun pseudoMoves(): List<ChessMove> {
        val out = ArrayList<ChessMove>(48)
        val sign = if (whiteToMove) 1 else -1
        for (sq in 0 until 64) {
            val p = board[sq] * sign
            if (p <= 0) continue
            when (p) {
                Piece.PAWN -> pawnMoves(sq, sign, out)
                Piece.KNIGHT -> KNIGHT_TO[sq].forEach { if (board[it] * sign <= 0) out += ChessMove(sq, it) }
                Piece.KING -> {
                    KING_TO[sq].forEach { if (board[it] * sign <= 0) out += ChessMove(sq, it) }
                    castleMoves(sq, sign, out)
                }
                else -> {
                    val dirs = when (p) {
                        Piece.ROOK -> 0..3
                        Piece.BISHOP -> 4..7
                        else -> 0..7
                    }
                    for (dir in dirs) for (to in RAYS[dir][sq]) {
                        val target = board[to] * sign
                        if (target > 0) break
                        out += ChessMove(sq, to)
                        if (target < 0) break
                    }
                }
            }
        }
        return out
    }

    private fun pawnMoves(sq: Int, sign: Int, out: MutableList<ChessMove>) {
        val step = 8 * sign
        val one = sq + step
        if (one !in 0..63) return
        fun add(to: Int) {
            if (to / 8 == 0 || to / 8 == 7) PROMOTIONS.forEach { out += ChessMove(sq, to, it) } else out += ChessMove(sq, to)
        }
        if (board[one] == 0) {
            add(one)
            val startRank = if (sign > 0) 1 else 6
            if (sq / 8 == startRank && board[one + step] == 0) out += ChessMove(sq, one + step)
        }
        val file = sq % 8
        if (file > 0 && (board[one - 1] * sign < 0 || one - 1 == ep)) add(one - 1)
        if (file < 7 && (board[one + 1] * sign < 0 || one + 1 == ep)) add(one + 1)
    }

    private fun castleMoves(sq: Int, sign: Int, out: MutableList<ChessMove>) {
        val home = if (sign > 0) 4 else 60
        if (sq != home || isAttacked(home, sign < 0)) return
        val rook = sign * Piece.ROOK
        val kingSide = if (sign > 0) CASTLE_WK else CASTLE_BK
        val queenSide = if (sign > 0) CASTLE_WQ else CASTLE_BQ
        if (castling and kingSide != 0 && board[home + 3] == rook && board[home + 1] == 0 && board[home + 2] == 0 &&
            !isAttacked(home + 1, sign < 0) && !isAttacked(home + 2, sign < 0)
        ) out += ChessMove(home, home + 2)
        if (castling and queenSide != 0 && board[home - 4] == rook && board[home - 1] == 0 && board[home - 2] == 0 &&
            board[home - 3] == 0 && !isAttacked(home - 1, sign < 0) && !isAttacked(home - 2, sign < 0)
        ) out += ChessMove(home, home - 2)
    }

    fun apply(m: ChessMove): ChessPos {
        val b = board.copyOf()
        val moving = b[m.from]
        val kind = abs(moving)
        val sign = if (moving > 0) 1 else -1
        val capture = b[m.to] != 0 || (kind == Piece.PAWN && m.to == ep)
        if (kind == Piece.PAWN && m.to == ep) b[m.to - 8 * sign] = 0
        b[m.from] = 0
        b[m.to] = if (m.promo != 0) sign * m.promo else moving
        if (kind == Piece.KING && abs(m.to - m.from) == 2) {
            val kingSide = m.to > m.from
            val rookFrom = if (kingSide) m.to + 1 else m.to - 2
            val rookTo = if (kingSide) m.to - 1 else m.to + 1
            b[rookTo] = b[rookFrom]
            b[rookFrom] = 0
        }
        val nextEp = if (kind == Piece.PAWN && abs(m.to - m.from) == 16) (m.from + m.to) / 2 else -1
        return ChessPos(
            b, !whiteToMove,
            castling and CASTLE_KEEP[m.from] and CASTLE_KEEP[m.to],
            nextEp,
            if (kind == Piece.PAWN || capture) 0 else halfmove + 1,
            if (whiteToMove) fullmove else fullmove + 1,
        )
    }

    /** 체크메이트가 불가능한 기물 조합(K 대 K, K+경기물 대 K, 같은 색 칸 비숍끼리). */
    fun insufficientMaterial(): Boolean {
        val rest = (0 until 64).filter { board[it] != 0 && abs(board[it]) != Piece.KING }
        return when {
            rest.isEmpty() -> true
            rest.any { abs(board[it]) !in listOf(Piece.KNIGHT, Piece.BISHOP) } -> false
            rest.size == 1 -> true
            rest.size == 2 && rest.all { abs(board[it]) == Piece.BISHOP } && board[rest[0]] * board[rest[1]] < 0 ->
                (rest[0] / 8 + rest[0] % 8) % 2 == (rest[1] / 8 + rest[1] % 8) % 2
            else -> false
        }
    }

    /** 반복 판정에 쓰는 앞 네 필드. 앙파상 칸은 실제로 잡을 수 있을 때만 넣는다. */
    fun positionKey(): String {
        val key = fen().substringBeforeLast(' ').substringBeforeLast(' ')
        if (ep < 0 || legalMoves().any { abs(board[it.from]) == Piece.PAWN && it.to == ep }) return key
        return key.substringBeforeLast(' ') + " -"
    }

    fun fen(): String = buildString {
        for (rank in 7 downTo 0) {
            var empty = 0
            for (file in 0..7) {
                val p = board[rank * 8 + file]
                if (p == 0) {
                    empty++
                    continue
                }
                if (empty > 0) append(empty)
                empty = 0
                val letter = PIECE_LETTERS[abs(p)]
                append(if (p > 0) letter.uppercaseChar() else letter)
            }
            if (empty > 0) append(empty)
            if (rank > 0) append('/')
        }
        append(if (whiteToMove) " w " else " b ")
        val rights = buildString {
            if (castling and CASTLE_WK != 0) append('K')
            if (castling and CASTLE_WQ != 0) append('Q')
            if (castling and CASTLE_BK != 0) append('k')
            if (castling and CASTLE_BQ != 0) append('q')
        }
        append(rights.ifEmpty { "-" })
        append(' ')
        append(if (ep < 0) "-" else "${'a' + ep % 8}${ep / 8 + 1}")
        append(" $halfmove $fullmove")
    }

    companion object {
        private const val PIECE_LETTERS = " pnbrqk"
        const val START_FEN = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"

        private val PROMOTIONS = intArrayOf(Piece.QUEEN, Piece.ROOK, Piece.BISHOP, Piece.KNIGHT)

        /** 칸에서 움직이거나 그 칸이 잡히면 잃는 캐슬링 권리를 뺀 마스크. */
        private val CASTLE_KEEP = IntArray(64) { 15 }.also {
            it[0] = 15 and CASTLE_WQ.inv()
            it[4] = 15 and (CASTLE_WK or CASTLE_WQ).inv()
            it[7] = 15 and CASTLE_WK.inv()
            it[56] = 15 and CASTLE_BQ.inv()
            it[60] = 15 and (CASTLE_BK or CASTLE_BQ).inv()
            it[63] = 15 and CASTLE_BK.inv()
        }

        private fun targets(sq: Int, deltas: List<Pair<Int, Int>>): IntArray = deltas.mapNotNull { (df, dr) ->
            val f = sq % 8 + df
            val r = sq / 8 + dr
            if (f in 0..7 && r in 0..7) r * 8 + f else null
        }.toIntArray()

        private val ORTHO = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
        private val DIAG = listOf(1 to 1, 1 to -1, -1 to 1, -1 to -1)
        private val KNIGHT_DELTAS = listOf(1 to 2, 2 to 1, 2 to -1, 1 to -2, -1 to -2, -2 to -1, -2 to 1, -1 to 2)

        private val KNIGHT_TO = Array(64) { targets(it, KNIGHT_DELTAS) }
        private val KING_TO = Array(64) { targets(it, ORTHO + DIAG) }

        /** RAYS[방향][칸] = 그 방향으로 가까운 칸부터. 방향 0..3 은 직선, 4..7 은 대각선이다. */
        private val RAYS: Array<Array<IntArray>> = (ORTHO + DIAG).map { (df, dr) ->
            Array(64) { sq ->
                generateSequence(1) { it + 1 }.map { n -> sq % 8 + df * n to sq / 8 + dr * n }
                    .takeWhile { (f, r) -> f in 0..7 && r in 0..7 }
                    .map { (f, r) -> r * 8 + f }.toList().toIntArray()
            }
        }.toTypedArray()

        fun start(): ChessPos = requireNotNull(fromFen(START_FEN))

        /** 형식이 틀리거나 양쪽 왕이 하나씩 있지 않으면 null. */
        fun fromFen(fen: String): ChessPos? {
            val f = fen.trim().split(" ")
            if (f.size != 6) return null
            val ranks = f[0].split("/")
            if (ranks.size != 8) return null
            val b = IntArray(64)
            ranks.forEachIndexed { i, row ->
                var file = 0
                for (ch in row) {
                    if (ch.isDigit()) {
                        file += ch - '0'
                    } else {
                        val kind = PIECE_LETTERS.indexOf(ch.lowercaseChar())
                        if (kind <= 0 || file > 7) return null
                        b[(7 - i) * 8 + file] = if (ch.isUpperCase()) kind else -kind
                        file++
                    }
                }
                if (file != 8) return null
            }
            if (b.count { it == Piece.KING } != 1 || b.count { it == -Piece.KING } != 1) return null
            val white = when (f[1]) {
                "w" -> true
                "b" -> false
                else -> return null
            }
            var castling = 0
            if (f[2] != "-") f[2].forEach {
                castling = castling or when (it) {
                    'K' -> CASTLE_WK
                    'Q' -> CASTLE_WQ
                    'k' -> CASTLE_BK
                    'q' -> CASTLE_BQ
                    else -> return null
                }
            }
            val ep = if (f[3] == "-") -1 else {
                if (f[3].length != 2 || f[3][0] !in 'a'..'h' || f[3][1] !in '1'..'8') return null
                (f[3][1] - '1') * 8 + (f[3][0] - 'a')
            }
            return ChessPos(b, white, castling, ep, f[4].toIntOrNull() ?: return null, f[5].toIntOrNull() ?: return null)
        }
    }
}

enum class ChessStatus { PLAYING, CHECKMATE, STALEMATE, FIFTY_MOVES, MATERIAL, REPETITION }

/** 대국 기록. [fens] 는 시작부터 지금까지의 국면이고, 되돌리기와 3회 반복 판정에 쓴다. */
class ChessGame(
    val fens: List<String>,
    val opponent: GameOpponent,
    val humanWhite: Boolean,
    val last: ChessMove? = null,
) {
    val pos: ChessPos = requireNotNull(ChessPos.fromFen(fens.last()))
    val legal: List<ChessMove> by lazy(LazyThreadSafetyMode.NONE) { pos.legalMoves() }

    val status: ChessStatus by lazy(LazyThreadSafetyMode.NONE) {
        val key = pos.positionKey()
        when {
            legal.isEmpty() -> if (pos.inCheck(pos.whiteToMove)) ChessStatus.CHECKMATE else ChessStatus.STALEMATE
            pos.insufficientMaterial() -> ChessStatus.MATERIAL
            pos.halfmove >= 100 -> ChessStatus.FIFTY_MOVES
            fens.count { ChessPos.fromFen(it)?.positionKey() == key } >= 3 -> ChessStatus.REPETITION
            else -> ChessStatus.PLAYING
        }
    }

    val computerToMove: Boolean
        get() = opponent != GameOpponent.FRIEND && status == ChessStatus.PLAYING && pos.whiteToMove != humanWhite

    fun play(m: ChessMove): ChessGame = ChessGame(fens + pos.apply(m).fen(), opponent, humanWhite, m)

    /** 혼자 둘 때는 컴퓨터의 수까지 함께 되돌려 내 차례로 돌아온다. 되돌릴 수 없으면 null. */
    fun undo(): ChessGame? {
        // 상태가 아니라 차례로 정한다. 내가 수를 두어 판이 끝났으면 그 한 수만 되돌린다.
        var back = if (opponent == GameOpponent.FRIEND) 1 else if (pos.whiteToMove == humanWhite) 2 else 1
        if (fens.size - back < 1) back = fens.size - 1
        if (back <= 0) return null
        val kept = fens.dropLast(back)
        // 컴퓨터가 먼저 두는 대국의 첫 수까지만 남으면 더 되돌릴 것이 없다.
        if (opponent != GameOpponent.FRIEND && kept.size == 1 && !humanWhite) return null
        return ChessGame(kept, opponent, humanWhite, lastOf(kept))
    }

    fun encode(): String = "${opponent.name};$humanWhite;${fens.joinToString("|")}"

    companion object {
        fun new(opponent: GameOpponent, humanWhite: Boolean) = ChessGame(listOf(ChessPos.START_FEN), opponent, humanWhite)

        fun decode(s: String): ChessGame? {
            val p = s.split(";")
            if (p.size != 3) return null
            val opponent = GameOpponent.entries.firstOrNull { it.name == p[0] } ?: return null
            val fens = p[2].split("|")
            if (fens.isEmpty() || fens.any { ChessPos.fromFen(it) == null }) return null
            return ChessGame(fens, opponent, p[1].toBooleanStrictOrNull() ?: return null, lastOf(fens))
        }

        /** 저장에는 국면만 있으므로 마지막 두 국면을 비교해 방금 둔 수를 되찾는다. */
        private fun lastOf(fens: List<String>): ChessMove? {
            val before = fens.getOrNull(fens.size - 2)?.let { ChessPos.fromFen(it) } ?: return null
            return before.legalMoves().firstOrNull { before.apply(it).fen() == fens.last() }
        }
    }
}

/** 알파-베타 탐색. 깊이가 곧 CPU 시간이므로 절전 중에는 호출하는 쪽이 깊이를 낮춘다. */
object ChessAi {
    private const val MATE = 1_000_000
    private val VALUE = intArrayOf(0, 100, 320, 330, 500, 900, 0)

    /** 양쪽 폰 외 기물 가치 합이 이 값 이하면 끝내기로 본다. */
    private const val ENDGAME = 1300

    /** 끝내기에서 이만큼 앞서면 상대 킹을 가장자리로 몬다. */
    private const val MOP_UP = 400

    /** 칸의 중앙 가까운 정도(0~6). 작은 표 하나로 기물 배치의 기본 감각만 준다. */
    private val CENTER = IntArray(64) {
        val f = it % 8
        val r = it / 8
        minOf(f, 7 - f) + minOf(r, 7 - r)
    }

    /**
     * [depth] 까지 깊이를 늘려 가며 찾는다. [maxNodes] 를 넘거나 [stop] 이 true 면 마지막으로 끝난 깊이의 수를 돌려준다.
     * [blunder] 확률로 아무 합법 수나 두어 쉬운 난이도를 만든다. [avoid] 의 국면으로 돌아가는 수는 무승부로 친다.
     */
    fun bestMove(
        pos: ChessPos,
        depth: Int,
        rnd: Random,
        blunder: Float = 0f,
        maxNodes: Int = 150_000,
        avoid: Set<String> = emptySet(),
        native: Boolean = GameEngine.available,
        stop: () -> Boolean = { false },
    ): ChessMove? {
        val moves = pos.legalMoves().shuffled(rnd).sortedByDescending { captureGain(pos, it) }
        if (moves.isEmpty()) return null
        if (blunder > 0f && rnd.nextFloat() < blunder) return moves[rnd.nextInt(moves.size)]
        // 탐색은 네이티브 모듈이 한다. 아래 Kotlin 탐색은 모듈을 올리지 못한 기기를 위한 것이고, 둘은 같은 수를 고른다.
        if (native) {
            val drawn = if (avoid.isEmpty()) null else IntArray(moves.size) { if (pos.apply(moves[it]).positionKey() in avoid) 1 else 0 }
            val roots = IntArray(moves.size) { moves[it].from or (moves[it].to shl 8) or (moves[it].promo shl 16) }
            val i = GameEngine.chessSearch(pos.board, pos.whiteToMove, pos.castling, pos.ep, pos.halfmove, roots, drawn, depth, maxNodes, GameEngine.Stop(stop))
            if (i in moves.indices) return moves[i]
        }
        val search = Search(maxNodes, stop)
        var best = moves[0]
        for (d in 1..depth) {
            var alpha = -MATE * 2
            var bestAtDepth: ChessMove? = null
            for (m in listOf(best) + moves.filter { it != best }) {
                val next = pos.apply(m)
                val score = if (next.positionKey() in avoid) 0 else -search.negamax(next, d - 1, -MATE * 2, -alpha, 1)
                if (search.aborted) break
                if (bestAtDepth == null || score > alpha) {
                    alpha = score
                    bestAtDepth = m
                }
            }
            if (search.aborted) break
            best = bestAtDepth ?: break
        }
        return best
    }

    private fun captureGain(pos: ChessPos, m: ChessMove): Int =
        VALUE[abs(pos.board[m.to])] * 10 - VALUE[abs(pos.board[m.from])] + VALUE[m.promo]

    private fun evaluate(pos: ChessPos): Int {
        var score = 0
        var officers = 0
        var whiteKing = 0
        var blackKing = 0
        for (sq in 0 until 64) {
            val p = pos.board[sq]
            if (p == 0) continue
            val kind = abs(p)
            if (kind == Piece.KING) {
                if (p > 0) whiteKing = sq else blackKing = sq
                continue
            }
            if (kind != Piece.PAWN) officers += VALUE[kind]
            val positional = when (kind) {
                Piece.PAWN -> (if (p > 0) sq / 8 - 1 else 6 - sq / 8) * 6 + CENTER[sq]
                Piece.KNIGHT, Piece.BISHOP -> CENTER[sq] * 4
                else -> CENTER[sq]
            }
            score += (VALUE[kind] + positional) * if (p > 0) 1 else -1
        }
        val endgame = officers <= ENDGAME
        score += (CENTER[whiteKing] - CENTER[blackKing]) * if (endgame) 3 else -3
        if (endgame && abs(score) >= MOP_UP) {
            val loserKing = if (score > 0) blackKing else whiteKing
            val distance = abs(whiteKing % 8 - blackKing % 8) + abs(whiteKing / 8 - blackKing / 8)
            val push = (6 - CENTER[loserKing]) * 10 + (14 - distance) * 4
            score += if (score > 0) push else -push
        }
        return if (pos.whiteToMove) score else -score
    }

    private class Search(val maxNodes: Int, val stop: () -> Boolean) {
        var nodes = 0
        var aborted = false

        private fun tick(): Boolean {
            if (aborted) return true
            if (++nodes > maxNodes || (nodes and 1023 == 0 && stop())) aborted = true
            return aborted
        }

        fun negamax(pos: ChessPos, depth: Int, alphaIn: Int, beta: Int, ply: Int): Int {
            if (tick()) return 0
            if (pos.halfmove >= 100) return 0
            val moves = pos.legalMoves()
            if (moves.isEmpty()) return if (pos.inCheck(pos.whiteToMove)) -MATE + ply else 0
            if (depth <= 0) return quiesce(pos, moves, alphaIn, beta, 4)
            var alpha = alphaIn
            for (m in moves.sortedByDescending { captureGain(pos, it) }) {
                val score = -negamax(pos.apply(m), depth - 1, -beta, -alpha, ply + 1)
                if (aborted) return 0
                if (score >= beta) return score
                if (score > alpha) alpha = score
            }
            return alpha
        }

        /** 잡는 수만 끝까지 따라가, 탐색 끝에서 기물을 공짜로 잃는 착각을 줄인다. */
        private fun quiesce(pos: ChessPos, moves: List<ChessMove>, alphaIn: Int, beta: Int, left: Int): Int {
            val stand = evaluate(pos)
            if (stand >= beta || left == 0) return stand
            var alpha = maxOf(alphaIn, stand)
            val captures = moves.filter { pos.board[it.to] != 0 || it.promo != 0 }
            for (m in captures.sortedByDescending { captureGain(pos, it) }) {
                if (tick()) return 0
                val next = pos.apply(m)
                val score = -quiesce(next, next.legalMoves(), -beta, -alpha, left - 1)
                if (aborted) return 0
                if (score >= beta) return score
                if (score > alpha) alpha = score
            }
            return alpha
        }
    }
}
