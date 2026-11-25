package com.magicconch.survival.kb

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.magicconch.survival.R
import com.magicconch.survival.data.Prefs
import kotlinx.coroutines.CoroutineScope
import org.json.JSONObject
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 도감 사진 검색 모델(BioCLIP 2 이미지 인코더, ONNX int8, 약 300MB). 도감 팩과 따로 받는다.
 * 사진을 768차원 단위 벡터로 바꾸면 도감 팩의 벡터([com.magicconch.survival.kb.guide.GuideVectors])와 견줘 닮은 종을 찾는다.
 * 서버 규격은 docs/FIELD_GUIDE.md 의 vision-manifest.json.
 */
class VisionModelPack(ctx: Context, prefs: Prefs, scope: CoroutineScope) : DrugDownloadPack<GuideVision>(
    ctx, prefs, scope,
    Spec(
        name = "vision", extension = "onnx", manifest = "vision-manifest.json", formatVersion = 1, downloadKey = "fieldguide_vision_dl",
        strings = Strings(R.string.fgv_dl_title, R.string.fg_latest, R.string.dg_img_no_space, R.string.fg_offline, R.string.fg_failed, R.string.fgv_done, R.string.fg_bad),
        folder = "fieldguide", base = FieldGuidePackManager.BASE,
    ),
) {
    private val sidecar: File get() = File(dir, "vision.json")

    override fun openFile(f: File): GuideVision? {
        // 설치된 모델은 manifest 사본(vision.json)으로 판과 모델 이름만 알고 세션은 쓸 때 올린다(앱 시작마다 300MB 를 읽지 않게).
        // 받은 직후(.part)나 사본이 없을 때는 세션을 한 번 만들어 ONNX 메타데이터로 확인한다.
        val side = runCatching { JSONObject(sidecar.readText()) }.getOrNull()
        return try {
            val v = GuideVision(f, side?.optString("version").orEmpty())
            val model = side?.optString("model").orEmpty()
            if (f.extension == "onnx" && model.isNotEmpty()) v.assume(model, side!!.optInt("count", 768)) else v.check()
            v
        } catch (t: Throwable) {
            Log.w("VisionModelPack", "model open failed", t)
            null
        }
    }

    override fun installedOf(store: GuideVision) = Installed(store.version, store.dim.toLong())

    override fun onInstalled(manifestJson: String) { sidecar.writeText(manifestJson) }

    override fun onDeleted() { sidecar.delete() }

    /** 사진을 단위 벡터로. 모델이 없으면 null. 처음 부를 때 모델을 올린다(몇 초). */
    suspend fun embed(bitmap: Bitmap): FloatArray? = read { it.embed(bitmap) }

    /** 모델 식별자(팩의 embed_model 과 같아야 한다). */
    suspend fun model(): String? = read { it.model }

    /** 화면을 떠날 때 메모리(수백 MB)를 돌려준다. 다음 [embed] 때 다시 올린다. */
    suspend fun release() { read { it.release() } }
}

/** 이미지 인코더 하나. 세션은 처음 쓸 때 만든다. */
class GuideVision(private val file: File, version: String) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private var session: OrtSession? = null
    var model: String = ""; private set
    var dim: Int = 0; private set
    var size: Int = 224; private set
    val version: String = version

    /** 모델의 메타데이터를 읽어 형식을 확인한다. 세션을 한 번 만들었다 닫는다. */
    fun check() {
        val s = open()
        try {
            val meta = s.metadata.customMetadata
            model = meta["embed_model"].orEmpty()
            dim = meta["embed_dim"]?.toIntOrNull() ?: 0
            size = meta["input_size"]?.toIntOrNull() ?: 224
            require(model.isNotEmpty() && dim > 0) { "not a field guide vision model" }
        } finally {
            s.close()
        }
    }

    fun assume(model: String, dim: Int) {
        this.model = model; this.dim = dim
    }

    private fun open(): OrtSession = env.createSession(file.absolutePath, OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(max(1, minOf(4, Runtime.getRuntime().availableProcessors())))
        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
    })

    fun embed(bitmap: Bitmap): FloatArray {
        val s = session ?: open().also { session = it }
        val px = preprocess(bitmap, size)
        OnnxTensor.createTensor(env, FloatBuffer.wrap(px), longArrayOf(1, 3, size.toLong(), size.toLong())).use { t ->
            s.run(mapOf("pixels" to t)).use { r ->
                @Suppress("UNCHECKED_CAST")
                val v = (r[0].value as Array<FloatArray>)[0]
                val n = sqrt(v.fold(0f) { a, x -> a + x * x }).coerceAtLeast(1e-6f)
                return FloatArray(v.size) { v[it] / n }
            }
        }
    }

    fun release() {
        session?.close()
        session = null
    }

    override fun close() = release()

    companion object {
        private val MEAN = floatArrayOf(0.48145466f, 0.4578275f, 0.40821073f)
        private val STD = floatArrayOf(0.26862954f, 0.26130258f, 0.27577711f)

        /** 짧은 변을 [size] 로 줄이고(쌍선형) 가운데를 잘라 CLIP 정규화한 CHW 배열. vision_export.py 의 prep() 와 같다. */
        fun preprocess(src: Bitmap, size: Int): FloatArray {
            val s = size.toFloat() / minOf(src.width, src.height)
            val w = max(size, (src.width * s).roundToInt())
            val h = max(size, (src.height * s).roundToInt())
            val scaled = Bitmap.createScaledBitmap(src, w, h, true)
            val pixels = IntArray(size * size)
            scaled.getPixels(pixels, 0, size, (w - size) / 2, (h - size) / 2, size, size)
            if (scaled !== src) scaled.recycle()
            val plane = size * size
            val out = FloatArray(3 * plane)
            for (i in 0 until plane) {
                val c = pixels[i]
                out[i] = (((c shr 16) and 0xFF) / 255f - MEAN[0]) / STD[0]
                out[plane + i] = (((c shr 8) and 0xFF) / 255f - MEAN[1]) / STD[1]
                out[2 * plane + i] = ((c and 0xFF) / 255f - MEAN[2]) / STD[2]
            }
            return out
        }
    }
}
