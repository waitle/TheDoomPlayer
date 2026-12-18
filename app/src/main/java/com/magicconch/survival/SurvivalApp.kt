package com.magicconch.survival

import kotlinx.coroutines.launch
import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.ComponentCallbacks2
import android.os.Build
import com.magicconch.survival.data.BackupLogic
import com.magicconch.survival.data.Prefs
import com.magicconch.survival.kb.KnowledgeBase
import com.magicconch.survival.kb.PackManager
import com.magicconch.survival.kb.load
import com.magicconch.survival.llm.CrashRecovery
import com.magicconch.survival.llm.LlmEngine
import com.magicconch.survival.llm.ModelManager
import com.magicconch.survival.map.DrawingStore
import com.magicconch.survival.location.LocationRepo
import com.magicconch.survival.location.TrackStore
import com.magicconch.survival.location.WaypointStore
import com.magicconch.survival.map.MapManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** 앱 전역 싱글턴 보관소(DI 프레임워크 없이 단순하게). */
class SurvivalApp : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    lateinit var prefs: Prefs
    lateinit var disasterMode: com.magicconch.survival.appearance.DisasterMode
    /** 재난 모드의 절전·재난 종류 상태. 절전 객체가 지연 생성이라 첫 접근 때 만든다. */
    val disasterState: com.magicconch.survival.appearance.DisasterState by lazy {
        com.magicconch.survival.appearance.DisasterState(prefs, disasterMode, power)
    }
    lateinit var drawings: DrawingStore
    lateinit var models: ModelManager
    lateinit var llm: LlmEngine
    lateinit var location: LocationRepo
    lateinit var waypoints: WaypointStore
    lateinit var tracks: TrackStore
    lateinit var supplies: com.magicconch.survival.tools.SupplyStore
    lateinit var diary: com.magicconch.survival.diary.DiaryStore
    lateinit var maps: MapManager
    /** 길찾기 데이터와 기기 안 길찾기. */
    lateinit var routes: com.magicconch.survival.map.RouteData
    val kb: KnowledgeBase by lazy { KnowledgeBase.load(this) }
    /** AI 대화 기록. 대화 화면을 열 때 처음 읽는다. */
    val chatHistory: com.magicconch.survival.ui.ChatHistoryStore by lazy { com.magicconch.survival.ui.ChatHistoryStore(this) }
    val guideText: com.magicconch.survival.kb.GuideTranslations by lazy { com.magicconch.survival.kb.GuideTranslations(this) }
    /** 내려받거나 가져온 자료 팩. 내장 가이드와 함께 대화 근거로 쓴다. */
    lateinit var packs: PackManager
    /** 사용자가 고른 폴더(장비 설명서·개인 자료)로 만든 자료 팩. 앱을 열 때 바뀐 파일이 있으면 다시 만든다. */
    lateinit var userDocs: com.magicconch.survival.kb.UserDocsPack
    /** 각인·제품명으로 약을 찾는 데 쓰는 약 팩. */
    val drugs: com.magicconch.survival.kb.DrugPackManager by lazy { com.magicconch.survival.kb.DrugPackManager(this, appScope) }
    val drugImages: com.magicconch.survival.kb.DrugImageManager by lazy { com.magicconch.survival.kb.DrugImageManager(this, prefs, appScope) }
    val drugDocs: com.magicconch.survival.kb.DrugDocManager by lazy { com.magicconch.survival.kb.DrugDocManager(this, prefs, appScope) }
    val mesh: com.magicconch.survival.mesh.MeshManager by lazy { com.magicconch.survival.mesh.MeshManager(this) }
    val meshtastic: com.magicconch.survival.mesh.MeshtasticNodes by lazy { com.magicconch.survival.mesh.MeshtasticNodes(this) }
    val battery: com.magicconch.survival.beacon.BatteryTracker by lazy { com.magicconch.survival.beacon.BatteryTracker(this, prefs) }
    /** 절전 모드 상태. 직접 켠 것과 배터리 부족으로 자동 켜진 것을 합친 [com.magicconch.survival.power.PowerSaver.active] 를 본다. */
    val power: com.magicconch.survival.power.PowerSaver by lazy { com.magicconch.survival.power.PowerSaver(prefs, battery.state, appScope) }
    val beacon: com.magicconch.survival.beacon.BeaconManager by lazy { com.magicconch.survival.beacon.BeaconManager(this, prefs) }
    /** 기압 센서와 기록. 고도계 화면과 백그라운드 모니터링이 함께 쓴다. */
    val altimeter: com.magicconch.survival.tools.AltimeterMonitor by lazy { com.magicconch.survival.tools.AltimeterMonitor(this, prefs) }
    /** 구조자에게 보여 줄 의료 정보 카드. */
    val medical: com.magicconch.survival.tools.MedicalStore by lazy { com.magicconch.survival.tools.MedicalStore(this) }
    /** 귀환 예정·무응답 감지 상태. */
    val checkIn: com.magicconch.survival.safety.CheckInManager by lazy { com.magicconch.survival.safety.CheckInManager(prefs) }
    /** 대피소·AED·급수 위치 팩. */
    val places: com.magicconch.survival.kb.PlacePackManager by lazy { com.magicconch.survival.kb.PlacePackManager(this, prefs, appScope) }
    /** 도감 팩(독버섯·식용 식물·독초·뱀·위험 동물·매듭 사진). */
    val fieldGuide: com.magicconch.survival.kb.FieldGuidePackManager by lazy { com.magicconch.survival.kb.FieldGuidePackManager(this, prefs, appScope) }
    val fieldGuideVision: com.magicconch.survival.kb.VisionModelPack by lazy { com.magicconch.survival.kb.VisionModelPack(this, prefs, appScope) }
    val transfer: com.magicconch.survival.transfer.TransferManager by lazy { com.magicconch.survival.transfer.TransferManager(this) }
    val finder: com.magicconch.survival.ranging.BeaconFinder by lazy { com.magicconch.survival.ranging.BeaconFinder(this) }
    val radar: com.magicconch.survival.ranging.RadarManager by lazy { com.magicconch.survival.ranging.RadarManager(this) }
    /** 남는 휴대폰을 위성(중계·대리 비콘·초소·AI·백업 보관)으로 쓰는 기능. 주인 쪽과 위성 쪽을 함께 다룬다. */
    val satellite: com.magicconch.survival.satellite.SatelliteManager by lazy { com.magicconch.survival.satellite.SatelliteManager(this) }
    /** 알림에서 열 화면. 내비게이션이 준비되면 꺼내서 이동한다. */
    val pendingRoute = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    /** 채팅의 대전 초대. 게임 화면이 열리면 꺼내서 대기실에 바로 들어간다. */
    val pendingInvite = kotlinx.coroutines.flow.MutableStateFlow<com.magicconch.survival.game.nest.Invite?>(null)
    /** 홈에서 적은 질문. AI 탭이 열리면 꺼내서 보낸다. */
    val pendingForecast = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val pendingChatQuestion = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    override fun onCreate() {
        super.onCreate()
        com.magicconch.survival.ranging.RadarManager.clearStaleNotification(this)
        prefs = Prefs(this)
        BackupLogic.recover(filesDir, prefs)
        com.magicconch.survival.data.Downloads.anyNetwork = { !prefs.wifiOnly }
        disasterMode = com.magicconch.survival.appearance.DisasterMode(this, prefs)
        if (!disasterMode.restoreIcon()) android.util.Log.w("DisasterMode", "Could not restore launcher icon")
        recoverFromLlmDeath()
        // 새로 뜬 프로세스에는 결정 모델이 올라와 있지 않다. 앞 실행이 남긴 표시는 위에서 썼으니 지운다(올릴 때 다시 적는다).
        if (prefs.decisionResident) prefs.decisionResident = false
        models =ModelManager(this, prefs, appScope)
        llm = LlmEngine(this, prefs) { power.isActive }
        location = LocationRepo(this, prefs, appScope)
        waypoints = WaypointStore(this)
        tracks = TrackStore(this)
        drawings = DrawingStore(this)
        supplies = com.magicconch.survival.tools.SupplyStore(this) { prefs.supplyPeople }
        com.magicconch.survival.tools.SupplyAlerts.schedule(this, keepExisting = true)
        diary = com.magicconch.survival.diary.DiaryStore(this)
        maps = MapManager(this, prefs, appScope)
        routes = com.magicconch.survival.map.RouteData(this, prefs, appScope, maps)
        packs = PackManager(this, prefs, appScope)
        userDocs = com.magicconch.survival.kb.UserDocsPack(this, prefs, appScope, packs)
        battery.start(appScope, power.active)
        // 위성으로 쓰는 기기(또는 위성을 둔 주인)는 앱이 다시 떠도 바로 역할을 이어 간다.
        if (!prefs.getString("sat_owner").isNullOrEmpty() || prefs.getSet("sat_owned").isNotEmpty()) appScope.launch { satellite }
    }

    /** 직전 실행이 모델을 올리거나 답하다 죽었다면, 다음에 같은 곳에서 죽지 않도록 설정을 낮춘다. */
    private fun recoverFromLlmDeath() {
        val initializing = prefs.llmInitPending
        val answering = prefs.llmAnsweringTokens
        val judging = prefs.llmJudging
        val deciding = prefs.decisionBusy
        if (!initializing && answering == 0 && !judging && deciding.isEmpty()) return
        val death = lastDeath()
        // 결정 모델 쪽부터 가린다: 그것이 일하던 장치, 올리다 끊긴 장치, 올려 둔 채 메모리가 모자랐던 경우.
        // 결정 모델을 탓했으면 대화 모델의 설정은 이번에는 그대로 둔다(CrashRecovery.afterDecision).
        val decision = CrashRecovery.afterDecision(death, deciding, prefs.decisionInterrupted, initializing, answering, judging, prefs.decisionResident)
        if (deciding.isNotEmpty()) prefs.decisionBusy = ""
        decision.broken.forEach { prefs.markDecisionBroken(it) }
        if (decision.interrupted != prefs.decisionInterrupted) prefs.decisionInterrupted = decision.interrupted
        if (decision.crowded) prefs.decisionResident = false
        if (decision.done) {
            if (judging) prefs.llmJudging = false
            if (answering != 0) prefs.llmAnsweringTokens = 0
            return
        }
        if (judging) {
            // 판단은 답을 만들기 전에 끝나므로 이 표시가 남았다면 판단 도중에 끝난 것이다. 장치와 크기는 그대로 둔다.
            prefs.llmJudging = false
            // 결정 모델과 같이 읽던 중이었으면 새 경로인 결정 모델부터 뺐다. 대화 모델의 판단기는 한 번 더 지켜본다.
            if (deciding.isEmpty() && CrashRecovery.judgeSuspect(death, judging)) prefs.judgeBroken = true
            if (!initializing && answering == 0) return
        }
        if (CrashRecovery.draftSuspect(death, prefs.llmInitBackend, prefs.llmInitDraft)) {
            prefs.useMtp = false
            prefs.llmInitDraft = false
            prefs.llmInitPending = false
            prefs.llmInitTokens = 0
            prefs.llmAnsweringTokens = 0
            return
        }
        if (initializing) {
            val action = CrashRecovery.afterInit(death, prefs.llmInitTokens, prefs.llmInitBackend)
            if (action.ceiling > 0) prefs.contextCeiling = action.ceiling
            if (action.disableMtp) prefs.useMtp = false
            if (action.disableGpu) prefs.gpuBroken = true
            if (action.disableLlama) prefs.llamaBroken = true
            if (action.disableAccel.isNotEmpty()) prefs.markLlamaAccelBroken(action.disableAccel)
            if (action.accelCeiling > 0) prefs.setLlamaAccelCeiling(prefs.llmInitBackend, action.accelCeiling)
            val interrupted = CrashRecovery.interruptedAccel(death, prefs.llmInitBackend)
            if (interrupted.isNotEmpty() && interrupted == prefs.llmInitInterrupted) {
                prefs.markLlamaAccelBroken(interrupted)
                prefs.llmInitInterrupted = ""
            } else {
                prefs.llmInitInterrupted = interrupted
            }
            prefs.llmInitPending = false
            prefs.llmInitTokens = 0
        }
        if (CrashRecovery.llamaBrokenAfterAnswering(death, answering, prefs.llmInitBackend)) prefs.llamaBroken = true
        if (answering > 0 && CrashRecovery.accelBrokenAfterAnswering(death, answering, prefs.llmInitBackend)) prefs.markLlamaAccelBroken(prefs.llmInitBackend)
        val accelCeiling = CrashRecovery.accelCeilingAfterAnswering(death, answering, prefs.llmInitBackend)
        if (accelCeiling > 0) prefs.setLlamaAccelCeiling(prefs.llmInitBackend, accelCeiling)
        val ceiling = CrashRecovery.afterAnswering(death, answering, prefs.llmInitBackend)
        if (ceiling > 0) prefs.contextCeiling = ceiling
        prefs.llmAnsweringTokens = 0
    }

    private fun lastDeath(): CrashRecovery.Death {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return CrashRecovery.Death.UNKNOWN
        val exit = getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(packageName, 0, 1).firstOrNull()
            ?: return CrashRecovery.Death.UNKNOWN
        return when (exit.reason) {
            ApplicationExitInfo.REASON_LOW_MEMORY -> CrashRecovery.Death.LOW_MEMORY
            ApplicationExitInfo.REASON_CRASH_NATIVE -> CrashRecovery.Death.NATIVE_CRASH
            // 메모리 부족 보고를 지원하지 않는 기기에서는 저메모리 종료가 신호로 기록된다.
            ApplicationExitInfo.REASON_SIGNALED ->
                if (ActivityManager.isLowMemoryKillReportSupported()) CrashRecovery.Death.UNKNOWN else CrashRecovery.Death.LOW_MEMORY
            ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_UNKNOWN -> CrashRecovery.Death.UNKNOWN
            else -> CrashRecovery.Death.NOT_A_CRASH
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // 앱이 백그라운드로 가고 메모리가 부족해지면 수 GB 를 차지하는 모델부터 내린다.
        // 답을 만드는 중에는 잠깐 다른 앱을 본 것만으로 끊지 않는다. 시스템이 정말 메모리를 비우라는 단계(COMPLETE)에서만 중단하고 내린다.
        if (level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE || (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND && !llm.isGenerating)) llm.unload()
        // 화면이 가려지면 목록용으로 기억해 둔 경로 점들과 장소 검색 결과도 비운다. 다시 열면 다시 읽는다.
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            tracks.trimCache()
            com.magicconch.survival.map.PoiSearch.trimCache()
        }
    }
}
