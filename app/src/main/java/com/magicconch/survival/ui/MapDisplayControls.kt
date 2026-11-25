package com.magicconch.survival.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.magicconch.survival.R
import com.magicconch.survival.map.HillsTilesCache
import com.magicconch.survival.map.MapDisplay
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * 지도 표시 설정: 회전 방식, 글자 크기, 어두운 지도, 음영기복(고도 파일).
 * 설정 화면과 지도의 레이어 시트가 같이 쓴다. 바뀐 값은 [onChange] 로 알리고, 저장은 호출한 쪽이 한다.
 * 고도 파일은 지도를 받을 때 지역 단위로 같이 받고, 받기·지우기는 설정의 지도 음영 데이터 화면에서 한다.
 */
@Composable
fun MapDisplayControls(
    display: MapDisplay,
    onChange: (MapDisplay) -> Unit,
) {
    val app = LocalApp.current
    val hills = app.maps.hills
    val busy by HillsTilesCache.busy.collectAsStateWithLifecycle()
    val progress by HillsTilesCache.progress.collectAsStateWithLifecycle()
    val extracting by app.maps.hillsExtracting.collectAsStateWithLifecycle()
    val version by app.maps.hillsVersion.collectAsStateWithLifecycle()
    var textDraft by remember(display.textScale) { mutableStateOf(display.textScale) }

    SettingGroup {
        SettingSegments(
            title = stringResource(R.string.md_rot),
            options = listOf(
                MapDisplay.NORTH to stringResource(R.string.ui_rot_north),
                MapDisplay.FREE to stringResource(R.string.ui_rot_free),
                MapDisplay.HEADING to stringResource(R.string.ui_rot_heading),
            ),
            selected = display.rotation,
            onSelect = { onChange(display.copy(rotation = it)) },
        )
        SettingSlider(
            title = stringResource(R.string.ui_text_size),
            valueText = "×%.1f".format(MapDisplay.snapText(textDraft)),
            value = textDraft,
            range = MapDisplay.MIN_TEXT..MapDisplay.MAX_TEXT,
            steps = 11,
            onChange = { textDraft = it },
            onFinished = { onChange(display.copy(textScale = MapDisplay.snapText(textDraft))) },
        )
        SettingSwitchRow(stringResource(R.string.md_dark), display.dark) { onChange(display.copy(dark = it)) }
        SettingSwitchRow(stringResource(R.string.md_soft), display.soft) { onChange(display.copy(soft = it)) }
        SettingSwitchRow(stringResource(R.string.md_buildings_3d), display.buildings3d) { onChange(display.copy(buildings3d = it)) }

        // version 은 내려받기·삭제 뒤에 개수와 용량을 다시 읽게 한다.
        val files = remember(version) { hills.files() }
        val bytes = remember(version) { hills.totalBytes() }
        SettingSwitchRow(
            stringResource(R.string.md_hills), display.hills,
            value = when {
                !display.hills -> null
                extracting -> stringResource(R.string.md_hills_extracting)
                busy -> stringResource(R.string.md_hills_applying, (progress * 100).toInt().coerceIn(0, 99))
                else -> stringResource(R.string.md_hills_status, files.size, formatBytes(bytes))
            },
        ) { onChange(display.copy(hills = it)) }
    }
}
