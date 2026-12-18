package com.magicconch.survival.tools

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Healing
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Medication
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Sick
import androidx.compose.material.icons.outlined.SyncAlt
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.magicconch.survival.ui.Amber
import com.magicconch.survival.ui.LocalReduceMotion
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.runtime.produceState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import com.magicconch.survival.kb.DrugDownloadPack
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Storage
import com.magicconch.survival.ui.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.ui.toast
import com.magicconch.survival.kb.DrugPackManager
import com.magicconch.survival.kb.drug.Drug
import com.magicconch.survival.kb.drug.DrugFilter
import com.magicconch.survival.kb.drug.DrugHit
import com.magicconch.survival.kb.drug.DrugLeaflet
import com.magicconch.survival.kb.drug.DrugMatch
import com.magicconch.survival.kb.drug.DrugPackInfo
import com.magicconch.survival.kb.drug.RxFilter
import com.magicconch.survival.ui.LocalApp
import kotlinx.coroutines.delay

// 팩의 값과 그대로 맞춰 거르므로 자료에 적힌 한국어 낱말을 그대로 쓴다.
private val SHAPES = listOf("원형", "타원형", "장방형", "삼각형", "사각형", "마름모형", "오각형", "육각형", "팔각형", "기타")
private val COLORS = listOf("하양", "노랑", "주황", "분홍", "빨강", "갈색", "연두", "초록", "청록", "파랑", "남색", "자주", "보라", "회색", "검정", "투명")

@Composable
fun DrugSearchScreen(initialDrugId: String? = null) {
    val app = LocalApp.current
    val info by app.drugs.info.collectAsStateWithLifecycle()
    val task by app.drugs.task.collectAsStateWithLifecycle()
    var detailId by rememberSaveable(initialDrugId) { mutableStateOf(initialDrugId) }
    val detail by androidx.compose.runtime.produceState<Drug?>(null, detailId, info) {
        value = detailId?.let { id -> info?.let { app.drugs.byItemSeq(id) } }
    }
    // 상세를 열면 목록이 화면에서 빠지므로, 돌아왔을 때 검색어와 스크롤이 남도록 상태를 여기에 둔다.
    val list = rememberDrugListState()

    var menuOpen by remember { mutableStateOf(false) }
    val nav = com.magicconch.survival.ui.LocalNav.current
    // 사진·설명서 팩은 외부 데이터에서 받고 지운다. 제목 줄 오른쪽 메뉴가 그 항목을 짚어 연다.
    com.magicconch.survival.ui.ToolBarActions {
        androidx.compose.foundation.layout.Box {
            IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.dg_data_manage)) }
            androidx.compose.material3.DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(stringResource(R.string.dg_data_manage)) },
                    leadingIcon = { Icon(Icons.Default.Storage, null) },
                    onClick = { menuOpen = false; nav(com.magicconch.survival.ui.dataRoute(com.magicconch.survival.ui.DataKey.DRUGS)) },
                )
            }
        }
    }

    val pack = info
    val open = detail
    when {
        pack == null -> PackPending(task)
        open != null -> {
            BackHandler { detailId = null }
            DrugDetail(open, onOpen = { detailId = it.itemSeq }, onClose = { detailId = null })
        }
        else -> DrugList(pack, list, onOpen = { detailId = it.itemSeq })
    }
}

private class DrugListState(
    query: String, rx: RxFilter, shape: String?, color: String?,
    val scroll: androidx.compose.foundation.lazy.LazyListState,
) {
    var query by mutableStateOf(query)
    var rx by mutableStateOf(rx)
    var shape by mutableStateOf(shape)
    var color by mutableStateOf(color)
    var hits by mutableStateOf<List<DrugHit>>(emptyList())
    var searched: SearchKey? = null
}

private data class SearchKey(val query: String, val filter: DrugFilter, val pack: DrugPackInfo)

@Composable
private fun rememberDrugListState(): DrugListState {
    var query by rememberSaveable { mutableStateOf("") }
    var rx by rememberSaveable { mutableStateOf(RxFilter.ALL) }
    var shape by rememberSaveable { mutableStateOf<String?>(null) }
    var color by rememberSaveable { mutableStateOf<String?>(null) }
    val scroll = androidx.compose.foundation.lazy.rememberLazyListState()
    val st = remember { DrugListState(query, rx, shape, color, scroll) }
    // 화면 회전 등으로 다시 만들어질 때를 위해 바뀐 값을 저장 칸에도 적어 둔다.
    query = st.query; rx = st.rx; shape = st.shape; color = st.color
    return st
}

/** 내장 약 자료를 푸는 동안, 또는 풀지 못했을 때의 화면. */
@Composable
private fun PackPending(task: DrugPackManager.Task) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        com.magicconch.survival.ui.ToolTitle(stringResource(R.string.tool_drugs))
        if (task == DrugPackManager.Task.FAILED) Text(stringResource(R.string.dg_import_failed), color = MaterialTheme.colorScheme.error)
        else CircularProgressIndicator()
    }
}

@Composable
private fun DrugList(pack: DrugPackInfo, st: DrugListState, onOpen: (Drug) -> Unit) {
    val app = LocalApp.current
    var query by st::query
    var rx by st::rx
    var shape by st::shape
    var color by st::color
    var hits by st::hits
    val filter = DrugFilter(rx, shape, color)
    val idle = query.isBlank() && filter.isEmpty

    LaunchedEffect(query, filter, pack) {
        // 상세에서 돌아온 직후에는 이미 찾은 결과를 그대로 써서 스크롤 위치가 흔들리지 않게 한다.
        if (hits.isNotEmpty() && st.searched == SearchKey(query, filter, pack)) return@LaunchedEffect
        delay(150)
        hits = app.drugs.search(query, filter)
        st.searched = SearchKey(query, filter, pack)
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        com.magicconch.survival.ui.ToolTitle(stringResource(R.string.tool_drugs))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(stringResource(R.string.dg_search_hint)) },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
            trailingIcon = {
                if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Default.Close, stringResource(R.string.dg_clear)) }
            },
        )
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(RxFilter.ALL to R.string.dg_all, RxFilter.RX to R.string.dg_rx, RxFilter.OTC to R.string.dg_otc).forEach { (v, label) ->
                FilterChip(selected = rx == v, onClick = { rx = v }, label = { Text(stringResource(label)) })
            }
        }
        val shapeTint = MaterialTheme.colorScheme.onSurfaceVariant
        ValueChips(SHAPES, shape, icon = { ShapeIcon(it, shapeTint) }) { shape = it }
        ValueChips(COLORS, color) { color = it }
        when {
            idle -> Text(stringResource(R.string.dg_warning), fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
            hits.isEmpty() -> Text(stringResource(R.string.dg_none), fontSize = 14.sp)
            else -> {
                Text(stringResource(R.string.dg_count, hits.size), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                LazyColumn(Modifier.weight(1f), state = st.scroll, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(hits, key = { it.drug.id }) { h -> DrugCard(h, onOpen) }
                }
            }
        }
    }
}

@Composable
private fun ValueChips(values: List<String>, selected: String?, icon: (@Composable (String) -> Unit)? = null, onSelect: (String?) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        values.forEach { v ->
            FilterChip(
                selected = selected == v,
                onClick = { onSelect(if (selected == v) null else v) },
                label = { Text(v) },
                leadingIcon = icon?.let { draw -> { draw(v) } },
            )
        }
    }
}

/** 칩에 붙이는 작은 모형. 자료의 모양 낱말과 같은 이름으로 그린다. 모르는 낱말(기타)은 점선 원이다. */
@Composable
private fun ShapeIcon(shape: String, tint: androidx.compose.ui.graphics.Color) {
    androidx.compose.foundation.Canvas(Modifier.size(20.dp)) {
        val w = size.width
        val h = size.height
        val r = w / 2 * 0.92f
        fun polygon(n: Int, startDeg: Double, sx: Float = 1f) {
            val path = androidx.compose.ui.graphics.Path()
            for (i in 0 until n) {
                val a = Math.toRadians(startDeg + 360.0 * i / n)
                val x = w / 2 + (r * sx * Math.cos(a)).toFloat()
                val y = h / 2 + (r * Math.sin(a)).toFloat()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            drawPath(path, tint)
        }
        when (shape) {
            "원형" -> drawCircle(tint, radius = r)
            "타원형" -> drawOval(tint, androidx.compose.ui.geometry.Offset(0f, h * 0.2f), androidx.compose.ui.geometry.Size(w, h * 0.6f))
            "장방형" -> drawRoundRect(tint, androidx.compose.ui.geometry.Offset(0f, h * 0.3f), androidx.compose.ui.geometry.Size(w, h * 0.4f), androidx.compose.ui.geometry.CornerRadius(h * 0.06f))
            "삼각형" -> polygon(3, -90.0)
            "사각형" -> drawRect(tint, androidx.compose.ui.geometry.Offset(w * 0.1f, h * 0.1f), androidx.compose.ui.geometry.Size(w * 0.8f, h * 0.8f))
            "마름모형" -> polygon(4, -90.0, sx = 0.7f)
            "오각형" -> polygon(5, -90.0)
            "육각형" -> polygon(6, 0.0)
            "팔각형" -> polygon(8, 22.5)
            else -> drawCircle(
                tint, radius = r,
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(6f, 5f))),
            )
        }
    }
}

private fun Drug.imprintLabel(): String = listOf(printFront, printBack).filter { it.isNotBlank() }.joinToString(" / ")

@Composable
private fun DrugCard(hit: DrugHit, onOpen: (Drug) -> Unit) {
    val d = hit.drug
    val match = when (hit.match) {
        DrugMatch.IMPRINT_EXACT -> R.string.dg_match_exact
        DrugMatch.IMPRINT_PREFIX -> R.string.dg_match_prefix
        DrugMatch.IMPRINT_SIMILAR -> R.string.dg_match_similar
        DrugMatch.IMPRINT_PARTIAL -> R.string.dg_match_partial
        DrugMatch.TEXT, DrugMatch.FILTER -> null
    }
    Card(Modifier.fillMaxWidth().clickable { onOpen(d) }) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            DrugThumb(d.itemSeq, 64)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (match != null) Text(stringResource(match, d.imprintLabel()), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                Text(d.name, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(listOf(d.rx, d.maker).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 13.sp)
                // 낱알식별에 없는 허가 품목(시럽·연고 등)은 색·모양이 없어 분류를 대신 보여 준다.
                val look = listOf(d.colors.joinToString("·"), d.shape, d.form).filter { it.isNotBlank() }.joinToString(" · ").ifEmpty { d.className }
                if (look.isNotBlank()) Text(look, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                StatusNote(d)
            }
        }
    }
}

/**
 * 약 사진 팩에 이 품목의 사진이 있으면 보여 준다. 없으면 자리도 차지하지 않는다.
 * [maxPx] 가 있으면 그 크기 가까이로 줄여 읽고(목록용), 없으면 원본 해상도 그대로 읽는다.
 */
@Composable
private fun rememberDrugPhoto(itemSeq: String, maxPx: Int?): androidx.compose.ui.graphics.ImageBitmap? {
    val images = LocalApp.current.drugImages
    val pack by images.info.collectAsStateWithLifecycle()
    val bmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, itemSeq, pack, maxPx) {
        value = if (pack == null) null else images.image(itemSeq)?.let { b ->
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { decodePhoto(b, maxPx)?.asImageBitmap() }
        }
    }
    return bmp
}

private fun decodePhoto(b: ByteArray, maxPx: Int?): android.graphics.Bitmap? {
    val opts = android.graphics.BitmapFactory.Options()
    if (maxPx != null) {
        opts.inJustDecodeBounds = true
        android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size, opts)
        var sample = 1
        while (maxOf(opts.outWidth, opts.outHeight) / (sample * 2) >= maxPx) sample *= 2
        opts.inJustDecodeBounds = false
        opts.inSampleSize = sample
    }
    return android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size, opts)
}

/** 목록 카드의 작은 사진. 원본 전체를 메모리에 올리지 않도록 줄여서 읽는다. */
@Composable
private fun DrugThumb(itemSeq: String, sizeDp: Int) {
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { sizeDp.dp.roundToPx() }
    rememberDrugPhoto(itemSeq, px * 2)?.let {
        Image(it, stringResource(R.string.dg_img_desc), Modifier.size(sizeDp.dp).clip(RoundedCornerShape(8.dp)), contentScale = androidx.compose.ui.layout.ContentScale.Fit)
    }
}

/** 상세 화면의 원본 사진. 화면 폭에 맞춰 보여 주고, 누르면 전체 화면에서 두 손가락으로 확대해 각인을 볼 수 있다. */
@Composable
private fun DrugPhotoFull(itemSeq: String) {
    val bmp = rememberDrugPhoto(itemSeq, null) ?: return
    var zoom by remember(itemSeq) { mutableStateOf(false) }
    Image(
        bmp, stringResource(R.string.dg_img_desc),
        Modifier.fillMaxWidth().aspectRatio(bmp.width.toFloat() / bmp.height).clip(RoundedCornerShape(8.dp)).clickable { zoom = true },
        contentScale = androidx.compose.ui.layout.ContentScale.Fit,
    )
    if (zoom) androidx.compose.ui.window.Dialog(
        onDismissRequest = { zoom = false },
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        var scale by remember { mutableStateOf(1f) }
        var offset by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
        androidx.compose.foundation.layout.Box(
            Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black)
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, z, _ ->
                        scale = (scale * z).coerceIn(1f, 8f)
                        offset = if (scale == 1f) androidx.compose.ui.geometry.Offset.Zero else offset + pan
                    }
                }
                .pointerInput(Unit) { detectTapGestures(onDoubleTap = { scale = 1f; offset = androidx.compose.ui.geometry.Offset.Zero }) },
            contentAlignment = Alignment.Center,
        ) {
            Image(
                bmp, stringResource(R.string.dg_img_desc),
                Modifier.fillMaxWidth().graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y },
                contentScale = androidx.compose.ui.layout.ContentScale.Fit,
            )
            IconButton(onClick = { zoom = false }, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)) {
                Icon(Icons.Default.Close, stringResource(R.string.dg_back), tint = androidx.compose.ui.graphics.Color.White)
            }
        }
    }
}

/** 허가가 끝난 약은 쓰면 안 될 수 있으므로 목록에서도 눈에 띄게 알린다. 자료가 없는 약은 정상으로 단정하지 않는다. */
@Composable
private fun StatusNote(d: Drug) {
    if (d.status.isNotBlank() && d.status != "정상") {
        Text(stringResource(R.string.dg_status_ended, d.status), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun DrugDetail(d: Drug, onOpen: (Drug) -> Unit, onClose: () -> Unit) {
    val app = LocalApp.current
    var same by remember(d.id) { mutableStateOf<List<Drug>>(emptyList()) }
    var leaflet by remember(d.id) { mutableStateOf<DrugLeaflet?>(null) }
    // 앱에 든 e약은요 설명서가 먼저이고, 없으면 내려받은 허가 문서 설명서 팩에서 찾는다. 팩을 받거나 지우면 다시 읽는다.
    val docsPack by app.drugDocs.info.collectAsStateWithLifecycle()
    LaunchedEffect(d.id, docsPack) {
        leaflet = app.drugs.leaflet(d.itemSeq) ?: app.drugDocs.leaflet(d.itemSeq)
    }
    LaunchedEffect(d.id) { same = app.drugs.sameIngredient(d) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f).padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(d.name, fontSize = 21.sp, fontWeight = FontWeight.Bold, lineHeight = 27.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (d.rx.isNotBlank()) RxBadge(d.rx)
                    if (d.maker.isNotBlank()) Text(d.maker, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            IconButton(onClick = onClose) { Icon(Icons.Default.Close, stringResource(R.string.dg_back)) }
        }
        // 복용 방법·주의사항이 가장 자주 찾는 정보라 제목 바로 아래에 둔다.
        leaflet?.let { LeafletSections(d.itemSeq, it) }
        // 설명서가 없고 설명서 팩도 없으면 의약품 데이터를 받을 수 있다고 알린다.
        if (leaflet == null && docsPack == null) com.magicconch.survival.ui.DataMissingCard(
            stringResource(R.string.dg_doc_missing), com.magicconch.survival.ui.DataKey.DRUGS,
        )
        DrugPhotoFull(d.itemSeq)
        StatusNote(d)
        // 각인 대조 경고는 각인이 있는 낱알에만 뜻이 있다. 시럽·연고 같은 허가 품목에는 띄우지 않는다.
        if (d.imprintLabel().isNotBlank()) Notice(Icons.Outlined.Info, stringResource(R.string.dg_warning), MaterialTheme.colorScheme.error)
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val added = stringResource(R.string.md_med_added)
        val exists = stringResource(R.string.md_med_exists)
        OutlinedButton(onClick = {
            val label = listOf(d.name, d.ingredient).filter { it.isNotBlank() }.distinct().joinToString(" · ")
            ctx.toast(if (app.medical.addMed(label)) added else exists)
        }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Outlined.Medication, null, Modifier.size(18.dp))
            Text(stringResource(R.string.md_add_my_med), Modifier.padding(start = 8.dp))
        }
        FieldCard(
            Icons.Outlined.Search, R.string.dg_card_look,
            listOf(R.string.dg_f_front to d.printFront, R.string.dg_f_back to d.printBack),
            listOf(R.string.dg_f_shape to listOf(d.colors.joinToString("·"), d.shape).filter { it.isNotBlank() }.joinToString(" · "), R.string.dg_f_form to d.form),
            listOf(R.string.dg_f_size to d.size),
            listOf(R.string.dg_f_look to d.chart),
        )
        val unknown = stringResource(R.string.dg_unknown)
        // 전문·일반 구분은 제목 아래 딱지로 보여 주므로 여기서는 뺀다.
        FieldCard(
            Icons.Outlined.Description, R.string.dg_card_product,
            listOf(R.string.dg_f_ingredient to d.ingredient.ifBlank { unknown }),
            listOf(R.string.dg_f_maker to d.maker),
            listOf(R.string.dg_f_class to d.className),
            listOf(R.string.dg_f_status to d.status.ifBlank { unknown }, R.string.dg_f_seq to d.itemSeq),
        )
        if (same.isNotEmpty()) {
            CardTitle(Icons.Outlined.Medication, stringResource(R.string.dg_same_title), Modifier.padding(top = 4.dp))
            Notice(Icons.Outlined.Info, stringResource(R.string.dg_same_note), MaterialTheme.colorScheme.error)
            same.forEach { s ->
                Card(
                    Modifier.fillMaxWidth().clickable { onOpen(s) },
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(s.name, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text(listOf(s.rx, s.maker).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            StatusNote(s)
                        }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/** 전문·일반 구분을 작은 딱지로. 전문은 눈에 띄는 색으로 둔다. */
@Composable
private fun RxBadge(rx: String) {
    val strong = rx.startsWith("전문")
    val bg = if (strong) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer
    val fg = if (strong) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer
    Text(
        rx, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 10.dp, vertical = 3.dp),
    )
}

/** 아이콘이 붙은 옅은 바탕의 알림 글. */
@Composable
private fun Notice(icon: ImageVector, text: String, tint: Color) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(tint.copy(alpha = 0.10f)).padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = tint)
        Text(text, fontSize = 13.sp, lineHeight = 19.sp, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun CardTitle(icon: ImageVector, text: String, modifier: Modifier = Modifier, tint: Color = MaterialTheme.colorScheme.primary) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(20.dp), tint = tint)
        Text(text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
    }
}

/**
 * 값이 있는 칸만 모은 정보 카드. [rows] 의 한 줄에 칸이 둘이면 반씩 나란히, 하나면 줄 전체를 쓴다.
 * 이름표는 위, 값은 아래에 두어 긴 성분명도 줄바꿈된다. 빈 칸은 빼고, 남은 칸이 하나면 그 칸이 줄 전체를 쓴다.
 */
@Composable
private fun FieldCard(icon: ImageVector, title: Int, vararg rows: List<Pair<Int, String>>) {
    val shown = rows.map { r -> r.filter { it.second.isNotBlank() } }.filter { it.isNotEmpty() }
    if (shown.isEmpty()) return
    Card(
        Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CardTitle(icon, stringResource(title))
            shown.forEachIndexed { i, row ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { (label, value) ->
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(stringResource(label), fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            androidx.compose.foundation.text.selection.SelectionContainer {
                                Text(value, fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class LeafletPart(val label: Int, val icon: ImageVector, val text: String, val warn: Boolean = false)

/** 설명서 글을 접었다 펴는 칸으로 보여 준다. 자료에 있는 칸만 그리며, 효능만 처음부터 펼쳐 둔다. 글은 식약처 원문(한국어) 그대로다. */
@Composable
private fun LeafletSections(itemSeq: String, l: DrugLeaflet) {
    val parts = listOfNotNull(
        l.efficacy?.let { LeafletPart(R.string.dg_sec_efficacy, Icons.Outlined.Healing, it) },
        l.usage?.let { LeafletPart(R.string.dg_sec_usage, Icons.Outlined.Schedule, it) },
        l.precautions?.let { LeafletPart(R.string.dg_sec_precautions, Icons.Outlined.WarningAmber, it, warn = true) },
        l.interactions?.let { LeafletPart(R.string.dg_sec_interactions, Icons.Outlined.SyncAlt, it) },
        l.sideEffects?.let { LeafletPart(R.string.dg_sec_side_effects, Icons.Outlined.Sick, it) },
        l.storage?.let { LeafletPart(R.string.dg_sec_storage, Icons.Outlined.Inventory2, it) },
    ).filter { it.text.isNotBlank() }
    if (parts.isEmpty()) return
    val open = rememberSaveable(itemSeq, saver = listSaver<MutableList<Boolean>, Boolean>({ it.toList() }, { it.toMutableStateList() })) {
        parts.map { it.label == R.string.dg_sec_efficacy }.toMutableStateList()
    }
    val allOpen = open.all { it }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        CardTitle(Icons.AutoMirrored.Outlined.Article, stringResource(R.string.dg_leaflet_title), Modifier.weight(1f))
        TextButton(onClick = { val v = !allOpen; open.indices.forEach { open[it] = v } }) {
            Text(stringResource(if (allOpen) R.string.dg_collapse_all else R.string.dg_expand_all), fontSize = 13.sp)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(R.string.dg_leaflet_note), fontSize = 12.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            stringResource(if (l.source == DrugLeaflet.PERMIT) R.string.dg_src_permit else R.string.dg_src_easy),
            fontSize = 12.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
        )
    }
    parts.forEachIndexed { i, p -> LeafletCard(p, open.getOrElse(i) { false }) { if (i < open.size) open[i] = !open[i] } }
}

@Composable
private fun LeafletCard(p: LeafletPart, open: Boolean, onToggle: () -> Unit) {
    val reduce = LocalReduceMotion.current
    val accent = if (p.warn) Amber else MaterialTheme.colorScheme.primary
    val rotation by animateFloatAsState(if (open) 180f else 0f, if (reduce) snap() else tween(200), label = "chevron")
    Card(
        Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = if (p.warn) Amber.copy(alpha = 0.10f) else MaterialTheme.colorScheme.surfaceVariant),
        border = if (p.warn) BorderStroke(1.dp, Amber.copy(alpha = 0.45f)) else null,
    ) {
        Column(Modifier.fillMaxWidth().animateContentSize(if (reduce) snap() else tween(220))) {
            Row(
                Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(36.dp).clip(CircleShape).background(accent.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                    Icon(p.icon, null, Modifier.size(20.dp), tint = accent)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(p.label), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    // 접혀 있을 때는 첫 줄을 미리 보여 줘서 펼치지 않고도 내용을 짐작하게 한다.
                    if (!open) Text(
                        p.text.lineSequence().first(), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    Icons.Default.KeyboardArrowDown, stringResource(if (open) R.string.dg_collapse else R.string.dg_expand),
                    Modifier.graphicsLayer { rotationZ = rotation }, tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (open) {
                HorizontalDivider(Modifier.padding(horizontal = 14.dp), color = accent.copy(alpha = 0.25f))
                androidx.compose.foundation.text.selection.SelectionContainer {
                    LeafletText(p.text, Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 14.dp))
                }
            }
        }
    }
}

/** 번호·기호로 시작하는 줄(`1)`, `2.`, `가.`, `-`, `•`, `○` …)은 기호를 왼쪽에 두고 내어쓰기한다. 빈 줄은 문단 사이 간격이 된다. */
private val LIST_MARK = Regex("^(\\(?\\d{1,2}[.)]|[가-하][.)]|[-•○●·※▪■□◦▶])\\s*(.+)$")

@Composable
private fun LeafletText(text: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        text.split("\n\n").forEach { para ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                para.lines().filter { it.isNotBlank() }.forEach { line ->
                    val m = LIST_MARK.matchEntire(line)
                    if (m == null) Text(line, fontSize = 14.sp, lineHeight = 22.sp)
                    else Row {
                        Text(
                            m.groupValues[1], fontSize = 14.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary, modifier = Modifier.widthIn(min = 22.dp).padding(end = 6.dp),
                        )
                        Text(m.groupValues[2], fontSize = 14.sp, lineHeight = 22.sp, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}
