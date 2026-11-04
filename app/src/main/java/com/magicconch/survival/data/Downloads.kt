package com.magicconch.survival.data

import android.app.DownloadManager
import android.content.Context
import android.net.Uri

/** 시스템 DownloadManager 래퍼. 백그라운드 이어받기·재시도·알림을 OS가 처리한다. */
object Downloads {
    data class Progress(val status: Int, val done: Long, val total: Long, val reason: Int) {
        val running get() = status == DownloadManager.STATUS_RUNNING || status == DownloadManager.STATUS_PENDING || status == DownloadManager.STATUS_PAUSED
        val success get() = status == DownloadManager.STATUS_SUCCESSFUL
        val failed get() = status == DownloadManager.STATUS_FAILED
    }

    private fun dm(ctx: Context) = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

    /** 앱 전용 외부 저장소의 [subPath](예: models/x.bin)로 내려받는다. */
    fun enqueue(ctx: Context, url: String, subPath: String, title: String, wifiOnly: Boolean): Long {
        val req = DownloadManager.Request(Uri.parse(url))
            .setTitle(title)
            .setDescription("매직 소라 오프라인 데이터")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
            .setDestinationInExternalFilesDir(ctx, null, subPath)
            .setAllowedOverMetered(!wifiOnly)
            .setAllowedOverRoaming(false)
        return dm(ctx).enqueue(req)
    }

    fun query(ctx: Context, id: Long): Progress? {
        if (id < 0) return null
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

    fun cancel(ctx: Context, id: Long) {
        if (id >= 0) dm(ctx).remove(id)
    }
}
