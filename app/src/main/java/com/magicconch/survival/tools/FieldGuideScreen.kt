package com.magicconch.survival.tools

import android.graphics.ImageDecoder
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Eco
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.i18n.AppLocale
import com.magicconch.survival.kb.FieldGuidePackManager
import com.magicconch.survival.kb.guide.FieldGuideFormat.Cat
import com.magicconch.survival.kb.guide.FieldGuideFormat.Danger
import com.magicconch.survival.kb.guide.GuideSpecies
import com.magicconch.survival.ui.Amber
import com.magicconch.survival.ui.DataKey
import com.magicconch.survival.ui.DataMissingCard
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.LocalNav
import com.magicconch.survival.ui.Moss
import com.magicconch.survival.ui.Sos
import com.magicconch.survival.ui.ToolBarActions
import com.magicconch.survival.ui.ToolTitle
import com.magicconch.survival.ui.dataRoute
import com.magicconch.survival.ui.rememberCameraGate
import kotlinx.coroutines.launch
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 도감 분류. 보이는 순서대로. */
private enum class GuideCat(val id: String, @StringRes val label: Int) {
    MUSHROOM(Cat.MUSHROOM, R.string.fgs_cat_mushroom),
    PLANT_TOXIC(Cat.PLANT_TOXIC, R.string.fgs_cat_plant_toxic),
    PLANT_EDIBLE(Cat.PLANT_EDIBLE, R.string.fgs_cat_plant_edible),
    SNAKE(Cat.SNAKE, R.string.fgs_cat_snake),
    HAZARD(Cat.HAZARD, R.string.fgs_cat_hazard),
    KNOT(Cat.KNOT, R.string.fgs_cat_knot);

    companion object {
        fun of(id: String): GuideCat? = entries.firstOrNull { it.id == id }
    }
}

/** 위험도 표시. 색은 위험할수록 붉다. 위험 동물의 "review"(아직 등급을 매기지 않음)는 "위험할 수 있음"으로 보인다. */
private data class DangerLook(@StringRes val label: Int, val color: @Composable () -> Color)

private fun dangerLook(d: String): DangerLook? = when (d) {
    Danger.DEADLY -> DangerLook(R.string.fgs_danger_deadly) { Sos }
    Danger.TOXIC -> DangerLook(R.string.fgs_danger_toxic) { Sos }
    Danger.PSYCHOACTIVE -> DangerLook(R.string.fgs_danger_psychoactive) { Amber }
    Danger.CAUTION -> DangerLook(R.string.fgs_danger_caution) { Amber }
    Danger.REVIEW -> DangerLook(R.string.fgs_danger_review) { Amber }
    Danger.EDIBLE -> DangerLook(R.string.fgs_danger_edible) { Moss }
    Danger.HARMLESS -> DangerLook(R.string.fgs_danger_harmless) { Moss }
    Danger.UNKNOWN -> DangerLook(R.string.fgs_danger_unknown) { MaterialTheme.colorScheme.onSurfaceVariant }
    else -> null
}

private val DANGEROUS = setOf(Danger.DEADLY, Danger.TOXIC, Danger.PSYCHOACTIVE)

/** 도구 › 도감. 팩(설정 › 자료 팩, 또는 이 화면에서 받기)이 있어야 목록이 보인다. */
@Composable
fun FieldGuideScreen(initialSpeciesKey: String? = null) {
    val guide = LocalApp.current.fieldGuide
    val info by guide.info.collectAsStateWithLifecycle()
    // 팩이 바뀌면(받기·갱신·지우기) 목록을 다시 읽는다. 845종 정도라 한 번에 읽어 두고 걸러 쓴다.
    val ctx = LocalContext.current
    // 매듭 이름·쓰임새는 팩에 한국어로만 있어 앱 문자열(지금 언어)로 바꾼다.
    val all by produceState<List<GuideSpecies>?>(null, info) {
        value = if (info == null) null else guide.species().map { localizeKnot(ctx.resources, it) }
            .sortedWith(compareBy({ GuideCat.of(it.cat)?.ordinal ?: 99 }))
    }
    var detailKey by rememberSaveable(initialSpeciesKey) { mutableStateOf(initialSpeciesKey) }
    val lang = AppLocale.effectiveCode(LocalApp.current.prefs.language)
    val toxins = remember(lang) {
        runCatching { GuideToxins.parse(ctx.assets.open(GuideToxins.ASSET).bufferedReader().use { it.readText() }, lang) }
            .onFailure { android.util.Log.w("FieldGuide", "toxins.json", it) }.getOrNull()
    }
    val list = rememberGuideListState()
    val thumbs = remember { android.util.LruCache<String, ImageBitmap>(160) }

    // 사진으로 찾기. 찍은 사진은 cache/guide/ 에 한 장만 둔다.
    val app = LocalApp.current
    // 카메라 앱에 다녀오는 사이 액티비티가 다시 만들어져도(메모리가 적은 기기) 찍은 사진으로 찾기가 이어지게 저장해 둔다.
    var photoQuery by rememberSaveable { mutableStateOf<Uri?>(null) }
    var camUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    val camLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) photoQuery = camUri }
    val pickLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> if (uri != null) photoQuery = uri }
    val cameraGate = rememberCameraGate()
    val onCamera: () -> Unit = {
        cameraGate {
            val d = File(ctx.cacheDir, "guide").also { it.mkdirs() }
            d.listFiles()?.forEach { it.delete() }
            val u = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", File(d, "query_${System.currentTimeMillis()}.jpg"))
            camUri = u
            camLauncher.launch(u)
        }
    }
    val onGallery: () -> Unit = { pickLauncher.launch("image/*") }
    // 모델은 수백 MB 를 차지하니 도감을 떠나면 내려놓는다.
    DisposableEffect(Unit) { onDispose { app.appScope.launch { app.fieldGuideVision.release() } } }

    var menuOpen by remember { mutableStateOf(false) }
    val nav = LocalNav.current
    if (info != null) ToolBarActions {
        Box {
            IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.fgs_data)) }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.fgs_data)) },
                    leadingIcon = { Icon(Icons.Default.Storage, null) },
                    // 도감 팩은 외부 데이터에서 받고 지운다. 그 항목을 짚어 연다.
                    onClick = { menuOpen = false; nav(dataRoute(DataKey.FIELD_GUIDE)) },
                )
            }
        }
    }

    val species = all
    val open = remember(all, detailKey) { all?.firstOrNull { it.key == detailKey } }
    val query = photoQuery
    when {
        info == null -> NotInstalled()
        species == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        open != null -> {
            BackHandler { detailKey = null }
            SpeciesDetail(guide, open, toxins?.of(open.cat, open.sci, open.danger, open.group))
        }
        query != null -> {
            BackHandler { photoQuery = null }
            PhotoSearch(query, species, thumbs, guide, onCamera, onGallery) { detailKey = it.key }
        }
        else -> GuideList(species, list, thumbs, guide, onCamera, onGallery) { detailKey = it.key }
    }
}

@Composable
private fun NotInstalled() {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ToolTitle(stringResource(R.string.tool_fieldguide))
        DataMissingCard(stringResource(R.string.fg_desc), DataKey.FIELD_GUIDE)
    }
}

private class GuideListState(val scroll: LazyListState) {
    var query by mutableStateOf("")
    var cat by mutableStateOf<String?>(Cat.MUSHROOM)
    var dangerOnly by mutableStateOf(false)
}

@Composable
private fun rememberGuideListState(): GuideListState {
    var query by rememberSaveable { mutableStateOf("") }
    var cat by rememberSaveable { mutableStateOf<String?>(Cat.MUSHROOM) }
    var dangerOnly by rememberSaveable { mutableStateOf(false) }
    val scroll = rememberLazyListState()
    val st = remember { GuideListState(scroll).also { it.query = query; it.cat = cat; it.dangerOnly = dangerOnly } }
    query = st.query; cat = st.cat; dangerOnly = st.dangerOnly
    return st
}

private fun GuideSpecies.matches(q: String): Boolean =
    ko.contains(q, ignoreCase = true) || sci.contains(q, ignoreCase = true) || note.contains(q, ignoreCase = true) || group.contains(q, ignoreCase = true)

@Composable
private fun GuideList(
    all: List<GuideSpecies>,
    st: GuideListState,
    thumbs: android.util.LruCache<String, ImageBitmap>,
    guide: FieldGuidePackManager,
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    onOpen: (GuideSpecies) -> Unit,
) {
    val q = st.query.trim()
    // 검색어가 있으면 분류를 가리지 않고 찾는다. 찾는 것이 어느 분류에 있는지 모를 때가 많다.
    // 매듭에는 위험도가 없으므로 매듭 분류에서는 "위험한 것만"을 숨기고 적용하지도 않는다.
    val dangerApplies = st.cat != Cat.KNOT || q.isNotEmpty()
    val shown = remember(all, q, st.cat, st.dangerOnly) {
        all.filter { s ->
            (if (q.isNotEmpty()) s.matches(q) else st.cat == null || s.cat == st.cat) &&
                (!st.dangerOnly || !dangerApplies || s.danger in DANGEROUS)
        }
    }
    val counts = remember(all) { all.groupingBy { it.cat }.eachCount() }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ToolTitle(stringResource(R.string.tool_fieldguide))
        OutlinedTextField(
            value = st.query,
            onValueChange = { st.query = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(stringResource(R.string.fgs_search_hint)) },
            trailingIcon = {
                if (st.query.isNotEmpty()) IconButton(onClick = { st.query = "" }) { Icon(Icons.Default.Close, stringResource(R.string.dg_clear)) }
            },
        )
        PhotoButtons(onCamera, onGallery)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GuideCat.entries.forEach { c ->
                val n = counts[c.id] ?: return@forEach
                FilterChip(
                    selected = q.isEmpty() && st.cat == c.id,
                    onClick = { st.cat = c.id; st.query = "" },
                    label = { Text(stringResource(c.label) + " " + n) },
                )
            }
        }
        if (dangerApplies) FilterChip(
            selected = st.dangerOnly,
            onClick = { st.dangerOnly = !st.dangerOnly },
            label = { Text(stringResource(R.string.fgs_danger_only)) },
            leadingIcon = { Icon(Icons.Default.Warning, null, Modifier.size(18.dp), tint = Sos) },
        )
        if (shown.isEmpty()) Text(stringResource(R.string.fgs_none), fontSize = 14.sp)
        else LazyColumn(
            Modifier.weight(1f), state = st.scroll, verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 16.dp),
        ) {
            items(shown, key = { it.key }) { s -> SpeciesCard(s, thumbs, guide) { onOpen(s) } }
        }
    }
}

@Composable
private fun SpeciesCard(s: GuideSpecies, thumbs: android.util.LruCache<String, ImageBitmap>, guide: FieldGuidePackManager, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Thumb(s, thumbs, guide)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(s.ko, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    DangerBadge(s.danger)
                }
                Text(
                    s.sci, fontSize = 13.sp, fontStyle = if (s.cat == Cat.KNOT) FontStyle.Normal else FontStyle.Italic,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (s.note.isNotBlank()) Text(s.note, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private const val THUMB_DP = 64

@Composable
private fun Thumb(s: GuideSpecies, thumbs: android.util.LruCache<String, ImageBitmap>, guide: FieldGuidePackManager) {
    val mod = Modifier.size(THUMB_DP.dp).clip(RoundedCornerShape(8.dp))
    if (s.cat == Cat.KNOT && KnotThumb(s, mod)) return
    if (s.photoCount == 0) {
        Box(mod.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Eco, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val px = with(LocalDensity.current) { THUMB_DP.dp.roundToPx() }
    val bmp by produceState<ImageBitmap?>(thumbs.get(s.key), s.key) {
        if (value != null) return@produceState
        value = guide.photo(s.key, 0)?.let { b -> withContext(Dispatchers.Default) { decode(b, px * 2)?.asImageBitmap() } }?.also { thumbs.put(s.key, it) }
    }
    Box(mod.background(MaterialTheme.colorScheme.surfaceVariant)) {
        bmp?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

@Composable
private fun DangerBadge(danger: String) {
    val look = dangerLook(danger) ?: return
    val c = look.color()
    Text(
        stringResource(look.label), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = c, maxLines = 1,
        modifier = Modifier.background(c.copy(alpha = 0.14f), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

@Composable
private fun SpeciesDetail(guide: FieldGuidePackManager, s: GuideSpecies, tox: ToxinInfo?) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ToolTitle(stringResource(R.string.tool_fieldguide))
        if (s.photoCount > 0) Photos(guide, s)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(s.ko, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f, fill = false))
            DangerBadge(s.danger)
        }
        Text(s.sci, fontSize = 15.sp, fontStyle = if (s.cat == Cat.KNOT) FontStyle.Normal else FontStyle.Italic, color = MaterialTheme.colorScheme.onSurfaceVariant)
        GuideCat.of(s.cat)?.let { c ->
            val parts = listOfNotNull(stringResource(c.label), s.group.takeIf { it.isNotBlank() })
            Text(parts.joinToString(" · "), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (s.note.isNotBlank()) Text(s.note, fontSize = 16.sp)
        if (s.cat == Cat.KNOT) KnotGuide(s)
        if (tox != null) ToxinCard(tox, if (s.danger == Danger.DEADLY || s.danger == Danger.TOXIC) Sos else Amber)
    }
}

/** 독 성분·증상·조치. 성분을 모르면 그 줄은 뺀다. */
@Composable
private fun ToxinCard(t: ToxinInfo, color: Color) {
    Column(
        Modifier.fillMaxWidth().background(color.copy(alpha = 0.10f), RoundedCornerShape(10.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (t.toxin.isNotBlank()) ToxinRow(R.string.fgs_toxin, t.toxin, color)
        if (t.symptoms.isNotBlank()) ToxinRow(R.string.fgs_symptoms, t.symptoms, color)
        if (t.aid.isNotBlank()) ToxinRow(R.string.fgs_first_aid, t.aid, color)
    }
}

@Composable
private fun ToxinRow(@StringRes label: Int, text: String, color: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(label), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = color)
        Text(text, fontSize = 15.sp)
    }
}

@Composable
private fun Photos(guide: FieldGuidePackManager, s: GuideSpecies) {
    val pager = rememberPagerState { s.photoCount }
    var zoom by remember(s.key) { mutableStateOf<ImageBitmap?>(null) }
    val desc = stringResource(R.string.fgs_photo_desc, s.ko)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        HorizontalPager(pager, Modifier.fillMaxWidth(), pageSpacing = 8.dp) { page ->
            val px = with(LocalDensity.current) { 480.dp.roundToPx() }
            val bmp by produceState<ImageBitmap?>(null, s.key, page) {
                value = guide.photo(s.key, page)?.let { b -> withContext(Dispatchers.Default) { decode(b, px)?.asImageBitmap() } }
            }
            Box(
                Modifier.fillMaxWidth().aspectRatio(4f / 3f).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable(enabled = bmp != null) { zoom = bmp },
                contentAlignment = Alignment.Center,
            ) {
                val b = bmp
                if (b == null) CircularProgressIndicator(Modifier.size(28.dp))
                else Image(b, desc, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            }
        }
        if (s.photoCount > 1) Row(Modifier.align(Alignment.CenterHorizontally), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(s.photoCount) { i ->
                val on = pager.currentPage == i
                Box(Modifier.size(8.dp).background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, CircleShape))
            }
        }
    }
    zoom?.let { ZoomDialog(it, desc) { zoom = null } }
}

/** 사진 전체 화면. 두 손가락으로 키우고, 두 번 눌러 되돌린다. */
@Composable
private fun ZoomDialog(bmp: ImageBitmap, desc: String, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        var scale by remember { mutableStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }
        Box(
            Modifier.fillMaxSize().background(Color.Black)
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, z, _ ->
                        scale = (scale * z).coerceIn(1f, 6f)
                        offset = if (scale == 1f) Offset.Zero else offset + pan
                    }
                }
                .pointerInput(Unit) { detectTapGestures(onDoubleTap = { scale = 1f; offset = Offset.Zero }) },
            contentAlignment = Alignment.Center,
        ) {
            Image(
                bmp, desc,
                Modifier.fillMaxWidth().graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y },
                contentScale = ContentScale.Fit,
            )
            IconButton(onClick = onClose, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)) {
                Icon(Icons.Default.Close, stringResource(R.string.common_back), tint = Color.White)
            }
        }
    }
}

/** [maxPx] 가까이로 줄여 읽는다. 사진 한 장이 수백 KB 라 원본 그대로 올리지 않는다. */
private fun decode(b: ByteArray, maxPx: Int): android.graphics.Bitmap? {
    val opts = android.graphics.BitmapFactory.Options()
    opts.inJustDecodeBounds = true
    android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size, opts)
    var sample = 1
    while (maxOf(opts.outWidth, opts.outHeight) / (sample * 2) >= maxPx) sample *= 2
    opts.inJustDecodeBounds = false
    opts.inSampleSize = sample
    return android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size, opts)
}

@Composable
private fun PhotoButtons(onCamera: () -> Unit, onGallery: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onCamera, modifier = Modifier.weight(1f)) {
            Icon(Icons.Default.PhotoCamera, null, Modifier.size(18.dp))
            Text(" " + stringResource(R.string.fgp_camera), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        OutlinedButton(onClick = onGallery, modifier = Modifier.weight(1f)) {
            Icon(Icons.Default.PhotoLibrary, null, Modifier.size(18.dp))
            Text(" " + stringResource(R.string.fgp_gallery), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** 사진 검색 결과. */
private sealed interface PhotoResult {
    data object Working : PhotoResult
    data object NeedModel : PhotoResult
    data object NeedVectors : PhotoResult
    data object Mismatch : PhotoResult
    data object Failed : PhotoResult
    data class Done(val query: ImageBitmap, val hits: List<GuideSpecies>, val millis: Long) : PhotoResult
}

private const val PHOTO_TOP = 5

/**
 * 사진으로 찾기. 사진을 BioCLIP 2 로 벡터로 바꿔 도감 팩의 학명 문장·사진 벡터와 견주고, 닮은 순서대로 [PHOTO_TOP] 종을 보인다.
 * 판정이 아니라 닮은 후보일 뿐이므로 경고를 늘 보이고, 후보에 치명적·독성 종이 있으면 맨 위에 붉은 띠를 띄운다.
 */
@Composable
private fun PhotoSearch(
    uri: Uri,
    all: List<GuideSpecies>,
    thumbs: android.util.LruCache<String, ImageBitmap>,
    guide: FieldGuidePackManager,
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    onOpen: (GuideSpecies) -> Unit,
) {
    val ctx = LocalContext.current
    val vision = LocalApp.current.fieldGuideVision
    val visionInfo by vision.info.collectAsStateWithLifecycle()
    val guideInfo by guide.info.collectAsStateWithLifecycle()
    val byKey = remember(all) { all.associateBy { it.key } }
    val result by produceState<PhotoResult>(PhotoResult.Working, uri, visionInfo, guideInfo) {
        value = PhotoResult.Working
        if (visionInfo == null) { value = PhotoResult.NeedModel; return@produceState }
        val vecs = guide.vectors()
        if (vecs == null) { value = PhotoResult.NeedVectors; return@produceState }
        if (vision.model() != vecs.model) { value = PhotoResult.Mismatch; return@produceState }
        value = try {
            val bmp = withContext(Dispatchers.IO) { decodeUri(ctx, uri, 640) }
            val t0 = System.currentTimeMillis()
            val q = vision.embed(bmp)
            if (q == null) PhotoResult.NeedModel
            else {
                val hits = withContext(Dispatchers.Default) { vecs.search(q, PHOTO_TOP) }.mapNotNull { byKey[it.speciesKey] }
                PhotoResult.Done(bmp.asImageBitmap(), hits, System.currentTimeMillis() - t0)
            }
        } catch (t: Throwable) {
            android.util.Log.w("FieldGuide", "photo search failed", t)
            PhotoResult.Failed
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ToolTitle(stringResource(R.string.fgp_title))
        when (val r = result) {
            PhotoResult.Working -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(24.dp))
                Text(stringResource(R.string.fgp_working))
            }
            PhotoResult.NeedModel -> {
                DataMissingCard(stringResource(R.string.fgp_need_model), DataKey.VISION)
            }
            PhotoResult.NeedVectors -> {
                DataMissingCard(stringResource(R.string.fgp_need_vectors), DataKey.FIELD_GUIDE)
            }
            PhotoResult.Mismatch -> {
                DataMissingCard(stringResource(R.string.fgp_model_mismatch), DataKey.FIELD_GUIDE)
            }
            PhotoResult.Failed -> {
                Text(stringResource(R.string.fgp_failed), fontSize = 15.sp, color = MaterialTheme.colorScheme.error)
                PhotoButtons(onCamera, onGallery)
            }
            is PhotoResult.Done -> {
                if (r.hits.any { it.danger == Danger.DEADLY || it.danger == Danger.TOXIC }) {
                    Row(
                        Modifier.fillMaxWidth().background(Sos, RoundedCornerShape(8.dp)).padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Default.Warning, null, tint = Color.White)
                        Text(stringResource(R.string.fgp_danger_banner), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Image(
                        r.query, stringResource(R.string.fgp_query_desc),
                        Modifier.size(120.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop,
                    )
                    Text("%.1f s".format(r.millis / 1000f), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                PhotoButtons(onCamera, onGallery)
                Text(stringResource(R.string.fgp_results), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                r.hits.forEach { s -> SpeciesCard(s, thumbs, guide) { onOpen(s) } }
            }
        }
    }
}

/** 사진을 짧은 변이 [minSide] 쯤 되게 줄여 읽는다. EXIF 회전은 ImageDecoder 가 맞춰 준다. getPixels 를 쓰니 소프트웨어 비트맵으로. */
private fun decodeUri(ctx: android.content.Context, uri: Uri, minSide: Int): android.graphics.Bitmap =
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { d, info, _ ->
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val short = minOf(info.size.width, info.size.height)
        if (short > minSide) {
            val k = minSide.toFloat() / short
            d.setTargetSize((info.size.width * k).toInt().coerceAtLeast(1), (info.size.height * k).toInt().coerceAtLeast(1))
        }
    }
