package com.magicconch.survival.game

import androidx.annotation.StringRes
import androidx.compose.ui.graphics.Color
import com.magicconch.survival.R
import com.magicconch.survival.game.nest.GameInfo
import com.magicconch.survival.game.nest.nestGame

/** 허브의 큰 구분. 게임 화면은 이 값을 받아 정해진 방식으로만 돌아간다. */
enum class PlayMode(val key: String, @StringRes val label: Int) {
    SOLO("solo", R.string.gm_mode_solo),
    BOT("bot", R.string.gm_mode_bot),
    MULTI("multi", R.string.gm_mode_multi);

    companion object {
        fun of(key: String?): PlayMode = entries.firstOrNull { it.key == key } ?: MULTI
    }
}

enum class GameCategory(@StringRes val label: Int) {
    BOARD(R.string.gc_board),
    CARD(R.string.gc_card),
    PUZZLE(R.string.gc_puzzle),
    TILE(R.string.gc_tile),
    PARTY(R.string.gc_party),
}

/** 게임 안에서 고르는 규칙 하나. [label] 은 규칙이 둘 이상일 때만 쓴다. */
class GameRule(val info: GameInfo, @StringRes val label: Int = 0)

/**
 * 허브에 나오는 게임 하나. 같은 게임의 다른 규칙·진행 방식은 한 항목으로 묶는다.
 * [soloScreen], [botScreen] 은 전용 화면의 키이고, 없으면 범용 화면이 [rules] 를 돌린다.
 */
class GameEntry(
    val id: String,
    @StringRes val title: Int,
    @StringRes val soloSub: Int,
    @StringRes val netSub: Int,
    val badge: String,
    val tint: Color,
    val category: GameCategory,
    val soloScreen: String? = null,
    val botScreen: String? = null,
    val rules: List<GameRule> = emptyList(),
    /** 사람끼리 해야 의미가 있는 게임이면 false. */
    private val botPlayable: Boolean = true,
    /** 혼자 하는 규칙이 대전 규칙과 달라 따로 설명할 때. 없으면 첫 대전 규칙의 설명을 쓴다. */
    @StringRes private val soloDesc: Int = 0,
) {
    /** 전용 화면(혼자·컴퓨터 대전)의 시작화면 설명. */
    @get:StringRes
    val desc: Int get() = if (soloDesc != 0) soloDesc else rules.first().info.desc

    fun has(mode: PlayMode): Boolean = when (mode) {
        PlayMode.SOLO -> soloScreen != null
        PlayMode.BOT -> botScreen != null || (rules.isNotEmpty() && botPlayable)
        PlayMode.MULTI -> rules.isNotEmpty()
    }

    @StringRes
    fun sub(mode: PlayMode): Int = if (mode == PlayMode.SOLO || (mode == PlayMode.BOT && botScreen != null)) soloSub else netSub
}

object GameCatalog {
    private fun rule(id: String, @StringRes label: Int = 0) =
        GameRule(checkNotNull(nestGame(id)) { "unknown game $id" }, label)

    /** 대전 규칙 하나로 된 게임. */
    private fun nest(id: String, category: GameCategory, botPlayable: Boolean = true): GameEntry {
        val r = rule(id)
        return GameEntry(id, r.info.title, r.info.sub, r.info.sub, r.info.badge, r.info.tint, category, rules = listOf(r), botPlayable = botPlayable)
    }

    val ALL: List<GameEntry> = listOf(
        // 보드
        nest("ttt", GameCategory.BOARD),
        nest("drop4", GameCategory.BOARD),
        nest("flip", GameCategory.BOARD),
        nest("checkers", GameCategory.BOARD),
        GameEntry("gomoku", R.string.gm_gomoku, R.string.gm_gomoku_sub, R.string.ng_five_sub, "●", Color(0xFF26A69A), GameCategory.BOARD, botScreen = "gomoku", rules = listOf(rule("fiveduel"))),
        nest("go9", GameCategory.BOARD),
        GameEntry("chess", R.string.gm_chess, R.string.gm_chess_sub, R.string.ng_chess_sub, "♞︎", Color(0xFFAB47BC), GameCategory.BOARD, botScreen = "chess", rules = listOf(rule("chessduel"))),
        nest("xiangqi", GameCategory.BOARD),
        nest("battleship", GameCategory.BOARD),
        nest("flightchess", GameCategory.BOARD),
        nest("propertyrace", GameCategory.BOARD),
        // 카드
        GameEntry("solitaire", R.string.gm_solitaire, R.string.gm_solitaire_sub, R.string.gm_solitaire_sub, "♠︎", Color(0xFF66BB6A), GameCategory.CARD, soloScreen = "solitaire", soloDesc = R.string.gd_solitaire),
        nest("oldmaid", GameCategory.CARD),
        nest("colorcards", GameCategory.CARD),
        nest("bombcards", GameCategory.CARD),
        nest("liardeck", GameCategory.CARD),
        nest("hearts", GameCategory.CARD),
        nest("bigtwo", GameCategory.CARD),
        nest("landlord", GameCategory.CARD),
        nest("holdem", GameCategory.CARD),
        nest("heroduel", GameCategory.CARD),
        // 퍼즐: 혼자 풀기와 같은 판 경주가 한 항목이다.
        GameEntry("2048", R.string.gm_2048, R.string.gm_2048_sub, R.string.ng_race2048_sub, "2048", Color(0xFFF2C14E), GameCategory.PUZZLE, soloScreen = "2048", rules = listOf(rule("race2048")), soloDesc = R.string.gd_2048),
        GameEntry("sudoku", R.string.gm_sudoku, R.string.gm_sudoku_sub, R.string.ng_sudokurace_sub, "9", Color(0xFF64B5F6), GameCategory.PUZZLE, soloScreen = "sudoku", rules = listOf(rule("sudokurace")), soloDesc = R.string.gd_sudoku),
        GameEntry("mines", R.string.gm_mines, R.string.gm_mines_sub, R.string.ng_minerace_sub, "⚑︎", Color(0xFFEF5350), GameCategory.PUZZLE, soloScreen = "mines", rules = listOf(rule("minerace")), soloDesc = R.string.gd_mines),
        nest("twentyfour", GameCategory.PUZZLE),
        nest("tilesheep", GameCategory.PUZZLE),
        nest("fruitmerge", GameCategory.PUZZLE),
        // 타일
        GameEntry(
            "mahjong", R.string.ng_mahjong, R.string.ng_mahjong_sub, R.string.ng_mahjong_sub, "🀄", Color(0xFF2E7D32), GameCategory.TILE,
            rules = listOf(rule("mahjongguang", R.string.ng_rule_guang), rule("mahjongsi", R.string.ng_rule_si)),
        ),
        nest("tilerows", GameCategory.TILE),
        nest("numbertiles", GameCategory.TILE),
        // 파티
        nest("numberbomb", GameCategory.PARTY),
        nest("snakebattle", GameCategory.PARTY),
        nest("drawguess", GameCategory.PARTY, botPlayable = false),
        nest("truthdare", GameCategory.PARTY, botPlayable = false),
        nest("werewolf", GameCategory.PARTY, botPlayable = false),
    )

    fun entry(id: String): GameEntry? = ALL.firstOrNull { it.id == id }

    /** 대전 규칙 id 로 항목 찾기(초대 주소용). */
    fun entryOfNest(nestId: String): GameEntry? = ALL.firstOrNull { e -> e.rules.any { it.info.id == nestId } }

    fun inMode(mode: PlayMode): Map<GameCategory, List<GameEntry>> =
        ALL.filter { it.has(mode) }.groupBy { it.category }

    fun route(id: String, mode: PlayMode) = "tool/games/$id?mode=${mode.key}"
}
