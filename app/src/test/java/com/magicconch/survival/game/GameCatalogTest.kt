package com.magicconch.survival.game

import com.magicconch.survival.game.nest.Invite
import com.magicconch.survival.game.nest.NEST_GAMES
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GameCatalogTest {
    @Test fun every_nest_game_belongs_to_exactly_one_entry() {
        val owned = GameCatalog.ALL.flatMap { e -> e.rules.map { it.info.id } }
        assertEquals(owned.size, owned.toSet().size)
        assertEquals(NEST_GAMES.map { it.id }.toSet(), owned.toSet())
        assertEquals(GameCatalog.ALL.size, GameCatalog.ALL.map { it.id }.toSet().size)
    }

    @Test fun same_game_with_other_rules_is_one_entry() {
        val mahjong = GameCatalog.entry("mahjong")!!
        assertEquals(listOf("mahjongguang", "mahjongsi"), mahjong.rules.map { it.info.id })
        assertTrue(mahjong.rules.all { it.label != 0 })
        assertEquals("chess", GameCatalog.entryOfNest("chessduel")!!.id)
        assertEquals("gomoku", GameCatalog.entryOfNest("fiveduel")!!.id)
        assertEquals("2048", GameCatalog.entryOfNest("race2048")!!.id)
        // 하나로 묶은 게임의 옛 이름이 목록에 따로 나오지 않는다.
        for (id in listOf("chessduel", "fiveduel", "race2048", "sudokurace", "minerace", "mahjongguang", "mahjongsi")) {
            assertEquals(null, GameCatalog.entry(id))
        }
    }

    @Test fun every_entry_has_a_mode_and_modes_are_right() {
        assertTrue(GameCatalog.ALL.all { e -> PlayMode.entries.any { e.has(it) } })
        val solo = GameCatalog.inMode(PlayMode.SOLO).values.flatten().map { it.id }.toSet()
        assertEquals(setOf("2048", "sudoku", "mines", "solitaire"), solo)
        val chess = GameCatalog.entry("chess")!!
        assertTrue(chess.has(PlayMode.BOT)); assertTrue(chess.has(PlayMode.MULTI)); assertFalse(chess.has(PlayMode.SOLO))
        assertFalse(GameCatalog.entry("solitaire")!!.has(PlayMode.MULTI))
        assertFalse(GameCatalog.entry("truthdare")!!.has(PlayMode.BOT))
    }

    @Test fun invite_route_opens_the_owning_entry_in_multi_mode() {
        assertEquals("tool/games/mahjong?mode=multi", Invite("mahjongsi", 5).route())
        assertEquals("tool/games/chess?mode=multi", Invite("chessduel", 5).route())
        assertEquals("tool/games/ttt?mode=multi", Invite("ttt", 5).route())
    }
}
