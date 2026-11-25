package com.magicconch.survival.game.nest

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import com.magicconch.survival.ui.AlertDialog
import com.magicconch.survival.ui.Button
import androidx.compose.material3.MaterialTheme
import com.magicconch.survival.ui.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Switch
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.game.ChipRow
import com.magicconch.survival.game.GameEntry
import com.magicconch.survival.game.GameFrame
import com.magicconch.survival.game.PlayMode
import com.magicconch.survival.game.StatusText
import com.magicconch.survival.game.moveProgress
import com.magicconch.survival.game.net.GameCodec
import com.magicconch.survival.game.net.MatchSession
import com.magicconch.survival.game.saverOn
import com.magicconch.survival.mesh.RoomIds
import com.magicconch.survival.mesh.RoomKind
import com.magicconch.survival.power.PowerPolicy
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.LocalApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.random.Random

/** 게임 하나의 허브용 정보와 규칙. */
class GameInfo(
    val id: String,
    val game: NestGame<*>,
    @StringRes val title: Int,
    @StringRes val sub: Int,
    /** 시작화면에 보여 주는 규칙 설명. */
    @StringRes val desc: Int,
    val badge: String,
    val tint: Color,
    /** 컴퓨터 상대 기본 탐색 깊이(두 사람 게임). */
    val aiDepth: Int = 4,
)

@Composable
internal fun lbl(l: Lbl): String = when (l.code) {
    Msg.TURN -> stringResource(R.string.nm_turn, l.a + 1)
    Msg.YOUR_TURN -> stringResource(R.string.nm_your_turn)
    Msg.WIN -> stringResource(R.string.nm_win, l.a + 1)
    Msg.DRAW -> stringResource(R.string.gm_draw)
    Msg.OVER -> stringResource(R.string.nm_over)
    Msg.WAIT -> stringResource(R.string.nm_wait)
    Msg.CHOOSE -> stringResource(R.string.nm_choose)
    Msg.PLAY_SEL -> stringResource(R.string.nm_play_sel)
    Msg.PASS -> stringResource(R.string.nm_pass)
    Msg.ROUND -> stringResource(R.string.nm_round, l.a)
    Msg.SCORE -> stringResource(R.string.nm_score, l.a + 1, l.b)
    Msg.DONE -> stringResource(R.string.nm_done)
    Msg.LOSE -> stringResource(R.string.nm_lose)
    Msg.HAND -> stringResource(R.string.nm_hand)
    Msg.TABLE -> stringResource(R.string.nm_table)
    Msg.DRAW_CARD -> stringResource(R.string.nm_draw_card)
    Msg.TARGET -> stringResource(R.string.nm_target)
    Msg.OUT -> stringResource(R.string.nm_out, l.a + 1)
    Msg.ENEMY -> stringResource(R.string.nm_enemy)
    Msg.FLEET -> stringResource(R.string.nm_fleet)
    Msg.TRUTH -> stringArrayResource(R.array.nm_truths).getOrElse(l.a) { "" }
    Msg.DARE -> stringArrayResource(R.array.nm_dares).getOrElse(l.a) { "" }
    Msg.TEXT -> l.s
    Msg.RES -> if (l.a != 0) stringResource(l.a, l.b) else ""
    else -> ""
}

@Composable
private fun toneColor(t: Int): Color = when (t) {
    Tone.P0 -> Color(0xFFEF5350)
    Tone.P1 -> Color(0xFF42A5F5)
    Tone.P2 -> Color(0xFFFFCA28)
    Tone.P3 -> Color(0xFF66BB6A)
    Tone.HI -> MaterialTheme.colorScheme.primary
    Tone.DIM -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)
    Tone.GOOD -> Color(0xFF43A047)
    Tone.BAD -> Color(0xFFE53935)
    Tone.WARN -> Color(0xFFFB8C00)
    else -> MaterialTheme.colorScheme.onSurface
}

@Composable
private fun bgColor(b: Int): Color = when (b) {
    Bg.DARK -> MaterialTheme.colorScheme.surfaceVariant
    Bg.LIGHT -> MaterialTheme.colorScheme.surface
    Bg.HI -> MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
    Bg.GREEN -> Color(0xFF2E7D32).copy(alpha = 0.55f)
    Bg.WATER -> Color(0xFF1E88E5).copy(alpha = 0.35f)
    else -> Color.Transparent
}

@Composable
private fun CellView(c: UCell, cols: Int, progress: State<Float>, selected: Boolean, onTap: () -> Unit, modifier: Modifier) {
    val shape = RoundedCornerShape(if (cols == 0) 10.dp else 4.dp)
    val size = when {
        cols == 0 -> 16
        cols <= 3 -> 34
        cols <= 5 -> 26
        cols <= 8 -> 22
        cols <= 10 -> 17
        else -> 13
    }
    var m = modifier.clip(shape).background(bgColor(c.bg))
    if (selected) m = m.border(BorderStroke(2.dp, MaterialTheme.colorScheme.primary), shape)
    else if (c.tappable && cols == 0) m = m.border(BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)), shape)
    if (c.fresh) m = m.graphicsLayer { val p = progress.value; scaleX = 0.6f + 0.4f * p; scaleY = 0.6f + 0.4f * p }
    if (c.tappable) m = m.clickable(onClick = onTap)
    c.desc?.let { d -> m = m.semantics { contentDescription = d; if (c.tappable) role = Role.Button } }
    Box(m.then(if (cols == 0) Modifier.heightIn(min = 44.dp).widthIn(min = 44.dp).padding(horizontal = 8.dp) else Modifier), contentAlignment = Alignment.Center) {
        Text(
            c.text, color = toneColor(c.tone), fontSize = size.sp, textAlign = TextAlign.Center,
            fontWeight = if (c.tone == Tone.NORMAL || c.tone == Tone.DIM) FontWeight.Normal else FontWeight.Bold,
            maxLines = 2,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SectionView(sec: Section, sel: Long, progress: State<Float>, onCell: (UCell) -> Unit) {
    sec.title?.let { Text(lbl(it), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    if (sec.cols > 0) {
        val rows = sec.cells.chunked(sec.cols)
        Column(Modifier.fillMaxWidth().widthIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            rows.forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    row.forEach { c ->
                        CellView(c, sec.cols, progress, selected = c.tog >= 0 && sel and (1L shl c.tog) != 0L || c.one >= 0 && sel and (1L shl c.one) != 0L,
                            onTap = { onCell(c) }, modifier = Modifier.weight(1f).aspectRatio(1f))
                    }
                    repeat(sec.cols - row.size) { Box(Modifier.weight(1f)) }
                }
            }
        }
    } else {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            sec.cells.forEach { c ->
                CellView(c, 0, progress, selected = c.tog >= 0 && sel and (1L shl c.tog) != 0L || c.one >= 0 && sel and (1L shl c.one) != 0L,
                    onTap = { onCell(c) }, modifier = Modifier)
            }
        }
    }
}

/** 방 목록에서 들은 열린 대기방. */
private class SeenLobby(val ruleId: String, val roomId: String, val roomName: String, val nick: String, val match: Int, val at: Long)

/** 대기방 안내가 이만큼 끊기면 목록에서 뺀다. 절전 중 안내 간격(10초)의 두 배 반. */
private const val LOBBY_SEEN_MS = 25_000L

/** 방장을 이만큼 못 찾으면 초대가 끝났을 수 있다고 알린다. */
private const val SEARCH_HINT_MS = 20_000L

/**
 * 범용 게임 화면. 혼자/봇/멀티는 허브에서 정해 들어오고, 여기서는 규칙만 고른다.
 * 멀티는 대기방을 먼저 만들고 그 안에서 친구를 초대하거나 공개로 연다. 근처 공개 방과 친구가 연 대기방은 첫 화면에서 바로 들어간다.
 * 초대로 들어오면 [Run] 이 처음부터 그 대기방에 들어가므로 첫 화면을 거치지 않는다.
 */
@Composable
fun NestRunner(entry: GameEntry, mode: PlayMode, onBack: () -> Unit) {
    val app = LocalApp.current
    fun ruleIndex(inv: Invite?) = entry.rules.indexOfFirst { it.info.id == inv?.gameId }

    val first = remember { app.pendingInvite.value?.takeIf { mode == PlayMode.MULTI && ruleIndex(it) >= 0 } }
    var rule by remember { mutableIntStateOf(if (first != null) ruleIndex(first) else 0) }
    var join by remember { mutableStateOf(first) }

    val prefs = remember { NestPrefs() }
    var inviteToConfirm by remember { mutableStateOf<Invite?>(null) }
    if (mode == PlayMode.MULTI) {
        val invite by app.pendingInvite.collectAsStateWithLifecycle()
        LaunchedEffect(invite) {
            val inv = invite ?: return@LaunchedEffect
            val i = ruleIndex(inv)
            if (i < 0) return@LaunchedEffect
            app.pendingInvite.value = null
            if (prefs.inMatch) inviteToConfirm = inv else { rule = i; join = inv }
        }
    }
    inviteToConfirm?.let { inv ->
        AlertDialog(
            onDismissRequest = { inviteToConfirm = null },
            title = { Text(stringResource(R.string.nest_leave_title)) },
            text = { Text(stringResource(R.string.nest_leave_body)) },
            confirmButton = {
                TextButton(onClick = { inviteToConfirm = null; rule = ruleIndex(inv); join = inv }) { Text(stringResource(R.string.nest_leave)) }
            },
            dismissButton = { TextButton(onClick = { inviteToConfirm = null }) { Text(stringResource(R.string.nest_stay)) } },
        )
    }

    val info = entry.rules[rule].info
    key(info.id) {
        @Suppress("UNCHECKED_CAST")
        Run(entry, info, info.game as NestGame<Any?>, mode, rule, { rule = it }, join, { join = null }, prefs, onBack)
    }
}

/** 규칙을 바꾸면 [Run] 이 새로 만들어지므로, 판 사이에 이어 가야 할 설정은 바깥에 둔다. */
private class NestPrefs {
    var players = -1
    var first = 0
    /** 결과 창의 '설정 바꾸기'에서 규칙을 바꿨으면, 새 규칙으로 바로 판을 연다. */
    var autoStart = false
    /** 판을 두는 중이라 외부 초대로 옮기기 전에 확인이 필요하다. */
    var inMatch = false
}

@Composable
private fun <S> Run(
    entry: GameEntry,
    info: GameInfo,
    game: NestGame<S>,
    mode: PlayMode,
    ruleIndex: Int,
    onRule: (Int) -> Unit,
    join: Invite?,
    onJoined: () -> Unit,
    prefs: NestPrefs,
    onBack: () -> Unit,
) {
    val app = LocalApp.current
    val saver = saverOn()
    val roomSummaries by app.mesh.rooms.collectAsStateWithLifecycle()
    val meshStatus by app.mesh.status.collectAsStateWithLifecycle()
    val myPub = meshStatus.userPub
    val myHash = remember(myPub) { if (myPub.length >= 8) NetMatch.hashOf(myPub) else 0 }
    val isBotMode = mode == PlayMode.BOT

    var playersPick by remember { mutableIntStateOf(prefs.players.takeIf { it in game.minPlayers..minOf(game.maxPlayers, 8) } ?: game.minPlayers) }
    var firstPick by remember { mutableIntStateOf(prefs.first) }
    val twoBot = isBotMode && game.minPlayers == 2 && game.maxPlayers == 2
    fun seatFor(first: Int) = if (twoBot && first == 1) 1 else 0
    val humanSeat = seatFor(firstPick)
    fun newSession() = MatchSession(game, 0, Random.nextInt(), playersPick, seatFor(firstPick))

    /** 이 폰 안에서 돌아가는 판(봇, 또는 멀티의 '이 폰으로 같이 하기'). */
    var local by remember { mutableStateOf<MatchSession<S>?>(null) }
    /** 멀티에서 '이 폰으로 같이 하기' 를 고른 뒤의 설정 화면. */
    var phoneSetup by remember { mutableStateOf(false) }
    var confirmQuit by remember { mutableStateOf(false) }
    var net by remember { mutableStateOf<NetMatch<S>?>(null) }
    /** 지금 판이 쓰는 메시 방들. 방장은 초대·공개로 늘리고, 참가자는 들어온 방 하나다. */
    var rooms by remember { mutableStateOf<MatchRooms?>(null) }
    val publicRoomId = remember { RoomIds.public(MatchRooms.PUBLIC_CHANNEL) }
    var invitePicker by remember { mutableStateOf(false) }
    var fromInvite by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }
    var sel by remember { mutableLongStateOf(0L) }
    var confirmLeave by remember { mutableStateOf(false) }
    val nicks: SnapshotStateMap<Int, String> = remember { mutableStateMapOf() }
    val lobbies: SnapshotStateMap<String, SeenLobby> = remember { mutableStateMapOf() }
    val hotseat = !isBotMode && local != null
    SideEffect { prefs.inMatch = net?.let { it.started && !it.finished && !it.removed } == true }

    fun newLocal() {
        sel = 0
        local = newSession()
        tick++
    }
    LaunchedEffect(Unit) {
        if (prefs.autoStart) { prefs.autoStart = false; phoneSetup = false; newLocal() }
    }

    fun sendTo(m: GameCodec.Msg) {
        val targets = rooms?.targets(m).orEmpty()
        if (targets.isEmpty()) return
        val body = GameCodec.encode(m)
        targets.forEach { app.mesh.sendGameSignal(it, body) }
    }

    fun enterLobby(room: String?, match: Int) {
        net?.leave() // 방 번호가 바뀌기 전에 알린다. 있던 방에 신호가 가야 한다.
        rooms = MatchRooms(publicRoomId).also { r -> room?.let { r.add(it) } }
        sel = 0; local = null
        net = NetMatch(game, false, myHash, send = ::sendTo).also { it.join(match) }
        tick++
    }

    /** 방장: 아무도 초대하지 않은 대기방을 바로 연다. 초대·공개는 대기방 안에서 한다. */
    fun hostLobby() {
        net?.leave()
        rooms = MatchRooms(publicRoomId)
        fromInvite = false; sel = 0; local = null
        net = NetMatch(game, true, myHash, send = ::sendTo).also { it.open(Random.nextInt(1, 0x10000), Random.nextInt()) }
        tick++
    }

    // 공개 게임 채널을 들어야 근처의 공개 방이 보이고, 내 대기방을 공개로 알릴 수 있다.
    if (mode == PlayMode.MULTI) LaunchedEffect(Unit) { app.mesh.joinPublic(MatchRooms.PUBLIC_CHANNEL) }

    // 초대: 곧바로 보낸 사람의 대기방으로 들어간다.
    // 앱을 막 켠 직후에는 내 신원을 아직 못 읽었을 수 있다. 읽은 뒤에 들어가야 자리를 알아본다.
    LaunchedEffect(join, myHash) {
        val inv = join ?: return@LaunchedEffect
        if (myHash == 0) return@LaunchedEffect
        onJoined()
        fromInvite = true
        enterLobby(inv.roomId, inv.match)
    }

    // 화면을 떠나면 내 자리를 비운다. 판 중이면 남은 사람이 판정승하거나 컴퓨터가 잇는다.
    net?.let { nm -> DisposableEffect(nm) { onDispose { nm.leave() } } }

    fun leaveMatch() {
        net?.leave() // 아래에서 방 번호를 지우면 화면 정리 때는 보낼 곳이 없다.
        net = null; rooms = null; sel = 0; invitePicker = false
        tick++
        if (fromInvite) onBack()
    }

    fun requestBack() {
        val nm = net
        when {
            nm != null && nm.started && !nm.finished && !nm.removed -> confirmLeave = true
            nm != null -> leaveMatch()
            local != null && local?.outcome == null -> confirmQuit = true
            local != null -> { local = null; sel = 0; phoneSetup = !isBotMode }
            phoneSetup -> phoneSetup = false
            else -> onBack()
        }
    }
    BackHandler(enabled = net != null || local != null || phoneSetup) { requestBack() }

    // session 은 Compose 상태가 아니다. 신호를 받으면 tick 이 오르므로 여기서 읽어야 대기방에서 대국으로 넘어간다.
    tick
    // 컴퓨터 차례(봇 모드, 또는 방장이 맡은 컴퓨터 자리). 절전 중에는 얕게 읽고, 화면을 떠나면 멈춘다.
    // 수가 두어졌을 때만 다시 시작한다. 생존 신호마다 다시 시작하면 생각하던 수를 버리게 된다.
    val botTurnKey = if (game.simultaneous) null else (net?.session ?: local)?.moveCount to net?.botSeats?.size
    LaunchedEffect(botTurnKey, local, saver, net, net?.session, net?.isHost) {
        val rng = Random.Default
        val depth = PowerPolicy.gameAiDepth(info.aiDepth, saver)
        val nodes = PowerPolicy.gameAiNodes(saver)
        val nm = net
        var lastSeat = -1
        do {
            val cur = (if (isBotMode) local else nm?.session) ?: return@LaunchedEffect
            while (true) { val hold = nm?.botHoldMs() ?: 0L; if (hold <= 0L) break; delay(minOf(hold, 500L)) }
            if (cur.outcome != null || (nm != null && (!nm.isHost || nm.finished))) return@LaunchedEffect
            val seats = if (isBotMode) (0 until cur.players).filter { it != humanSeat } else nm?.botSeats?.sorted().orEmpty()
            // 동시 게임에서 앞자리 봇만 두지 않도록 지난번 다음 자리부터 찾는다.
            val order = seats.sortedBy { Math.floorMod(it - lastSeat - 1, cur.players) }
            val seat = order.firstOrNull { game.legalFor(cur.state, it).isNotEmpty() }
            if (seat == null) {
                if (!game.simultaneous) return@LaunchedEffect
                delay(game.botPace)
                continue
            }
            // 대기는 전력을 거의 쓰지 않으므로 절전 중에도 사람이 볼 시간을 준다.
            delay(if (game.botPace == 350L && !game.simultaneous && game.maxPlayers > 2) 900L else game.botPace)
            val snap = cur.state
            val move = withContext(Dispatchers.Default) { game.bot(snap, seat, rng, depth, nodes) }
            if (move == null) {
                if (!game.simultaneous) return@LaunchedEffect
                lastSeat = seat
                continue
            }
            if (cur.state === snap) {
                if (nm == null) {
                    if (local === cur) { cur.mySeat = seat; cur.play(move); cur.mySeat = humanSeat; tick++ }
                } else if (nm.session === cur) { nm.playAs(seat, move); tick++ }
            }
            lastSeat = seat
        } while (game.simultaneous)
    }

    // 멀티: 받은 신호와 생존 신호. 아직 방을 모르는 초대는 판 번호가 맞는 대기방을 어느 방에서든 찾는다.
    val nmKey = net
    if (mode == PlayMode.MULTI) {
        LaunchedEffect(nmKey) {
            app.mesh.gameSignals.collect { sig ->
                val nm = nmKey
                val msg = GameCodec.decode(sig.body) ?: run {
                    if (nm != null && GameCodec.foreignOpenMatch(sig.body) == nm.match && nm.onForeignProto()) tick++
                    return@collect
                }
                val h = NetMatch.hashOf(sig.senderPub)
                if (nm == null) {
                    // 방 고르는 화면: 열린 대기방을 모은다. 같은 게임의 다른 규칙도 함께 보여 준다.
                    if (msg is GameCodec.Open) {
                        val rule = entry.rules.firstOrNull { it.info.game.id == msg.game && it.info.game.version == msg.version }
                        if (rule != null) {
                            val name = app.mesh.rooms.value.firstOrNull { it.room.id == sig.roomId }?.room?.name.orEmpty()
                            lobbies["${sig.roomId}/${msg.match}"] = SeenLobby(rule.info.id, sig.roomId, name, sig.nick, msg.match, System.currentTimeMillis())
                        }
                    }
                    return@collect
                }
                val rs = rooms ?: return@collect
                if (rs.isEmpty && !nm.isHost && msg is GameCodec.Open && msg.match == nm.match && msg.game == game.id) rs.add(sig.roomId)
                if (!rs.accepts(sig.roomId)) return@collect
                if (nm.isHost && !rs.admit(sig.roomId, msg, nm.hasSeat(h))) return@collect
                nicks[h] = sig.nick
                // 다른 방의 참가자가 들어야 하는 신호는 방장이 옮겨 준다. 판 번호가 바뀌기 전에 옮긴다.
                if (nm.isHost) rs.relay(sig.roomId, h, nm.match, msg).forEach { (r, body) -> app.mesh.sendGameSignal(r, body) }
                if (nm.onSignal(h, msg)) tick++
            }
        }
        LaunchedEffect(nmKey, saver, meshStatus.enabled) {
            while (true) {
                delay(if (saver) 10_000L else 4_000L)
                if (nmKey != null) {
                    if (meshStatus.enabled) nmKey.beat() else nmKey.offline()
                } else {
                    val t = System.currentTimeMillis()
                    lobbies.keys.toList().forEach { k -> if (t - (lobbies[k]?.at ?: 0L) > LOBBY_SEEN_MS) lobbies.remove(k) }
                }
                tick++
            }
        }
    }

    fun playMove(move: ByteArray) {
        if (!game.keepSel) sel = 0
        val nm = net
        val cur = local
        when {
            nm != null -> nm.play(move)
            cur != null && isBotMode -> { cur.mySeat = humanSeat; cur.play(move) }
            cur != null -> { cur.mySeat = game.turn(cur.state).let { t -> if (t >= 0) t else 0 }; cur.play(move) }
        }
        tick++
    }

    fun tapCell(c: UCell) {
        when {
            c.move != null -> playMove(c.move)
            c.tog >= 0 -> sel = sel xor (1L shl c.tog)
            c.one >= 0 -> sel = if (sel == (1L shl c.one)) 0L else (1L shl c.one)
        }
    }

    tick // 방 목록(rooms)은 Compose 상태가 아니라서 신호·초대 때 오르는 tick 으로 다시 읽는다.
    val matchRooms = rooms?.all.orEmpty().mapNotNull { id -> roomSummaries.firstOrNull { it.room.id == id }?.room }

    @Composable
    fun nameOf(hash: Int, seat: Int): String =
        nicks[hash]
            ?: matchRooms.firstNotNullOfOrNull { r -> r.members.firstOrNull { runCatching { NetMatch.hashOf(it.pubHex) }.getOrNull() == hash }?.nick }
            ?: stringResource(R.string.nm_player, seat + 1)

    val showRules = entry.rules.size > 1 && net == null
    val hasSettings = showRules || game.maxPlayers > game.minPlayers || twoBot
    var settings by remember { mutableStateOf(false) }
    if (settings) {
        var dRule by remember { mutableIntStateOf(ruleIndex) }
        var dPlayers by remember { mutableIntStateOf(playersPick) }
        var dFirst by remember { mutableIntStateOf(firstPick) }
        val dGame = entry.rules[dRule].info.game
        val tint = info.tint.lighter(0.1f)
        SettingsDialog({ settings = false }, {
            settings = false
            val range = dGame.minPlayers..minOf(dGame.maxPlayers, 8)
            val players = dPlayers.coerceIn(range)
            prefs.players = players; prefs.first = dFirst
            if (dRule != ruleIndex) { prefs.autoStart = true; onRule(dRule) }
            else { playersPick = players; firstPick = dFirst; newLocal() }
        }) {
            if (showRules) SetupChoice(R.string.gt_rule_pick, entry.rules.map { stringResource(it.label) }, dRule, tint) { dRule = it }
            if (dGame.maxPlayers > dGame.minPlayers) {
                val options = (dGame.minPlayers..minOf(dGame.maxPlayers, 8)).toList()
                SetupChoice(R.string.gt_players_pick, options.map { "$it" }, options.indexOf(dPlayers).coerceAtLeast(0), tint) { dPlayers = options[it] }
            }
            if (isBotMode && dGame.minPlayers == 2 && dGame.maxPlayers == 2) {
                SetupChoice(R.string.gt_first_pick, listOf(stringResource(R.string.nest_i_first), stringResource(R.string.nest_ai_first)), dFirst, tint) { dFirst = it }
            }
        }
    }
    val playing: MatchSession<S>? = net?.session ?: local
    if (playing != null) {
        val s = playing
        val nm = net
        val viewer = when {
            nm != null -> nm.mySeat.coerceAtLeast(0)
            isBotMode -> humanSeat
            else -> game.turn(s.state).let { if (it >= 0) it else 0 }
        }
        val ui = game.ui(s.state, viewer, sel, s.players)
        val progress = moveProgress(s.moveCount)
        val out = if (nm != null) nm.outcome else s.outcome
        val forfeit = nm?.forfeitWinner ?: -1
        val desynced = nm?.desynced == true
        val over = out != null || forfeit >= 0 || nm?.removed == true || desynced
        val youName = stringResource(R.string.gt_you)
        val names: List<String> = when {
            nm != null -> nm.roster().sortedBy { it.seat }.map { v ->
                when {
                    v.me -> youName
                    v.bot -> stringResource(R.string.gt_bot, v.seat + 1)
                    else -> nameOf(v.hash, v.seat)
                }
            }
            isBotMode -> (0 until s.players).map { if (it == humanSeat) youName else stringResource(R.string.gt_bot, it + 1 - if (it > humanSeat) 1 else 0) }
            else -> (0 until s.players).map { stringResource(R.string.nm_player, it + 1) }
        }
        fun nameAt(seat: Int) = names.getOrElse(seat) { "P${seat + 1}" }
        val shared = nm == null && !isBotMode
        val turnNow = game.turn(s.state)
        val myMove = !over && !shared && (turnNow == viewer || (game.simultaneous && game.legalFor(s.state, viewer).isNotEmpty()))
        val status = when {
            over -> stringResource(R.string.nm_over)
            ui.status.code == Msg.TURN -> stringResource(R.string.gt_turn_of, nameAt(ui.status.a))
            ui.status.code == Msg.YOUR_TURN && shared -> stringResource(R.string.gt_turn_of, nameAt(viewer))
            else -> lbl(ui.status)
        }
        val legalNow = remember(s.state, viewer, over) { if (over) emptyList() else game.legalFor(s.state, viewer) }
        val actionLog = remember(s) { if (hasActionLog(s.state)) ActionLog(game, s.seed, s.players) else null }
        actionLog?.sync(s.moves)
        val logged = actionLog?.entries?.toList().orEmpty()
        val ctx = TableCtx(viewer, s.players, sel, progress, names, !over, { c -> tapCell(c) }, { m -> playMove(m) }, legalNow, s.moveCount, { v -> sel = v }, logged)
        GameTableScaffold(
            info.title, status, myMove, { requestBack() }, if (local != null) ({ newLocal() }) else null,
            onSettings = if (local != null && hasSettings) ({ settings = true }) else null,
            below = {
                if (nm != null) Column(Modifier.fillMaxWidth().background(Color(0xFF1A1E24)).padding(horizontal = 8.dp, vertical = 3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    MatchRoster(nm) { h, seat -> nameOf(h, seat) }
                    nm.idleSeat().takeIf { it >= 0 }?.let { seat -> StatusText(stringResource(R.string.nest_idle, nameAt(seat), nm.idleSeconds)) }
                    if (nm.canClaim) TextButton(onClick = { nm.claimWin(); tick++ }) { Text(stringResource(R.string.nest_claim_win)) }
                }
                if (actionLog != null) ActionStrip(logged, s.outcome != null) { nameAt(it) }
            },
            result = {
                if (over) {
                    val won = when {
                        forfeit >= 0 -> forfeit == viewer
                        out != null -> out.ranks?.getOrNull(viewer)?.let { it == 0 } ?: (out.winner == viewer)
                        else -> false
                    }
                    // 팀 승리는 이긴 사람을 모두 적는다.
                    val winnerNames = (if (forfeit >= 0) listOf(forfeit) else out?.ranks?.let { r -> r.indices.filter { r[it] == 0 } } ?: listOf(out?.winner ?: 0))
                        .map { nameAt(it) }.joinToString(", ")
                    val isDraw = forfeit < 0 && out != null && out.winner < 0 && out.ranks == null
                    val title = when {
                        desynced -> stringResource(R.string.nest_desync)
                        nm?.removed == true -> stringResource(R.string.nest_removed)
                        isDraw -> stringResource(R.string.gt_draw_result)
                        shared -> stringResource(R.string.gt_winner, winnerNames)
                        forfeit >= 0 && won -> stringResource(R.string.nest_forfeit_win)
                        won -> stringResource(R.string.gt_you_win)
                        else -> stringResource(R.string.gt_you_lose)
                    }
                    val winnerSub = when {
                        !won && !shared && !isDraw && !desynced && nm?.removed != true && (forfeit >= 0 || (out?.winner ?: -1) >= 0) ->
                            stringResource(R.string.gt_winner, winnerNames)
                        else -> null
                    }
                    ResultPanel(
                        when { desynced || nm?.removed == true -> ResultKind.NEUTRAL; isDraw -> ResultKind.DRAW; shared -> ResultKind.NEUTRAL; won -> ResultKind.WIN; else -> ResultKind.LOSE },
                        title, winnerSub,
                        primary = when {
                            nm == null -> stringResource(R.string.gt_rematch)
                            nm.removed -> null
                            nm.aloneNow -> stringResource(R.string.nest_rematch)
                            else -> stringResource(R.string.nest_rematch_count, nm.rematchVotes, nm.rematchNeeded)
                        },
                        primaryEnabled = nm == null || !nm.iVoted,
                        onPrimary = { if (nm != null) { nm.voteRematch(); tick++ } else newLocal() },
                        secondary = stringResource(if (nm != null || !hasSettings) R.string.nest_leave else R.string.gt_to_setup),
                        onSecondary = {
                            when {
                                nm != null -> leaveMatch()
                                hasSettings -> settings = true
                                else -> { local = null; sel = 0; onBack() }
                            }
                        },
                    )
                }
            },
        ) { key(s) { GameSkin(s.state, ui, ctx) } }
    } else if (isBotMode || phoneSetup) {
        GameSetup(info, { requestBack() }, { prefs.players = playersPick; prefs.first = firstPick; phoneSetup = false; newLocal() }) {
            if (showRules) SetupChoice(R.string.gt_rule_pick, entry.rules.map { stringResource(it.label) }, ruleIndex, info.tint.lighter(0.1f), onRule)
            if (game.maxPlayers > game.minPlayers) {
                val options = (game.minPlayers..minOf(game.maxPlayers, 8)).toList()
                SetupChoice(R.string.gt_players_pick, options.map { "$it" }, options.indexOf(playersPick).coerceAtLeast(0), info.tint.lighter(0.1f)) { playersPick = options[it] }
            }
            if (isBotMode && game.minPlayers == 2 && game.maxPlayers == 2) {
                SetupChoice(R.string.gt_first_pick, listOf(stringResource(R.string.nest_i_first), stringResource(R.string.nest_ai_first)), firstPick, info.tint.lighter(0.1f)) { firstPick = it }
            }
        }
    } else GameFrame(info.title, { requestBack() }) {
        if (showRules) ChipRow(ruleIndex, entry.rules.map { it.label }, onRule)
        InfoCard(Modifier.fillMaxWidth()) { Text(stringResource(info.desc), fontSize = 14.sp, lineHeight = 20.sp) }
        val nm = net
        when {
            nm == null -> {
                tick // 열린 대기방 목록의 만료를 읽는다.
                com.magicconch.survival.ui.MeshOffPrompt(stringResource(R.string.nest_mesh_off))
                Button(onClick = { hostLobby() }, enabled = myHash != 0, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.nest_host)) }
                val (publicLobbies, friendLobbies) = lobbies.values.sortedBy { it.nick }.partition { it.roomId == publicRoomId }
                Text(stringResource(R.string.nest_public_rooms), fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.padding(top = 6.dp))
                if (publicLobbies.isEmpty()) StatusText(stringResource(R.string.nest_public_none))
                val publicLabel = stringResource(R.string.nest_public_channel)
                publicLobbies.forEach { l -> LobbyRow(l, publicLabel) { app.pendingInvite.value = Invite(l.ruleId, l.match, l.roomId) } }
                if (friendLobbies.isNotEmpty()) {
                    Text(stringResource(R.string.nest_friend_rooms), fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.padding(top = 6.dp))
                    friendLobbies.forEach { l -> LobbyRow(l, l.roomName) { app.pendingInvite.value = Invite(l.ruleId, l.match, l.roomId) } }
                }
                if (!game.hidden) TextButton(onClick = { phoneSetup = true }) { Text(stringResource(R.string.nest_mode_phone)) }
            }
            else -> {
                tick // 대기방 변화를 읽는다.
                val rs = rooms
                val publicLabel = stringResource(R.string.nest_public_channel)
                val placeNames = rs?.all.orEmpty().mapNotNull { id ->
                    if (id == publicRoomId) publicLabel else matchRooms.firstOrNull { it.id == id }?.displayName
                }
                LobbyPanel(
                    nm, game, placeNames, { h, seat -> nameOf(h, seat) },
                    isPublic = rs?.isPublic == true,
                    onPublic = { on ->
                        if (on) app.mesh.joinPublic(MatchRooms.PUBLIC_CHANNEL)
                        rs?.setPublic(on)
                        if (on) nm.beat() // 다음 생존 신호를 기다리지 않고 곧바로 알린다.
                        tick++
                    },
                    onInvite = { invitePicker = true },
                    onChange = { tick++ }, onLeave = { leaveMatch() },
                )
                if (invitePicker && nm.isHost && !nm.started) {
                    val title = stringResource(info.title)
                    val candidates = roomSummaries.map { it.room }.filter { (it.kind == RoomKind.DM || it.kind == RoomKind.GROUP) && !it.closed }
                    InvitePicker(
                        candidates.map { it.id to it.displayName }, invited = rs?.all.orEmpty(), meshOn = meshStatus.enabled,
                        onInvite = { id ->
                            rs?.add(id)
                            app.mesh.sendText(id, "🎮 $title\n" + Invite(info.id, nm.match).uri())
                            nm.beat() // 초대받은 방에도 대기방 안내를 바로 보낸다.
                            tick++
                        },
                        onDismiss = { invitePicker = false },
                    )
                }
            }
        }
    }

    if (confirmQuit) {
        AlertDialog(
            onDismissRequest = { confirmQuit = false },
            title = { Text(stringResource(R.string.gt_quit_title)) },
            text = { Text(stringResource(R.string.gt_quit_body)) },
            confirmButton = { TextButton(onClick = { confirmQuit = false; local = null; sel = 0; phoneSetup = !isBotMode }) { Text(stringResource(R.string.gt_quit)) } },
            dismissButton = { TextButton(onClick = { confirmQuit = false }) { Text(stringResource(R.string.gt_keep_playing)) } },
        )
    }
    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text(stringResource(R.string.nest_leave_title)) },
            text = { Text(stringResource(R.string.nest_leave_body)) },
            confirmButton = { TextButton(onClick = { confirmLeave = false; leaveMatch() }) { Text(stringResource(R.string.nest_leave)) } },
            dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text(stringResource(R.string.nest_stay)) } },
        )
    }
}

@Composable
private fun Dot(color: Color) {
    Box(Modifier.size(10.dp).clip(CircleShape).background(color))
}

/** 대기방: 연결 상태와 지금 있는 사람을 보여 준다. */
@Composable
private fun <S> LobbyPanel(
    nm: NetMatch<S>,
    game: NestGame<S>,
    places: List<String>,
    nameOf: @Composable (Int, Int) -> String,
    isPublic: Boolean,
    onPublic: (Boolean) -> Unit,
    onInvite: () -> Unit,
    onChange: () -> Unit,
    onLeave: () -> Unit,
) {
    val link = nm.link()
    val (linkColor, linkText) = when (link) {
        LobbyLink.SEARCHING -> Color(0xFFFB8C00) to stringResource(if (nm.searchingMs() >= SEARCH_HINT_MS) R.string.nest_link_not_found else R.string.nest_link_searching)
        LobbyLink.JOINING -> Color(0xFFFB8C00) to stringResource(R.string.nest_link_joining)
        LobbyLink.CONNECTED -> Color(0xFF43A047) to stringResource(if (nm.isHost) R.string.nest_link_hosting else R.string.nest_link_connected)
        LobbyLink.HOST_SILENT -> Color(0xFFE53935) to stringResource(R.string.nest_link_silent)
        LobbyLink.NO_SEAT -> Color(0xFFE53935) to stringResource(R.string.nest_link_no_seat)
        LobbyLink.CLOSED -> Color(0xFFE53935) to stringResource(R.string.nest_link_closed)
        LobbyLink.VERSION_MISMATCH -> Color(0xFFE53935) to stringResource(R.string.nest_link_version)
    }
    InfoCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Dot(linkColor)
                Text(linkText, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            }
            val placeLine = when {
                nm.isHost && places.isNotEmpty() -> stringResource(R.string.nest_invited, places.joinToString(", "))
                else -> places.joinToString(", ")
            }
            if (placeLine.isNotEmpty()) Text(placeLine, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (nm.seatCount > 0) {
                Text(stringResource(R.string.nm_lobby_host, nm.seatCount, game.maxPlayers), fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
                nm.roster().forEach { v -> SeatRow(v, nameOf) }
            }
        }
    }
    if (nm.isHost) {
        InfoCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.nest_public), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Text(stringResource(if (isPublic) R.string.nest_public_on else R.string.nest_public_off), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = isPublic, onCheckedChange = onPublic, modifier = Modifier.padding(start = 8.dp))
            }
        }
        Button(onClick = onInvite, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.nest_invite)) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { nm.addBot(); onChange() }, enabled = nm.seatCount < game.maxPlayers) { Text(stringResource(R.string.nm_add_bot)) }
            TextButton(onClick = { nm.removeBot(); onChange() }, enabled = nm.botSeats.isNotEmpty()) { Text(stringResource(R.string.nm_remove_bot)) }
        }
        Button(onClick = { nm.start(); onChange() }, enabled = nm.canStart, modifier = Modifier.fillMaxWidth()) {
            Text(if (nm.canStart) stringResource(R.string.nm_start) else stringResource(R.string.nest_need_players, game.minPlayers))
        }
    } else if (link == LobbyLink.CONNECTED || link == LobbyLink.HOST_SILENT) {
        StatusText(stringResource(R.string.nest_wait_host))
    }
    TextButton(onClick = onLeave) { Text(stringResource(R.string.nest_leave)) }
}

/** 첫 화면의 열린 대기방 한 줄. */
@Composable
private fun LobbyRow(l: SeenLobby, place: String, onJoin: () -> Unit) {
    InfoCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.nest_lobby_of, l.nick), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                Text(place, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Button(onClick = onJoin) { Text(stringResource(R.string.nest_invite_join)) }
        }
    }
}

/** 대기방의 친구 초대 창. 채팅방마다 초대를 보내며, 시작 전까지 몇 번이든 더 보낼 수 있다. */
@Composable
private fun InvitePicker(rooms: List<Pair<String, String>>, invited: Set<String>, meshOn: Boolean, onInvite: (String) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.nest_invite_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (!meshOn) com.magicconch.survival.ui.MeshOffPrompt(stringResource(R.string.nest_mesh_off))
                if (rooms.isEmpty()) StatusText(stringResource(R.string.nest_no_rooms))
                rooms.forEach { (id, name) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(name, fontSize = 15.sp, modifier = Modifier.weight(1f), maxLines = 1)
                        if (id in invited) OutlinedButton(onClick = { onInvite(id) }) { Text(stringResource(R.string.nest_invite_again)) }
                        else Button(onClick = { onInvite(id) }) { Text(stringResource(R.string.nest_invite)) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.nest_close)) } },
    )
}

@Composable
private fun SeatRow(v: SeatView, nameOf: @Composable (Int, Int) -> String) {
    val name = when {
        v.bot -> stringResource(R.string.nm_computer)
        v.me -> stringResource(R.string.nm_you)
        else -> nameOf(v.hash, v.seat)
    }
    val tags = buildList {
        if (v.host) add(stringResource(R.string.nest_tag_host))
        when {
            v.bot || v.me -> {}
            v.silentMs >= NetMatch.STALE_MS -> add(stringResource(R.string.nest_tag_unstable))
            else -> add(stringResource(R.string.nest_tag_online))
        }
    }.joinToString(" · ")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Dot(if (v.bot || v.me || v.silentMs < NetMatch.STALE_MS) Color(0xFF43A047) else Color(0xFFFB8C00))
        Text("${v.seat + 1}. $name", fontSize = 14.sp, modifier = Modifier.weight(1f))
        if (tags.isNotEmpty()) Text(tags, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 판 중의 참가자 줄. 자리 번호로 나오는 안내가 누구인지 알 수 있고, 연결이 끊긴 사람과 나간 사람을 알린다. */
@Composable
private fun <S> MatchRoster(nm: NetMatch<S>, nameOf: @Composable (Int, Int) -> String) {
    val seats = nm.roster()
    val line = seats.map { v ->
        val name = when {
            v.bot -> stringResource(R.string.nm_computer)
            v.me -> stringResource(R.string.nm_you)
            else -> nameOf(v.hash, v.seat)
        }
        "${v.seat + 1} $name"
    }.joinToString(" · ")
    Text(line, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    seats.forEach { v ->
        val name = nameOf(v.hash, v.seat)
        when {
            v.left && !nm.finished -> StatusText(stringResource(R.string.nest_left_bot, name))
            v.left -> StatusText(stringResource(R.string.nest_left, name))
            else -> nm.forfeitInMs(v)?.let { ms -> StatusText(stringResource(R.string.nest_lost_link, name, (ms / 1000).toInt())) }
        }
    }
}
