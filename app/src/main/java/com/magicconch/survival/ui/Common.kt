package com.magicconch.survival.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.magicconch.survival.SurvivalApp

val LocalApp = staticCompositionLocalOf<SurvivalApp> { error("SurvivalApp not provided") }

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
    DisposableEffect(key, enabled, intervalMs) {
        if (enabled) app.location.request(key, if (app.prefs.powerSaver) maxOf(intervalMs, 10_000L) else intervalMs)
        onDispose { app.location.release(key) }
    }
}

fun Context.copyText(label: String, text: String) {
    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(this, "복사했습니다", Toast.LENGTH_SHORT).show()
}

fun Context.shareText(text: String, title: String = "공유") {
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

fun formatBytes(b: Long): String = when {
    b >= 1_000_000_000 -> "%.2f GB".format(b / 1e9)
    b >= 1_000_000 -> "%.0f MB".format(b / 1e6)
    else -> "$b B"
}
