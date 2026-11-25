package com.magicconch.survival.tools

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Range
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.Executor
import kotlin.math.abs

/** 심박을 잴 카메라. 플래시가 달린 후면 카메라 하나면 된다. */
internal class PulseHardware(
    val cameraId: String,
    val width: Int,
    val height: Int,
    val fpsRange: Range<Int>?,
    val aeLock: Boolean,
    val awbLock: Boolean,
)

/** 프레임 전체의 평균만 쓰므로 작은 크기면 충분하다. 작을수록 전기와 열이 덜 든다. */
internal fun pickPulseSize(sizes: List<Pair<Int, Int>>): Pair<Int, Int>? =
    sizes.filter { it.first >= 160 && it.second >= 120 }.minByOrNull { abs(it.first * it.second - 320 * 240) }

internal fun loadPulseHardware(ctx: Context): PulseHardware? = runCatching {
    val manager = ctx.getSystemService(CameraManager::class.java)
    manager.cameraIdList.firstNotNullOfOrNull { id ->
        val c = manager.getCameraCharacteristics(id)
        if (c.get(CameraCharacteristics.LENS_FACING) != CameraCharacteristics.LENS_FACING_BACK) return@firstNotNullOfOrNull null
        if (c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) != true) return@firstNotNullOfOrNull null
        val sizes = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(ImageFormat.YUV_420_888).orEmpty()
        val size = pickPulseSize(sizes.map { it.width to it.height }) ?: return@firstNotNullOfOrNull null
        val fps = pickFpsRange(c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty().map { it.lower to it.upper })
        PulseHardware(
            cameraId = id,
            width = size.first,
            height = size.second,
            fpsRange = fps?.let { Range(it.first, it.second) },
            aeLock = c.get(CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE) == true,
            awbLock = c.get(CameraCharacteristics.CONTROL_AWB_LOCK_AVAILABLE) == true,
        )
    }
}.getOrNull()

/**
 * 플래시를 켠 채 작은 프레임을 받아 평균 밝기를 [PulseEngine]에 넘긴다. 미리보기는 띄우지 않는다.
 * 카메라 콜백과 프레임 분석을 한 스레드에서 처리한다. 결과가 나오거나 시간이 다 되면 스스로 카메라와 플래시를 끈다.
 */
internal class PulseCamera(ctx: Context) {
    private val manager = ctx.getSystemService(CameraManager::class.java)
    private val thread = HandlerThread("pulse-camera").also { it.start() }
    private val handler = Handler(thread.looper)
    private val executor = Executor { handler.post(it) }
    private val main = Handler(Looper.getMainLooper())

    val state = MutableStateFlow(PulseState())
    val running = MutableStateFlow(false)

    /** 메인 스레드에서 불린다. 카메라를 열 수 없거나 다른 앱이 가져갔다. */
    var onFailed: (() -> Unit)? = null

    // 아래는 카메라 스레드에서만 쓴다.
    private var generation = 0
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var request: CaptureRequest.Builder? = null
    private var hardware: PulseHardware? = null
    private val engine = PulseEngine()
    private var fingerSinceNs = -1L
    private var lastFingerNs = -1L
    private var locked = false

    /** 카메라를 여는 중이다. 그 답은 이 스레드로 오므로 답이 오기 전에 스레드를 끝내면 열린 카메라를 닫을 길이 없다. */
    private var opening = false
    private var released = false
    private var firstFrameSeen = false
    private var frameErrors = 0

    fun start(hw: PulseHardware) {
        handler.post {
            closeAll()
            val gen = ++generation
            hardware = hw
            engine.reset()
            state.value = PulseState()
            running.value = true
            openDevice(hw, gen)
        }
    }

    /** 재던 것을 그만둔다. 이미 나온 결과는 화면에 남긴다. */
    fun stop() {
        handler.post {
            generation++
            closeAll()
            val phase = state.value.phase
            if (phase != PulsePhase.DONE && phase != PulsePhase.FAILED) state.value = PulseState()
        }
    }

    fun release() {
        stop()
        handler.post {
            released = true
            if (!opening) thread.quitSafely()
        }
    }

    /** 카메라 열기의 답을 받았다. 그사이 화면이 닫혔으면 미뤄 둔 스레드 종료를 마저 한다. */
    private fun opened() {
        opening = false
        if (released) thread.quitSafely()
    }

    private fun fail(gen: Int) {
        if (gen != generation) return
        generation++
        closeAll()
        state.value = PulseState()
        main.post { onFailed?.invoke() }
    }

    @SuppressLint("MissingPermission") // 화면이 CAMERA 권한을 받은 뒤에만 시작한다.
    private fun openDevice(hw: PulseHardware, gen: Int) {
        opening = true
        runCatching {
            manager.openCamera(hw.cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    opened()
                    if (gen != generation) { camera.close(); return }
                    device = camera
                    runCatching { createSession(camera, hw, gen) }.onFailure { fail(gen) }
                }

                override fun onDisconnected(camera: CameraDevice) {
                    opened()
                    camera.close()
                    fail(gen)
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    opened()
                    camera.close()
                    fail(gen)
                }
            }, handler)
        }.onFailure {
            opened()
            fail(gen)
        }
    }

    private fun createSession(camera: CameraDevice, hw: PulseHardware, gen: Int) {
        val imageReader = ImageReader.newInstance(hw.width, hw.height, ImageFormat.YUV_420_888, 2)
        reader = imageReader
        imageReader.setOnImageAvailableListener({ onFrame(it, gen) }, handler)
        val callback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(s: CameraCaptureSession) {
                if (gen != generation) { s.close(); return }
                session = s
                runCatching {
                    request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                        addTarget(imageReader.surface)
                        set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                        set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_TORCH)
                        // 어두우면 자동 노출이 프레임을 늦추는데, 빠른 맥은 프레임이 촘촘해야 잡힌다.
                        hw.fpsRange?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
                    }
                    applyRepeating(gen)
                    handler.postDelayed({ if (gen == generation && !firstFrameSeen) fail(gen) }, FIRST_FRAME_TIMEOUT_MS)
                }.onFailure { fail(gen) }
            }

            override fun onConfigureFailed(s: CameraCaptureSession) = fail(gen)
        }
        camera.createCaptureSession(
            SessionConfiguration(SessionConfiguration.SESSION_REGULAR, listOf(OutputConfiguration(imageReader.surface)), executor, callback),
        )
    }

    /** 요청이 카메라에 들어갔으면 true. */
    private fun applyRepeating(gen: Int): Boolean {
        val s = session ?: return false
        val builder = request ?: return false
        return runCatching { s.setRepeatingRequest(builder.build(), null, handler) }
            .onFailure { if (!firstFrameSeen) fail(gen) }.isSuccess
    }

    /**
     * 손가락이 올라와 밝기가 자리를 잡으면 노출과 색 균형을 잠근다. 잠그지 않으면 카메라가 맥에 따른 밝기 변화를
     * 스스로 지우려 든다. 손가락을 떼면 풀어 다음 손가락에 다시 맞춘다.
     */
    private fun setLocked(lock: Boolean, gen: Int) {
        if (lock == locked) return
        val builder = request ?: return
        val hw = hardware ?: return
        if (!hw.aeLock && !hw.awbLock) {
            locked = lock
            return
        }
        if (hw.aeLock) builder.set(CaptureRequest.CONTROL_AE_LOCK, lock)
        if (hw.awbLock) builder.set(CaptureRequest.CONTROL_AWB_LOCK, lock)
        // 요청이 들어가지 않았으면 다음 프레임에 다시 건다.
        if (applyRepeating(gen)) locked = lock
    }

    private fun onFrame(source: ImageReader, gen: Int) {
        val image = runCatching { source.acquireLatestImage() }.getOrNull() ?: return
        try {
            if (gen != generation) return
            firstFrameSeen = true
            val planes = image.planes
            val w = image.width
            val h = image.height
            val y = planeMean(planes[0], w, h, 4)
            val cb = planeMean(planes[1], w / 2, h / 2, 2)
            val cr = planeMean(planes[2], w / 2, h / 2, 2)
            val finger = PulseMath.isFinger(y, cb, cr)
            val time = image.timestamp
            // 엔진과 같은 여유를 둔다. 한두 프레임 빗나갔다고 노출을 풀면 밝기가 출렁여 재던 신호를 망친다.
            if (finger) {
                lastFingerNs = time
                if (fingerSinceNs < 0) fingerSinceNs = time
            } else if (fingerSinceNs >= 0 && time - lastFingerNs >= PulseEngine.GRACE_NS) {
                fingerSinceNs = -1L
            }
            setLocked(fingerSinceNs >= 0 && time - fingerSinceNs >= LOCK_AFTER_NS, gen)
            val next = engine.onFrame(time, y, finger)
            state.value = next
            frameErrors = 0
            if (next.phase == PulsePhase.DONE || next.phase == PulsePhase.FAILED) {
                generation++
                closeAll()
            }
        } catch (e: RuntimeException) {
            // 닫는 사이에 도착한 프레임이나 평면 배치가 이상한 프레임은 버린다. 카메라 스레드가 죽으면 앱이 닫힌다.
            if (frameErrors == 0) android.util.Log.w(TAG, "frame dropped", e)
            if (++frameErrors >= MAX_FRAME_ERRORS) handler.post { fail(gen) }
        } finally {
            image.close()
        }
    }

    /** 평면을 [step]칸씩 건너뛰며 평균을 낸다. 색 평면은 기기마다 바이트 간격이 다르다. */
    private fun planeMean(plane: Image.Plane, w: Int, h: Int, step: Int): Double {
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val limit = buffer.limit()
        var sum = 0L
        var n = 0
        var row = 0
        while (row < h) {
            var col = 0
            while (col < w) {
                val index = row * rowStride + col * pixelStride
                if (index < limit) {
                    sum += buffer.get(index).toInt() and 0xFF
                    n++
                }
                col += step
            }
            row += step
        }
        return if (n > 0) sum.toDouble() / n else 0.0
    }

    private fun closeAll() {
        firstFrameSeen = false
        frameErrors = 0
        fingerSinceNs = -1L
        lastFingerNs = -1L
        locked = false
        runCatching { session?.close() }
        runCatching { device?.close() }
        runCatching { reader?.close() }
        session = null
        device = null
        reader = null
        request = null
        hardware = null
        running.value = false
    }

    private companion object {
        const val TAG = "PulseCamera"
        const val FIRST_FRAME_TIMEOUT_MS = 6000L
        const val LOCK_AFTER_NS = 1_000_000_000L

        /** 이만큼(약 1초) 잇달아 프레임을 읽지 못하면 카메라를 열지 못한 것으로 알린다. */
        const val MAX_FRAME_ERRORS = 30
    }
}
