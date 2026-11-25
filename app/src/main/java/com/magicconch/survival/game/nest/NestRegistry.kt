package com.magicconch.survival.game.nest

import androidx.compose.ui.graphics.Color
import com.magicconch.survival.R

/**
 * 허브에 나오는 대전 게임 목록. GameNest(Apache-2.0)의 게임 구성을 Kotlin 으로 옮긴 것이며,
 * 상표가 있는 이름·디자인은 쓰지 않고 일반 명칭으로 바꿨다.
 */
val NEST_GAMES: List<GameInfo> = listOf(
    GameInfo("ttt", TicTacToe, R.string.ng_ttt, R.string.ng_ttt_sub, R.string.gd_ttt, "✕○", Color(0xFF42A5F5), 9),
    GameInfo("drop4", DropFour, R.string.ng_drop4, R.string.ng_drop4_sub, R.string.gd_drop4, "4", Color(0xFFFFCA28), 5),
    GameInfo("flip", FlipDisc, R.string.ng_flip, R.string.ng_flip_sub, R.string.gd_flip, "◐", Color(0xFF66BB6A), 4),
    GameInfo("checkers", Checkers, R.string.ng_checkers, R.string.ng_checkers_sub, R.string.gd_checkers, "⛀", Color(0xFFEF5350), 5),
    GameInfo("go9", Go9, R.string.ng_go9, R.string.ng_go9_sub, R.string.gd_go9, "⚫", Color(0xFF8D6E63), 1),
    GameInfo("xiangqi", Xiangqi, R.string.ng_xiangqi, R.string.ng_xiangqi_sub, R.string.gd_xiangqi, "帥", Color(0xFFD84315), 3),
    GameInfo("fiveduel", FiveInRow, R.string.ng_five, R.string.ng_five_sub, R.string.gd_fiveduel, "●", Color(0xFF26A69A), 1),
    GameInfo("chessduel", ChessNest, R.string.ng_chess, R.string.ng_chess_sub, R.string.gd_chessduel, "♞", Color(0xFFAB47BC), 3),
    GameInfo("battleship", Battleship, R.string.ng_battleship, R.string.ng_battleship_sub, R.string.gd_battleship, "⚓", Color(0xFF1E88E5), 1),
    GameInfo("numberbomb", NumberBomb, R.string.ng_numberbomb, R.string.ng_numberbomb_sub, R.string.gd_numberbomb, "💣", Color(0xFFEF5350)),
    GameInfo("twentyfour", TwentyFour, R.string.ng_twentyfour, R.string.ng_twentyfour_sub, R.string.gd_twentyfour, "24", Color(0xFF7E57C2)),
    GameInfo("tilesheep", TileSheep, R.string.ng_tilesheep, R.string.ng_tilesheep_sub, R.string.gd_tilesheep, "🍎", Color(0xFF66BB6A)),
    GameInfo("minerace", MineRace, R.string.ng_minerace, R.string.ng_minerace_sub, R.string.gd_minerace, "⚑", Color(0xFFEF5350)),
    GameInfo("sudokurace", SudokuRace, R.string.ng_sudokurace, R.string.ng_sudokurace_sub, R.string.gd_sudokurace, "9", Color(0xFF64B5F6)),
    GameInfo("race2048", Race2048, R.string.ng_race2048, R.string.ng_race2048_sub, R.string.gd_race2048, "2048", Color(0xFFF2C14E)),
    GameInfo("oldmaid", OldMaid, R.string.ng_oldmaid, R.string.ng_oldmaid_sub, R.string.gd_oldmaid, "🃏", Color(0xFF8D6E63)),
    GameInfo("colorcards", ColorCards, R.string.ng_colorcards, R.string.ng_colorcards_sub, R.string.gd_colorcards, "★", Color(0xFFEF5350)),
    GameInfo("bombcards", BombCards, R.string.ng_bombcards, R.string.ng_bombcards_sub, R.string.gd_bombcards, "💣", Color(0xFFFB8C00)),
    GameInfo("liardeck", LiarDeck, R.string.ng_liardeck, R.string.ng_liardeck_sub, R.string.gd_liardeck, "🤥", Color(0xFFAB47BC)),
    GameInfo("numbertiles", DaVinci, R.string.ng_numbertiles, R.string.ng_numbertiles_sub, R.string.gd_numbertiles, "▮", Color(0xFF455A64)),
    GameInfo("hearts", Hearts, R.string.ng_hearts, R.string.ng_hearts_sub, R.string.gd_hearts, "♥", Color(0xFFE53935)),
    GameInfo("bigtwo", BigTwo, R.string.ng_bigtwo, R.string.ng_bigtwo_sub, R.string.gd_bigtwo, "2♠", Color(0xFF3949AB)),
    GameInfo("landlord", DouDizhu, R.string.ng_landlord, R.string.ng_landlord_sub, R.string.gd_landlord, "👑", Color(0xFFFFB300)),
    GameInfo("holdem", Holdem, R.string.ng_holdem, R.string.ng_holdem_sub, R.string.gd_holdem, "♠♥", Color(0xFF2E7D32)),
    GameInfo("snakebattle", SnakeBattle, R.string.ng_snakebattle, R.string.ng_snakebattle_sub, R.string.gd_snakebattle, "🐍", Color(0xFF43A047), 4),
    GameInfo("fruitmerge", FruitMerge, R.string.ng_fruitmerge, R.string.ng_fruitmerge_sub, R.string.gd_fruitmerge, "🍉", Color(0xFFEC407A)),
    GameInfo("drawguess", DrawGuess, R.string.ng_drawguess, R.string.ng_drawguess_sub, R.string.gd_drawguess, "✏", Color(0xFF29B6F6)),
    GameInfo("truthdare", TruthDare, R.string.ng_truthdare, R.string.ng_truthdare_sub, R.string.gd_truthdare, "🔥", Color(0xFFFF7043)),
    GameInfo("flightchess", FlightChess, R.string.ng_flightchess, R.string.ng_flightchess_sub, R.string.gd_flightchess, "🎲", Color(0xFF5C6BC0)),
    GameInfo("werewolf", Werewolf, R.string.ng_werewolf, R.string.ng_werewolf_sub, R.string.gd_werewolf, "🐺", Color(0xFF6D4C41)),
    GameInfo("mahjongguang", MahjongGuang, R.string.ng_mahjongguang, R.string.ng_rule_guang_sub, R.string.gd_mahjongguang, "🀄", Color(0xFF2E7D32)),
    GameInfo("mahjongsi", MahjongSi, R.string.ng_mahjongsi, R.string.ng_mahjongsi_sub, R.string.gd_mahjongsi, "🀇", Color(0xFFC62828)),
    GameInfo("tilerows", TileRows, R.string.ng_tilerows, R.string.ng_tilerows_sub, R.string.gd_tilerows, "🔢", Color(0xFF00838F)),
    GameInfo("propertyrace", PropertyRace, R.string.ng_propertyrace, R.string.ng_propertyrace_sub, R.string.gd_propertyrace, "🏠", Color(0xFFEF6C00)),
    GameInfo("heroduel", HeroDuel, R.string.ng_heroduel, R.string.ng_heroduel_sub, R.string.gd_heroduel, "🛡", Color(0xFF5D4037)),
)

fun nestGame(id: String): GameInfo? = NEST_GAMES.firstOrNull { it.id == id }
