package com.magicconch.survival.share

import android.Manifest
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.magicconch.survival.R
import com.magicconch.survival.mesh.QrCodes
import com.magicconch.survival.ui.Amber
import com.magicconch.survival.ui.Button
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.OutlinedButton
import com.magicconch.survival.ui.SectionTitle
import com.magicconch.survival.ui.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private data class Hotspot(val ssid: String, val password: String?)

/** 기기 간 전송 화면의 한 부분: 이 앱이 없는 옆 휴대폰에 앱을 나눠 준다(공유 시트, 같은 Wi-Fi 의 브라우저 다운로드, 이 기기 핫스팟). */
@Composable
fun ShareAppSection() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var apk by remember { mutableStateOf<File?>(null) }
    var preparing by remember { mutableStateOf(false) }
    var server by remember { mutableStateOf<ApkServer?>(null) }
    var addresses by remember { mutableStateOf<List<String>>(emptyList()) }
    var downloads by remember { mutableIntStateOf(0) }
    var reservation by remember { mutableStateOf<WifiManager.LocalOnlyHotspotReservation?>(null) }
    var hotspot by remember { mutableStateOf<Hotspot?>(null) }
    var hotspotBusy by remember { mutableStateOf(false) }
    val copyFailed = stringResource(R.string.sa_copy_failed)
    val serverFailed = stringResource(R.string.sa_server_failed)
    val hotspotFailed = stringResource(R.string.sa_hotspot_failed)
    val pageTitle = stringResource(R.string.sa_page_title)
    val pageBody = stringResource(R.string.sa_page_body)
    val pageButton = stringResource(R.string.sa_page_button)
    val chooserTitle = stringResource(R.string.sa_chooser)

    DisposableEffect(Unit) {
        onDispose {
            server?.stop()
            runCatching { reservation?.close() }
        }
    }

    /** 복사는 수십 MB 라 IO 스레드에서 한 번만 한다. */
    fun withApk(block: (File) -> Unit) {
        apk?.let { block(it); return }
        if (preparing) return
        preparing = true
        scope.launch {
            val f = withContext(Dispatchers.IO) { ApkShare.copy(ctx) }
            preparing = false
            if (f == null) ctx.toast(copyFailed) else { apk = f; block(f) }
        }
    }

    fun startServer() = withApk { f ->
        val sizeMb = String.format(Locale.ROOT, "%.1f", f.length() / 1_048_576.0)
        val s = ApkServer(f, ApkHttp.page(pageTitle, pageBody, pageButton, f.name, sizeMb))
        if (s.start()) { server = s; addresses = ApkShare.localAddresses() } else ctx.toast(serverFailed)
    }

    fun startHotspot() {
        val wm = ctx.applicationContext.getSystemService(WifiManager::class.java) ?: run { ctx.toast(hotspotFailed); return }
        hotspotBusy = true
        try {
            wm.startLocalOnlyHotspot(object : WifiManager.LocalOnlyHotspotCallback() {
                override fun onStarted(res: WifiManager.LocalOnlyHotspotReservation) {
                    hotspotBusy = false
                    reservation = res
                    hotspot = if (Build.VERSION.SDK_INT >= 30) {
                        val c = res.softApConfiguration
                        @Suppress("DEPRECATION")
                        Hotspot(c.ssid.orEmpty().trim('"'), c.passphrase)
                    } else {
                        @Suppress("DEPRECATION")
                        res.wifiConfiguration?.let { Hotspot(it.SSID.orEmpty().trim('"'), it.preSharedKey?.trim('"')) }
                    }
                    if (server == null) startServer()
                }

                override fun onStopped() { hotspot = null; reservation = null; hotspotBusy = false }
                override fun onFailed(reason: Int) { hotspotBusy = false; ctx.toast(hotspotFailed) }
            }, Handler(Looper.getMainLooper()))
        } catch (_: Exception) {
            // 권한 없음, 이미 켜진 일반 핫스팟과 충돌 등.
            hotspotBusy = false
            ctx.toast(hotspotFailed)
        }
    }

    val hotspotPerms = if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)
    else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    val askHotspot = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.all { it }) startHotspot() else ctx.toast(hotspotFailed)
    }

    // 다운로드 횟수와, 핫스팟을 켠 뒤 늦게 생기는 주소를 주기적으로 다시 읽는다.
    LaunchedEffect(server, hotspot) {
        while (server != null) {
            downloads = server?.downloads?.get() ?: 0
            // 네트워크 인터페이스를 훑는 일은 화면 스레드 밖에서 한다.
            addresses = withContext(Dispatchers.IO) { ApkShare.localAddresses() }
            delay(2000)
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(stringResource(R.string.tool_shareapp))
        val s = server
        InfoCard {
            Text(stringResource(R.string.tool_shareapp_sub), fontSize = 13.sp)
            if (ApkShare.isSplit(ctx)) Text(stringResource(R.string.sa_split_warning), color = Amber, fontSize = 13.sp)
            // 공유 시트의 Quick Share·블루투스는 받는 쪽에 이 앱이 없어도 된다.
            Button(onClick = {
                withApk { f -> runCatching { ctx.startActivity(Intent.createChooser(ApkShare.shareIntent(ctx, f), chooserTitle)) }.onFailure { ctx.toast(copyFailed) } }
            }, enabled = !preparing, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(if (preparing) R.string.sa_preparing else R.string.sa_apps_button))
            }
            if (s == null) {
                OutlinedButton(onClick = { startServer() }, enabled = !preparing, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.sa_wifi_title)) }
            }
        }
        if (s != null) {
            val hs = hotspot
            if (hs != null) {
                InfoCard {
                    Text(stringResource(R.string.sa_step1), fontWeight = FontWeight.Bold)
                    QrImage(WifiQr.text(hs.ssid, hs.password))
                    SelectionContainer {
                        Text(stringResource(R.string.sa_wifi_creds, hs.ssid, hs.password ?: "-"), fontFamily = FontFamily.Monospace, fontSize = 14.sp)
                    }
                }
            }
            InfoCard {
                Text(stringResource(if (hs != null) R.string.sa_step2 else R.string.sa_same_wifi), fontWeight = FontWeight.Bold)
                val ip = addresses.firstOrNull()
                if (ip == null) {
                    Text(stringResource(R.string.sa_no_address), color = Amber, fontSize = 13.sp)
                } else {
                    val url = "http://$ip:${s.port}/"
                    QrImage(url)
                    SelectionContainer { Text(url, fontFamily = FontFamily.Monospace, fontSize = 16.sp) }
                    addresses.drop(1).forEach { Text("http://$it:${s.port}/", fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
                }
                Text(stringResource(R.string.sa_downloads, downloads), fontSize = 13.sp)
            }
            if (hs == null) {
                OutlinedButton(onClick = { askHotspot.launch(hotspotPerms) }, enabled = !hotspotBusy, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.sa_hotspot_start))
                }
            }
            OutlinedButton(onClick = {
                s.stop(); server = null
                runCatching { reservation?.close() }; reservation = null; hotspot = null
            }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.sa_stop)) }
            Text(stringResource(R.string.sa_keep_open), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun QrImage(text: String) {
    val bmp = remember(text) { runCatching { QrCodes.encode(text, 512) }.getOrNull() } ?: return
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Image(bmp.asImageBitmap(), text, Modifier.size(220.dp))
    }
}
