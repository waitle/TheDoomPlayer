package com.magicconch.survival.data

import android.app.DownloadManager; import android.content.Context; import android.net.Uri; import kotlinx.coroutines.*

/** 시스템 DownloadManager 래퍼. 이어받기·재시도·알림은 OS가 처리한다. */
object Downloads {
    data class Progress(val status: Int, val done: Long, val total: Long, val reason: Int) {
        val success get() = status == DownloadManager.STATUS_SUCCESSFUL
        val failed get() = status == DownloadManager.STATUS_FAILED
        val running get() = !success && !failed // PENDING | RUNNING | PAUSED
    }

    private fun dm(ctx: Context) = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

    /** 앱 전용 외부 저장소의 [subPath](예: models/x.bin)로 내려받는다. */
    fun enqueue(ctx: Context, url: String, subPath: String, title: String, wifiOnly: Boolean): Long = dm(ctx).enqueue(
        DownloadManager.Request(Uri.parse(url)).setTitle(title).setDescription("매직 소라 오프라인 데이터")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE).setDestinationInExternalFilesDir(ctx, null, subPath)
            .setAllowedOverMetered(!wifiOnly).setAllowedOverRoaming(false)
    )

    fun query(ctx: Context, id: Long): Progress? = if (id < 0) null else dm(ctx).query(DownloadManager.Query().setFilterById(id))?.use { c ->
        fun col(n: String) = c.getLong(c.getColumnIndexOrThrow(n))
        if (!c.moveToFirst()) null else Progress(col(DownloadManager.COLUMN_STATUS).toInt(), col(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR),
            col(DownloadManager.COLUMN_TOTAL_SIZE_BYTES), col(DownloadManager.COLUMN_REASON).toInt())
    }

    fun cancel(ctx: Context, id: Long) { if (id >= 0) dm(ctx).remove(id) }

    /** 1초마다 [step]을 부르는 폴링 루프(모델·지도 공용). [step]이 false(끝)면 멈춘다. [job]이 아직 돌면 새로 띄우지 않는다. */
    fun watch(scope: CoroutineScope, job: Job?, step: () -> Boolean): Job =
        job?.takeIf { it.isActive } ?: scope.launch { do { delay(1000) } while (step()) }
}
