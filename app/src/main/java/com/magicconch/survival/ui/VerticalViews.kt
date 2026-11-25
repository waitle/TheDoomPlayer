package com.magicconch.survival.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.location.TrackPoint
import com.magicconch.survival.location.TrackService
import com.magicconch.survival.location.VerticalStats
import com.magicconch.survival.location.VerticalText
import kotlin.math.roundToInt

/** 지도의 '기록 중' 알약에 붙는 한 줄. 올라가는지 내려가는지와 지면 기준 높이. 기압계가 없으면 아무것도 그리지 않는다. */
@Composable
fun RecordingVerticalLine() {
    val v by LocalApp.current.tracks.vertical.collectAsStateWithLifecycle()
    val s = v ?: return
    Text(
        VerticalText.arrow(s.move) + VerticalText.height(LocalResources.current, s),
        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** 경로 정보 카드에 붙는 오르내림 요약과 높이 그래프. 기압을 함께 적은 경로에서만 보인다. */
@Composable
fun RouteVerticalInfo(track: List<TrackPoint>) {
    val p = remember(track) { VerticalStats.of(track) } ?: return
    val res = LocalResources.current
    Text(stringResource(R.string.vt_route_updown, p.ascent.roundToInt(), p.descent.roundToInt()), fontSize = 13.sp)
    val lo = p.lowest
    val hi = p.highest
    if (lo != null && hi != null) {
        Text(
            stringResource(R.string.vt_route_range, VerticalText.height(res, lo, true), VerticalText.height(res, hi, true)),
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    val hs = p.heights
    val low = hs.min()
    val span = (hs.max() - low).coerceAtLeast(3f)
    val line = MaterialTheme.colorScheme.primary
    val base = MaterialTheme.colorScheme.outlineVariant
    Canvas(Modifier.fillMaxWidth().height(36.dp)) {
        // 기록을 시작한 높이를 점선 대신 옅은 가로줄로 깐다.
        val y0 = size.height * (1f - (0f - low) / span)
        if (y0 in 0f..size.height) drawLine(base, Offset(0f, y0), Offset(size.width, y0), strokeWidth = 2f)
        val path = Path()
        hs.forEachIndexed { i, h ->
            val x = size.width * i / (hs.size - 1)
            val y = size.height * (1f - (h - low) / span)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, line, style = Stroke(width = 4f))
    }
}

/**
 * 기압계 화면의 오르내림 카드. 경로를 기록하는 동안 지금 높이와 움직임을 보여 주고, 서 있는 곳을 지면으로 맞출 수 있다.
 * 기록 중이 아니면 여기서 바로 기록을 켤 수 있다. [canRecord] 는 위치 권한이 있는지.
 */
@Composable
fun VerticalCard(canRecord: Boolean) {
    val ctx = LocalContext.current
    val app = LocalApp.current
    val res = LocalResources.current
    val recording by app.tracks.recording.collectAsStateWithLifecycle()
    val v by app.tracks.vertical.collectAsStateWithLifecycle()
    InfoCard {
        Text(stringResource(R.string.vt_title), fontWeight = FontWeight.Bold)
        val s = v
        when {
            !recording -> {
                Text(stringResource(R.string.vt_off_hint), fontSize = 13.sp)
                Button(onClick = { TrackService.start(ctx) }, enabled = canRecord, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.vt_start))
                }
            }
            s == null -> Text(stringResource(R.string.tl_alt_measuring), fontSize = 13.sp)
            else -> {
                Text(VerticalText.height(res, s), fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = Amber)
                Text(VerticalText.arrow(s.move) + VerticalText.move(res, s), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { app.tracks.setGroundHere(); ctx.toast(res.getString(R.string.vt_ground_set)) }) {
                        Text(stringResource(R.string.vt_set_ground))
                    }
                }
                Text(stringResource(R.string.vt_hint), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
