package com.magicconch.survival.ui

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.SurvivalApp

/**
 * 절전 모드가 켜지는 순간 블루투스 송신 세기가 줄어든다고 알린다. 직접 켰든, 배터리 부족·재난 모드로 자동 켜졌든 같다.
 * 앱을 열 때 이미 켜져 있던 경우는 알리지 않는다. 화면을 보지 않는 사이 켜졌다면 돌아왔을 때 한 번 알린다.
 * 배터리가 기준 근처에서 충전기를 꽂았다 뺄 때마다 뜨지 않게, 한 번 보여 준 뒤 30분은 다시 띄우지 않는다.
 */
@Composable
fun SaverWarning(app: SurvivalApp) {
    val active by app.power.active.collectAsStateWithLifecycle()
    var last by rememberSaveable { mutableStateOf(active) }
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(active) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (active && !last && (lastShownAt == 0L || now - lastShownAt > QUIET_MS)) {
            show = true
            lastShownAt = now
        }
        if (!active) show = false
        last = active
    }
    if (!show) return
    AlertDialog(
        onDismissRequest = { show = false },
        confirmButton = { TextButton(onClick = { show = false }) { Text(stringResource(R.string.common_ok)) } },
        title = { Text(stringResource(R.string.saver_warn_title)) },
        text = { Text(stringResource(R.string.saver_warn_body)) },
    )
}

/** 프로세스가 사는 동안 마지막으로 경고를 띄운 시각(부팅 후 경과). */
private var lastShownAt = 0L
private const val QUIET_MS = 30 * 60_000L
