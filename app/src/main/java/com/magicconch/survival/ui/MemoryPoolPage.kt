package com.magicconch.survival.ui

import android.app.ActivityManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.llm.ContextSizing
import com.magicconch.survival.llm.LlmEngine
import com.magicconch.survival.llm.MemoryPool
import com.magicconch.survival.llm.MemoryPool.Block
import com.magicconch.survival.llm.MemoryPool.Kind
import com.magicconch.survival.llm.ModelCatalog
import com.magicconch.survival.llm.ModelManager
import com.magicconch.survival.llm.ModelSpec
import kotlin.math.roundToInt

/** 지금 기기의 메모리. 풀의 자동 크기와 슬라이더의 끝을 정한다. */
private class DeviceMemory(val avail: Long, val threshold: Long, val total: Long)

private fun deviceMemory(ctx: Context): DeviceMemory {
    val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
    return DeviceMemory(mi.availMem, mi.threshold, mi.totalMem)
}

/** 끌고 있는 블록. [pos] 는 손가락의 화면 위치(루트 기준)다. */
private class Dragging(val block: Block, val label: String, val color: Color, val fromPool: Boolean, val pos: Offset)

/**
 * AI 가 쓸 메모리를 풀(막대) 하나로 놓고, 모델을 블록으로 넣고 빼는 화면.
 * 블록을 누르거나 끌어서 풀과 아래 칸 사이를 옮기고, 대화 기억 블록은 오른쪽 끝을 끌어 크기를 바꾼다. 바꾼 것은 바로 저장된다.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MemoryPoolPage(onBack: () -> Unit) {
    val app = LocalApp.current
    val prefs = app.prefs
    val ctx = LocalContext.current
    val states by app.models.states.collectAsStateWithLifecycle()
    val selected by app.models.selected.collectAsStateWithLifecycle()
    val llm by app.llm.state.collectAsStateWithLifecycle()

    var contextLimit by remember { mutableIntStateOf(prefs.contextLimit) }
    var mtp by remember { mutableStateOf(prefs.useMtp) }
    var decisionPlaced by remember { mutableStateOf(prefs.decisionPlaced) }
    var poolPref by remember { mutableLongStateOf(prefs.aiPoolBytes) }

    val installed = { s: ModelSpec -> states[s.id] is ModelManager.State.Installed }
    val perToken = prefs.kvPerToken(selected.id)
    val contextMax = if (selected.runtime == ModelSpec.Runtime.LLAMA) ContextSizing.steps.last() else selected.maxTokens
    val draft = selected.draft?.takeIf { app.models.draftFile(selected) != null }
    val decisionReady = installed(ModelCatalog.decision)

    // 올려 둔 모델이 쥐고 있는 메모리. 자동 풀은 이것을 남은 메모리에 더한다(내리면 돌아온다).
    val mem = remember(llm) { deviceMemory(ctx) }
    val held = remember(llm) {
        if (llm !is LlmEngine.State.Ready) 0L
        else selected.bytes + MemoryPool.contextBytes(app.llm.contextTokens, perToken) +
            (if (draft != null && prefs.useMtp) draft.bytes else 0L) +
            (if (app.llm.hasDecider) ModelCatalog.decision.bytes else 0L)
    }
    val autoPool = MemoryPool.autoPool(mem.avail, mem.threshold, held)
    val pool = if (poolPref > 0) poolPref else autoPool

    // 대화 기억을 뺀 블록들. 대화 기억의 자동 크기는 이 나머지 자리에 들어가는 가장 큰 단계다.
    val chatBlocks = ModelCatalog.all.filter { installed(it) || it.id == selected.id }
        .map { Block(it.id, Kind.CHAT, it.bytes, placed = it.id == selected.id, removable = false) }
    val extras = buildList {
        if (draft != null) add(Block(Kind.DRAFT.name, Kind.DRAFT, draft.bytes, placed = mtp))
        if (decisionReady) add(Block(Kind.DECISION.name, Kind.DECISION, ModelCatalog.decision.bytes, placed = decisionPlaced))
    }
    val others = MemoryPool.used(chatBlocks + extras)
    val contextTokens = if (contextLimit > 0) contextLimit
    else MemoryPool.largestContext(pool, others, perToken, contextMax) ?: MemoryPool.contextSteps(contextMax).first()
    val contextBlock = Block(Kind.CONTEXT.name, Kind.CONTEXT, MemoryPool.contextBytes(contextTokens, perToken), placed = true, removable = false)
    val blocks = chatBlocks.filter { it.placed } + contextBlock + extras + chatBlocks.filter { !it.placed }

    val noRoom = stringResource(R.string.pool_no_room)
    val applyLater = stringResource(R.string.ui_apply_on_reload)
    fun noteReload() { if (llm is LlmEngine.State.Ready) ctx.toast(applyLater) }

    fun setContext(tokens: Int, save: Boolean) {
        contextLimit = tokens
        if (save) { prefs.contextLimit = tokens; noteReload() }
    }

    fun place(b: Block) {
        if (b.placed) return
        if (!MemoryPool.fits(pool, blocks, b)) { ctx.toast(noRoom); return }
        when (b.kind) {
            Kind.CHAT -> ModelCatalog.byId(b.key)?.let { app.llm.unload(); app.models.select(it) }
            Kind.DRAFT -> { mtp = true; prefs.useMtp = true; noteReload() }
            Kind.DECISION -> { decisionPlaced = true; prefs.decisionPlaced = true; noteReload() }
            Kind.CONTEXT -> Unit
        }
    }

    fun remove(b: Block) {
        if (!b.placed || !b.removable) return
        when (b.kind) {
            Kind.DRAFT -> { mtp = false; prefs.useMtp = false; noteReload() }
            Kind.DECISION -> { decisionPlaced = false; prefs.decisionPlaced = false; noteReload() }
            else -> Unit
        }
    }

    val chatColor = MaterialTheme.colorScheme.primary
    fun colorOf(k: Kind): Color = when (k) {
        Kind.CHAT -> chatColor
        Kind.CONTEXT -> Sky
        Kind.DRAFT -> Moss
        Kind.DECISION -> DecisionViolet
    }
    val contextName = stringResource(R.string.pool_context, "${contextTokens / 1024}K")
    val draftName = stringResource(R.string.pool_draft)
    val decisionName = stringResource(R.string.set_judge_model)
    fun nameOf(b: Block): String = when (b.kind) {
        Kind.CHAT -> ModelCatalog.byId(b.key)?.name ?: b.key
        Kind.CONTEXT -> contextName
        Kind.DRAFT -> draftName
        Kind.DECISION -> decisionName
    }

    var rootPos by remember { mutableStateOf(Offset.Zero) }
    var poolRect by remember { mutableStateOf(Rect.Zero) }
    var dragging by remember { mutableStateOf<Dragging?>(null) }

    fun drop(d: Dragging) {
        val inPool = poolRect.contains(d.pos)
        if (d.fromPool && !inPool) remove(d.block)
        if (!d.fromPool && inPool) place(d.block)
    }

    /** 누르면 옮기고, 끌어서 풀 안이나 밖에 놓아도 옮긴다. 손을 뗄 때는 그때의 배치로 판단한다. */
    @Composable
    fun Modifier.movable(b: Block, fromPool: Boolean, color: Color): Modifier {
        val origin = remember { mutableStateOf(Offset.Zero) }
        val onDrop by rememberUpdatedState<(Dragging) -> Unit> { drop(it) }
        val onTap by rememberUpdatedState { if (fromPool) remove(b) else place(b) }
        val label = nameOf(b)
        return this
            .onGloballyPositioned { origin.value = it.positionInRoot() }
            .clickable { onTap() }
            .pointerInput(b.key, fromPool) {
                detectDragGestures(
                    onDragStart = { at -> dragging = Dragging(b, label, color, fromPool, origin.value + at) },
                    onDrag = { change, amount ->
                        change.consume()
                        dragging = dragging?.let { Dragging(it.block, it.label, it.color, it.fromPool, it.pos + amount) }
                    },
                    onDragEnd = { dragging?.let(onDrop); dragging = null },
                    onDragCancel = { dragging = null },
                )
            }
    }

    val used = MemoryPool.used(blocks)
    val over = used > pool

    Box(Modifier.fillMaxSize().onGloballyPositioned { rootPos = it.positionInRoot() }) {
        Column(Modifier.fillMaxSize()) {
            PageHeader(stringResource(R.string.pool_title), onBack) {
                // 풀 크기와 대화 기억 크기를 모두 자동으로 되돌린다.
                if (poolPref > 0 || contextLimit > 0) TextButton(onClick = {
                    poolPref = 0; prefs.aiPoolBytes = 0
                    contextLimit = 0; prefs.contextLimit = 0; noteReload()
                }) { Text(stringResource(R.string.set_auto)) }
            }
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SettingGroup {
                    var slider by remember(pool) { mutableFloatStateOf(pool / 1e9f) }
                    val maxGb = (mem.total / 1e9f).coerceAtLeast(1.5f)
                    SettingSlider(
                        title = stringResource(R.string.pool_size),
                        valueText = if (poolPref > 0) "%.1f GB".format(slider) else "${stringResource(R.string.set_auto)} · ${"%.1f GB".format(slider)}",
                        value = slider.coerceIn(1f, maxGb),
                        range = 1f..maxGb,
                        onChange = { slider = it },
                        onFinished = { poolPref = (slider * 1e9).toLong(); prefs.aiPoolBytes = poolPref },
                    )
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.pool_used, formatBytes(used), formatBytes(pool)), Modifier.weight(1f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (over) stringResource(R.string.pool_over, formatBytes(used - pool)) else stringResource(R.string.pool_free, formatBytes(pool - used)),
                            fontSize = 13.sp, color = if (over) Sos else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                PoolBar(
                    pool = pool,
                    placed = blocks.filter { it.placed },
                    over = over,
                    colorOf = ::colorOf,
                    nameOf = ::nameOf,
                    hovering = dragging?.let { !it.fromPool && poolRect.contains(it.pos) } == true,
                    onBounds = { poolRect = it },
                    movable = { b, c -> movable(b, true, c) },
                    onResize = { start, fraction, done ->
                        val wanted = MemoryPool.contextAfterDrag(pool, start, fraction, perToken, contextMax)
                        setContext(MemoryPool.clampContext(pool, others, perToken, contextMax, wanted), done)
                    },
                    contextTokens = contextTokens,
                )

                val tray = blocks.filter { !it.placed }
                if (tray.isNotEmpty()) {
                    Text(stringResource(R.string.pool_tray), Modifier.padding(start = 6.dp), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        tray.forEach { b ->
                            val c = colorOf(b.kind)
                            val fits = MemoryPool.fits(pool, blocks, b)
                            Surface(
                                Modifier.alpha(if (fits) 1f else 0.45f).movable(b, false, c),
                                shape = RoundedCornerShape(10.dp),
                                color = c.copy(alpha = 0.18f),
                                border = BorderStroke(1.5.dp, c),
                            ) {
                                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                    Text(nameOf(b), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(formatBytes(b.bytes), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
                androidx.compose.foundation.layout.Spacer(Modifier.height(24.dp))
            }
        }

        // 끌고 있는 블록을 손가락 밑에 그린다.
        dragging?.let { d ->
            val local = d.pos - rootPos
            Surface(
                Modifier.offset { IntOffset(local.x.roundToInt() - 60, local.y.roundToInt() - 40) }.alpha(0.9f),
                shape = RoundedCornerShape(10.dp),
                color = d.color,
                shadowElevation = 6.dp,
            ) {
                Text(d.label, Modifier.padding(horizontal = 12.dp, vertical = 10.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = contentOn(d.color), maxLines = 1)
            }
        }
    }
}

private fun contentOn(c: Color): Color = if (c.luminance() > 0.45f) Color.Black else Color.White

/**
 * 풀 막대. 블록 너비는 크기에 비례하되, 작은 블록도 누를 수 있게 [MIN_BLOCK] 보다 좁게 그리지 않는다.
 * 넘치면 막대 전체를 블록 합에 맞추고 풀의 끝에 붉은 선을 긋는다.
 */
@Composable
private fun PoolBar(
    pool: Long,
    placed: List<Block>,
    over: Boolean,
    colorOf: (Kind) -> Color,
    nameOf: (Block) -> String,
    hovering: Boolean,
    onBounds: (Rect) -> Unit,
    movable: @Composable Modifier.(Block, Color) -> Modifier,
    onResize: (start: Int, fraction: Float, done: Boolean) -> Unit,
    contextTokens: Int,
) {
    val outline = when {
        over -> Sos
        hovering -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outline
    }
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(112.dp)
            .onGloballyPositioned { onBounds(it.boundsInRoot()) }
            .border(if (hovering || over) 2.5.dp else 1.5.dp, outline, RoundedCornerShape(14.dp))
            .padding(4.dp),
    ) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }
        val minPx = with(density) { MIN_BLOCK.toPx() }
        val scale = maxOf(pool, MemoryPool.used(placed)).coerceAtLeast(1L)
        // 비례 너비를 구하고, 좁은 블록은 최소 너비로 넓힌 만큼 넓은 블록에서 고르게 덜어 낸다.
        val raw = placed.map { it.bytes.toFloat() / scale * widthPx }
        val boost = raw.sumOf { (minPx - it).coerceAtLeast(0f).toDouble() }.toFloat()
        val wide = raw.filter { it > minPx }.sum().coerceAtLeast(1f)
        val widths = raw.map { if (it <= minPx) minPx else it - boost * (it / wide) }

        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(0.dp)) {
            placed.forEachIndexed { i, b ->
                val c = colorOf(b.kind)
                val w = with(density) { widths[i].toDp() }
                Box(
                    Modifier.width(w).fillMaxHeight().padding(horizontal = 1.dp)
                        .background(c, RoundedCornerShape(10.dp))
                        .then(if (b.removable) Modifier.movable(b, c) else Modifier),
                ) {
                    Column(Modifier.padding(start = 8.dp, top = 8.dp, end = if (b.kind == Kind.CONTEXT) 14.dp else 6.dp)) {
                        Text(nameOf(b), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = contentOn(c), maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 14.sp)
                        Text(formatBytes(b.bytes), fontSize = 11.sp, color = contentOn(c).copy(alpha = 0.8f), maxLines = 1)
                    }
                    if (b.kind == Kind.CONTEXT) {
                        // 오른쪽 끝을 끌어 크기를 바꾼다. 끄는 동안 바로 바뀌고 손을 떼면 저장된다.
                        var start by remember { mutableIntStateOf(contextTokens) }
                        var dx by remember { mutableFloatStateOf(0f) }
                        val tokensNow by rememberUpdatedState(contextTokens)
                        val resize by rememberUpdatedState(onResize)
                        Box(
                            Modifier.align(Alignment.CenterEnd).width(18.dp).fillMaxHeight()
                                .pointerInput(widthPx) {
                                    detectHorizontalDragGestures(
                                        onDragStart = { start = tokensNow; dx = 0f },
                                        onHorizontalDrag = { change, amount ->
                                            change.consume(); dx += amount
                                            resize(start, dx / widthPx, false)
                                        },
                                        onDragEnd = { resize(start, dx / widthPx, true) },
                                    )
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(Modifier.width(4.dp).height(36.dp).background(contentOn(c).copy(alpha = 0.6f), RoundedCornerShape(2.dp)))
                        }
                    }
                }
            }
        }
        if (over) {
            val edge = with(density) { (pool.toFloat() / scale * widthPx).toDp() }
            Box(Modifier.offset(x = edge).width(2.dp).fillMaxHeight().background(Sos))
        }
    }
}

private val MIN_BLOCK = 44.dp

/** 결정 모델 블록. 대화 모델(테마의 주 색)과 갈라 보이게 고정색을 쓴다. */
private val DecisionViolet = Color(0xFFB39DDB)
