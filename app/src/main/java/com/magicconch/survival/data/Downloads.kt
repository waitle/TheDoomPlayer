package com.magicconch.survival.data

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import androidx.core.content.edit
import com.magicconch.survival.R
import com.magicconch.survival.i18n.localized

/**
 * 시스템 DownloadManager 래퍼. 백그라운드 이어받기·재시도·알림을 OS가 처리한다.
 *
 * 와이파이에서만 받기로 건 요청은 나중에 모바일 데이터를 허용하도록 바꿀 수 없다. 그래서 그런 요청은 받을 곳을 따로 적어 두고,
 * 설정에서 '와이파이에서만 받기'를 끄면 와이파이를 기다리는 요청을 지우고 같은 곳으로 다시 건다([requeueForAnyNetwork]).
 * 새로 걸면 id 가 바뀌므로 옛 id → 새 id 를 적어 두고 [query]·[cancel] 이 따라간다. 각 화면이 들고 있는 옛 id 는 그대로 둬도 된다.
 */
object Downloads {
    data class Progress(val status: Int, val done: Long, val total: Long, val reason: Int) {
        val running get() = status == DownloadManager.STATUS_RUNNING || status == DownloadManager.STATUS_PENDING || status == DownloadManager.STATUS_PAUSED
        val success get() = status == DownloadManager.STATUS_SUCCESSFUL
        val failed get() = status == DownloadManager.STATUS_FAILED
        val waitingForWifi get() = status == DownloadManager.STATUS_PAUSED && reason == DownloadManager.PAUSED_QUEUED_FOR_WIFI
    }

    private const val PREFS = "downloads"
    private const val WIFI = "wifi:"
    private const val MOVED = "moved:"

    /** 지금 '와이파이에서만 받기'가 꺼져 있는지. 앱이 시작할 때 설정과 잇는다. */
    @Volatile var anyNetwork: () -> Boolean = { false }

    private fun dm(ctx: Context) = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun request(ctx: Context, url: String, subPath: String, title: String, wifiOnly: Boolean) =
        DownloadManager.Request(Uri.parse(url))
            .setTitle(title)
            .setDescription(ctx.localized().getString(R.string.mp_dl_desc))
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
            .setDestinationInExternalFilesDir(ctx, null, subPath)
            .setAllowedOverMetered(!wifiOnly)
            .setAllowedOverRoaming(false)

    /** 앱 전용 외부 저장소의 [subPath](예: models/x.bin)로 내려받는다. */
    @Synchronized
    fun enqueue(ctx: Context, url: String, subPath: String, title: String, wifiOnly: Boolean): Long {
        val id = dm(ctx).enqueue(request(ctx, url, subPath, title, wifiOnly))
        if (wifiOnly) sp(ctx).edit { putString(WIFI + id, listOf(url, subPath, title).joinToString("\n")) }
        return id
    }

    /** 옮겨 건 요청이면 지금의 id 를 준다. */
    private fun current(ctx: Context, id: Long): Long {
        var cur = id
        repeat(8) { cur = sp(ctx).getLong(MOVED + cur, -1L).takeIf { it >= 0 } ?: return cur }
        return cur
    }

    @Synchronized
    fun query(ctx: Context, id: Long): Progress? {
        if (id < 0) return null
        val p = rawQuery(ctx, current(ctx, id)) ?: return null
        // 설정을 끈 뒤에 와이파이가 끊겨 멈춘 요청도 모바일 데이터로 이어 간다.
        // 다시 걸면 받은 조각이 지워진다. 이미 많이 받았다면 모바일 데이터로 처음부터 받는 것보다 와이파이를 기다리는 편이 낫다.
        if (p.waitingForWifi && p.done < REQUEUE_MAX_DONE_BYTES && anyNetwork() && requeue(ctx, current(ctx, id))) return rawQuery(ctx, current(ctx, id))
        return p
    }

    private fun rawQuery(ctx: Context, id: Long): Progress? {
        dm(ctx).query(DownloadManager.Query().setFilterById(id))?.use { c ->
            if (!c.moveToFirst()) return null
            fun long(col: String) = c.getLong(c.getColumnIndexOrThrow(col))
            fun int(col: String) = c.getInt(c.getColumnIndexOrThrow(col))
            return Progress(
                status = int(DownloadManager.COLUMN_STATUS),
                done = long(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR),
                total = long(DownloadManager.COLUMN_TOTAL_SIZE_BYTES),
                reason = int(DownloadManager.COLUMN_REASON),
            )
        }
        return null
    }

    @Synchronized
    fun cancel(ctx: Context, id: Long) {
        if (id < 0) return
        val cur = current(ctx, id)
        dm(ctx).remove(cur)
        sp(ctx).edit { remove(WIFI + cur) }
    }

    /**
     * '와이파이에서만 받기'를 끈 직후 부른다. 와이파이를 기다리며 아직 받지 않았거나 멈춘 요청을 모바일 데이터로도 받게 다시 건다.
     * 와이파이로 받고 있는 요청은 처음부터 다시 받지 않도록 건드리지 않는다(와이파이가 끊겨 멈추면 [query] 가 옮긴다).
     */
    @Synchronized
    fun requeueForAnyNetwork(ctx: Context): Int {
        var moved = 0
        for (key in sp(ctx).all.keys.filter { it.startsWith(WIFI) }) {
            val id = key.removePrefix(WIFI).toLongOrNull() ?: continue
            val p = rawQuery(ctx, id)
            when {
                p == null || p.success || p.failed -> sp(ctx).edit { remove(key) }
                p.status == DownloadManager.STATUS_RUNNING -> {}
                requeue(ctx, id) -> moved++
            }
        }
        return moved
    }

    private const val REQUEUE_MAX_DONE_BYTES = 200L * 1024 * 1024

    private fun requeue(ctx: Context, id: Long): Boolean {
        val spec = sp(ctx).getString(WIFI + id, null)?.split("\n") ?: return false
        if (spec.size != 3) return false
        val (url, subPath, title) = spec
        // 지우면 받던 조각 파일도 지워진다. 같은 자리로 새로 받으므로 먼저 지워야 이름이 겹치지 않는다.
        dm(ctx).remove(id)
        val next = dm(ctx).enqueue(request(ctx, url, subPath, title, wifiOnly = false))
        sp(ctx).edit {
            remove(WIFI + id)
            putLong(MOVED + id, next)
        }
        return true
    }
}
