package com.magicconch.survival.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.magicconch.survival.ui.AlertDialog
import com.magicconch.survival.ui.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.magicconch.survival.appearance.AlertPrompt
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.appearance.DisasterState
import com.magicconch.survival.kb.DisasterGuides

@Composable
private fun disasterTypeLabel(id: String): String {
    val g = DisasterGuides.byId(id) ?: return stringResource(R.string.dm_pick_other)
    return g.emoji + " " + stringResource(g.titleRes)
}

@Composable
fun DisasterModeRow(showType: Boolean = true) {
    val app = LocalApp.current
    val state = app.disasterState
    val active by app.disasterMode.active.collectAsStateWithLifecycle()
    val type by state.type.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val failure = stringResource(R.string.dm_failed)
    Column {
        SettingSwitchRow(
            title = stringResource(R.string.dm_title),
            checked = active,
        ) { enabled ->
            if (!(if (enabled) state.activate() else state.deactivate())) ctx.toast(failure)
        }
        if (active && showType) {
            val label = type?.let { stringResource(R.string.dm_current, disasterTypeLabel(it)) } ?: stringResource(R.string.dm_pick_title)
            OutlinedButton(
                onClick = { state.askAgain() },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            ) { Text(label) }
        }
    }
}

/**
 * 재난문자가 오면 재난 모드를 켤지 알림으로 묻는 설정. 알림 접근 권한이 있어야 문자를 볼 수 있고,
 * 묻는 알림을 띄우려면 Android 13 이상에서 알림 권한도 있어야 한다.
 */
@Composable
fun AlertPromptRow() {
    val app = LocalApp.current
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(app.prefs.alertPrompt) }
    var granted by remember { mutableStateOf(AlertPrompt.listenerGranted(ctx)) }
    var notifOk by remember { mutableStateOf(notificationsAllowed(ctx)) }
    LifecycleResumeEffect(Unit) {
        granted = AlertPrompt.listenerGranted(ctx)
        notifOk = notificationsAllowed(ctx)
        onPauseOrDispose {}
    }
    fun openAccess() {
        runCatching { ctx.startActivity(AlertPrompt.accessSettingsIntent(ctx)) }
            .onFailure { runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } }
    }
    // 알림 권한을 받은 뒤 알림 접근이 아직 없으면 이어서 설정을 연다.
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notifOk = it
        if (it && !granted) openAccess()
    }
    val value = when {
        !on -> stringResource(R.string.dm_alert_set_desc)
        !granted -> stringResource(R.string.dm_alert_set_need_access)
        !notifOk -> stringResource(R.string.dm_alert_set_need_notif)
        else -> stringResource(R.string.dm_alert_set_ready)
    }
    SettingSwitchRow(stringResource(R.string.dm_alert_set_title), on, value = value) { enabled ->
        on = enabled
        app.prefs.alertPrompt = enabled
        AlertPrompt.syncListener(ctx, enabled)
        if (!enabled) return@SettingSwitchRow
        if (!notifOk && android.os.Build.VERSION.SDK_INT >= 33) notifLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        else if (!granted) openAccess()
    }
    if (on && (!granted || !notifOk)) {
        OutlinedButton(
            onClick = {
                if (!granted) openAccess()
                else if (android.os.Build.VERSION.SDK_INT >= 33) notifLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        ) { Text(stringResource(if (!granted) R.string.dm_alert_set_grant else R.string.dm_alert_set_grant_notif)) }
    }
}

private fun notificationsAllowed(ctx: android.content.Context): Boolean =
    android.os.Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED

/** 재난 모드를 켰을 때 어떤 재난인지 고르게 하는 창. 앱 어디에서 켜도 같은 창이 뜬다. */
@Composable
fun DisasterTypeDialog() {
    val state = LocalApp.current.disasterState
    val ask by state.askType.collectAsStateWithLifecycle()
    val current by state.type.collectAsStateWithLifecycle()
    if (!ask) return
    AlertDialog(
        onDismissRequest = { state.dismissAsk() },
        title = { Text(stringResource(R.string.dm_pick_title)) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.dm_pick_body), fontSize = 13.sp)
                (DisasterGuides.all.map { it.id } + DisasterState.OTHER).forEach { id ->
                    OutlinedButton(onClick = { state.setType(id) }, modifier = Modifier.fillMaxWidth()) {
                        Text(disasterTypeLabel(id) + if (id == current) " ✓" else "")
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = { state.dismissAsk() }) { Text(stringResource(R.string.dm_pick_later)) } },
    )
}
