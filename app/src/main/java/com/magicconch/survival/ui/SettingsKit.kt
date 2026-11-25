package com.magicconch.survival.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * 설정에 쓰는 요소들. 속성에 맞는 요소를 쓴다.
 * 켜고 끄기 → 스위치, 몇 안 되는 택일 → 세그먼트, 범위 값 → 슬라이더, 하위 화면/긴 목록 → 줄 + 화살표.
 */

/** 소메뉴 묶음: 제목과 둥근 카드. */
@Composable
fun SettingGroup(title: String? = null, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        if (title != null) Text(title, Modifier.padding(start = 6.dp, top = 10.dp, bottom = 6.dp), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary)
        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
            Column { content() }
        }
    }
}

/** 다른 화면이나 창으로 들어가는 줄. [badge] 는 살펴볼 것이 있다는 넛지 점이다. */
@Composable
fun SettingNavRow(title: String, value: String? = null, icon: ImageVector? = null, badge: Boolean = false, chevron: Boolean = true, tag: String? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) Icon(icon, null, Modifier.padding(end = 14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(title, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (tag != null) SettingTag(tag)
        if (badge) Box(Modifier.padding(start = 8.dp).size(8.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
        Box(Modifier.weight(1f))
        if (value != null) Text(value, Modifier.padding(start = 12.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (chevron) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 제목 옆에 붙는 작은 꼬리표(예: 베타). */
@Composable
fun SettingTag(text: String) {
    Text(
        text,
        Modifier.padding(start = 8.dp).background(MaterialTheme.colorScheme.tertiary, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
        fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onTertiary, maxLines = 1,
    )
}

/** 켜고 끄는 줄. 줄 어디를 눌러도 바뀐다. */
@Composable
fun SettingSwitchRow(title: String, checked: Boolean, value: String? = null, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontSize = 15.sp)
            if (value != null) Text(value, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/** 몇 안 되는 선택지 중 하나를 고르는 줄. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> SettingSegments(title: String, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, fontSize = 15.sp)
        // 완전 검정·단색 화면은 채움색이 검정이라 고른 칸이 보이지 않으므로 글자색을 옅게 깔아 드러낸다.
        val cs = MaterialTheme.colorScheme
        val colors = if (cs.secondaryContainer == androidx.compose.ui.graphics.Color.Black) SegmentedButtonDefaults.colors(
            activeContainerColor = cs.primary.copy(alpha = 0.3f), activeContentColor = cs.primary, activeBorderColor = cs.primary,
        ) else SegmentedButtonDefaults.colors()
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            options.forEachIndexed { i, (k, label) ->
                SegmentedButton(
                    selected = k == selected,
                    colors = colors,
                    onClick = { onSelect(k) },
                    shape = SegmentedButtonDefaults.itemShape(i, options.size),
                    label = { Text(label, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    icon = {},
                )
            }
        }
    }
}

/** 범위 안의 값을 고르는 줄. 오른쪽 위에 지금 값을 보여 준다. */
@Composable
fun SettingSlider(
    title: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    onChange: (Float) -> Unit,
    onFinished: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), fontSize = 15.sp)
            Text(valueText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range, steps = steps, onValueChangeFinished = onFinished)
    }
}
