package com.magicconch.survival.tools

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Rect
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Range
import android.view.Surface
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.Executor

/** 렌즈 하나를 여는 데 필요한 것을 처음 한 번 읽어 둔다. */
internal class LensHardware(
    val option: LensOption,
    val sizes: StreamSizes,
    val sensorOrientation: Int,
    val zoomMin: Float,
    val zoomMax: Float,
    val zoomByRatio: Boolean,
    val activeArray: Rect?,
    /** 물리 렌즈인데 그 렌즈만의 잘라 내기 영역으로 줌할 수 있다. 이때 [activeArray]는 그 렌즈의 것이다. */
    val physicalZoom: Boolean,
    val fpsRange: Range<Int>?,
    val exposureIndex: Int,
    val aeLockAvailable: Boolean,
    val continuousAf: Boolean,
    val opticalStabilization: Boolean,
    /** 이 카메라에 플래시가 있다. 미러가 이 렌즈를 열어 둔 채 플래시를 켠다. */
    val hasFlash: Boolean = false,
)

private const val MAX_ZOOM = 10f
private const val TAG = "MorseCamera"

/** 이만큼(약 1초) 잇달아 프레임을 읽지 못하면 한두 장이 어긋난 것이 아니므로 카메라를 열지 못한 것으로 알린다. */
private const val MAX_FRAME_ERRORS = 30

private fun CameraCharacteristics.hasCapability(capability: Int) =
    get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.contains(capability) == true

private fun CameraCharacteristics.isColorCamera() =
    hasCapability(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE) &&
        !hasCapability(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MONOCHROME)

private fun CameraCharacteristics.lensSpec(cameraId: String, physicalId: String?): LensSpec? {
    val focal = get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: return null
    val sensor = get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return null
    return LensSpec(cameraId, physicalId, focal, sensor.width, sensor.height)
}

/** 후면 렌즈를 모은다. 기기마다 망원을 별도 카메라로 주기도, 논리 카메라 안의 물리 렌즈로만 주기도 한다. */
internal fun loadLensHardware(ctx: Context): List<LensHardware> = runCatching {
    val manager = ctx.getSystemService(CameraManager::class.java)
    val ids = manager.cameraIdList.toList()
    val specs = ArrayList<LensSpec>()
    for (id in ids) {
        val c = manager.getCameraCharacteristics(id)
        if (c.get(CameraCharacteristics.LENS_FACING) != CameraCharacteristics.LENS_FACING_BACK || !c.isColorCamera()) continue
        c.lensSpec(id, null)?.let { specs += it }
        if (!c.hasCapability(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA)) continue
        for (physical in c.physicalCameraIds) {
            if (physical in ids) continue
            val p = runCatching { manager.getCameraCharacteristics(physical) }.getOrNull() ?: continue
            if (p.isColorCamera()) p.lensSpec(id, physical)?.let { specs += it }
        }
    }
    buildLensOptions(specs).mapNotNull { option -> runCatching { readHardware(manager, option) }.getOrNull() }
}.getOrDefault(emptyList())

private fun readHardware(manager: CameraManager, option: LensOption): LensHardware? {
    val c = manager.getCameraCharacteristics(option.cameraId)
    val physical = option.physicalId?.let { manager.getCameraCharacteristics(it) }
    val map = physical?.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        ?: c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return null
    val sizes = pickStreamSizes(
        map.getOutputSizes(android.view.SurfaceHolder::class.java).orEmpty().map { FrameSize(it.width, it.height) },
        map.getOutputSizes(ImageFormat.YUV_420_888).orEmpty().map { FrameSize(it.width, it.height) },
    ) ?: return null

    var zoomMin = 1f
    var zoomMax = 1f
    var byRatio = false
    var active = c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
    var physicalZoom = false
    if (physical != null) {
        // 물리 렌즈 스트림에는 논리 카메라의 줌이 닿지 않는다. 기기가 허락하면 그 렌즈의 잘라 내기 영역으로 따로 줌한다.
        val cropKey = c.availablePhysicalCameraRequestKeys?.contains(CaptureRequest.SCALER_CROP_REGION) == true
        val physicalActive = physical.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
        val max = (physical.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f).coerceIn(1f, MAX_ZOOM)
        if (cropKey && physicalActive != null && max > 1f) {
            physicalZoom = true
            active = physicalActive
            zoomMax = max
        }
    } else {
        val ratio = if (Build.VERSION.SDK_INT >= 30) c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) else null
        if (ratio != null) {
            byRatio = true
            zoomMin = ratio.lower.coerceAtMost(1f)
            zoomMax = ratio.upper.coerceIn(1f, MAX_ZOOM)
        } else {
            zoomMax = (c.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f).coerceIn(1f, MAX_ZOOM)
        }
    }

    val fps = pickFpsRange(c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty().map { it.lower to it.upper })
    // 불빛이 켜질 때마다 자동 노출이 화면을 어둡게 해 재려는 차이를 지운다. 허락하는 가장 어두운 쪽으로 맞춘 뒤 잠근다.
    val evIndex = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)?.lower ?: 0
    return LensHardware(
        option = option,
        sizes = sizes,
        sensorOrientation = (physical ?: c).get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90,
        zoomMin = zoomMin,
        zoomMax = zoomMax,
        zoomByRatio = byRatio,
        activeArray = active,
        physicalZoom = physicalZoom,
        fpsRange = fps?.let { Range(it.first, it.second) },
        exposureIndex = evIndex,
        aeLockAvailable = c.get(CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE) == true,
        continuousAf = c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)?.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) == true,
        opticalStabilization = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
            ?.contains(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON) == true,
        hasFlash = c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true,
    )
}

/**
 * 미리보기와 밝기 분석 스트림을 함께 돌린다. 카메라 콜백과 프레임 분석을 한 스레드에서 처리해
 * 분석 중인 이미지의 리더가 닫히는 일이 없게 한다.
 *
 * 프레임 가운데 네모를 [LightMeter]로 재고 [ReceiverEngine]이 글자로 바꾼다. 시작을 누른 뒤 정지를 누를 때까지만 읽는다.
 * 휴대폰을 겨누거나 만지는 동안 글자가 붙지 않게 멈춘 채로 시작한다.
 */
internal class MorseCamera(ctx: Context) {
    private val manager = ctx.getSystemService(CameraManager::class.java)
    private val thread = HandlerThread("morse-camera").also { it.start() }
    private val handler = Handler(thread.looper)
    private val executor = Executor { handler.post(it) }
    private val main = Handler(Looper.getMainLooper())

    val state = MutableStateFlow(ReceiveState())

    /** 노출을 맞추는 동안은 밝기가 뜻이 없어 프레임을 버린다. */
    val calibrating = MutableStateFlow(true)

    val listening = MutableStateFlow(false)

    /** 메인 스레드에서 불린다. 정지하거나 카메라를 닫을 때 그동안 읽은 문구를 넘긴다. */
    var onFinished: ((String) -> Unit)? = null

    /** 메인 스레드에서 불린다. 이 렌즈를 열 수 없거나 다른 앱이 카메라를 가져갔다. */
    var onFailed: (() -> Unit)? = null

    @Volatile
    private var zoom = 1f

    // 아래는 카메라 스레드에서만 쓴다.
    /** 보내는 쪽이 쓸 것으로 예상하는 점 길이. 점과 선이 다 보이기 전까지만 쓴다. */
    private var hintUnitMs: Double = morseUnitMs(MORSE_WPM_DEFAULT).toDouble()
    private var generation = 0
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var request: CaptureRequest.Builder? = null
    private var lens: LensHardware? = null
    private var luma = ByteArray(0)
    private val meter = LightMeter()
    private val engine = ReceiverEngine()

    /** 점과 선에서 마지막으로 잰 점 길이. 보내는 사람은 속도를 잘 바꾸지 않으므로 다음 문구의 첫 짐작으로 예상 속도보다 낫다. */
    private var learnedUnitMs: Double? = null
    private var aeLockTask: Runnable? = null
    private var zoomTask: Runnable? = null
    private var firstFrameSeen = false
    private var frameErrors = 0
    private var appliedZoom = 1f

    fun start(hardware: LensHardware, surface: Surface) {
        handler.post {
            closeAll()
            val gen = ++generation
            lens = hardware
            openDevice(hardware, surface, gen)
        }
    }

    fun stop() {
        handler.post {
            generation++
            closeAll()
        }
    }

    fun release() {
        stop()
        handler.post { thread.quitSafely() }
    }

    /** 줌은 화면 전체를 바꿔 깜빡임처럼 보인다. 손을 멈추고 잠시 지나면 노출과 밝기 기억을 새로 맞춘다. */
    fun setZoom(ratio: Float) {
        zoom = ratio
        handler.post {
            val builder = request ?: return@post
            val hardware = lens ?: return@post
            if (!applyZoom(builder, hardware)) return@post
            applyRepeating()
            zoomTask?.let { handler.removeCallbacks(it) }
            val gen = generation
            val task = Runnable { if (gen == generation) calibrate(gen) }
            zoomTask = task
            handler.postDelayed(task, ZOOM_SETTLE_MS)
        }
    }

    /**
     * 미러: 읽는 불빛을 그대로 플래시로 따라 한다. 카메라가 열려 있는 동안에는 CameraManager 로 손전등을 켤 수 없는 기기가 많아
     * 같은 요청의 플래시 모드를 바꾼다. 읽기 쪽 분석에는 손대지 않는다.
     */
    fun setMirrorTorch(on: Boolean) {
        handler.post {
            val builder = request ?: return@post
            if (lens?.hasFlash != true) return@post
            val mode = if (on) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF
            if (builder.get(CaptureRequest.FLASH_MODE) == mode) return@post
            builder.set(CaptureRequest.FLASH_MODE, mode)
            applyRepeating()
        }
    }

    /** 사용자가 고른 예상 속도. 점과 선에서 잰 속도가 있으면 그것이 먼저다. */
    fun setExpectedUnitMs(ms: Double) {
        handler.post { hintUnitMs = ms }
    }

    /** 노출을 다시 맞추고 불빛을 처음부터 다시 익힌다. 읽은 글자는 남는다. */
    fun recalibrate() {
        handler.post { calibrate(generation) }
    }

    fun startListening() {
        handler.post {
            engine.resetLight()
            engine.clearText()
            state.value = ReceiveState()
            listening.value = true
        }
    }

    fun stopListening() {
        handler.post { finishListening() }
    }

    /** 지금 읽고 있는 문구를 지운다. 익힌 밝기는 그대로 둔다. */
    fun clearText() {
        handler.post {
            engine.clearText()
            state.value = state.value.copy(decoded = MorseDecoded.EMPTY)
        }
    }

    private fun finishListening() {
        if (!listening.value) return
        listening.value = false
        val text = state.value.decoded.text.trim()
        engine.clearText()
        state.value = state.value.copy(decoded = MorseDecoded.EMPTY, moving = false, shaky = false)
        if (text.isNotEmpty()) main.post { onFinished?.invoke(text) }
    }

    private fun fail(gen: Int) {
        if (gen != generation) return
        // 같은 세션의 뒤늦은 콜백이 실패를 한 번 더 알리지 않게 한다.
        generation++
        closeAll()
        main.post { onFailed?.invoke() }
    }

    @SuppressLint("MissingPermission") // 화면이 CAMERA 권한을 받은 뒤에만 시작한다.
    private fun openDevice(hardware: LensHardware, surface: Surface, gen: Int) {
        runCatching {
            manager.openCamera(hardware.option.cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (gen != generation) { camera.close(); return }
                    device = camera
                    runCatching { createSession(camera, hardware, surface, gen) }.onFailure { fail(gen) }
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    fail(gen)
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    fail(gen)
                }
            }, handler)
        }.onFailure { fail(gen) }
    }

    private fun createSession(camera: CameraDevice, hardware: LensHardware, surface: Surface, gen: Int) {
        val size = hardware.sizes.analysis
        val imageReader = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 3)
        reader = imageReader
        luma = ByteArray(size.width * size.height)
        meter.reset()
        appliedZoom = zoom.coerceIn(hardware.zoomMin, hardware.zoomMax)
        imageReader.setOnImageAvailableListener({ onFrame(it, gen) }, handler)

        val outputs = listOf(surface, imageReader.surface).map { target ->
            OutputConfiguration(target).apply { hardware.option.physicalId?.let { setPhysicalCameraId(it) } }
        }
        val callback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(s: CameraCaptureSession) {
                if (gen != generation) { s.close(); return }
                session = s
                runCatching {
                    request = buildRequest(camera, hardware, surface, imageReader.surface)
                    calibrate(gen)
                    // 구성은 받아 주고 프레임을 주지 않는 렌즈가 있다. 검은 화면으로 두지 않고 일반 렌즈로 돌아간다.
                    handler.postDelayed({ if (gen == generation && !firstFrameSeen) fail(gen) }, FIRST_FRAME_TIMEOUT_MS)
                }.onFailure { fail(gen) }
            }

            override fun onConfigureFailed(s: CameraCaptureSession) = fail(gen)
        }
        camera.createCaptureSession(SessionConfiguration(SessionConfiguration.SESSION_REGULAR, outputs, executor, callback))
    }

    private fun buildRequest(camera: CameraDevice, hardware: LensHardware, surface: Surface, analysis: Surface) =
        (if (hardware.physicalZoom) {
            // 물리 렌즈 설정을 따로 넣으려면 요청을 그 렌즈와 함께 만들어야 한다.
            camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW, setOf(requireNotNull(hardware.option.physicalId)))
        } else {
            camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
        }).apply {
            addTarget(surface)
            addTarget(analysis)
            // 30fps로 고정한다. 어두우면 자동 노출이 프레임을 늦추는데, 프레임 하나하나가 시간의 한 조각이다.
            hardware.fpsRange?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
            set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, hardware.exposureIndex)
            if (hardware.continuousAf) set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            // 줌을 크게 올리면 손 떨림이 불빛을 네모 밖으로 쓸어 낸다. 렌즈에 광학 손떨림 보정이 있으면 켠다.
            if (hardware.opticalStabilization) {
                set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON)
            }
            applyZoom(this, hardware)
        }

    /** 배율이 바뀌었으면 true. */
    private fun applyZoom(builder: CaptureRequest.Builder, hardware: LensHardware): Boolean {
        val physicalId = hardware.option.physicalId
        if (physicalId != null && !hardware.physicalZoom) return false
        val ratio = zoom.coerceIn(hardware.zoomMin, hardware.zoomMax)
        val changed = ratio != appliedZoom
        appliedZoom = ratio
        if (hardware.zoomByRatio) {
            if (Build.VERSION.SDK_INT >= 30) builder.set(CaptureRequest.CONTROL_ZOOM_RATIO, ratio)
            return changed
        }
        val active = hardware.activeArray ?: return changed
        val cropW = (active.width() / ratio).toInt()
        val cropH = (active.height() / ratio).toInt()
        val left = (active.width() - cropW) / 2
        val top = (active.height() - cropH) / 2
        if (physicalId != null) {
            // 물리 렌즈의 잘라 내기 영역은 그 렌즈의 활성 영역 기준이다. 기기가 받지 않으면 줌 없이 둔다(카메라 스레드가 죽지 않게).
            runCatching { builder.setPhysicalCameraKey(CaptureRequest.SCALER_CROP_REGION, Rect(left, top, left + cropW, top + cropH), physicalId) }
            return changed
        }
        builder.set(CaptureRequest.SCALER_CROP_REGION, Rect(active.left + left, active.top + top, active.left + left + cropW, active.top + top + cropH))
        return changed
    }

    private fun applyRepeating() {
        val s = session ?: return
        val builder = request ?: return
        runCatching { s.setRepeatingRequest(builder.build(), null, handler) }
            .onFailure { if (!firstFrameSeen) fail(generation) }
    }

    /**
     * 자동 노출을 풀어 잠깐 맞추게 한 뒤 잠근다. 그동안 모든 픽셀이 한꺼번에 바뀌는데 깜빡임이 아니므로 프레임을 버리고,
     * 잠근 뒤에는 밝기 기억을 새로 시작한다.
     */
    private fun calibrate(gen: Int) {
        val builder = request ?: return
        val hardware = lens ?: return
        if (gen != generation) return
        calibrating.value = true
        // 잇달아 불리면 앞선 예약이 노출을 맞추기도 전에 잠가 버린다.
        aeLockTask?.let { handler.removeCallbacks(it) }
        if (hardware.aeLockAvailable) builder.set(CaptureRequest.CONTROL_AE_LOCK, false)
        applyRepeating()
        val task = Runnable {
            if (gen != generation) return@Runnable
            if (hardware.aeLockAvailable) {
                builder.set(CaptureRequest.CONTROL_AE_LOCK, true)
                applyRepeating()
            }
            engine.resetLight()
            state.value = ReceiveState(decoded = engine.text)
            calibrating.value = false
        }
        aeLockTask = task
        handler.postDelayed(task, AE_CONVERGE_MS)
    }

    private fun onFrame(source: ImageReader, gen: Int) {
        val image = runCatching { source.acquireLatestImage() }.getOrNull() ?: return
        try {
            if (gen != generation) return
            firstFrameSeen = true
            if (calibrating.value) {
                meter.reset()
                return
            }
            val plane = image.planes[0]
            val buffer = plane.buffer
            val w = source.width
            val h = source.height
            val stride = plane.rowStride
            if (stride == w) {
                buffer.get(luma, 0, w * h)
            } else {
                for (row in 0 until h) {
                    buffer.position(row * stride)
                    buffer.get(luma, row * w, w)
                }
            }
            // 멈춰 있는 동안에도 재어 두어야 시작을 누르자마자 불빛을 안다.
            val reading = meter.measure(luma, w, h)
            if (!listening.value) {
                frameErrors = 0
                return
            }
            val next = engine.onFrame(reading.level, image.timestamp, learnedUnitMs ?: hintUnitMs, reading.steady, reading.shaky)
            if (next.decoded.measured) learnedUnitMs = next.decoded.unitMs
            state.value = next
            frameErrors = 0
        } catch (e: RuntimeException) {
            // 렌즈를 바꾸는 사이에 도착한 프레임이나 평면 배치가 이상한 프레임은 버린다. 카메라 스레드가 죽으면 앱이 닫힌다.
            // 계속 실패하면 "듣는 중"인 채 아무것도 읽지 못하므로 남기고 알린다.
            if (frameErrors == 0) android.util.Log.w(TAG, "frame dropped", e)
            if (++frameErrors >= MAX_FRAME_ERRORS) handler.post { fail(gen) }
        } finally {
            image.close()
        }
    }

    private fun closeAll() {
        finishListening()
        aeLockTask?.let { handler.removeCallbacks(it) }
        aeLockTask = null
        zoomTask?.let { handler.removeCallbacks(it) }
        zoomTask = null
        firstFrameSeen = false
        frameErrors = 0
        runCatching { session?.close() }
        runCatching { device?.close() }
        runCatching { reader?.close() }
        session = null
        device = null
        reader = null
        request = null
        lens = null
        calibrating.value = true
        state.value = ReceiveState()
    }

    private companion object {
        const val AE_CONVERGE_MS = 1500L
        const val ZOOM_SETTLE_MS = 700L
        const val FIRST_FRAME_TIMEOUT_MS = 6000L
    }
}
