package com.magicconch.survival.llm

import android.content.Context
import android.util.Log
import java.io.File

/** llama.cpp 네이티브 라이브러리를 한 번만 올리고, 이 기기에서 쓸 스레드 수를 정한다. */
object LlamaRuntime {
    private const val TAG = "LlamaRuntime"
    private var loaded: Boolean? = null

    /** 라이브러리가 없거나 이 기기에서 올라가지 않으면 false. 그때는 호환 백엔드(LiteRT)로 넘어간다. */
    @Synchronized
    fun ensure(ctx: Context): Boolean {
        loaded?.let { return it }
        val ok = try {
            System.loadLibrary("magicllama")
            // CPU 변형(libggml-cpu-*.so)은 llama.cpp 가 이 폴더에서 직접 찾아 올린다. 그래서 라이브러리를 APK 밖으로 풀어 둔다.
            LlamaNative.init(LlamaNative.utf8(ctx.applicationInfo.nativeLibraryDir))
            Log.i(TAG, LlamaNative.systemInfo().toString(Charsets.UTF_8))
            true
        } catch (t: Throwable) {
            Log.w(TAG, "llama.cpp unavailable", t)
            false
        }
        loaded = ok
        return ok
    }

    /**
     * 가속 장치. 앞에 있는 것부터 써 본다. [backend]는 충돌 기록에 남기는 이름이다.
     *
     * [maxTokens]는 이 장치에서 쓸 컨텍스트의 상한이다. 메모리가 남아도, 대화 창을 당긴 턴에 입력을 다시 읽는 시간이 길어지지 않게 묶는다.
     * S25 Ultra 에서 잰 입력 처리 속도(토큰/초)는 NPU 가 LFM3 2797 · Gemma 1548, GPU 가 398 · 250, CPU 가 203 · 129 다.
     * 창을 당긴 턴은 컨텍스트의 약 1/4 을 다시 읽으므로 Gemma 기준 NPU 32K 는 5초, GPU 16K 는 16초쯤이다. CPU(8K)도 16초쯤이다.
     *
     * [draftTokens]는 이 장치에서 초안 모델이 한 번에 찍는 토큰 수의 상한이다. Adreno GPU(OpenCL)는 확인 배치가 4 자리
     * (직전 토큰 + 초안 3)를 넘으면 출력층을 느린 커널로 계산하므로 3 으로 묶는다.
     */
    enum class Accel(val backend: String, val lib: String, val devicePrefix: String, val label: String, val maxTokens: Int, val draftTokens: Int) {
        NPU(CrashRecovery.LLAMA_NPU, "libmagicaccel-hexagon.so", "HTP", "NPU", 32000, draftTokens = 4),
        GPU(CrashRecovery.LLAMA_GPU, "libmagicaccel-opencl.so", "GPUOpenCL", "GPU", 16384, draftTokens = 3),
    }

    private val devices = HashMap<Accel, String?>()

    /**
     * [accel]의 장치 이름. 라이브러리가 APK 에 없거나(llama-jni/build-accel.sh 를 돌리지 않은 빌드) 이 기기에 그 장치가 없으면 null.
     * 라이브러리는 올리면서 드라이버를 열기 때문에 기기에 따라 죽을 수 있다. 부르는 쪽이 충돌 표시를 먼저 해 둔다.
     */
    @Synchronized
    fun device(ctx: Context, accel: Accel): String? {
        if (accel in devices) return devices[accel]
        val lib = File(ctx.applicationInfo.nativeLibraryDir, accel.lib)
        val name = try {
            if (lib.exists() && LlamaNative.loadBackend(LlamaNative.utf8(lib.path))) {
                LlamaNative.devices().toString(Charsets.UTF_8).lineSequence().firstOrNull { it.startsWith(accel.devicePrefix) }
            } else null
        } catch (t: Throwable) {
            Log.w(TAG, "${accel.lib} unavailable", t)
            null
        }
        Log.i(TAG, "${accel.label}: ${name ?: "none"}")
        devices[accel] = name
        return name
    }

    fun threads(): Int = performanceCores(
        (0 until Runtime.getRuntime().availableProcessors()).mapNotNull { cpu ->
            runCatching { File("/sys/devices/system/cpu/cpu$cpu/cpufreq/cpuinfo_max_freq").readText().trim().toLong() }.getOrNull()
        },
    )

    /**
     * 코어별 최고 주파수로 추론에 쓸 스레드 수를 정한다. 작은 코어까지 쓰면 큰 코어가 그 속도에 맞춰 기다려 오히려 느려진다.
     *  - 가장 빠른 코어의 77% 에 못 미치는 코어는 작은 코어로 보고 뺀다. 80% 로 잡으면 작은 코어가 없는 Snapdragon 8 Elite(3.53 / 4.47 GHz)에서 둘만 남는다.
     *  - 모두 같으면 구분할 수 없으니 절반만 쓴다.
     *  - 열과 전력 때문에 여섯을 넘기지 않고, 둘 아래로도 내리지 않는다.
     */
    fun performanceCores(maxFreqs: List<Long>): Int {
        if (maxFreqs.isEmpty()) return MIN_THREADS
        val top = maxFreqs.max()
        val big = if (maxFreqs.all { it == top }) maxFreqs.size / 2 else maxFreqs.count { it * 100 >= top * 77 }
        return big.coerceIn(MIN_THREADS, MAX_THREADS)
    }

    private const val MIN_THREADS = 2
    private const val MAX_THREADS = 6
}
