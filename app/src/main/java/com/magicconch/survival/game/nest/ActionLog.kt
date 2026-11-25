package com.magicconch.survival.game.nest

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import com.magicconch.survival.ui.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.magicconch.survival.R

/**
 * 수 기록을 다시 재생해 "누가 무엇을 했는지"를 만든다. 규칙 상태와 네트워크에는 아무것도 더하지 않으므로 판 호환성에 영향이 없다.
 * 여기에는 그 자리에 있던 사람이 모두 볼 수 있는 정보만 넣는다. 끝난 뒤에만 보여 줄 내용은 [LogEntry.reveal] 에 둔다.
 */
internal class LogSeat(val i: Int)
internal class LogUno(val id: Int)
internal class LogBk(val t: Int)
internal class LogColor(val i: Int)

internal class LogText(@StringRes val res: Int, vararg val args: Any)

internal class LogEntry(val seat: Int, val act: LogText, val group: Int = -1, val reveal: LogText? = null)

@Composable
internal fun LogText.render(name: (Int) -> String): String {
    val resolved = Array(args.size) { i ->
        when (val x = args[i]) {
            is LogSeat -> name(x.i)
            is LogUno -> unoDesc(x.id)
            is LogBk -> bkName(x.t)
            is LogColor -> listRes(R.string.ngx_cards_colors, x.i)
            else -> x
        }
    }
    return stringResource(res, *resolved)
}

internal class ActionLog<S>(private val game: NestGame<S>, seed: Int, players: Int) {
    private var state: S = game.initial(seed, players)
    private var done = 0
    val entries = ArrayList<LogEntry>()

    /** 새로 들어온 수만 이어서 재생한다. */
    fun sync(moves: List<Pair<Int, ByteArray>>) {
        if (game.simultaneous) return
        while (done < moves.size) {
            val (seat, move) = moves[done]
            val next = runCatching { game.apply(state, seat, move) }.getOrNull() ?: return
            runCatching { describeMove(state, seat, move, next) }.getOrNull()?.let { entries += it }
            state = next
            done++
        }
    }
}

internal fun hasActionLog(s: Any?): Boolean = when (s) {
    is OmState, is UnState, is BkState, is LdState, is DvState, is HtState, is BtState, is DdState, is TxState,
    is MjState, is RkState, is PrState, is FcState, is NbState, is SnState, is HdState, is WwState -> true
    else -> false
}

private fun b(m: ByteArray, i: Int = 0) = m[i].toInt() and 0xFF
private fun rank(id: Int) = RANKS[id % 13].toString().replace("T", "10")
private fun card(id: Int) = when (id) { 52 -> "🃏"; 53 -> "🃏★"; else -> cardText(id) }
private fun cards(m: ByteArray) = m.joinToString(" ") { card(it.toInt() and 0xFF) }
private fun tr(@StringRes r: Int, vararg a: Any) = LogText(r, *a)

internal fun describeMove(p: Any?, seat: Int, m: ByteArray, n: Any?): LogEntry? = when (p) {
    is OmState -> oldMaid(p, seat, m, n as OmState)
    is UnState -> LogEntry(seat, colorCards(p, seat, m, n as UnState))
    is BkState -> LogEntry(seat, bombCards(p, seat, m, n as BkState))
    is LdState -> LogEntry(seat, liar(seat, m, p, n as LdState))
    is DvState -> LogEntry(seat, daVinci(p, m, n as DvState))
    is HtState -> LogEntry(seat, tr(R.string.ngx_log_played, card(b(m))))
    is BtState -> LogEntry(seat, if (m.size == 1 && b(m) == 255) tr(R.string.ngx_log_pass) else tr(R.string.ngx_log_played, cards(m)))
    is DdState -> LogEntry(seat, when {
        p.landlord < 0 -> if (b(m) == 0) tr(R.string.ngx_log_dd_nobid) else tr(R.string.ngx_log_dd_bid, b(m))
        m.size == 1 && b(m) == 255 -> tr(R.string.ngx_log_pass)
        else -> tr(R.string.ngx_log_played, cards(m))
    })
    is TxState -> LogEntry(seat, holdem(p, seat, m), group = p.hand)
    is MjState -> mahjong(p, seat, m)
    is RkState -> LogEntry(seat, rummy(p, m))
    is PrState -> LogEntry(seat, property(p, seat, m, n as PrState))
    is FcState -> LogEntry(seat, flight(p, seat, m, n as FcState))
    is NbState -> (n as NbState).let { LogEntry(seat, if (it.boomSeat == seat) tr(R.string.ngx_log_nb_boom, b(m)) else tr(R.string.ngx_log_nb_guess, b(m))) }
    is SnState -> (n as SnState).let {
        LogEntry(seat, tr(when {
            it.alive and (1 shl seat) == 0 -> R.string.ngx_log_sn_crash
            it.snakes[seat].size > p.snakes[seat].size -> R.string.ngx_log_sn_eat
            else -> R.string.ngx_log_sn_move
        }))
    }
    is HdState -> LogEntry(seat, hero(p, m))
    is WwState -> if (p.phase != 3) null else LogEntry(seat, if (b(m) == 255) tr(R.string.ngx_log_ww_abstain) else tr(R.string.ngx_log_ww_vote, LogSeat(b(m))))
    else -> null
}

private fun oldMaid(p: OmState, seat: Int, m: ByteArray, n: OmState): LogEntry {
    val v = n.from
    val c = p.hands[v][b(m)]
    val who = LogSeat(v)
    return if (n.hands[seat].size < p.hands[seat].size) LogEntry(seat, tr(R.string.ngx_log_om_pair, who, rank(c)))
    else LogEntry(seat, tr(R.string.ngx_log_om_nopair, who), reveal = tr(R.string.ngx_log_om_nopair_card, who, card(c)))
}

private fun colorCards(p: UnState, seat: Int, m: ByteArray, n: UnState): LogText = when (b(m)) {
    255 -> if (n.act == ColorCards.ACT_DRAW) tr(R.string.ngx_log_draw) else tr(R.string.ngx_log_pass)
    254 -> tr(R.string.ngx_log_pass)
    else -> p.hands[seat][b(m)].let { c ->
        if (c >= 100) tr(R.string.ngx_log_uno_wild, LogUno(c), LogColor(n.color)) else tr(R.string.ngx_log_uno, LogUno(c))
    }
}

private fun bombCards(p: BkState, seat: Int, m: ByteArray, n: BkState): LogText = when {
    b(m) != 255 -> tr(R.string.ngx_log_bk_use, LogBk(p.hands[seat][b(m)]))
    p.pile.isEmpty() -> tr(R.string.ngx_log_pass)
    n.last == 1 -> tr(R.string.ngx_log_bk_defuse)
    n.last == 0 -> tr(R.string.ngx_log_bk_boom)
    else -> tr(R.string.ngx_log_draw)
}

private fun liar(seat: Int, m: ByteArray, p: LdState, n: LdState): LogText {
    if (b(m) != 255) return tr(R.string.ngx_log_ld_play, m.size)
    val out = p.alive and (1 shl n.loser) != 0 && n.alive and (1 shl n.loser) == 0
    return tr(if (out) R.string.ngx_log_ld_call_out else R.string.ngx_log_ld_call, LogSeat(n.loser))
}

private fun daVinci(p: DvState, m: ByteArray, n: DvState): LogText {
    if (p.revealing) return tr(R.string.ngx_log_dv_reveal)
    if (m.size == 1) return tr(R.string.ngx_log_dv_stop)
    val t = m[0].toInt(); val at = m[1].toInt(); val num = m[2].toInt()
    return tr(if (n.rev[t][at] && !p.rev[t][at]) R.string.ngx_log_dv_hit else R.string.ngx_log_dv_miss, LogSeat(t), at + 1, num)
}

private fun holdem(p: TxState, seat: Int, m: ByteArray): LogText {
    val toCall = p.bets.max() - p.bets[seat]
    return when (m[0].toInt()) {
        0 -> tr(R.string.ngx_log_tx_fold)
        1 -> when {
            toCall <= 0 -> tr(R.string.ngx_log_tx_check)
            toCall >= p.stack[seat] -> tr(R.string.ngx_log_tx_allin, p.stack[seat])
            else -> tr(R.string.ngx_log_tx_call, toCall)
        }
        2 -> tr(R.string.ngx_log_tx_raise, m[1].toInt() * Holdem.BB)
        3 -> tr(R.string.ngx_log_tx_allin, p.stack[seat])
        else -> tr(R.string.ngx_log_tx_raise, Holdem.potRaise(p, seat, m[1].toInt()))
    }
}

private fun mahjong(p: MjState, seat: Int, m: ByteArray): LogEntry? {
    val v = b(m)
    val act = when (p.phase) {
        PH_LACK -> return null
        PH_DISCARD -> if (v == M_WIN) tr(R.string.ngx_log_mj_tsumo) else tr(R.string.ngx_log_mj_discard, tileText(v))
        else -> when {
            v == M_PASS -> return null
            v == M_WIN -> tr(R.string.ngx_log_mj_ron, tileText(p.lastTile))
            v == M_PONG -> tr(R.string.ngx_log_mj_pong, tileText(p.lastTile))
            v == M_KONG -> tr(R.string.ngx_log_mj_kong, tileText(p.lastTile))
            else -> tr(R.string.ngx_log_mj_chow, tileText(p.lastTile))
        }
    }
    return LogEntry(seat, act)
}

private fun rummy(p: RkState, m: ByteArray): LogText = when (m[0].toInt()) {
    0 -> if (p.pos < p.deck.size) tr(R.string.ngx_log_draw) else tr(R.string.ngx_log_pass)
    1 -> tr(R.string.ngx_log_rk_meld, m.drop(1).map { rkNum(it.toInt()) }.sorted().joinToString(" "))
    2 -> tr(R.string.ngx_log_rk_add, m[1].toInt() + 1, rkNum(m[2].toInt()))
    else -> tr(R.string.ngx_log_end)
}

private fun property(p: PrState, seat: Int, m: ByteArray, n: PrState): LogText {
    if (p.phase == 1) return if (m[0].toInt() == 1) tr(R.string.ngx_log_pr_buy, p.cash[seat] - n.cash[seat]) else tr(R.string.ngx_log_pr_skip)
    val d1 = n.dice / 10; val d2 = n.dice % 10
    val owner = p.owner[n.pos[seat]]
    return when {
        n.alive[seat] == 0 -> tr(R.string.ngx_log_pr_bust, d1, d2)
        owner >= 0 && owner != seat -> tr(R.string.ngx_log_pr_rent, d1, d2, LogSeat(owner), n.cash[owner] - p.cash[owner])
        else -> tr(R.string.ngx_log_pr_roll, d1, d2)
    }
}

private fun flight(p: FcState, seat: Int, m: ByteArray, n: FcState): LogText {
    if (b(m) == 255) return tr(R.string.ngx_log_fc_stuck, p.roll)
    val caught = (0 until p.n).sumOf { o -> if (o == seat) 0 else n.planes[o].count { it == -1 } - p.planes[o].count { it == -1 } }
    return if (caught > 0) tr(R.string.ngx_log_fc_hit, p.roll, b(m) + 1, caught) else tr(R.string.ngx_log_fc_move, p.roll, b(m) + 1)
}

private fun hero(p: HdState, m: ByteArray): LogText {
    if (p.phase == 1) return tr(if (m[0].toInt() == 1) R.string.ngx_log_hd_dodge else R.string.ngx_log_hd_hurt)
    return when (m[0].toInt()) {
        0 -> tr(R.string.ngx_log_hd_strike, LogSeat(m[1].toInt()))
        3 -> tr(R.string.ngx_log_hd_heal)
        else -> tr(R.string.ngx_log_end)
    }
}

@Composable
private fun LogLine(e: LogEntry, over: Boolean, strong: Boolean, name: (Int) -> String) {
    val text = (if (over) e.reveal ?: e.act else e.act).render(name)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(Gk.seat(e.seat)))
        Text(
            name(e.seat) + ": " + text, color = if (strong) Gk.OnDark else Gk.OnDarkDim, fontSize = 13.sp, lineHeight = 18.sp,
            fontWeight = if (strong) FontWeight.Bold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 최근 행동 3줄. 누르면 판 전체 기록을 본다. */
@Composable
internal fun ActionStrip(log: List<LogEntry>, over: Boolean, name: (Int) -> String) {
    var all by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().background(Color(0xFF1A1E24)).clickable(enabled = log.isNotEmpty()) { all = true }
            .heightIn(min = 64.dp).padding(horizontal = 10.dp, vertical = 3.dp),
    ) {
        if (log.isEmpty()) Text(stringResource(R.string.ngx_log_empty), color = Gk.OnDarkDim, fontSize = 13.sp)
        log.takeLast(3).asReversed().forEachIndexed { i, e -> LogLine(e, over, i == 0, name) }
    }
    if (all) AlertDialog(
        onDismissRequest = { all = false },
        confirmButton = { TextButton(onClick = { all = false }) { Text(stringResource(android.R.string.ok)) } },
        title = { Text(stringResource(R.string.ngx_log_title)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(log.asReversed()) { LogLine(it, over, false, name) }
            }
        },
    )
}
