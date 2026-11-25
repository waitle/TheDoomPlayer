package com.magicconch.survival.tools

import android.content.res.Resources
import androidx.annotation.ArrayRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.magicconch.survival.R
import com.magicconch.survival.kb.guide.FieldGuideFormat.Cat
import com.magicconch.survival.kb.guide.GuideSpecies

/** 매듭 이름·쓰임새·단계. 도감 팩에는 한국어 이름과 쓰임새만 있어, 앱 문자열로 바꿔 보인다. */
internal class KnotText(@StringRes val name: Int, @StringRes val use: Int, @ArrayRes val steps: Int)

internal val KNOT_TEXT: Map<String, KnotText> = mapOf(
    "overhand" to KnotText(R.string.knot_overhand_name, R.string.knot_overhand_use, R.array.knot_overhand_steps),
    "figure-eight" to KnotText(R.string.knot_figure_eight_name, R.string.knot_figure_eight_use, R.array.knot_figure_eight_steps),
    "figure-eight-loop" to KnotText(R.string.knot_figure_eight_loop_name, R.string.knot_figure_eight_loop_use, R.array.knot_figure_eight_loop_steps),
    "bowline" to KnotText(R.string.knot_bowline_name, R.string.knot_bowline_use, R.array.knot_bowline_steps),
    "alpine-butterfly" to KnotText(R.string.knot_alpine_butterfly_name, R.string.knot_alpine_butterfly_use, R.array.knot_alpine_butterfly_steps),
    "reef" to KnotText(R.string.knot_reef_name, R.string.knot_reef_use, R.array.knot_reef_steps),
    "sheet-bend" to KnotText(R.string.knot_sheet_bend_name, R.string.knot_sheet_bend_use, R.array.knot_sheet_bend_steps),
    "double-fisherman" to KnotText(R.string.knot_double_fisherman_name, R.string.knot_double_fisherman_use, R.array.knot_double_fisherman_steps),
    "clove-hitch" to KnotText(R.string.knot_clove_hitch_name, R.string.knot_clove_hitch_use, R.array.knot_clove_hitch_steps),
    "two-half-hitches" to KnotText(R.string.knot_two_half_hitches_name, R.string.knot_two_half_hitches_use, R.array.knot_two_half_hitches_steps),
    "taut-line" to KnotText(R.string.knot_taut_line_name, R.string.knot_taut_line_use, R.array.knot_taut_line_steps),
    "truckers-hitch" to KnotText(R.string.knot_truckers_hitch_name, R.string.knot_truckers_hitch_use, R.array.knot_truckers_hitch_steps),
    "timber-hitch" to KnotText(R.string.knot_timber_hitch_name, R.string.knot_timber_hitch_use, R.array.knot_timber_hitch_steps),
    "prusik" to KnotText(R.string.knot_prusik_name, R.string.knot_prusik_use, R.array.knot_prusik_steps),
    "square-lashing" to KnotText(R.string.knot_square_lashing_name, R.string.knot_square_lashing_use, R.array.knot_square_lashing_steps),
    "tripod-lashing" to KnotText(R.string.knot_tripod_lashing_name, R.string.knot_tripod_lashing_use, R.array.knot_tripod_lashing_steps),
)

/** 팩의 키 "knot/bowline" → "bowline". */
internal fun knotId(s: GuideSpecies): String = s.key.substringAfter('/')

/** 매듭이면 이름·쓰임새를 지금 언어로 바꾼다. 영어 이름(sci)은 그대로 둔다. */
internal fun localizeKnot(res: Resources, s: GuideSpecies): GuideSpecies {
    if (s.cat != Cat.KNOT) return s
    val t = KNOT_TEXT[knotId(s)] ?: return s
    return s.copy(ko = res.getString(t.name), note = res.getString(t.use))
}

/** 목록의 작은 그림. 그림이 없는 매듭이면 false. */
@Composable
internal fun KnotThumb(s: GuideSpecies, modifier: Modifier): Boolean {
    val shape = KNOT_SHAPES[knotId(s)] ?: return false
    KnotPicture(shape, null, modifier)
    return true
}

/** 매듭 상세: 그림과 번호 단계. 단계를 누르면 그 단계까지의 그림을 보인다. */
@Composable
internal fun KnotGuide(s: GuideSpecies) {
    val shape = KNOT_SHAPES[knotId(s)] ?: return
    val text = KNOT_TEXT[knotId(s)]
    val steps = text?.let { stringArrayResource(it.steps).toList() }.orEmpty()
    var sel by remember(s.key) { mutableIntStateOf(-1) }
    val reveal = if (sel in shape.steps.indices) shape.steps[sel] else null

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        KnotPicture(
            shape, reveal,
            Modifier.fillMaxWidth().aspectRatio(100f / shape.height).clip(RoundedCornerShape(10.dp)),
            stringResource(R.string.knot_picture, s.ko),
        )
        if (steps.isEmpty()) return@Column
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = sel < 0, onClick = { sel = -1 }, label = { Text(stringResource(R.string.knot_all)) })
            steps.indices.forEach { i ->
                FilterChip(selected = sel == i, onClick = { sel = i }, label = { Text("${i + 1}") })
            }
        }
        Text(stringResource(R.string.knot_how), fontSize = 17.sp, fontWeight = FontWeight.Bold)
        steps.forEachIndexed { i, step ->
            val on = sel == i
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                    .background(if (on) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                    .clickable { sel = if (on) -1 else i }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Box(
                    Modifier.size(26.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center,
                ) { Text("${i + 1}", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimary) }
                Text(step, fontSize = 16.sp, modifier = Modifier.weight(1f))
            }
        }
    }
}
