package com.magicconch.survival.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class GameEnginesTest {
    // ---------- 2048 ----------

    private fun board2048(vararg rows: List<Int>) = Game2048(rows.flatMap { it })

    /** 무작위 새 타일을 뺀, 이동 직후의 칸. */
    private fun Turn2048.withoutSpawn() = game.cells.toMutableList().also { it[spawn] = 0 }

    @Test fun mergesEachTileOnlyOncePerMove() {
        val g = board2048(listOf(2, 2, 2, 2), listOf(4, 2, 2, 0), listOf(2, 2, 4, 0), listOf(0, 0, 0, 0))
        val t = requireNotNull(g.move(Dir2048.LEFT, Random(1)))
        assertEquals(listOf(4, 4, 0, 0, 4, 4, 0, 0, 4, 4, 0, 0, 0, 0, 0, 0), t.withoutSpawn())
        assertEquals(8 + 4 + 4, t.game.score)
    }

    @Test fun movesTowardRequestedEdge() {
        val g = board2048(listOf(2, 0, 0, 0), listOf(2, 0, 0, 0), listOf(4, 0, 0, 0), listOf(0, 0, 0, 0))
        val down = requireNotNull(g.move(Dir2048.DOWN, Random(1)))
        assertEquals(listOf(0, 0, 0, 0, 0, 0, 0, 0, 4, 0, 0, 0, 4, 0, 0, 0), down.withoutSpawn())
        val right = requireNotNull(g.move(Dir2048.RIGHT, Random(1)))
        assertEquals(listOf(0, 0, 0, 2, 0, 0, 0, 2, 0, 0, 0, 4, 0, 0, 0, 0), right.withoutSpawn())
    }

    @Test fun noOpMoveReturnsNull() {
        val g = board2048(listOf(2, 4, 8, 16), listOf(0, 0, 0, 0), listOf(0, 0, 0, 0), listOf(0, 0, 0, 0))
        assertNull(g.move(Dir2048.LEFT, Random(1)))
        assertNull(g.move(Dir2048.UP, Random(1)))
        assertNotNull(g.move(Dir2048.DOWN, Random(1)))
    }

    @Test fun overOnlyWhenFullAndNothingMerges() {
        val stuck = board2048(listOf(2, 4, 2, 4), listOf(4, 2, 4, 2), listOf(2, 4, 2, 4), listOf(4, 2, 4, 2))
        assertTrue(stuck.over)
        val mergeable = board2048(listOf(2, 2, 4, 8), listOf(4, 8, 16, 32), listOf(8, 16, 32, 64), listOf(16, 32, 64, 128))
        assertFalse(mergeable.over)
    }

    @Test fun game2048SurvivesEncoding() {
        val g = Game2048.new(Random(3), best = 512)
        assertEquals(g, Game2048.decode(g.encode()))
        assertNull(Game2048.decode("garbage"))
        assertNull(Game2048.decode(List(18) { 3 }.joinToString(",")))
    }

    // ---------- 지뢰찾기 ----------

    @Test fun firstTapAndNeighboursAreSafe() {
        repeat(30) { seed ->
            val g = Minesweeper.new(2).open(50, Random(seed))
            assertEquals(MinesStatus.PLAYING, g.status)
            assertEquals(45, g.mines!!.count { it })
            assertTrue(g.opened[50])
            assertEquals(0, g.number(50))
        }
    }

    private fun mines(w: Int, h: Int, vararg at: Int): Minesweeper {
        val m = BooleanArray(w * h).also { b -> at.forEach { b[it] = true } }
        return Minesweeper(w, h, at.size, m, BooleanArray(w * h), BooleanArray(w * h))
    }

    @Test fun floodOpensConnectedEmptyAreaAndWins() {
        val g = mines(5, 5, 24).open(0, Random(1))
        assertEquals(MinesStatus.WON, g.status)
        assertFalse(g.opened[24])
    }

    @Test fun openingMineLosesAndFlagBlocksIt() {
        val g = mines(5, 5, 12)
        assertEquals(MinesStatus.LOST, g.open(12, Random(1)).status)
        val flagged = g.toggleFlag(12)
        assertEquals(0, flagged.flagsLeft)
        assertEquals(MinesStatus.PLAYING, flagged.open(12, Random(1)).status)
    }

    @Test fun chordOpensNeighboursOnlyWhenFlagsMatchNumber() {
        // 0번 칸의 숫자는 1(지뢰는 1번 칸). 깃발을 꽂기 전에는 다시 눌러도 그대로다.
        val first = mines(5, 5, 1, 24).open(0, Random(1))
        assertEquals(1, first.number(0))
        assertFalse(first.open(0, Random(1)).opened[5])
        val chorded = first.toggleFlag(1).open(0, Random(1))
        assertTrue(chorded.opened[5])
        assertTrue(chorded.opened[6])
        assertFalse(chorded.opened[1])
    }

    @Test fun minesSurviveEncoding() {
        val g = Minesweeper.new(1).open(30, Random(5)).toggleFlag(0)
        val back = requireNotNull(Minesweeper.decode(g.encode()))
        assertEquals(g.encode(), back.encode())
        val fresh = Minesweeper.new(0)
        assertEquals(fresh.encode(), Minesweeper.decode(fresh.encode())!!.encode())
        assertNull(Minesweeper.decode("9,9,10,0,-1;-;0;0"))
    }

    // ---------- 스도쿠 ----------

    private fun assertValidSolution(g: IntArray) {
        for (i in 0 until 81) {
            assertTrue(g[i] in 1..9)
            assertTrue(Sudoku.PEERS[i].none { g[it] == g[i] })
        }
    }

    @Test fun peersAreTwentyCells() {
        Sudoku.PEERS.forEach { assertEquals(20, it.size) }
        assertTrue(10 in Sudoku.PEERS[0])
        assertFalse(12 in Sudoku.PEERS[0])
    }

    @Test fun generatedPuzzleHasExactlyOneSolution() {
        for (level in 0..2) repeat(5) { seed ->
            val s = Sudoku.new(level, Random(seed))
            assertValidSolution(s.solution)
            assertEquals(1, Sudoku.countSolutions(s.cells, 2))
            assertTrue((0 until 81).all { s.cells[it] == 0 || s.cells[it] == s.solution[it] })
            assertEquals(s.cells.count { it != 0 }, s.given.count { it })
        }
    }

    @Test fun harderLevelsLeaveFewerClues() {
        val clues = (0..2).map { level -> (0 until 5).sumOf { Sudoku.new(level, Random(it)).given.count { g -> g } } }
        assertTrue(clues[0] > clues[1] && clues[1] > clues[2])
    }

    @Test fun knownPuzzleCountsSolutions() {
        val puzzle = "530070000600195000098000060800060003400803001700020006060000280000419005000080079"
        val grid = IntArray(81) { puzzle[it] - '0' }
        assertEquals(1, Sudoku.countSolutions(grid, 2))
        assertEquals(2, Sudoku.countSolutions(IntArray(81), 2))
    }

    @Test fun placingRespectsGivensAndClearsPeerNotes() {
        val s = Sudoku.new(0, Random(2))
        val given = s.given.indexOfFirst { it }
        assertEquals(s, s.place(given, 1))
        val free = s.given.indexOfFirst { !it }
        val peer = Sudoku.PEERS[free].first { !s.given[it] }
        val noted = s.toggleNote(peer, 5)
        assertEquals(1 shl 5, noted.notes[peer])
        val placed = noted.place(free, 5)
        assertEquals(5, placed.cells[free])
        assertEquals(0, placed.notes[peer])
        assertEquals(0, placed.place(free, 5).cells[free])
    }

    @Test fun conflictSeesDuplicatesOnly() {
        val s = Sudoku.new(0, Random(2))
        val free = s.given.indexOfFirst { !it }
        val clash = s.cells[Sudoku.PEERS[free].first { s.cells[it] != 0 }]
        assertTrue(s.place(free, clash).conflict(free))
        assertFalse(s.place(free, s.solution[free]).conflict(free))
    }

    @Test fun hintsFinishThePuzzle() {
        var s = Sudoku.new(2, Random(4))
        repeat(81) { s = s.hint(-1).first }
        assertTrue(s.solved)
        assertEquals(s.encode(), Sudoku.decode(s.encode())!!.encode())
        assertNull(Sudoku.decode("1;2;3"))
    }

    // ---------- 솔리테어 ----------

    private fun allCards(s: Solitaire) = (s.stock + s.waste + s.foundations.flatten() + s.columns.flatten()).sorted()

    @Test fun dealHasEveryCardOnce() {
        val s = Solitaire.deal(Random(1))
        assertEquals((0 until 52).toList(), allCards(s))
        assertEquals(24, s.stock.size)
        assertEquals((1..7).toList(), s.columns.map { it.size })
        assertEquals((0..6).toList(), s.down)
    }

    private val empty4 = List(4) { emptyList<Int>() }
    private fun cols(vararg c: List<Int>) = List(7) { c.getOrNull(it) ?: emptyList() }
    private fun card(suit: Int, rank: Int) = suit * 13 + rank

    @Test fun columnNeedsDescendingAlternatingColours() {
        val s = Solitaire(emptyList(), emptyList(), empty4, cols(listOf(card(1, 5)), listOf(card(0, 4)), listOf(card(2, 4)), listOf(card(0, 12))), List(7) { 0 })
        assertTrue(s.canMove(SolSource.Column(1, 0), SolTarget.Column(0)))
        assertFalse(s.canMove(SolSource.Column(2, 0), SolTarget.Column(0)))
        assertTrue(s.canMove(SolSource.Column(3, 0), SolTarget.Column(5)))
        assertFalse(s.canMove(SolSource.Column(1, 0), SolTarget.Column(5)))
    }

    @Test fun foundationBuildsUpBySuitFromAce() {
        val s = Solitaire(emptyList(), listOf(card(3, 1), card(3, 0)), empty4, cols(), List(7) { 0 })
        val ace = requireNotNull(s.move(SolSource.Waste, SolTarget.Foundation))
        assertEquals(listOf(card(3, 0)), ace.foundations[3])
        assertNotNull(ace.move(SolSource.Waste, SolTarget.Foundation))
        assertNull(s.copy(waste = listOf(card(3, 1))).move(SolSource.Waste, SolTarget.Foundation))
    }

    @Test fun movingOffAColumnFlipsTheNewTop() {
        val s = Solitaire(emptyList(), emptyList(), empty4, cols(listOf(card(0, 9), card(1, 5), card(0, 4)), listOf(card(0, 6))), listOf(1, 0, 0, 0, 0, 0, 0))
        assertNull(s.move(SolSource.Column(0, 0), SolTarget.Column(1)))
        val moved = requireNotNull(s.move(SolSource.Column(0, 1), SolTarget.Column(1)))
        assertEquals(listOf(card(0, 9)), moved.columns[0])
        assertEquals(0, moved.down[0])
        assertEquals(listOf(card(0, 6), card(1, 5), card(0, 4)), moved.columns[1])
    }

    @Test fun drawCyclesWasteBackInOrder() {
        val s = Solitaire(listOf(1, 2, 3), emptyList(), empty4, cols(), List(7) { 0 })
        val d3 = s.draw()!!.draw()!!.draw()!!
        assertEquals(listOf(3, 2, 1), d3.waste)
        val back = d3.draw()!!
        assertEquals(listOf(1, 2, 3), back.stock)
        assertTrue(back.waste.isEmpty())
        assertNull(Solitaire(emptyList(), emptyList(), empty4, cols(), List(7) { 0 }).draw())
    }

    @Test fun finishCollectsEverythingWhenAllFaceUp() {
        // 각 열은 내림차순·색 교차, 나머지는 스톡에 있다. 필요한 카드가 스톡에 묻혀 있어도 끝까지 모은다.
        val c0 = listOf(card(0, 12), card(1, 11), card(0, 10), card(1, 9))
        val c1 = listOf(card(2, 12), card(3, 11), card(2, 10), card(3, 9))
        val used = (c0 + c1).toSet()
        val rest = (0 until 52).filter { it !in used }.shuffled(Random(7))
        val s = Solitaire(rest, emptyList(), empty4, cols(c0, c1), List(7) { 0 })
        assertTrue(s.canFinish)
        assertTrue(requireNotNull(s.finish()).won)
    }

    @Test fun solitaireSurvivesEncoding() {
        val s = Solitaire.deal(Random(9)).draw()!!
        assertEquals(s, Solitaire.decode(s.encode()))
        assertNull(Solitaire.decode("1;2;3;4;5"))
        val bad = s.copy(stock = s.stock.dropLast(1)).encode()
        assertNull(Solitaire.decode(bad))
    }

    // ---------- 체스: 규칙은 공개된 perft 값으로 확인한다 ----------

    private fun perft(p: ChessPos, depth: Int): Long {
        if (depth == 0) return 1
        return p.legalMoves().sumOf { perft(p.apply(it), depth - 1) }
    }

    private fun assertPerft(fen: String, vararg expected: Long) {
        val p = requireNotNull(ChessPos.fromFen(fen))
        expected.forEachIndexed { i, n -> assertEquals("$fen depth ${i + 1}", n, perft(p, i + 1)) }
    }

    @Test fun perftStart() = assertPerft(ChessPos.START_FEN, 20, 400, 8902, 197281)
    @Test fun perftKiwipete() = assertPerft("r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1", 48, 2039, 97862)
    @Test fun perftEndgame() = assertPerft("8/2p5/3p4/KP5r/1R3p1k/8/4P1P1/8 w - - 0 1", 14, 191, 2812, 43238)
    @Test fun perftPromotions() = assertPerft("r3k2r/Pppp1ppp/1b3nbN/nP6/BBP1P3/q4N2/Pp1P2PP/R2Q1RK1 w kq - 0 1", 6, 264, 9467)
    @Test fun perftBugCatcher() = assertPerft("rnbq1k1r/pp1Pbppp/2p5/8/2B5/8/PPP1NnPP/RNBQK2R w KQ - 1 8", 44, 1486, 62379)

    @Test fun fenRoundTrips() {
        val fen = "r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R b Kq e3 4 12"
        assertEquals(fen, ChessPos.fromFen(fen)!!.fen())
        assertNull(ChessPos.fromFen("8/8/8/8/8/8/8/8 w - - 0 1"))
        assertNull(ChessPos.fromFen("not a fen"))
    }

    @Test fun detectsMateAndStalemate() {
        val mate = ChessGame(listOf("rnb1kbnr/pppp1ppp/8/4p3/6Pq/5P2/PPPPP2P/RNBQKBNR w KQkq - 1 3"), GameOpponent.FRIEND, true)
        assertEquals(ChessStatus.CHECKMATE, mate.status)
        val stale = ChessGame(listOf("7k/5Q2/6K1/8/8/8/8/8 b - - 0 1"), GameOpponent.FRIEND, true)
        assertEquals(ChessStatus.STALEMATE, stale.status)
    }

    @Test fun detectsDraws() {
        fun status(fen: String) = ChessGame(listOf(fen), GameOpponent.FRIEND, true).status
        assertEquals(ChessStatus.MATERIAL, status("8/8/8/4k3/8/8/4K3/8 w - - 0 1"))
        assertEquals(ChessStatus.MATERIAL, status("8/8/8/4k3/8/8/4KB2/8 w - - 0 1"))
        assertEquals(ChessStatus.PLAYING, status("8/8/8/4k3/8/8/4KR2/8 w - - 0 1"))
        assertEquals(ChessStatus.FIFTY_MOVES, status("8/8/8/4k3/8/8/4KR2/8 w - - 100 80"))
    }

    @Test fun threefoldRepetitionDraws() {
        var g = ChessGame.new(GameOpponent.FRIEND, true)
        val shuffle = listOf(ChessMove(6, 21), ChessMove(62, 45), ChessMove(21, 6), ChessMove(45, 62))
        repeat(2) { shuffle.forEach { m -> g = g.play(m) } }
        assertEquals(ChessStatus.REPETITION, g.status)
    }

    @Test fun positionKeyKeepsEnPassantOnlyWhenCapturable() {
        val quiet = ChessPos.fromFen("rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq e3 0 1")!!
        assertEquals("rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq -", quiet.positionKey())
        val capturable = ChessPos.fromFen("rnbqkbnr/ppp1pppp/8/8/3pP3/8/PPPP1PPP/RNBQKBNR b KQkq e3 0 3")!!
        assertEquals("rnbqkbnr/ppp1pppp/8/8/3pP3/8/PPPP1PPP/RNBQKBNR b KQkq e3", capturable.positionKey())
    }

    @Test fun undoReturnsToHumanTurn() {
        val g = ChessGame.new(GameOpponent.NORMAL, true)
        assertNull(g.undo())
        val after = g.play(ChessMove(12, 28)).play(ChessMove(52, 36))
        assertEquals(1, after.undo()!!.fens.size)
        val friend = ChessGame.new(GameOpponent.FRIEND, true).play(ChessMove(12, 28))
        assertEquals(1, friend.undo()!!.fens.size)
        // 흑을 잡으면 컴퓨터의 첫 수는 되돌리지 않는다.
        val asBlack = ChessGame.new(GameOpponent.NORMAL, false).play(ChessMove(12, 28))
        assertNull(asBlack.undo())
    }

    @Test fun chessGameSurvivesEncoding() {
        val g = ChessGame.new(GameOpponent.HARD, false).play(ChessMove(12, 28))
        val back = requireNotNull(ChessGame.decode(g.encode()))
        assertEquals(g.fens, back.fens)
        assertEquals(GameOpponent.HARD, back.opponent)
        assertFalse(back.humanWhite)
        assertNull(ChessGame.decode("HARD;true;garbage"))
    }

    @Test fun aiTakesMateInOne() {
        val p = requireNotNull(ChessPos.fromFen("6k1/5ppp/8/8/8/8/5PPP/R5K1 w - - 0 1"))
        assertEquals(ChessMove(0, 56), ChessAi.bestMove(p, 2, Random(1)))
    }

    @Test fun aiTakesFreeQueen() {
        val p = requireNotNull(ChessPos.fromFen("4k3/8/8/3q4/8/8/8/3RK3 w - - 0 1"))
        assertEquals(ChessMove(3, 35), ChessAi.bestMove(p, 2, Random(1)))
    }

    @Test fun aiStopsAtNodeLimitWithALegalMove() {
        val p = ChessPos.start()
        val m = requireNotNull(ChessAi.bestMove(p, 8, Random(1), maxNodes = 2_000))
        assertTrue(m in p.legalMoves())
        assertNull(ChessAi.bestMove(requireNotNull(ChessPos.fromFen("7k/5Q2/6K1/8/8/8/8/8 b - - 0 1")), 2, Random(1)))
    }

    // ---------- 오목 ----------

    private fun at(x: Int, y: Int) = y * Gomoku.SIZE + x

    /** 흑과 백이 정확히 번갈아 두도록 멀리 떨어진 곳에 상대 수를 채운다. */
    private fun gomoku(opponent: GameOpponent, black: List<Int>, white: List<Int>): Gomoku {
        val moves = ArrayList<Int>()
        for (n in 0 until maxOf(black.size, white.size)) {
            black.getOrNull(n)?.let { moves += it }
            white.getOrNull(n)?.let { moves += it }
        }
        return Gomoku(moves, opponent, true)
    }

    @Test fun fiveInEveryDirectionWins() {
        val lines = listOf(
            List(5) { at(3 + it, 7) }, List(5) { at(7, 3 + it) },
            List(5) { at(3 + it, 3 + it) }, List(5) { at(3 + it, 10 - it) },
        )
        for (line in lines) {
            val white = List(4) { at(it, 0) }
            val g = gomoku(GameOpponent.FRIEND, line, white)
            assertEquals(line.sorted(), g.winLine.sorted())
            assertTrue(g.over)
        }
    }

    @Test fun fourDoesNotWinAndEdgeDoesNotWrap() {
        val four = gomoku(GameOpponent.FRIEND, List(4) { at(3 + it, 7) }, List(3) { at(it, 0) })
        assertFalse(four.over)
        // 줄 끝과 다음 줄 처음은 이어지지 않는다.
        val wrap = gomoku(GameOpponent.FRIEND, listOf(at(12, 5), at(13, 5), at(14, 5), at(0, 6), at(1, 6)), List(4) { at(it, 0) })
        assertFalse(wrap.over)
    }

    @Test fun occupiedCellIsIgnored() {
        val g = Gomoku.new(GameOpponent.FRIEND, true).play(5)
        assertEquals(g, g.play(5))
    }

    @Test fun aiCompletesItsOwnFive() {
        for (level in listOf(GameOpponent.NORMAL, GameOpponent.HARD)) {
            // 컴퓨터(백) 차례. 네 개를 이었고, 흑은 흩어져 있다.
            val g = Gomoku(listOf(at(0, 0), at(5, 7), at(14, 0), at(6, 7), at(0, 14), at(7, 7), at(14, 14), at(8, 7), at(1, 1)), level, true)
            val move = requireNotNull(GomokuAi.bestMove(g, Random(1)))
            assertTrue(move == at(4, 7) || move == at(9, 7))
        }
    }

    @Test fun aiBlocksOpponentFour() {
        for (level in listOf(GameOpponent.NORMAL, GameOpponent.HARD)) {
            val g = gomoku(level, List(4) { at(5 + it, 7) } + at(14, 14), List(4) { at(0, it * 3) })
            val move = requireNotNull(GomokuAi.bestMove(g, Random(1)))
            assertTrue("$level -> $move", move == at(4, 7) || move == at(9, 7))
        }
    }

    @Test fun aiBlocksGappedFour() {
        val g = gomoku(GameOpponent.NORMAL, listOf(at(5, 7), at(6, 7), at(8, 7), at(9, 7), at(14, 14)), List(4) { at(0, it * 3) })
        assertEquals(at(7, 7), GomokuAi.bestMove(g, Random(1)))
    }

    @Test fun aiBlocksOpenThree() {
        val g = gomoku(GameOpponent.NORMAL, listOf(at(6, 7), at(7, 7), at(8, 7), at(14, 14)), List(3) { at(0, it * 4) })
        val move = requireNotNull(GomokuAi.bestMove(g, Random(1)))
        assertTrue("$move", move == at(5, 7) || move == at(9, 7))
    }

    @Test fun aiOpensAtCentreAndAlwaysPlaysEmptyCell() {
        assertEquals(at(7, 7), GomokuAi.bestMove(Gomoku.new(GameOpponent.HARD, false), Random(1)))
        var g = Gomoku.new(GameOpponent.EASY, false)
        val rnd = Random(3)
        repeat(30) {
            if (!g.over) {
                val m = requireNotNull(GomokuAi.bestMove(g, rnd))
                assertEquals(0, g.board[m])
                g = g.play(m)
            }
        }
        assertNotEquals(0, g.moves.size)
    }

    @Test fun undoAgainstComputerRemovesBothStones() {
        val g = Gomoku.new(GameOpponent.NORMAL, true).play(112).play(113)
        assertEquals(0, g.undo()!!.moves.size)
        assertNull(Gomoku.new(GameOpponent.NORMAL, true).undo())
        // 백을 잡으면 컴퓨터의 첫 돌은 남긴다.
        val asWhite = Gomoku.new(GameOpponent.NORMAL, false).play(112).play(113)
        assertEquals(listOf(112), asWhite.moves.take(1))
        assertNull(Gomoku.new(GameOpponent.NORMAL, false).play(112).undo())
    }

    @Test fun undo2048KeepsBestReached() {
        val before = board2048(listOf(2, 2, 0, 0), List(4) { 0 }, List(4) { 0 }, List(4) { 0 })
        val turn = requireNotNull(before.move(Dir2048.LEFT, Random(1)))
        assertEquals(listOf(0), turn.merged)
        assertEquals(4, turn.game.best)
        val back = turn.game.undoTo(before)
        assertEquals(before.cells, back.cells)
        assertEquals(0, back.score)
        assertEquals(4, back.best)
    }

    @Test fun sudokuWrongComparesWithSolution() {
        val g = Sudoku.new(0, Random(7))
        val i = g.cells.indices.first { g.cells[it] == 0 }
        assertFalse(g.wrong(i))
        assertFalse(g.place(i, g.solution[i]).wrong(i))
        assertTrue(g.place(i, g.solution[i] % 9 + 1).wrong(i))
    }

    @Test fun minesLevelFollowsBoardSize() {
        Minesweeper.LEVELS.indices.forEach { assertEquals(it, Minesweeper.new(it).level) }
    }

    @Test fun solitaireHintIsAlwaysLegal() {
        repeat(20) { seed ->
            var s = Solitaire.deal(Random(seed))
            for (step in 0 until 300) {
                val h = s.hint() ?: break
                val src = h.src
                val dst = h.dst
                s = if (src == null || dst == null) requireNotNull(s.draw()) else requireNotNull(s.move(src, dst))
            }
        }
    }

    @Test fun gomokuBlocksDoubleThree() {
        // 흑이 (7,5)에 두면 가로·세로 열린 셋이 겹친다. 백은 먼저 그 자리를 막는다.
        val g = gomoku(GameOpponent.NORMAL, listOf(at(5, 5), at(6, 5), at(7, 6), at(7, 7), at(14, 14)), List(4) { at(0, it * 3) })
        assertEquals(at(7, 5), GomokuAi.bestMove(g, Random(1)))
    }

    @Test fun gomokuSurvivesEncoding() {
        val g = Gomoku.new(GameOpponent.EASY, false).play(112).play(113)
        val back = requireNotNull(Gomoku.decode(g.encode()))
        assertEquals(g.moves, back.moves)
        assertEquals(g.opponent, back.opponent)
        assertFalse(back.humanBlack)
        assertNull(Gomoku.decode("EASY;true;5,5"))
        assertNull(Gomoku.decode("EASY;true;999"))
    }
}
