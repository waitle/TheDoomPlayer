package com.magicconch.survival.game

/**
 * Rust 로 쓴 탐색 모듈(저장소의 game-engine/)의 창구. 체스·장기·오목 컴퓨터가 수를 고르는 계산만 맡긴다.
 * 규칙과 수의 순서는 Kotlin 쪽과 똑같이 맞춰 두었으므로 같은 국면이면 같은 수가 나온다.
 * 라이브러리를 올리지 못하면 [available] 이 false 이고, 부르는 쪽은 Kotlin 탐색으로 둔다.
 */
object GameEngine {
    /** 탐색을 그만둘지 묻는 창구. 네이티브 쪽이 이름으로 찾아 부른다. */
    fun interface Stop {
        fun stopped(): Boolean
    }

    val available: Boolean = try {
        // 단위 테스트는 PC 용으로 빌드한 파일의 경로를 속성으로 받는다.
        val path = System.getProperty("conch.game.lib")
        if (path != null) System.load(path) else System.loadLibrary("conchgame")
        true
    } catch (_: Throwable) {
        false
    }

    /**
     * [roots] (from | to shl 8 | promo shl 16) 중 가장 좋은 수의 번호. 입력이 잘못되었으면 -1.
     * [drawn] 은 null 이거나 뿌리 수마다 0/1 로, 1 이면 이미 나온 국면으로 돌아가는 수다.
     */
    @JvmStatic
    external fun chessSearch(
        board: IntArray, whiteToMove: Boolean, castling: Int, ep: Int, halfmove: Int,
        roots: IntArray, drawn: IntArray?, depth: Int, maxNodes: Int, stop: Stop?,
    ): Int

    /**
     * 점수가 가장 높은 수 전부를 [from, to, from, to, …] 로. 둘 수가 없으면 빈 배열, 입력이 잘못되었으면 null.
     * [hist] 는 지나온 국면마다 칸 90개와 차례 1개(91개씩)다.
     */
    @JvmStatic
    external fun xiangqiSearch(cells: IntArray, turn: Int, ply: Int, hist: IntArray, depth: Int, maxNodes: Int): ByteArray?

    /** 섞어 둔 후보 [cands] 를 좋은 순으로 줄 세운다. [level] 은 0 쉬움, 1 보통, 2 어려움. 입력이 잘못되었으면 null. */
    @JvmStatic
    external fun gomokuRank(board: IntArray, me: Int, cands: IntArray, level: Int): IntArray?
}
