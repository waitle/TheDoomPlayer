package com.magicconch.survival.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import com.magicconch.survival.ui.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import com.magicconch.survival.R
import com.magicconch.survival.SurvivalApp
import com.magicconch.survival.data.BackupLogic
import com.magicconch.survival.data.restoreBlockMessage
import com.magicconch.survival.data.restoreRecords
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TAG = "Backup"

private fun backup(app: SurvivalApp, uri: Uri): Int? = try {
    app.contentResolver.openOutputStream(uri)!!.use {
        BackupLogic.write(it, app.filesDir, app.prefs.all(), app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty(), System.currentTimeMillis())
    }
} catch (t: Exception) {
    Log.w(TAG, "backup failed", t)
    null
}

/** 메모리에 올라 있는 예전 기록이 되돌린 파일을 덮어쓰지 않도록 앱을 처음부터 다시 띄운다. */
internal fun restartAfterRestore(ctx: Context) {
    val launch = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
    launch?.component?.let { ctx.startActivity(Intent.makeRestartActivityTask(it)) }
    Runtime.getRuntime().exit(0)
}

/** 설정 대메뉴에 넣는 '기록 백업'과 '기록 복원' 두 줄. */
@Composable
fun BackupRows() {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<Uri?>(null) }
    var restoring by remember { mutableStateOf(false) }
    val done = stringResource(R.string.bk_done)
    val failed = stringResource(R.string.bk_failed)

    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BackupLogic.MIME)) { uri ->
        if (uri != null) scope.launch {
            val n = withContext(Dispatchers.IO) { backup(app, uri) }
            ctx.toast(if (n != null) done.format(n) else failed)
        }
    }
    val opener = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (!restoring) pending = uri }

    SettingNavRow(stringResource(R.string.bk_backup), stringResource(R.string.bk_backup_sub), Icons.Default.Save) {
        if (!restoring) saver.launch("magicconch-backup-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) + ".zip")
    }
    SettingNavRow(stringResource(R.string.bk_restore), icon = Icons.Default.Restore) {
        // 복원은 앱을 다시 띄우므로, 귀환 확인이 걸려 있으면 그 감시가 끊긴다.
        if (!restoring) {
            val blocked = restoreBlockMessage(app)
            if (blocked != null) ctx.toast(resources.getString(blocked))
            else opener.launch(arrayOf(BackupLogic.MIME, "application/octet-stream", "*/*"))
        }
    }

    pending?.let { uri ->
        AlertDialog(
            onDismissRequest = { if (!restoring) pending = null },
            properties = androidx.compose.ui.window.DialogProperties(
                dismissOnBackPress = !restoring, dismissOnClickOutside = !restoring,
            ),
            title = { Text(stringResource(R.string.bk_restore)) },
            text = { if (restoring) LinearProgressIndicator() else Text(stringResource(R.string.bk_restore_confirm)) },
            confirmButton = {
                TextButton(enabled = !restoring, onClick = {
                    val blocked = restoreBlockMessage(app)
                    if (blocked != null) {
                        ctx.toast(resources.getString(blocked))
                        return@TextButton
                    }
                    restoring = true
                    app.appScope.launch {
                        val error = withContext(Dispatchers.IO) {
                            restoreRecords(app) { requireNotNull(app.contentResolver.openInputStream(uri)) }
                        }
                        restoring = false
                        pending = null
                        if (error == null) restartAfterRestore(ctx)
                        else {
                            ctx.toast(resources.getString(error))
                            if (error == R.string.bk_recovery_pending) restartAfterRestore(ctx)
                        }
                    }
                }) { Text(stringResource(R.string.bk_restore_go)) }
            },
            dismissButton = { TextButton(enabled = !restoring, onClick = { pending = null }) { Text(stringResource(R.string.bk_cancel)) } },
        )
    }
}
