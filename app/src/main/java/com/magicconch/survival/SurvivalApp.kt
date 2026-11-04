package com.magicconch.survival

import android.app.Application
import android.content.ComponentCallbacks2
import com.magicconch.survival.data.Prefs
import com.magicconch.survival.kb.KnowledgeBase
import com.magicconch.survival.llm.LlmEngine
import com.magicconch.survival.llm.ModelManager
import com.magicconch.survival.location.LocationRepo
import com.magicconch.survival.location.TrackStore
import com.magicconch.survival.location.WaypointStore
import com.magicconch.survival.map.MapManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.mapsforge.map.android.graphics.AndroidGraphicFactory

/** 앱 전역 싱글턴 보관소(DI 프레임워크 없이 단순하게). */
class SurvivalApp : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    lateinit var prefs: Prefs
    lateinit var models: ModelManager
    lateinit var llm: LlmEngine
    lateinit var location: LocationRepo
    lateinit var waypoints: WaypointStore
    lateinit var tracks: TrackStore
    lateinit var maps: MapManager
    val kb: KnowledgeBase by lazy { KnowledgeBase.load(this) }

    override fun onCreate() {
        super.onCreate()
        AndroidGraphicFactory.createInstance(this)
        prefs = Prefs(this)
        // 직전 실행에서 모델 초기화 중 네이티브 크래시가 났다면 GPU 백엔드를 끈다.
        if (prefs.llmInitPending) {
            if (prefs.llmInitBackend == "gpu") prefs.gpuBroken = true
            prefs.llmInitPending = false
        }
        models = ModelManager(this, prefs, appScope)
        llm = LlmEngine(this, prefs)
        location = LocationRepo(this)
        waypoints = WaypointStore(this)
        tracks = TrackStore(this)
        maps = MapManager(this, prefs, appScope)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // 앱이 백그라운드로 가고 메모리가 부족해지면 수 GB 를 차지하는 모델부터 내린다.
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) llm.unload()
    }
}
