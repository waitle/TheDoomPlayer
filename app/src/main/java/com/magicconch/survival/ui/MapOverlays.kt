package com.magicconch.survival.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandIn
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import com.magicconch.survival.R
import kotlinx.coroutines.delay

/**
 * 지도 위에 뜨는 조작부의 바탕색. 지도 색이 밝아도 어두워도 글자가 읽히도록 불투명하게 둔다.
 * 글자·아이콘은 테마의 onSurface 를 쓰므로 바탕도 테마를 따라야 한다(밝은 화면에서 어두운 바탕이면 글자가 묻힌다).
 */
val MapChrome: Color get() = if (AppLook.light) Color(0xFFFAFBF8) else Color(0xFF161D18)

/** 구조 신호(SOS) 정보 카드의 바탕. */
val MapSosChrome: Color get() = if (AppLook.light) Color(0xFFFFE4E1) else Color(0xF54A1A1A)

/** 지도 조작부 위 색 견본의 테두리. 바탕과 반대 밝기로 둔다. */
val MapSwatchEdge: Color get() = if (AppLook.light) Color(0xFF3A443D) else Color.White

/** 좌표는 RTL 언어에서도 숫자와 방위 순서가 뒤섞이지 않게 왼쪽에서 오른쪽으로 쓴다. */
@Composable
fun coordTextStyle() = androidx.compose.material3.LocalTextStyle.current.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Ltr)

private val ChromeShadow = 4.dp

/** 지도 위 동그란 버튼. */
@Composable
fun MapRoundButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    active: Boolean = false,
    rotation: (() -> Float)? = null,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.size(size),
        shape = CircleShape,
        color = if (active) MaterialTheme.colorScheme.primary else MapChrome,
        contentColor = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        shadowElevation = ChromeShadow,
    ) {
        // 지도가 돌 때마다 다시 구성하지 않고 그릴 때만 각도를 읽는다. 돌지 않는 버튼에는 레이어를 만들지 않는다.
        Box(contentAlignment = Alignment.Center) { Icon(icon, description, if (rotation != null) Modifier.graphicsLayer { rotationZ = rotation() } else Modifier) }
    }
}

/** 확대·축소를 한 덩어리로 묶은 세로 버튼. */
@Composable
fun MapZoomControl(onIn: () -> Unit, onOut: () -> Unit) {
    Surface(shape = RoundedCornerShape(22.dp), color = MapChrome, contentColor = MaterialTheme.colorScheme.onSurface, shadowElevation = ChromeShadow) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            IconButton(onClick = onIn, modifier = Modifier.size(44.dp)) { Icon(Icons.Default.Add, stringResource(R.string.mp_zoom_in)) }
            HorizontalDivider(Modifier.width(24.dp), color = MaterialTheme.colorScheme.outlineVariant)
            IconButton(onClick = onOut, modifier = Modifier.size(44.dp)) { Icon(Icons.Default.Remove, stringResource(R.string.mp_zoom_out)) }
        }
    }
}

/** 지도 맨 위 검색창 모양의 버튼. 눌러야 실제 입력 화면이 열린다. */
@Composable
fun MapSearchPill(text: String?, onOpen: () -> Unit, onClear: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onOpen,
        modifier = modifier.fillMaxWidth().height(48.dp),
        shape = RoundedCornerShape(24.dp),
        color = MapChrome,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = ChromeShadow,
    ) {
        Row(Modifier.padding(start = 14.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                text ?: stringResource(R.string.lg_search),
                Modifier.weight(1f).padding(horizontal = 10.dp),
                fontSize = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (text == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
            if (text != null) IconButton(onClick = onClear) { Icon(Icons.Default.Close, stringResource(R.string.lg_clear)) }
        }
    }
}

/** 하단 도크 한 칸. */
class MapDockItem(val icon: ImageVector, val label: String, val tint: Color = Color.Unspecified, val onClick: () -> Unit)

/** 현장에서 바로 눌러야 하는 동작만 모은 하단 도크. 나머지는 '더 보기' 시트로 뺀다. */
@Composable
fun MapDock(items: List<MapDockItem>) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = MapChrome, contentColor = MaterialTheme.colorScheme.onSurface, shadowElevation = ChromeShadow) {
        Row(Modifier.padding(horizontal = 4.dp, vertical = 2.dp)) {
            items.forEach { it ->
                Column(
                    Modifier.weight(1f).clickable(onClick = it.onClick).padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val c = if (it.tint == Color.Unspecified) MaterialTheme.colorScheme.onSurface else it.tint
                    Icon(it.icon, null, tint = c, modifier = Modifier.size(22.dp))
                    Text(it.label, fontSize = 11.sp, color = c, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 2.dp, start = 2.dp, end = 2.dp))
                }
            }
        }
    }
}

/** 선택한 지점·장소·비콘의 정보 카드. 도크 자리에 나타난다. */
@Composable
fun MapInfoCard(
    title: String,
    onClose: () -> Unit,
    container: Color = MapChrome,
    closeDescription: String = stringResource(R.string.mp_close),
    /** 이름을 바꿀 수 있는 항목이면 지금 이름. 제목을 누르면 그 자리에서 고쳐 쓴다. */
    name: String? = null,
    onRename: ((String) -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = container, contentColor = MaterialTheme.colorScheme.onSurface, shadowElevation = ChromeShadow) {
        Column(Modifier.padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // 다른 항목을 고르면 고치던 이름은 버린다.
            var editing by remember(name, onRename != null) { mutableStateOf(false) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (editing && name != null && onRename != null) {
                    var text by remember(name) { mutableStateOf(TextFieldValue(name, TextRange(0, name.length))) }
                    val focus = remember { FocusRequester() }
                    val commit = { editing = false; if (text.text.isNotBlank() && text.text.trim() != name) onRename(text.text.trim()) }
                    OutlinedTextField(
                        value = text, onValueChange = { if (it.text.length <= 40) text = it },
                        modifier = Modifier.weight(1f).focusRequester(focus),
                        singleLine = true, textStyle = LocalTextStyle.current.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { commit() }),
                    )
                    LaunchedEffect(Unit) { focus.requestFocus() }
                    IconButton(onClick = commit, enabled = text.text.isNotBlank()) { Icon(Icons.Default.Check, stringResource(R.string.mp_save)) }
                    IconButton(onClick = { editing = false }) { Icon(Icons.Default.Close, stringResource(R.string.common_cancel)) }
                } else {
                    val editable = name != null && onRename != null
                    Row(
                        Modifier.weight(1f).then(if (editable) Modifier.clickable { editing = true } else Modifier),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(title, Modifier.weight(1f, fill = false), fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (editable) Icon(
                            Icons.Default.Edit, stringResource(R.string.ms_rename),
                            Modifier.padding(start = 6.dp).size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = onClose) { Icon(Icons.Default.Close, closeDescription) }
                }
            }
            content()
        }
    }
}

/** 정보 카드의 동작 버튼 줄. */
@Composable
fun MapActionRow(content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { content() }
}

@Composable
fun MapAction(icon: ImageVector, label: String, onClick: () -> Unit, tint: Color = Color.Unspecified) {
    AssistChip(
        onClick = onClick,
        label = { Text(label, color = if (tint == Color.Unspecified) MaterialTheme.colorScheme.onSurface else tint) },
        leadingIcon = { Icon(icon, null, Modifier.size(AssistChipDefaults.IconSize), tint = if (tint == Color.Unspecified) MaterialTheme.colorScheme.onSurface else tint) },
    )
}

/** 지도 왼쪽 아래의 작은 상태 알약(좌표, GPS 찾는 중, 기록 중 …). */
@Composable
fun MapStatusPill(onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val body: @Composable () -> Unit = { Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) { content() } }
    val shape = RoundedCornerShape(14.dp)
    if (onClick != null) Surface(onClick = onClick, shape = shape, color = MapChrome, contentColor = MaterialTheme.colorScheme.onSurface, shadowElevation = ChromeShadow) { body() }
    else Surface(shape = shape, color = MapChrome, contentColor = MaterialTheme.colorScheme.onSurface, shadowElevation = ChromeShadow) { body() }
}

/**
 * 처음 쓸 때 한 번만 뜨는 넛지. 몇 초 뒤 저절로 사라지거나 누르면 닫히고, 다시 뜨지 않는다.
 * [show] 가 참이 되는 순간에 본 것으로 기록한다.
 */
@Composable
fun OnceNudge(key: String, text: String, show: Boolean = true) {
    val prefs = LocalApp.current.prefs
    var visible by remember(key) { mutableStateOf(false) }
    LaunchedEffect(key, show) {
        if (show && prefs.markNudgeSeen(key)) {
            visible = true
            delay(NUDGE_MS)
            visible = false
        } else if (!show) visible = false
    }
    // 절전 중이거나 휴대폰에서 애니메이션을 꺼 두었으면 펼쳐지는 움직임 없이 바로 보이고 사라진다.
    val reduce = LocalReduceMotion.current
    AnimatedVisibility(
        visible,
        enter = if (reduce) EnterTransition.None else fadeIn() + expandIn(),
        exit = if (reduce) ExitTransition.None else shrinkOut() + fadeOut(),
    ) {
        Surface(
            onClick = { visible = false },
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            shadowElevation = ChromeShadow,
        ) {
            Text(text, Modifier.padding(horizontal = 14.dp, vertical = 8.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

private const val NUDGE_MS = 6_000L

/** 더 보기 시트의 항목 한 줄. */
class MapSheetItem(val icon: ImageVector, val label: String, val value: String? = null, val chevron: Boolean = false, val onClick: () -> Unit)

/** 지도에서 바로 볼 필요가 없는 기능을 성격별로 묶은 시트. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapMoreSheet(groups: List<Pair<String, List<MapSheetItem>>>, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 12.dp)) {
            groups.forEach { (title, items) ->
                SectionTitle(title, Modifier.padding(horizontal = 20.dp))
                items.forEach { item ->
                    Row(
                        Modifier.fillMaxWidth().clickable(onClick = item.onClick).padding(horizontal = 20.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(item.icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(item.label, Modifier.weight(1f).padding(start = 16.dp), fontSize = 15.sp)
                        item.value?.let { Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        if (item.chevron) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
