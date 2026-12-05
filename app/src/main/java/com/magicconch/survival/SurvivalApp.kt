package com.magicconch.survival

import android.app.Application; import android.content.ComponentCallbacks2; import com.magicconch.survival.data.Prefs; import com.magicconch.survival.kb.KnowledgeBase
import com.magicconch.survival.llm.LlmEngine; import com.magicconch.survival.llm.ModelManager; import com.magicconch.survival.location.*
import com.magicconch.survival.map.MapManager; import kotlinx.coroutines.*; import org.mapsforge.map.android.graphics.AndroidGraphicFactory

/** 앱 전역 싱글턴 보관소(DI 프레임워크 없이). 모두 첫 사용 시 생성된다. */
class SurvivalApp : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val prefs by lazy { Prefs(this) }
    val models by lazy { ModelManager(this, prefs, appScope) }
    val llm by lazy { LlmEngine(this, prefs) }
    val location by lazy { LocationRepo(this) }
    val waypoints by lazy { WaypointStore(this) }
    val tracks by lazy { TrackStore(this) }
    val maps by lazy { MapManager(this, prefs, appScope) }
    val kb: KnowledgeBase by lazy { KnowledgeBase.load(this) }

    override fun onCreate() {
        super.onCreate()
        AndroidGraphicFactory.createInstance(this) // Mapsforge 사용 전 필수
        // 직전 실행에서 모델 초기화 중 네이티브 크래시가 났다면 GPU 백엔드를 끈다.
        if (prefs.llmInitPending) { if (prefs.llmInitBackend == "gpu") prefs.gpuBroken = true; prefs.llmInitPending = false }
    }

    override fun onTrimMemory(level: Int) { // 백그라운드 메모리 부족 시 수 GB 모델부터 내린다
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) llm.unload()
    }
}
