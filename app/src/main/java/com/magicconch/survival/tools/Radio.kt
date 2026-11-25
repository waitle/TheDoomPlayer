package com.magicconch.survival.tools

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.PowerManager
import androidx.annotation.StringRes
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Stop
import com.magicconch.survival.ui.AlertDialog
import com.magicconch.survival.ui.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import com.magicconch.survival.R
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.Moss
import com.magicconch.survival.ui.SectionTitle
import com.magicconch.survival.ui.Sos
import com.magicconch.survival.ui.toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** 재생 오류. 언어가 바뀌어도 맞게 보이도록 문구가 아니라 리소스 id 와 인자를 보관한다. */
class RadioError(@StringRes val res: Int, val args: List<Any> = emptyList())

/**
 * 인터넷 라디오 재생기. 앱 수명 동안 하나만 유지하고, 재생 중에는 [RadioService] 로 프로세스를 지켜 앱을 나가도 계속 재생된다.
 * 인터넷이 필요하다. 인터넷 없이 듣는 FM 수신은 기기 FM 칩과 제조사 앱에 달려 있어 [FmApps] 로 연결만 한다.
 */
object RadioPlayer {
    enum class St { IDLE, LOADING, PLAYING, ERROR }

    private const val RESOLVE_WAIT_MS = 3_000L

    var state by mutableStateOf(St.IDLE)
        private set
    var current by mutableStateOf<Station?>(null)
        private set
    var error by mutableStateOf<RadioError?>(null)
        private set

    /** 이전·다음 채널의 차례. 재생을 시작한 화면에 보이던 목록이다. */
    var queue by mutableStateOf(emptyList<Station>())
        private set

    val active: Boolean get() = state != St.IDLE

    private var mp: MediaPlayer? = null
    private var generation = 0
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    fun isOn(s: Station): Boolean = active && current?.id == s.id

    /**
     * 지금 채널을 다시 눌렀을 때의 처리. 재생 중이면 멈추고, 연결 중이면 그대로 두고(두 번 눌러 끊기지 않게), 오류면 다시 시도한다.
     * 다른 채널이면 false 를 돌려 재생은 부른 쪽에 맡긴다.
     */
    fun toggle(ctx: Context, s: Station): Boolean {
        if (!isOn(s)) return false
        when (state) {
            St.PLAYING -> stop(ctx)
            St.ERROR -> retry(ctx)
            else -> Unit
        }
        return true
    }

    /** 채널이 지워지면 이전·다음 차례에서도 뺀다. */
    fun forget(id: String) {
        queue = queue.filterNot { it.id == id }
    }

    /** 채널을 고치면 차례와 지금 채널도 새 내용으로 바꾼다. 주소를 바꾸면 id 도 바뀌므로 옛 id 로 찾는다. */
    fun replaced(ctx: Context, oldId: String, s: Station) {
        queue = queue.map { if (it.id == oldId) s else it }
        if (current?.id == oldId) {
            current = s
            // 알림에 옛 이름이 남지 않게 다시 그린다.
            if (active && state != St.ERROR) runCatching { RadioService.start(ctx.applicationContext) }
        }
    }

    fun play(ctx: Context, s: Station, order: List<Station>? = null) {
        val app = ctx.applicationContext
        // 채널만 바꿀 때는 오디오 초점을 놓지 않는다. 놓았다 다시 잡으면 그 사이 다른 음악 앱이 잠깐 다시 재생된다.
        halt(keepFocus = true)
        order?.let { queue = it }
        current = s
        state = St.LOADING
        RadioLibrary.noteRecent(app, s)
        if (!hold(app)) {
            // 통화 중처럼 소리를 받을 수 없으면 통화 위로 방송을 틀지 않는다.
            fail(app, RadioError(R.string.tl_radio_err_fail, listOf("audio focus")))
            return
        }
        val gen = generation
        try {
            RadioService.start(app)
        } catch (t: Throwable) {
            fail(app, RadioError(R.string.tl_radio_err_fail, listOf(t.message.orEmpty())))
            return
        }
        if (s.uuid.isEmpty()) {
            open(app, s.url)
            return
        }
        scope.launch {
            // 응답이 늦으면 기다리지 않고 저장해 둔 주소로 재생한다. 받아 오는 일은 뒤에서 끝나게 둔다.
            val pending = async { RadioDirectory.resolve(s.uuid) }
            val fresh = withTimeoutOrNull(RESOLVE_WAIT_MS) { pending.await() }
            if (gen == generation) open(app, fresh ?: s.url)
        }
    }

    private fun open(app: Context, url: String) {
        val p = MediaPlayer()
        mp = p
        try {
            p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            p.setWakeMode(app, PowerManager.PARTIAL_WAKE_LOCK)
            p.setDataSource(url)
            if (ducked) p.setVolume(0f, 0f)
            p.setOnPreparedListener { if (mp === p) { it.start(); state = St.PLAYING } }
            p.setOnErrorListener { _, what, extra ->
                if (mp === p) fail(app, RadioError(R.string.tl_radio_err_play, listOf(what, extra)))
                true
            }
            // 실시간 방송은 끝나지 않으므로, 완료는 연결이 끊겼다는 뜻이다.
            p.setOnCompletionListener { if (mp === p) fail(app, RadioError(R.string.tl_radio_err_lost)) }
            p.prepareAsync()
        } catch (t: Throwable) {
            fail(app, RadioError(R.string.tl_radio_err_fail, listOf(t.message.orEmpty())))
        }
    }

    /** 차례에서 [step] 만큼 옮겨 재생한다. 끝에 닿으면 반대쪽으로 돌아간다. */
    fun skip(ctx: Context, step: Int) {
        val q = queue
        if (q.isEmpty()) return
        val i = q.indexOfFirst { it.id == current?.id }
        play(ctx, q[if (i < 0) 0 else (i + step).mod(q.size)])
    }

    fun retry(ctx: Context) {
        current?.let { play(ctx, it) }
    }

    fun stop(ctx: Context) {
        halt()
        RadioService.dismiss(ctx.applicationContext)
    }

    /** 서비스는 건드리지 않고 재생만 멈춘다. */
    internal fun halt(keepFocus: Boolean = false) {
        generation++
        release()
        if (!keepFocus) letGo()
        error = null
        state = St.IDLE
    }

    private fun fail(app: Context, failure: RadioError) {
        generation++
        release()
        letGo()
        error = failure
        state = St.ERROR
        RadioService.dismiss(app)
    }

    private fun release() {
        runCatching { mp?.release() }
        mp = null
    }

    // ── 오디오 초점·이어폰 뽑힘 ─────────────────────────────
    // 통화나 길안내가 소리를 가져가면 잠시 소리를 끄고, 아예 가져가면 멈춘다.
    // 이어폰이 뽑히면 스피커로 크게 새어 나오지 않게 멈춘다(조용히 숨어 있어야 하는 상황도 있다).
    // Wi-Fi 고성능 잠금은 잡지 않는다. Wi-Fi 절전을 통째로 꺼서 전력이 크게 들고, 저비트레이트 방송은 Wi-Fi 절전 중에도
    // 버퍼링으로 이어진다. 화면이 꺼진 뒤 CPU 는 재생기의 WakeLock(setWakeMode)이 붙잡아 둔다.

    private var held: Context? = null
    private var focus: AudioFocusRequest? = null

    /** 잠시 소리를 빼앗긴 상태. 그 사이 채널을 바꿔 새로 만든 재생기에도 적용한다. */
    private var ducked = false

    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) held?.let { stop(it) }
        }
    }

    /** 초점·수신기를 잡는다. 이미 잡고 있으면 그대로 둔다. 소리 초점을 받지 못하면 false. */
    private fun hold(app: Context): Boolean {
        if (held != null) return true
        val am = app.getSystemService(AudioManager::class.java)
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener { change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS -> held?.let { stop(it) }
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> { ducked = true; runCatching { mp?.setVolume(0f, 0f) } }
                    AudioManager.AUDIOFOCUS_GAIN -> { ducked = false; runCatching { mp?.setVolume(1f, 1f) } }
                }
            }
            .build()
        // 오디오 서비스를 못 얻는 드문 경우에는 막지 않고 그냥 튼다.
        val granted = am == null || runCatching { am.requestAudioFocus(req) }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_GRANTED) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (!granted) return false
        held = app
        ducked = false
        focus = req
        runCatching {
            ContextCompat.registerReceiver(app, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        return true
    }

    private fun letGo() {
        val app = held ?: return
        held = null
        ducked = false
        focus?.let { f -> runCatching { app.getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(f) } }
        focus = null
        runCatching { app.unregisterReceiver(noisy) }
    }
}

/**
 * 제조사 FM 라디오 앱 후보. 있으면 열어 준다(헤드폰을 안테나로 쓰는 하드웨어 FM 수신 — 인터넷 불필요).
 * 패키지 가시성 때문에 AndroidManifest 의 queries 에도 같은 목록이 있어야 찾을 수 있다.
 */
private val FmApps = listOf(
    "com.sec.android.app.fm", // 삼성
    "com.lge.fmradio", // LG
    "com.android.fmradio", // AOSP/MTK
    "com.caf.fmradio", // Qualcomm
    "com.motorola.fmplayer",
    "com.sonyericsson.fmradio",
)

private fun openFmApp(ctx: Context): Boolean {
    val pm = ctx.packageManager
    for (pkg in FmApps) {
        val i = pm.getLaunchIntentForPackage(pkg) ?: continue
        ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }
    return false
}

/**
 * 이전·정지(오류면 다시 시도)·다음. 라디오 화면과 떠 있는 컨트롤러가 함께 쓴다.
 * 재생 컨트롤은 RTL 언어에서도 뒤집지 않는다. 아이콘이 그대로라 순서만 바뀌면 화살표가 서로 안쪽을 향한다.
 */
@Composable
internal fun RadioControls(buttonSize: Dp) {
    val ctx = LocalContext.current
    val canSkip = RadioPlayer.queue.size > 1
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { RadioPlayer.skip(ctx, -1) }, enabled = canSkip, modifier = Modifier.size(buttonSize)) {
                Icon(Icons.Default.SkipPrevious, stringResource(R.string.rd_prev))
            }
            if (RadioPlayer.state == RadioPlayer.St.ERROR) {
                IconButton(onClick = { RadioPlayer.retry(ctx) }, modifier = Modifier.size(buttonSize)) {
                    Icon(Icons.Default.PlayArrow, stringResource(R.string.rd_retry))
                }
            } else {
                IconButton(onClick = { RadioPlayer.stop(ctx) }, modifier = Modifier.size(buttonSize)) {
                    Icon(Icons.Default.Stop, stringResource(R.string.tl_radio_stop))
                }
            }
            IconButton(onClick = { RadioPlayer.skip(ctx, 1) }, enabled = canSkip, modifier = Modifier.size(buttonSize)) {
                Icon(Icons.Default.SkipNext, stringResource(R.string.rd_next))
            }
        }
    }
}

/** 현재 재생 상태 한 줄. */
@Composable
internal fun radioStatus(ctx: Context): String {
    val name = RadioPlayer.current?.label(ctx).orEmpty()
    return when (RadioPlayer.state) {
        RadioPlayer.St.IDLE -> stringResource(R.string.tl_radio_stopped)
        RadioPlayer.St.LOADING -> stringResource(R.string.tl_radio_connecting, name)
        RadioPlayer.St.PLAYING -> stringResource(R.string.tl_radio_playing, name)
        RadioPlayer.St.ERROR -> stringResource(R.string.tl_radio_error)
    }
}

/** 채널 머리글자, 재생 중이면 소리 표시. */
@Composable
internal fun StationAvatar(s: Station, on: Boolean, ctx: Context) {
    Box(
        Modifier.size(36.dp).background(if (on) Moss else MaterialTheme.colorScheme.surface, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (on) Icon(Icons.Default.GraphicEq, null, tint = MaterialTheme.colorScheme.surface, modifier = Modifier.size(20.dp))
        else Text(s.label(ctx).take(1).uppercase(), fontWeight = FontWeight.Bold, fontSize = 15.sp)
    }
}

@Composable
fun RadioScreen() {
    val ctx = LocalContext.current
    val res = LocalResources.current
    // 첫 화면부터 채널이 보이도록 그리기 전에 불러온다(설정 값 몇 개를 읽는 정도라 가볍다).
    remember { RadioLibrary.ensureLoaded(ctx); true }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val browse = remember { BrowseState(RadioLibrary.country(ctx)) }
    // 거부해도 재생은 되고, 알림의 정지 버튼만 보이지 않는다. 거부했는데 누를 때마다 다시 묻지 않게 화면에 있는 동안 한 번만 묻는다.
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    var notifAsked by rememberSaveable { mutableStateOf(false) }
    val play = { s: Station, order: List<Station> ->
        RadioPlayer.play(ctx, s, order)
        if (!notifAsked && Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notifAsked = true
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    Column(Modifier.fillMaxSize().padding(start = 14.dp, end = 14.dp, top = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        com.magicconch.survival.ui.ToolTitle(stringResource(R.string.tool_radio))

        val st = RadioPlayer.state
        InfoCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    radioStatus(ctx), Modifier.weight(1f), fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (st == RadioPlayer.St.PLAYING) Moss else MaterialTheme.colorScheme.onSurface,
                )
                if (RadioPlayer.active) RadioControls(40.dp)
            }
            RadioPlayer.error?.let { Text(stringResource(it.res, *it.args.toTypedArray()), fontSize = 13.sp, color = Sos) }
        }

        PrimaryTabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.background) {
            listOf(R.string.rd_tab_mine, R.string.rd_tab_browse, R.string.rd_tab_fm).forEachIndexed { i, label ->
                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis) })
            }
        }

        when (tab) {
            0 -> MineTab(Modifier.weight(1f), play)
            1 -> BrowseTab(Modifier.weight(1f), browse, play)
            else -> Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                SectionTitle(stringResource(R.string.tl_radio_fm_section))
                InfoCard {
                    Button(onClick = { if (!openFmApp(ctx)) ctx.toast(res.getString(R.string.tl_radio_fm_none)) }) { Text(stringResource(R.string.tl_radio_fm_open)) }
                }
            }
        }
    }
}

private const val TYPE_STATION = "station"

/**
 * 격자 안에서 손잡이로 채널을 끌어 옮기는 상태. 항목 자리는 격자 시작 기준 좌표이므로 끄는 양도 같은 기준으로 쌓고,
 * RTL 에서만 그릴 때 x 방향을 뒤집는다.
 */
private class GridReorder(
    private val grid: LazyGridState,
    private val rtl: Boolean,
    private val scope: CoroutineScope,
    private val onMove: (String, String) -> Unit,
    private val onEnd: () -> Unit,
) {
    var key by mutableStateOf<String?>(null)
        private set
    private var origin = Offset.Zero
    private var dragged by mutableStateOf(Offset.Zero)
    private var swappedAt: IntOffset? = null
    private var scroller: Job? = null

    private fun item() = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }

    fun start(id: String) {
        val found = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key == id } ?: return
        key = id
        origin = Offset(found.offset.x.toFloat(), found.offset.y.toFloat())
        dragged = Offset.Zero
        swappedAt = null
        scroller?.cancel()
        scroller = scope.launch {
            while (true) {
                withFrameNanos { }
                val cur = item() ?: continue
                val top = origin.y + dragged.y
                val over = top + cur.size.height - grid.layoutInfo.viewportSize.height
                val dy = if (top < 0) (top * 0.15f).coerceAtLeast(-24f) else if (over > 0) (over * 0.15f).coerceAtMost(24f) else 0f
                if (dy != 0f) {
                    grid.scrollBy(dy)
                    swapIfOverOther()
                }
            }
        }
    }

    fun by(delta: Offset) {
        dragged += Offset(if (rtl) -delta.x else delta.x, delta.y)
        swapIfOverOther()
    }

    fun end() {
        if (key == null) return
        key = null
        scroller?.cancel()
        onEnd()
    }

    /** 손가락을 따라가도록 항목의 지금 자리에서 얼마나 벗어나 그릴지. */
    fun translation(): Offset {
        val cur = item() ?: return Offset.Zero
        val x = origin.x + dragged.x - cur.offset.x
        return Offset(if (rtl) -x else x, origin.y + dragged.y - cur.offset.y)
    }

    private fun swapIfOverOther() {
        val cur = item() ?: return
        // 앞선 교환이 아직 화면에 반영되지 않았으면 옛 좌표로 다시 교환해 떨리지 않게 기다린다.
        if (swappedAt == cur.offset) return
        val cx = origin.x + dragged.x + cur.size.width / 2f
        val cy = origin.y + dragged.y + cur.size.height / 2f
        val target = grid.layoutInfo.visibleItemsInfo.firstOrNull {
            it.key != key && it.contentType == TYPE_STATION &&
                cx >= it.offset.x && cx <= it.offset.x + it.size.width &&
                cy >= it.offset.y && cy <= it.offset.y + it.size.height
        } ?: return
        val first = grid.firstVisibleItemIndex
        val firstOffset = grid.firstVisibleItemScrollOffset
        val keepScroll = first == cur.index || first == target.index
        swappedAt = cur.offset
        onMove(cur.key as String, target.key as String)
        // 맨 위 항목이 바뀌면 격자가 그 항목을 따라 튀므로 스크롤 위치를 붙잡아 둔다.
        if (keepScroll) scope.launch { grid.scrollToItem(first, firstOffset) }
    }
}

@Composable
private fun MineTab(modifier: Modifier, play: (Station, List<Station>) -> Unit) {
    val ctx = LocalContext.current
    val res = LocalResources.current
    val all = RadioLibrary.stations
    val recents = RadioLibrary.recents
    val groups = StationOps.groups(all)
    val countries = StationOps.countries(all)
    // 그룹이나 국가의 마지막 채널이 사라졌으면 빈 화면 대신 전체로 돌아간다.
    val filter = RadioLibrary.filter.let { f ->
        val gone = (f.startsWith("g:") && f.drop(2) !in groups) || (f.startsWith("c:") && f.drop(2) !in countries)
        if (gone) StationOps.FILTER_ALL else f
    }
    val list = StationOps.filtered(all, recents, filter)
    val grid = RadioLibrary.grid
    val canReorder = filter != StationOps.FILTER_RECENT && list.size > 1

    var menu by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Station?>(null) }
    var deleting by remember { mutableStateOf<Station?>(null) }
    var renamingGroup by remember { mutableStateOf<String?>(null) }

    val scope = rememberCoroutineScope()
    // 파일은 클라우드 저장소일 수도 있어 느리므로 읽고 쓰기는 IO 스레드에서 한다.
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val parsed = withContext(Dispatchers.IO) {
                runCatching {
                    ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { StationOps.parseM3u(it.readText()) }
                }.getOrNull()
            }
            // 채널이 하나도 없으면 M3U 가 아닌 파일로 보고 "0개 가져옴" 대신 실패로 알린다.
            if (parsed.isNullOrEmpty()) ctx.toast(res.getString(R.string.rd_io_fail))
            else {
                val merged = StationOps.added(RadioLibrary.stations, parsed)
                val count = merged.size - RadioLibrary.stations.size
                RadioLibrary.update(ctx, merged)
                ctx.toast(res.getString(R.string.rd_import_done, count))
            }
        }
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/x-mpegurl")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val text = StationOps.toM3u(RadioLibrary.stations) { s -> s.label(ctx) }
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) } != null }.getOrDefault(false)
            }
            ctx.toast(res.getString(if (ok) R.string.rd_export_done else R.string.rd_io_fail))
        }
    }

    val state = rememberLazyGridState()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val reorder = remember(state, rtl) {
        GridReorder(
            state, rtl, scope,
            onMove = { from, to -> RadioLibrary.update(ctx, StationOps.moved(RadioLibrary.stations, from, to), persist = false) },
            onEnd = { RadioLibrary.save(ctx) },
        )
    }

    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                item { FilterChip(selected = filter == StationOps.FILTER_ALL, onClick = { RadioLibrary.chooseFilter(ctx, StationOps.FILTER_ALL) }, label = { Text(stringResource(R.string.rd_all)) }) }
                if (recents.isNotEmpty()) item {
                    FilterChip(selected = filter == StationOps.FILTER_RECENT, onClick = { RadioLibrary.chooseFilter(ctx, StationOps.FILTER_RECENT) }, label = { Text(stringResource(R.string.rd_recent)) })
                }
                items(groups, key = { "g$it" }) { g ->
                    val f = StationOps.groupFilter(g)
                    FilterChip(selected = filter == f, onClick = { RadioLibrary.chooseFilter(ctx, f) }, label = { Text(g, maxLines = 1) })
                }
                // 한 나라뿐이면 전체와 같으므로 보이지 않는다.
                if (countries.size > 1) items(countries, key = { "c$it" }) { c ->
                    val f = StationOps.countryFilter(c)
                    FilterChip(selected = filter == f, onClick = { RadioLibrary.chooseFilter(ctx, f) }, label = { Text(flagEmoji(c).ifEmpty { c }) })
                }
            }
            IconButton(onClick = { RadioLibrary.chooseGrid(ctx, !grid) }) {
                if (grid) Icon(Icons.AutoMirrored.Filled.ViewList, stringResource(R.string.rd_view_list))
                else Icon(Icons.Default.GridView, stringResource(R.string.rd_view_grid))
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.rd_menu)) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.rd_add_url)) }, onClick = { menu = false; adding = true })
                    if (filter.startsWith("g:")) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.rd_group_edit)) }, onClick = { menu = false; renamingGroup = filter.drop(2) })
                    }
                    DropdownMenuItem(text = { Text(stringResource(R.string.rd_sort_name)) }, onClick = {
                        menu = false
                        RadioLibrary.update(ctx, StationOps.sortedByName(RadioLibrary.stations) { it.label(ctx) })
                    })
                    DropdownMenuItem(text = { Text(stringResource(R.string.rd_sort_country)) }, onClick = {
                        menu = false
                        RadioLibrary.update(ctx, StationOps.sortedByCountry(RadioLibrary.stations))
                    })
                    DropdownMenuItem(text = { Text(stringResource(R.string.rd_restore)) }, onClick = {
                        menu = false
                        val merged = StationOps.added(RadioLibrary.stations, RadioLibrary.presets)
                        val count = merged.size - RadioLibrary.stations.size
                        RadioLibrary.update(ctx, merged)
                        ctx.toast(res.getString(R.string.rd_import_done, count))
                    })
                    DropdownMenuItem(text = { Text(stringResource(R.string.rd_import)) }, onClick = {
                        menu = false
                        importer.launch(arrayOf("*/*"))
                    })
                    DropdownMenuItem(text = { Text(stringResource(R.string.rd_export)) }, onClick = {
                        menu = false
                        exporter.launch("radio_channels.m3u")
                    })
                }
            }
        }

        if (list.isEmpty()) {
            Text(stringResource(R.string.rd_empty), Modifier.padding(vertical = 24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(if (grid) 2 else 1),
            state = state,
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(top = 6.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(list, key = { it.id }, contentType = { TYPE_STATION }) { s ->
                val lifted = reorder.key == s.id
                val place = if (lifted) Modifier.zIndex(1f).graphicsLayer {
                    val t = reorder.translation()
                    translationX = t.x
                    translationY = t.y
                    shadowElevation = 16f
                } else Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)
                StationCard(
                    s, grid, place,
                    canReorder = canReorder,
                    reorder = reorder,
                    inLibrary = StationOps.contains(all, s),
                    onTap = { if (!RadioPlayer.toggle(ctx, s)) play(s, list) },
                    onEdit = { editing = s },
                    onTop = { RadioLibrary.update(ctx, StationOps.toTop(RadioLibrary.stations, s.id)) },
                    onDelete = { deleting = s },
                    onAdd = { RadioLibrary.update(ctx, StationOps.added(RadioLibrary.stations, listOf(s))) },
                )
            }
        }
    }

    if (adding) StationEditor(null, groups, onDismiss = { adding = false }) { s ->
        if (StationOps.contains(RadioLibrary.stations, s)) ctx.toast(res.getString(R.string.rd_exists))
        else {
            RadioLibrary.update(ctx, StationOps.added(RadioLibrary.stations, listOf(s)))
            adding = false
        }
    }
    editing?.let { old ->
        StationEditor(old, groups, onDismiss = { editing = null }) { s ->
            val others = StationOps.removed(RadioLibrary.stations, old.id)
            if (StationOps.contains(others, s)) ctx.toast(res.getString(R.string.rd_exists))
            else {
                RadioLibrary.update(ctx, StationOps.replaced(RadioLibrary.stations, old.id, s))
                RadioPlayer.replaced(ctx, old.id, s)
                editing = null
            }
        }
    }
    deleting?.let { s ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            text = { Text(stringResource(R.string.rd_delete_confirm, s.label(ctx))) },
            confirmButton = {
                TextButton(onClick = {
                    if (RadioPlayer.current?.id == s.id) RadioPlayer.stop(ctx)
                    RadioPlayer.forget(s.id)
                    RadioLibrary.update(ctx, StationOps.removed(RadioLibrary.stations, s.id))
                    deleting = null
                }) { Text(stringResource(R.string.common_delete), color = Sos) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    renamingGroup?.let { old ->
        var name by remember(old) { mutableStateOf(old) }
        AlertDialog(
            onDismissRequest = { renamingGroup = null },
            title = { Text(stringResource(R.string.rd_group_edit)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    RadioLibrary.update(ctx, StationOps.renamedGroup(RadioLibrary.stations, old, name))
                    RadioLibrary.chooseFilter(ctx, if (name.isBlank()) StationOps.FILTER_ALL else StationOps.groupFilter(name.trim()))
                    renamingGroup = null
                }) { Text(stringResource(R.string.rd_save)) }
            },
            dismissButton = { TextButton(onClick = { renamingGroup = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

@Composable
private fun StationCard(
    s: Station,
    grid: Boolean,
    modifier: Modifier,
    canReorder: Boolean,
    reorder: GridReorder,
    inLibrary: Boolean,
    onTap: () -> Unit,
    onEdit: () -> Unit,
    onTop: () -> Unit,
    onDelete: () -> Unit,
    onAdd: () -> Unit,
) {
    val ctx = LocalContext.current
    val on = RadioPlayer.isOn(s)
    val detail = s.detail()
    var menu by remember { mutableStateOf(false) }

    val handle = @Composable {
        if (canReorder) {
            Icon(
                Icons.Default.DragHandle, stringResource(R.string.rd_drag),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(32.dp).padding(4.dp)
                    // 손잡이를 끌지 않고 누르기만 해도 카드 누름으로 넘어가 지금 채널이 멈추던 것을 막는다.
                    .pointerInput(s.id) { detectTapGestures { } }
                    .pointerInput(s.id, reorder) {
                        try {
                            detectDragGestures(
                                onDragStart = { reorder.start(s.id) },
                                onDragEnd = { reorder.end() },
                                onDragCancel = { reorder.end() },
                                onDrag = { change, amount ->
                                    change.consume()
                                    reorder.by(amount)
                                },
                            )
                        } finally {
                            // 끄는 도중 항목이 화면 밖으로 밀려나거나 화면을 떠나면 끝 알림 없이 취소되므로, 여기서 순서를 저장하고 정리한다.
                            if (reorder.key == s.id) reorder.end()
                        }
                    },
            )
        }
    }
    val more = @Composable {
        Box {
            IconButton(onClick = { menu = true }, modifier = Modifier.size(32.dp)) { Icon(Icons.Default.MoreVert, stringResource(R.string.rd_menu)) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                if (inLibrary) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.rd_edit)) }, onClick = { menu = false; onEdit() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.rd_move_top)) }, onClick = { menu = false; onTop() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.common_delete)) }, onClick = { menu = false; onDelete() })
                } else {
                    // 최근 재생에는 내 채널에서 지운 채널도 남아 있을 수 있다.
                    DropdownMenuItem(text = { Text(stringResource(R.string.rd_add_mine)) }, onClick = { menu = false; onAdd() })
                }
            }
        }
    }

    Surface(onClick = onTap, modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        if (grid) {
            Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StationAvatar(s, on, ctx)
                    Box(Modifier.weight(1f))
                    handle()
                    more()
                }
                Text(s.label(ctx), fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                // 격자 칸 높이가 항상 같도록 설명이 없어도 줄을 차지한다.
                Text(detail.ifEmpty { " " }, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            Row(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                handle()
                StationAvatar(s, on, ctx)
                Column(Modifier.weight(1f)) {
                    Text(s.label(ctx), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(detail.ifEmpty { " " }, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                more()
            }
        }
    }
}

/** 채널 추가·편집. [initial] 이 없으면 새 채널. 주소를 바꾸면 목록의 주소를 다시 받지 않도록 목록 연결을 끊는다. */
@Composable
private fun StationEditor(initial: Station?, groups: List<String>, onDismiss: () -> Unit, onSave: (Station) -> Unit) {
    val ctx = LocalContext.current
    val res = LocalResources.current
    val startName = remember(initial) { initial?.label(ctx).orEmpty() }
    var name by remember(initial) { mutableStateOf(startName) }
    var url by remember(initial) { mutableStateOf(initial?.url.orEmpty()) }
    var group by remember(initial) { mutableStateOf(initial?.group.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (initial == null) R.string.rd_add_url else R.string.rd_edit)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text(stringResource(R.string.tl_radio_name)) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = url, onValueChange = { url = it.trim() }, singleLine = true, label = { Text(stringResource(R.string.tl_radio_url)) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = group, onValueChange = { group = it }, singleLine = true, label = { Text(stringResource(R.string.rd_group)) }, modifier = Modifier.fillMaxWidth())
                if (groups.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(groups) { g -> FilterChip(selected = group == g, onClick = { group = g }, label = { Text(g, maxLines = 1) }) }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = url.isNotBlank(), onClick = {
                if (!(url.startsWith("http://") || url.startsWith("https://"))) ctx.toast(res.getString(R.string.tl_radio_url_invalid))
                else {
                    val base = initial ?: Station("", url)
                    val sameUrl = base.url == url
                    onSave(
                        base.copy(
                            name = name.trim().ifEmpty { url.take(40) },
                            url = url,
                            group = group.trim(),
                            uuid = if (sameUrl) base.uuid else "",
                            codec = if (sameUrl) base.codec else "",
                            bitrate = if (sameUrl) base.bitrate else 0,
                            preset = if (name == startName && sameUrl) base.preset else "",
                        ),
                    )
                }
            }) { Text(stringResource(if (initial == null) R.string.tl_radio_add else R.string.rd_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}
