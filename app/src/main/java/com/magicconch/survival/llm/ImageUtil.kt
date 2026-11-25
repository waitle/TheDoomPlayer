package com.magicconch.survival.llm

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import java.io.ByteArrayOutputStream

/** 채팅에 첨부하는 사진을 모델에 넣기 좋은 크기(긴 변 ≤ 896px)의 JPEG 로 줄인다. EXIF 회전도 반영한다. */
object ImageUtil {
    private const val MAX_SIDE = 896

    class Prepared(val jpeg: ByteArray, val thumb: Bitmap)

    fun prepare(ctx: Context, uri: Uri): Prepared? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        var bmp = ctx.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null
        val rot = ctx.contentResolver.openInputStream(uri)?.use {
            when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } ?: 0f
        val scale = MAX_SIDE.toFloat() / maxOf(bmp.width, bmp.height)
        val m = Matrix().apply { if (scale < 1f) postScale(scale, scale); if (rot != 0f) postRotate(rot) }
        bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
        val tScale = 256f / maxOf(bmp.width, bmp.height)
        val thumb = if (tScale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * tScale).toInt().coerceAtLeast(1), (bmp.height * tScale).toInt().coerceAtLeast(1), true) else bmp
        Prepared(out.toByteArray(), thumb)
    }.getOrNull()
}
