package com.magicconch.survival.satellite

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.Image
import android.media.ImageReader
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import com.magicconch.survival.SurvivalApp
import com.magicconch.survival.mesh.MeshEngine
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * 위성의 초소 센서. 흔들림(가속도), 소리(마이크 세기), 카메라 움직임(밝기 격자 차이)을 보고
 * 바뀌면 [onEvent] 로 알린다. 녹음·녹화는 하지 않고 세기·차이만 잰다. 사진은 주인이 요청할 때만 찍는다.
 *
 * 메인 스레드에서 [apply]·[snapshot] 을 부른다. 감지는 각자의 스레드에서 돌고 알림만 메인으로 넘긴다.
 */
class SatelliteSensors(private val app: SurvivalApp, private val onEvent: (type: Int, value: Int, text: String) -> Unit) {
    private val main = Handler(Looper.getMainLooper())

    // ---------- 흔들림 ----------
    private val sensorManager = app.getSystemService(SensorManager::class.java)
    private var vibrationOn = false
    private var gravity = FloatArray(3)
    private var shakeScore = 0f
    private var lastShakeAt = 0L
    /** 켠 직후에는 중력 추정이 0에서 출발해 큰 흔들림처럼 보이므로, 첫 값으로 맞추고 잠시 판단하지 않는다. */
    private var vibrationSince = 0L
    private var gravitySeeded = false
    private val accel = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            // 저역 통과로 중력을 빼고 남은 흔들림만 본다. 잠깐 튄 값보다 이어진 흔들림에 반응한다.
            if (!gravitySeeded) {
                for (i in 0..2) gravity[i] = e.values[i]
                gravitySeeded = true
                return
            }
            val a = 0.9f
            for (i in 0..2) gravity[i] = a * gravity[i] + (1 - a) * e.values[i]
            if (System.currentTimeMillis() - vibrationSince < VIBRATION_WARMUP_MS) return
            val x = e.values[0] - gravity[0]
            val y = e.values[1] - gravity[1]
            val z = e.values[2] - gravity[2]
            val m = sqrt(x * x + y * y + z * z)
            shakeScore = shakeScore * 0.8f + (if (m > SHAKE_MS2) 1f else 0f)
            val now = System.currentTimeMillis()
            if (shakeScore > 2.5f && now - lastShakeAt > EVENT_GAP_MS) {
                lastShakeAt = now
                shakeScore = 0f
                main.post { onEvent(SatEvent.VIBRATION, (m * 10).toInt(), "%.1f m/s²".format(java.util.Locale.US, m)) }
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    // ---------- 소리 ----------
    @Volatile private var soundOn = false
    private var soundThread: Thread? = null

    // ---------- 카메라 ----------
    /** 움직임 감지를 원하는지(메인 스레드에서 바꾸고 카메라 스레드에서 읽는다). */
    @Volatile private var cameraOn = false
    /** openCamera 를 불렀지만 아직 onOpened 가 오지 않았다. 두 번 열거나, 접은 뒤 늦게 열린 카메라가 남지 않게 한다. */
    private var opening = false
    private val camThread = HandlerThread("sat-camera").also { it.start() }
    private val camHandler = Handler(camThread.looper)
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var sensorOrientation = 0
    private var frontLens = false
    /**
     * 기기가 원래 방향에서 시계 방향으로 돌아간 각도(0·90·180·270). 사진을 바로 세우는 데 쓴다. 모르면 -1.
     * 카메라 센서 각도만으로 돌리면 가로로 둔 태블릿·휴대폰의 사진이 옆으로 눕는다.
     */
    @Volatile private var deviceDeg = -1
    private val orientation = object : android.view.OrientationEventListener(app) {
        override fun onOrientationChanged(o: Int) {
            if (o != ORIENTATION_UNKNOWN) deviceDeg = ((o + 45) / 90 * 90) % 360
        }
    }
    private var lastGrid: FloatArray? = null
    private var lastFrameAt = 0L
    private var lastMotionAt = 0L
    private var openedAt = 0L
    private val pendingShots = mutableListOf<(ByteArray?) -> Unit>()

    /** 실시간 보기로 화면을 받아 가는 쪽. 카메라 스레드에서 부른다. */
    interface LiveSink {
        /** 앞 장을 다 보내 새 장을 받을 수 있는지. 아니면 변환하지 않고 건너뛴다. */
        fun wantsFrame(): Boolean
        fun offer(frame: LiveFrame)
        /** 카메라를 열 수 없거나 끊겼다. */
        fun cameraFailed()
    }

    @Volatile private var liveSink: LiveSink? = null

    /** 실시간 보기를 붙이거나(null 이면) 뗀다. 붙어 있는 동안 카메라를 열어 둔다. */
    fun setLive(sink: LiveSink?) {
        liveSink = sink
        camHandler.post { if (sink != null) openCamera() else if (!keepOpen()) closeCamera() }
    }

    /** 움직임 감지·찍을 사진·실시간 보기 가운데 하나라도 카메라를 쓰는지. */
    private fun keepOpen() = cameraOn || liveSink != null || pendingShots.isNotEmpty()

    fun apply(vibration: Boolean, sound: Boolean, camera: Boolean) {
        if (vibration != vibrationOn) {
            vibrationOn = vibration
            if (vibration) {
                gravitySeeded = false
                shakeScore = 0f
                vibrationSince = System.currentTimeMillis()
                sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
                    sensorManager.registerListener(accel, it, SensorManager.SENSOR_DELAY_NORMAL)
                }
            } else sensorManager?.unregisterListener(accel)
        }
        if (sound != soundOn) {
            soundOn = sound
            if (sound) startSound()
        }
        // 바뀌지 않았어도 다시 따진다. 권한을 늦게 받았거나 다른 앱이 카메라를 가져갔다 돌려준 뒤 다시 열기 위해서다.
        cameraOn = camera
        camHandler.post { if (camera) openCamera() else if (!keepOpen()) closeCamera() }
    }

    /** 사진 한 장을 찍어 메시로 보낼 만큼 줄인 WebP 를 돌려준다(메인 스레드). 실패하면 null. */
    fun snapshot(done: (ByteArray?) -> Unit) {
        camHandler.post {
            var answered = false
            val shot: (ByteArray?) -> Unit = { b -> if (!answered) { answered = true; main.post { done(b) } } }
            pendingShots += shot
            openCamera()
            // 노출이 맞을 때까지 기다렸다가 다음 프레임에서 찍는다. 시간 제한은 이 요청에만 건다.
            camHandler.postDelayed({
                if (pendingShots.remove(shot)) {
                    shot(null)
                    if (!keepOpen()) closeCamera()
                }
            }, SHOT_TIMEOUT_MS)
        }
    }

    /** 위성을 찾을 수 있게 잠깐 울린다. */
    fun ring() {
        runCatching {
            val tone = ToneGenerator(AudioManager.STREAM_ALARM, 100)
            tone.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 4000)
            main.postDelayed({ tone.release() }, 4500)
        }
    }

    // ---------- 소리 ----------

    @SuppressLint("MissingPermission")
    private fun startSound() {
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            soundOn = false
            return
        }
        if (soundThread?.isAlive == true) return
        soundThread = Thread({
            val rate = 8000
            val size = maxOf(AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), 1600)
            val rec = runCatching { AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size) }.getOrNull()
            if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
                rec?.release()
                return@Thread
            }
            val buf = ShortArray(800) // 0.1초
            var baseline = -1.0
            var lastAt = 0L
            try {
                rec.startRecording()
                while (soundOn) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n <= 0) {
                        // 마이크를 빼앗겼거나 오류가 이어지면 읽기가 기다리지 않고 바로 돌아온다. 쉬지 않고 다시 읽으면 코어 하나를 계속 돌린다.
                        android.os.SystemClock.sleep(READ_RETRY_MS)
                        continue
                    }
                    var sum = 0.0
                    for (i in 0 until n) sum += buf[i].toDouble() * buf[i]
                    val db = 20 * log10(sqrt(sum / n).coerceAtLeast(1.0))
                    // 주변 소음 수준을 천천히 따라가고, 그보다 훨씬 큰 소리만 알린다.
                    baseline = if (baseline < 0) db else baseline * 0.995 + db * 0.005
                    val now = System.currentTimeMillis()
                    if (db - baseline > SOUND_JUMP_DB && db > SOUND_MIN_DB && now - lastAt > EVENT_GAP_MS) {
                        lastAt = now
                        val d = db
                        main.post { onEvent(SatEvent.SOUND, d.toInt(), "+%.0f dB".format(java.util.Locale.US, d - baseline)) }
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "sound watch stopped", t)
            } finally {
                runCatching { rec.stop() }
                rec.release()
            }
        }, "sat-sound").also { it.isDaemon = true; it.start() }
    }

    // ---------- 카메라 (카메라 스레드) ----------

    @SuppressLint("MissingPermission")
    private fun openCamera() {
        if (device != null || opening) return
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            failShots()
            return
        }
        val cm = app.getSystemService(CameraManager::class.java) ?: return failShots()
        val id = runCatching {
            cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK }
                ?: cm.cameraIdList.firstOrNull()
        }.getOrNull() ?: return failShots()
        sensorOrientation = runCatching { cm.getCameraCharacteristics(id).get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0 }.getOrDefault(0)
        frontLens = runCatching { cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT }.getOrDefault(false)
        deviceDeg = -1
        if (orientation.canDetectOrientation()) orientation.enable()
        val r = ImageReader.newInstance(FRAME_W, FRAME_H, ImageFormat.YUV_420_888, 2)
        r.setOnImageAvailableListener({ src -> src.acquireLatestImage()?.use(::onFrame) }, camHandler)
        runCatching { reader?.close() }
        reader = r
        lastGrid = null
        openedAt = System.currentTimeMillis()
        opening = true
        try {
            cm.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    opening = false
                    // 여는 사이 역할이 꺼지고 찍을 사진·실시간 보기도 없으면 바로 닫는다.
                    if (!keepOpen()) {
                        camera.close()
                        closeCamera()
                        return
                    }
                    device = camera
                    startSession(camera, r)
                }

                override fun onDisconnected(camera: CameraDevice) = lost(camera)

                override fun onError(camera: CameraDevice, error: Int) = lost(camera)
            }, camHandler)
        } catch (t: Exception) {
            Log.w(TAG, "camera open failed", t)
            opening = false
            closeCamera()
            failShots()
        }
    }

    /** 다른 앱이 가져갔거나 오류로 끊겼다. 다음 [apply] 때 다시 연다. */
    private fun lost(camera: CameraDevice) {
        opening = false
        camera.close()
        if (device === camera || device == null) {
            device = null
            runCatching { session?.close() }
            session = null
        }
        failShots()
    }

    @Suppress("DEPRECATION") // createCaptureSession(List) 는 API 30 미만 기기에서도 쓴다.
    private fun startSession(camera: CameraDevice, r: ImageReader) {
        runCatching {
            camera.createCaptureSession(listOf(r.surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    session = s
                    val req = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                        addTarget(r.surface)
                        set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                        set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, android.util.Range(5, 15))
                    }
                    runCatching { s.setRepeatingRequest(req.build(), null, camHandler) }
                }

                override fun onConfigureFailed(s: CameraCaptureSession) {
                    closeCamera()
                    failShots()
                }
            }, camHandler)
        }.onFailure { closeCamera(); failShots() }
    }

    private fun onFrame(img: Image) {
        val now = System.currentTimeMillis()
        // 실시간 보기는 감지 간격과 상관없이, 앞 장을 다 보냈을 때마다 새 장을 넘긴다.
        val sink = liveSink
        if (sink != null && now - openedAt > LIVE_SETTLE_MS && sink.wantsFrame()) {
            runCatching { sink.offer(LiveFrame(toNv21(img), img.width, img.height, photoRotation())) }
        }
        if (now - lastFrameAt < FRAME_GAP_MS) return
        lastFrameAt = now
        val settled = now - openedAt > SETTLE_MS
        if (pendingShots.isNotEmpty() && settled) {
            val jpeg = runCatching { toWebp(img) }.getOrNull()
            val shots = pendingShots.toList()
            pendingShots.clear()
            shots.forEach { it(jpeg) }
            if (!keepOpen()) {
                closeCamera()
                return
            }
        }
        if (!cameraOn || !settled) return
        val grid = lumaGrid(img)
        val prev = lastGrid
        lastGrid = grid
        if (prev == null) return
        // 칸마다 밝기 차이를 보고, 전체 밝기 변화(구름·조명)는 빼서 일부 칸만 바뀐 것을 움직임으로 본다.
        val mean = grid.indices.map { grid[it] - prev[it] }.average().toFloat()
        val changed = grid.indices.count { abs(grid[it] - prev[it] - mean) > CELL_DIFF }
        val ratio = changed.toFloat() / grid.size
        if (ratio > MOTION_RATIO && now - lastMotionAt > EVENT_GAP_MS) {
            lastMotionAt = now
            main.post { onEvent(SatEvent.CAMERA_MOTION, (ratio * 100).toInt(), "${(ratio * 100).toInt()}%") }
        }
    }

    private fun lumaGrid(img: Image): FloatArray {
        val plane = img.planes[0]
        val buf = plane.buffer
        val rowStride = plane.rowStride
        val pixStride = plane.pixelStride
        val w = img.width
        val h = img.height
        val out = FloatArray(GRID_W * GRID_H)
        for (gy in 0 until GRID_H) for (gx in 0 until GRID_W) {
            var sum = 0
            var n = 0
            val x0 = gx * w / GRID_W
            val y0 = gy * h / GRID_H
            var y = y0
            while (y < y0 + h / GRID_H) {
                var x = x0
                while (x < x0 + w / GRID_W) {
                    sum += buf.get(y * rowStride + x * pixStride).toInt() and 0xFF
                    n++
                    x += 8
                }
                y += 8
            }
            out[gy * GRID_W + gx] = if (n == 0) 0f else sum.toFloat() / n
        }
        return out
    }

    /** YUV_420_888 → NV21 → JPEG → 회전 → WebP(메시 사진 상한 안). */
    private fun toWebp(img: Image): ByteArray? {
        val w = img.width
        val h = img.height
        val nv21 = toNv21(img)
        val jpeg = ByteArrayOutputStream().also { YuvImage(nv21, ImageFormat.NV21, w, h, null).compressToJpeg(Rect(0, 0, w, h), 85, it) }.toByteArray()
        var bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: return null
        val rotate = photoRotation()
        if (rotate != 0) bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rotate.toFloat()) }, true)
        val format = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
        for (q in intArrayOf(50, 35, 20, 10)) {
            val out = ByteArrayOutputStream()
            bmp.compress(format, q, out)
            if (out.size() <= MeshEngine.MAX_PHOTO_BYTES) return out.toByteArray()
        }
        return null
    }

    /** YUV_420_888 의 세 면을 NV21 한 덩어리로 옮긴다. 한 줄씩 통째로 복사할 수 있으면 그렇게 해 빠르게 한다. */
    private fun toNv21(img: Image): ByteArray {
        val w = img.width
        val h = img.height
        val nv21 = ByteArray(w * h * 3 / 2)
        val y = img.planes[0]
        var pos = 0
        val yb = y.buffer
        for (row in 0 until h) {
            if (y.pixelStride == 1) {
                yb.position(row * y.rowStride)
                yb.get(nv21, pos, w)
                pos += w
            } else for (col in 0 until w) nv21[pos++] = yb.get(row * y.rowStride + col * y.pixelStride)
        }
        yb.rewind()
        val u = img.planes[1]
        val v = img.planes[2]
        for (row in 0 until h / 2) {
            for (col in 0 until w / 2) {
                nv21[pos++] = v.buffer.get(row * v.rowStride + col * v.pixelStride)
                nv21[pos++] = u.buffer.get(row * u.rowStride + col * u.pixelStride)
            }
        }
        return nv21
    }

    /**
     * 사진을 바로 세우려면 돌릴 각도. 센서 각도와 기기를 든 방향을 함께 본다(안드로이드 카메라 문서의 JPEG 방향 계산).
     * 기기를 평평하게 눕혀 방향을 모르면 화면 회전으로 대신한다.
     */
    private fun photoRotation(): Int {
        val dev = deviceDeg.takeIf { it >= 0 } ?: run {
            val rot = runCatching {
                app.getSystemService(android.hardware.display.DisplayManager::class.java)?.getDisplay(android.view.Display.DEFAULT_DISPLAY)?.rotation
            }.getOrNull() ?: 0
            (360 - rot * 90) % 360
        }
        return if (frontLens) (sensorOrientation - dev + 360) % 360 else (sensorOrientation + dev) % 360
    }

    private fun failShots() {
        val shots = pendingShots.toList()
        pendingShots.clear()
        shots.forEach { it(null) }
        liveSink?.let { it.cameraFailed(); liveSink = null }
        if (!keepOpen()) closeCamera()
    }

    private fun closeCamera() {
        // 여는 중이면 onOpened 가 원하는지 다시 보고 닫는다. 여기서 읽개를 닫으면 곧이어 다시 켤 때 닫힌 읽개로 세션을 만든다.
        if (opening) return
        orientation.disable()
        runCatching { session?.close() }
        runCatching { device?.close() }
        runCatching { reader?.close() }
        session = null
        device = null
        reader = null
        lastGrid = null
    }

    private companion object {
        const val TAG = "SatSensors"
        const val SHAKE_MS2 = 1.2f
        const val SOUND_JUMP_DB = 18.0
        const val SOUND_MIN_DB = 50.0
        const val EVENT_GAP_MS = 60_000L
        /** 소리를 읽지 못했을 때 다시 읽기까지 쉬는 시간. 버퍼 하나(0.1초)와 같다. */
        const val READ_RETRY_MS = 100L
        const val VIBRATION_WARMUP_MS = 2_000L
        const val FRAME_W = 640
        const val FRAME_H = 480
        const val FRAME_GAP_MS = 500L
        const val SETTLE_MS = 1500L
        /** 실시간 보기는 노출이 덜 맞아도 빨리 보이는 편이 낫다. */
        const val LIVE_SETTLE_MS = 500L
        const val SHOT_TIMEOUT_MS = 8000L
        const val GRID_W = 16
        const val GRID_H = 12
        const val CELL_DIFF = 18f
        const val MOTION_RATIO = 0.06f
    }
}
