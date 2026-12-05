package com.magicconch.survival.ui

import android.Manifest; import android.content.*; import android.content.pm.PackageManager; import android.net.Uri; import android.os.BatteryManager; import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult; import androidx.activity.result.contract.ActivityResultContracts; import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext; import androidx.core.content.ContextCompat; import com.magicconch.survival.SurvivalApp

val LocalApp = staticCompositionLocalOf<SurvivalApp> { error("SurvivalApp not provided") }

class LocGate(val granted: State<Boolean>, val request: () -> Unit)

@Composable
fun rememberLocGate(): LocGate {
    val ctx = LocalContext.current
    val app = LocalApp.current
    val fine = Manifest.permission.ACCESS_FINE_LOCATION
    fun ok() = ContextCompat.checkSelfPermission(ctx, fine) == PackageManager.PERMISSION_GRANTED
    val granted = remember { mutableStateOf(ok()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        granted.value = r[fine] == true || ok()
        if (granted.value) app.location.reapply()
    }
    return remember { LocGate(granted) { launcher.launch(arrayOf(fine, Manifest.permission.ACCESS_COARSE_LOCATION)) } }
}

@Composable
fun TrackLocation(key: String, intervalMs: Long, enabled: Boolean = true) {
    val app = LocalApp.current
    DisposableEffect(key, enabled, intervalMs) {
        if (enabled) app.location.request(key, if (app.prefs.powerSaver) maxOf(intervalMs, 10_000L) else intervalMs)
        onDispose { app.location.release(key) }
    }
}

fun Context.toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
fun Context.copyText(label: String, text: String) =
    (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(label, text)).also { toast("복사했습니다") }
private fun Context.start(i: Intent) = startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
fun Context.shareText(text: String, title: String = "공유") =
    start(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), title))
fun Context.dial(number: String) = start(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")))
fun Context.composeSms(body: String) { runCatching { start(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")).putExtra("sms_body", body)) }.onFailure { shareText(body) } }

fun Context.batteryPercent(): Int = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let {
    val l = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    if (l >= 0) l * 100 / it.getIntExtra(BatteryManager.EXTRA_SCALE, 100) else -1
} ?: -1

fun formatBytes(b: Long): String = when {
    b >= 1_000_000_000 -> "%.2f GB".format(b / 1e9)
    b >= 1_000_000 -> "%.0f MB".format(b / 1e6)
    else -> "$b B"
}
