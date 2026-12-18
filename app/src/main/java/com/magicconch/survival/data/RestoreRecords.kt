package com.magicconch.survival.data

import android.util.Log
import com.magicconch.survival.R
import com.magicconch.survival.SurvivalApp
import com.magicconch.survival.safety.CheckInPhase
import java.io.InputStream

internal fun restoreBlockMessage(app: SurvivalApp): Int? = when {
    app.tracks.recording.value -> R.string.bk_busy_track
    app.checkIn.state.value.phase != CheckInPhase.OFF -> R.string.bk_busy_checkin
    else -> null
}

/** 성공 또는 재시작 복구가 필요한 경우에는 프로세스가 끝날 때까지 새 경로 기록을 막는다. */
internal fun restoreRecords(app: SurvivalApp, open: () -> InputStream): Int? {
    restoreBlockMessage(app)?.let { return it }
    if (!app.tracks.beginRestore()) return R.string.bk_busy_track
    return try {
        BackupLogic.restore(app.filesDir, app.cacheDir, app.prefs, open)
        null
    } catch (t: RestoreRecoveryException) {
        Log.w("Backup", "restore rollback pending", t)
        R.string.bk_recovery_pending
    } catch (t: Exception) {
        app.tracks.releaseRestore()
        Log.w("Backup", "restore failed", t)
        R.string.bk_restore_failed
    }
}
