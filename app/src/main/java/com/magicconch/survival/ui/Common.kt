package com.magicconch.survival.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.SurvivalApp
import com.magicconch.survival.power.PowerPolicy

val LocalApp = staticCompositionLocalOf<SurvivalApp> { error("SurvivalApp not provided") }

/** 앱 안의 다른 화면으로 가는 길("settings/data/fieldguide" 등). 길을 따로 받지 않는 도구 화면이 쓴다. */
val LocalNav = staticCompositionLocalOf<(String) -> Unit> { {} }

class LocGate(val granted: State<Boolean>, val request: () -> Unit)

/** 위치 권한 상태와 요청 함수를 묶어 돌려준다. 승인되면 위치 요청을 즉시 다시 적용한다. */
@Composable
fun rememberLocGate(): LocGate {
    val ctx = LocalContext.current
    val app = LocalApp.current
    val granted = remember {
        mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        granted.value = r[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (granted.value) app.location.reapply()
    }
    return remember {
        LocGate(granted) {
            launcher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
    }
}

/** 화면이 보이는 동안만 GPS 갱신을 요청한다. */
@Composable
fun TrackLocation(key: String, intervalMs: Long, enabled: Boolean = true) {
    val app = LocalApp.current
    // 절전이 켜지거나 꺼지면 요청 주기를 바로 다시 적용한다.
    val saver by app.power.active.collectAsStateWithLifecycle()
    // 앱을 띄운 채 화면을 꺼도 GPS가 계속 돌지 않도록 화면 수명에 맞춘다.
    LifecycleStartEffect(key, enabled, intervalMs, saver) {
        if (enabled) app.location.request(key, PowerPolicy.locationIntervalMs(intervalMs, saver))
        onStopOrDispose { app.location.release(key) }
    }
}

/**
 * CAMERA를 선언한 앱은 기본 카메라 앱을 부르는 데도 그 권한이 필요하다. 없으면 SecurityException으로 죽는다.
 * 돌려주는 함수에 촬영 동작을 넘기면 권한을 확인한 뒤 실행한다.
 */
@Composable
fun rememberCameraGate(): (() -> Unit) -> Unit {
    val ctx = LocalContext.current
    val denied = stringResource(R.string.camera_permission_denied)
    val pending = remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val action = pending.value
        pending.value = null
        if (ok) action?.invoke() else ctx.toast(denied)
    }
    return remember {
        { action ->
            if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                action()
            } else {
                pending.value = action
                launcher.launch(Manifest.permission.CAMERA)
            }
        }
    }
}

fun Context.copyText(label: String, text: String) {
    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(this, getString(R.string.hm_copied), Toast.LENGTH_SHORT).show()
}

fun Context.shareText(text: String, title: String = getString(R.string.hm_share)) {
    val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    startActivity(Intent.createChooser(i, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** 전화 앱의 다이얼 화면만 연다. 실제 발신은 사용자가 직접 누른다. */
fun Context.dial(number: String) {
    startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** 문자 앱에 본문을 채워 연다. 전송은 사용자가 직접 한다. */
fun Context.composeSms(body: String, to: String = "") {
    val i = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$to")).putExtra("sms_body", body).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { startActivity(i) }.onFailure { shareText(body) }
}

fun Context.toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

/** 화면을 보지 않고도 동작이 먹혔는지 알 수 있게 하는 짧은 진동. */
fun Context.tick(ms: Long = 40) {
    runCatching {
        getSystemService(android.os.Vibrator::class.java)
            ?.vibrate(android.os.VibrationEffect.createOneShot(ms, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
    }
}

/**
 * 볼륨 내림 키를 화면이 가로채 쓰게 한다(무전 송신, 구조 신호). 젖은 손이나 장갑으로 화면을 누르기 어려울 때를 위한 것이다.
 * 볼륨 올림 키는 건드리지 않아 소리는 언제든 키울 수 있다.
 */
object HardKeys {
    /** 눌림(true)·뗌(false)을 받는다. 처리했으면 true 를 돌려준다. */
    var volumeDown: ((Boolean) -> Boolean)? = null
}

@Composable
fun VolumeDownKey(enabled: Boolean = true, onKey: (down: Boolean) -> Unit) {
    val current = rememberUpdatedState(onKey)
    DisposableEffect(enabled) {
        var held = false
        val handler: (Boolean) -> Boolean = { down -> held = down; current.value(down); true }
        if (enabled) HardKeys.volumeDown = handler
        onDispose {
            if (HardKeys.volumeDown === handler) HardKeys.volumeDown = null
            // 키를 누른 채 화면을 떠나면 뗌 신호를 받지 못한다. 송신이 켜진 채 남지 않게 여기서 뗀 것으로 친다.
            if (held) current.value(false)
        }
    }
}

/** 뒤로 버튼과 제목이 있는 화면 머리. */
@Composable
fun BackHeader(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) }
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
    }
}

/** [ToolFrame] 제목 줄의 내용. 안쪽 화면이 [ToolTitle]·[ToolBarActions] 로 채운다. */
class ToolBarState {
    var title by mutableStateOf("")
    var actions by mutableStateOf<(@Composable RowScope.() -> Unit)?>(null)
}

val LocalToolBar = staticCompositionLocalOf<ToolBarState?> { null }

/** 도구 화면 제목. [ToolFrame] 안이면 뒤로 버튼 옆 제목 줄에 올리고, 밖이면 그 자리에 크게 그린다. */
@Composable
fun ToolTitle(text: String) {
    val bar = LocalToolBar.current
    if (bar == null) Text(text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    else SideEffect { bar.title = text }
}

/** [ToolFrame] 제목 줄 오른쪽 끝에 둘 버튼. 화면이 사라지면 같이 빠진다. */
@Composable
fun ToolBarActions(content: @Composable RowScope.() -> Unit) {
    val bar = LocalToolBar.current ?: return
    val latest = rememberUpdatedState(content)
    DisposableEffect(bar) {
        bar.actions = { latest.value(this) }
        onDispose { bar.actions = null }
    }
}

/**
 * 머리가 따로 없는 도구 화면에 뒤로 버튼·제목 줄을 얹는다. 하단 탭이 숨겨진 화면에서 시스템 뒤로가기만 남지 않게 한다.
 * 제목과 오른쪽 버튼은 안쪽 화면이 [ToolTitle]·[ToolBarActions] 로 알려 준다.
 * 뒤로 버튼은 시스템 뒤로가기와 같게 동작한다. 안쪽 화면이 BackHandler 로 상세·검색 결과 같은 한 겹을 닫게 해 두었으면
 * 그것부터 닫고, 그런 것이 없을 때만 [onBack] 으로 도구 화면을 나간다.
 */
@Composable
fun ToolFrame(onBack: () -> Unit, wide: Boolean = false, content: @Composable () -> Unit) {
    val bar = remember { ToolBarState() }
    val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 4.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { if (dispatcher?.hasEnabledCallbacks() == true) dispatcher.onBackPressed() else onBack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back))
            }
            Text(bar.title, Modifier.weight(1f).padding(start = 4.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            bar.actions?.invoke(this)
        }
        // 태블릿에서는 한 단짜리 도구 화면이 화면 끝까지 늘어지지 않게 읽기 좋은 폭으로 가운데에 둔다.
        CompositionLocalProvider(LocalToolBar provides bar) {
            Box(Modifier.weight(1f).fillMaxWidth()) { if (wide) content() else ReadableWidth(content) }
        }
    }
}

fun formatBytes(b: Long): String = when {
    b >= 1_000_000_000 -> "%.2f GB".format(b / 1e9)
    b >= 1_000_000 -> "%.0f MB".format(b / 1e6)
    b >= 1_000 -> "%.0f KB".format(b / 1e3)
    else -> "$b B"
}
