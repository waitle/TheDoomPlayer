package com.magicconch.survival.data

import android.content.Context
import androidx.core.content.edit

/** 가벼운 설정 저장소. 서버·계정 없이 기기 안에만 저장한다. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("magic_conch", Context.MODE_PRIVATE)

    /** auto = GPU 시도 후 실패하면 CPU, cpu, gpu */
    var backendMode: String
        get() = sp.getString("backend", "auto") ?: "auto"
        set(v) = sp.edit { putString("backend", v) }

    /** 직전 모델 초기화 도중 앱이 죽었는지 판별하는 플래그(네이티브 크래시 방어). */
    var llmInitPending: Boolean
        get() = sp.getBoolean("llm_init_pending", false)
        set(v) = sp.edit(commit = true) { putBoolean("llm_init_pending", v) }

    var llmInitBackend: String
        get() = sp.getString("llm_init_backend", "") ?: ""
        set(v) = sp.edit(commit = true) { putString("llm_init_backend", v) }

    /** 마지막으로 올린 llama.cpp 모델에 초안 모델(MTP)을 붙였는지. 그 상태로 네이티브 코드가 죽으면 초안부터 끈다. */
    var llmInitDraft: Boolean
        get() = sp.getBoolean("llm_init_draft", false)
        set(v) = sp.edit(commit = true) { putBoolean("llm_init_draft", v) }

    /** 직전 초기화가 시도하던 컨텍스트 크기. 메모리로 크기를 정하는 모델만 기록하고, 고정 크기면 0 이다. */
    var llmInitTokens: Int
        get() = sp.getInt("llm_init_tokens", 0)
        set(v) = sp.edit(commit = true) { putInt("llm_init_tokens", v) }

    /** 지금 답을 만드는 중인 컨텍스트 크기. 답하지 않을 때는 0 이다. 답하다 메모리 부족으로 죽었는지 다음 실행에서 가리는 데 쓴다. */
    /** 직전에 올리다 충돌 없이 끊긴 llama.cpp 가속 장치의 이름. 같은 장치에서 또 끊기면 그 장치를 끈다. */
    var llmInitInterrupted: String
        get() = sp.getString("llm_init_interrupted", "") ?: ""
        set(v) = sp.edit(commit = true) { putString("llm_init_interrupted", v) }

    var llmAnsweringTokens: Int
        get() = sp.getInt("llm_answering_tokens", 0)
        set(v) = sp.edit(commit = true) { putInt("llm_answering_tokens", v) }

    /**
     * 지금 판단기를 돌리는 중인지(턴을 조립하며 대화 모델에게 보기를 고르게 하는 동안). 이 표시가 남은 채로 앱이 죽었으면
     * 다음 실행에서 판단기를 끈다([judgeBroken]).
     */
    var llmJudging: Boolean
        get() = sp.getBoolean("llm_judging", false)
        set(v) = sp.edit(commit = true) { putBoolean("llm_judging", v) }

    /**
     * 판단기를 돌리다 앱이 죽은 기기. 판단 없이 낱말 규칙만으로 턴을 조립한다(답은 그대로 나온다).
     * 업데이트로 고쳐질 수 있어 7일 뒤 다시 시도한다.
     */
    var judgeBroken: Boolean
        get() = System.currentTimeMillis() < sp.getLong("judge_broken_until", 0L)
        set(v) = sp.edit(commit = true) { putLong("judge_broken_until", if (v) System.currentTimeMillis() + 7 * 86_400_000L else 0L) }

    /**
     * 판단 물음을 누가 읽을지([com.magicconch.survival.llm.JudgeRoute.AUTO] 자동, DECISION 결정 모델, BLEND 둘 다).
     * 결정 모델을 받아 두지 않았으면 쓰이지 않는다. 누가 읽는지는 턴마다 정하므로 둘 다 올라와 있으면 바로 바뀌고,
     * 결정 모델을 새로 올리거나 쓰이지 않게 된 것을 내리는 일은 모델을 다시 올릴 때 한다.
     */
    var judgeSource: Int
        get() = sp.getInt("judge_source", 0)
        set(v) = sp.edit { putInt("judge_source", v) }

    /**
     * 결정 모델을 올리거나 그것으로 판단하는 중인 장치의 이름(llama-npu / llama-gpu / llama). 쉬는 동안에는 비어 있다.
     * 올리는 동안에는 뒤에 표시가 붙는다(CrashRecovery.decisionLoading). llama.cpp 라이브러리를 올리는 동안에도 llama 로 적는다.
     * 이 표시가 남은 채로 앱이 죽었으면 다음 실행에서 그 장치에는 결정 모델을 올리지 않는다([decisionBroken]).
     */
    var decisionBusy: String
        get() = sp.getString("decision_busy", "") ?: ""
        set(v) = sp.edit(commit = true) { putString("decision_busy", v) }

    /** 직전에 결정 모델을 올리다 충돌 없이 끊긴 장치의 이름. 같은 장치에서 또 끊기면 그 장치를 뺀다. */
    var decisionInterrupted: String
        get() = sp.getString("decision_interrupted", "") ?: ""
        set(v) = sp.edit(commit = true) { putString("decision_interrupted", v) }

    /** 결정 모델이 올라와 있는지. 그 채로 답하거나 판단하다 메모리 부족으로 죽었으면 다음 실행에서 결정 모델부터 뺀다. */
    var decisionResident: Boolean
        get() = sp.getBoolean("decision_resident", false)
        set(v) = sp.edit(commit = true) { putBoolean("decision_resident", v) }

    /** 결정 모델이 [backend]에서 앱을 죽였는지. 대화 모델은 그 장치를 그대로 쓴다. 7일 뒤 다시 시도한다. */
    fun decisionBroken(backend: String): Boolean = System.currentTimeMillis() < sp.getLong("decision_broken_until_$backend", 0L)

    fun markDecisionBroken(backend: String) = sp.edit(commit = true) { putLong("decision_broken_until_$backend", System.currentTimeMillis() + 7 * 86_400_000L) }

    /** 이 크기를 넘기면 죽었던 기기의 임시 상한. 0 이면 없다. 메모리 상황은 변하므로 7일이 지나면 풀린다. */
    var contextCeiling: Int
        get() = if (System.currentTimeMillis() < sp.getLong("ctx_ceiling_until", 0L)) sp.getInt("ctx_ceiling", 0) else 0
        set(v) = sp.edit(commit = true) {
            putInt("ctx_ceiling", v)
            putLong("ctx_ceiling_until", System.currentTimeMillis() + 7 * 86_400_000L)
        }

    /**
     * 메모리 배치에서 사용자가 정한 대화 기억(컨텍스트) 크기. 0 이면 정하지 않았다(여유 메모리로 고른다).
     * 엔진은 이것과 [contextCeiling] 중 작은 쪽을 상한으로 쓴다(MemoryPool.ceiling).
     */
    var contextLimit: Int
        get() = sp.getInt("ctx_limit", 0)
        set(v) = sp.edit { putInt("ctx_limit", v) }

    /** 메모리 배치에서 결정 모델을 풀에 넣어 두었는지. 빼 두면 받아 두었어도 올리지 않는다. */
    var decisionPlaced: Boolean
        get() = sp.getBoolean("decision_placed", true)
        set(v) = sp.edit { putBoolean("decision_placed", v) }

    /** 메모리 배치에서 사용자가 정한 풀 크기(바이트). 0 이면 자동(지금 남은 메모리 + 올려 둔 모델). */
    var aiPoolBytes: Long
        get() = sp.getLong("ai_pool_bytes", 0L)
        set(v) = sp.edit { putLong("ai_pool_bytes", v) }

    /** 가속 장치에 올렸을 때 잰 모델 [id] 의 토큰당 KV 캐시 크기. 재지 않았으면 0. */
    fun kvPerToken(id: String): Long = sp.getLong("kv_per_token_$id", 0L)

    fun setKvPerToken(id: String, bytes: Long) = sp.edit { putLong("kv_per_token_$id", bytes) }

    var gpuBroken: Boolean
        get() = sp.getBoolean("gpu_broken", false)
        set(v) = sp.edit(commit = true) { putBoolean("gpu_broken", v) }

    /** llama.cpp 가 가장 작은 컨텍스트에서도 앱을 죽인 기기. 호환 백엔드(LiteRT)로 돌린다. 업데이트로 고쳐질 수 있어 7일 뒤 다시 시도한다. */
    var llamaBroken: Boolean
        get() = System.currentTimeMillis() < sp.getLong("llama_broken_until", 0L)
        set(v) = sp.edit(commit = true) { putLong("llama_broken_until", if (v) System.currentTimeMillis() + 7 * 86_400_000L else 0L) }

    /** llama.cpp 의 가속 장치([backend] = llama-npu / llama-gpu)가 이 기기에서 앱을 죽였는지. 7일 뒤 다시 시도한다. */
    fun llamaAccelBroken(backend: String): Boolean = System.currentTimeMillis() < sp.getLong("llama_broken_until_$backend", 0L)

    fun markLlamaAccelBroken(backend: String) = sp.edit(commit = true) { putLong("llama_broken_until_$backend", System.currentTimeMillis() + 7 * 86_400_000L) }

    /** 가속 장치 [backend] 가 이 크기를 넘겨 메모리 부족으로 죽었을 때의 임시 상한. 0 이면 없다. 7일이 지나면 풀린다. */
    fun llamaAccelCeiling(backend: String): Int =
        if (System.currentTimeMillis() < sp.getLong("llama_ceiling_until_$backend", 0L)) sp.getInt("llama_ceiling_$backend", 0) else 0

    fun setLlamaAccelCeiling(backend: String, tokens: Int) = sp.edit(commit = true) {
        putInt("llama_ceiling_$backend", tokens)
        putLong("llama_ceiling_until_$backend", System.currentTimeMillis() + 7 * 86_400_000L)
    }

    var thinking: Boolean
        get() = sp.getBoolean("thinking", false)
        set(v) = sp.edit { putBoolean("thinking", v) }

    /** 답보다 먼저 판단 메모를 쓰게 한다(AgentInput.memo). 답이 1.6배쯤 길게 걸려 기본은 끈다. */
    var judgmentMemo: Boolean
        get() = sp.getBoolean("judgment_memo", false)
        set(v) = sp.edit { putBoolean("judgment_memo", v) }

    /**
     * 답을 쓰기 전에 의도와 급한 정도를 읽고 결정을 먼저 내린다(DecisionTurn). 판단기를 쓸 수 있는 모델과 구성에서만 달라지고,
     * 그 밖에는 켜 두어도 낱말 규칙 엔진이 답한다. 판단을 한 번 더 써서 답의 첫 글자가 조금 늦게 나온다(docs/AI_DECISION.md).
     */
    var decisionEngine: Boolean
        get() = sp.getBoolean("decision_engine", true)
        set(v) = sp.edit { putBoolean("decision_engine", v) }

    var maxOutputTokens: Int
        get() = sp.getInt("max_out", 1200)
        set(v) = sp.edit { putInt("max_out", v) }

    /** 추측 디코딩(MTP). 드래프트 모델이 들어 있는 모델에서만 효과가 있다. 기본 켜짐. */
    var useMtp: Boolean
        get() = sp.getBoolean("use_mtp", true)
        set(v) = sp.edit { putBoolean("use_mtp", v) }

    var useRag: Boolean
        get() = sp.getBoolean("use_rag", true)
        set(v) = sp.edit { putBoolean("use_rag", v) }

    /** AI 가 질문과 관련 있을 때 일지를 참고하는지. 기기 안에서만 처리되지만 사적인 기록이라 끌 수 있게 한다. */
    var aiReadsDiary: Boolean
        get() = sp.getBoolean("ai_reads_diary", true)
        set(v) = sp.edit { putBoolean("ai_reads_diary", v) }

    var coordDms: Boolean
        get() = sp.getBoolean("coord_dms", false)
        set(v) = sp.edit { putBoolean("coord_dms", v) }

    var blackTheme: Boolean
        get() = sp.getBoolean("black_theme", false)
        set(v) = sp.edit { putBoolean("black_theme", v) }

    var disasterMode: Boolean
        get() = sp.getBoolean("disaster_mode", false)
        set(v) = sp.edit(commit = true) { putBoolean("disaster_mode", v) }

    /** 재난문자 알림을 보면 재난 모드를 켤지 알림으로 묻는다. 알림 접근 권한이 있어야 동작한다. */
    var alertPrompt: Boolean
        get() = sp.getBoolean("alert_prompt", true)
        set(v) = sp.edit { putBoolean("alert_prompt", v) }

    /** 화면 모드: "dark"(기본), "light"(햇빛용 밝은 화면), "red"(적색 야간). */
    var themeMode: String
        get() = sp.getString("theme_mode", "dark") ?: "dark"
        set(v) = sp.edit { putString("theme_mode", v) }

    /** 어두운 화면의 세부 모드: "off", "green"(극한 효율), "red"(암실). */
    var darkVariant: String
        get() = sp.getString("dark_variant", if (themeMode == "red") "red" else "off") ?: "off"
        set(v) = sp.edit { putString("dark_variant", v) }

    /** 생존물품 남은 날 계산의 인원(명). */
    var supplyPeople: Int
        get() = sp.getInt("supply_people", 1).coerceIn(1, 99)
        set(v) = sp.edit { putInt("supply_people", v.coerceIn(1, 99)) }

    /** 유통기한 임박·부족 물품을 하루 한 번 알림으로 알릴지. */
    var supplyAlerts: Boolean
        get() = sp.getBoolean("supply_alerts", true)
        set(v) = sp.edit { putBoolean("supply_alerts", v) }

    /** 유통기한이 며칠 남았을 때부터 '임박'으로 보고 알릴지. 물품 화면·홈·준비 점검의 임박 표시도 이 값을 따른다. */
    var supplyExpiryDays: Int
        get() = sp.getInt("supply_expiry_days", 30).coerceIn(1, 365)
        set(v) = sp.edit { putInt("supply_expiry_days", v.coerceIn(1, 365)) }

    /** 물품 전체를 점검하라는 알림의 주기(개월). 0 이면 끔. */
    var supplyReviewMonths: Int
        get() = sp.getInt("supply_review_months", 6).coerceIn(0, 120)
        set(v) = sp.edit { putInt("supply_review_months", v.coerceIn(0, 120)) }

    /** 정기 점검 주기를 세기 시작한 시각(ms). 0 이면 아직 세지 않았다. */
    var supplyReviewAt: Long
        get() = sp.getLong("supply_review_at", 0L)
        set(v) = sp.edit { putLong("supply_review_at", v) }

    /** 마지막으로 물품을 점검한 시각. 놓친 점검을 따라잡는 데 쓴다. */
    var supplyCheckedAt: Long
        get() = sp.getLong("supply_checked_at", 0L)
        set(v) = sp.edit { putLong("supply_checked_at", v) }

    /** 물품 목록을 보관 위치별로 나눠 보는지. */
    var supplyByLocation: Boolean
        get() = sp.getBoolean("supply_by_location", false)
        set(v) = sp.edit { putBoolean("supply_by_location", v) }

    /** 이름·단위가 같은 물품을 한 줄로 묶어 보는지. */
    var supplyGroupSame: Boolean
        get() = sp.getBoolean("supply_group_same", true)
        set(v) = sp.edit { putBoolean("supply_group_same", v) }

    /** 이미 알린 물품 상태의 키. 같은 상태를 날마다 다시 알리지 않으려고 둔다. */
    var supplyAlertSeen: Set<String>
        get() = getSet("supply_alert_seen")
        set(v) = putSet("supply_alert_seen", v)

    /** 도구 탭의 종류(그룹) 순서. 비어 있으면 기본 순서. */
    var toolGroupOrder: List<String>
        get() = sp.getString("tool_group_order", "").orEmpty().split(',').filter { it.isNotBlank() }
        set(v) = sp.edit { putString("tool_group_order", v.joinToString(",")) }

    /** 나침반 화면이 보이는 동안 화면을 켜 둘지. */
    var compassKeepOn: Boolean
        get() = sp.getBoolean("compass_keep_on", false)
        set(v) = sp.edit { putBoolean("compass_keep_on", v) }

    /** 방위를 밀(6400)로 보일지. 끄면 도. */
    var bearingMils: Boolean
        get() = sp.getBoolean("bearing_mils", false)
        set(v) = sp.edit { putBoolean("bearing_mils", v) }

    /** 보폭 추측항법에 쓰는 한 걸음 길이(m). */
    var paceStrideM: Float
        get() = sp.getFloat("pace_stride_m", com.magicconch.survival.tools.DeadReckoning.DEFAULT_STRIDE_M.toFloat())
        set(v) = sp.edit { putFloat("pace_stride_m", v) }

    /** 나침반 목표(지점이 아닌 좌표): "위도,경도,이름". 비어 있으면 없음. */
    var compassTarget: String
        get() = sp.getString("compass_target", "").orEmpty()
        set(v) = sp.edit { putString("compass_target", v) }

    /** 앱 글자 배율. 휴대폰 글자 크기 설정에 곱한다. */
    var textScale: Float
        get() = sp.getFloat("text_scale", 1f).coerceIn(1f, 1.3f)
        set(v) = sp.edit { putFloat("text_scale", v) }

    /** 도구 탭에서 최근에 연 도구의 경로(최근 것이 앞). */
    var toolRecent: List<String>
        get() = sp.getString("tool_recent", "").orEmpty().split(',').filter { it.isNotBlank() }
        set(v) = sp.edit { putString("tool_recent", v.joinToString(",")) }

    /** 도구 탭 위에 최근 사용한 도구 줄을 보일지. */
    var toolRecentShown: Boolean
        get() = sp.getBoolean("tool_recent_shown", true)
        set(v) = sp.edit { putBoolean("tool_recent_shown", v) }

    var gpsOff: Boolean
        get() = sp.getBoolean("gps_off", false)
        set(v) = sp.edit { putBoolean("gps_off", v) }

    var powerSaver: Boolean
        get() = sp.getBoolean("power_saver", false)
        set(v) = sp.edit { putBoolean("power_saver", v) }

    /** 배터리가 [com.magicconch.survival.power.PowerPolicy.AUTO_THRESHOLD_PERCENT]% 이하이고 충전 중이 아니면 절전 모드를 자동으로 켠다. */
    var autoPowerSaver: Boolean
        get() = sp.getBoolean("auto_power_saver", false)
        set(v) = sp.edit { putBoolean("auto_power_saver", v) }

    /** "system"(기본, 휴대폰 언어를 따름) 또는 언어 코드. */
    var language: String
        get() = sp.getString("language", "system") ?: "system"
        set(v) = sp.edit(commit = true) { putString("language", v) }

    var wifiOnly: Boolean
        get() = sp.getBoolean("wifi_only", true)
        set(v) = sp.edit { putBoolean("wifi_only", v) }

    /** Meshtastic(LoRa) 연동(베타). 켜면 설정에서 노드를 찾고 페어링할 수 있다. */
    var meshtasticEnabled: Boolean
        get() = sp.getBoolean("mt_enabled", false)
        set(v) = sp.edit { putBoolean("mt_enabled", v) }

    /** 페어링한 Meshtastic 노드의 BLE 주소. 없으면 빈 문자열. */
    var meshtasticAddress: String
        get() = sp.getString("mt_address", "") ?: ""
        set(v) = sp.edit { putString("mt_address", v) }

    var meshtasticName: String
        get() = sp.getString("mt_name", "") ?: ""
        set(v) = sp.edit { putString("mt_name", v) }

    /** 앱 패킷을 실어 보낼 노드의 채널 번호(0~7). */
    var meshtasticChannel: Int
        get() = sp.getInt("mt_channel", 0)
        set(v) = sp.edit { putInt("mt_channel", v.coerceIn(0, 7)) }

    /** LoRa로도 보낼 방 종류. 1:1·그룹·SOS는 기본으로 켜고, 아무나 쓰는 공개 채널은 대역을 아끼려 끈다. */
    var meshtasticDm: Boolean
        get() = sp.getBoolean("mt_dm", true)
        set(v) = sp.edit { putBoolean("mt_dm", v) }

    var meshtasticGroup: Boolean
        get() = sp.getBoolean("mt_group", true)
        set(v) = sp.edit { putBoolean("mt_group", v) }

    var meshtasticPublic: Boolean
        get() = sp.getBoolean("mt_public", false)
        set(v) = sp.edit { putBoolean("mt_public", v) }

    var meshtasticSos: Boolean
        get() = sp.getBoolean("mt_sos", true)
        set(v) = sp.edit { putBoolean("mt_sos", v) }

    var disclaimerAccepted: Boolean
        get() = sp.getBoolean("disclaimer", false)
        set(v) = sp.edit { putBoolean("disclaimer", v) }

    /** 첫 실행 안내를 아직 끝까지 보지 않았는지. 사용 전 안내를 확인할 때 켜고, 안내를 마치거나 건너뛰면 끈다. */
    var tourPending: Boolean
        get() = sp.getBoolean("tour_pending", false)
        set(v) = sp.edit { putBoolean("tour_pending", v) }

    var modelDownloadId: Long
        get() = sp.getLong("model_dl_id", -1L)
        set(v) = sp.edit { putLong("model_dl_id", v) }

    /** 다운로드/가져오기가 끝난 모델 파일의 크기. 현재 파일 크기와 같을 때만 '설치됨'으로 본다. */
    var modelOkLength: Long
        get() = sp.getLong("model_ok_len", -1L)
        set(v) = sp.edit { putLong("model_ok_len", v) }

    /** 지도에서 숨긴 항목 이름(PoiGroup 이름과 "BEACON", "WAYPOINT"). */
    var mapHidden: Set<String>
        get() = sp.getStringSet("map_hidden", emptySet()) ?: emptySet()
        set(v) = sp.edit { putStringSet("map_hidden", v) }

    /** 지도 회전 방식: 0 북쪽 고정, 1 손가락으로 돌리기, 2 내가 보는 방향이 위. */
    var mapRotation: Int
        get() = sp.getInt("map_rotation", 0).coerceIn(0, 2)
        set(v) = sp.edit { putInt("map_rotation", v) }

    /** 지도 글자·기호 배율. */
    var mapTextScale: Float
        get() = sp.getFloat("map_text_scale", 1f).coerceIn(0.8f, 2f)
        set(v) = sp.edit { putFloat("map_text_scale", v) }

    /** 어두운 지도(밤에 쓰는 지도 색). */
    var mapDark: Boolean
        get() = sp.getBoolean("map_dark", false)
        set(v) = sp.edit { putBoolean("map_dark", v) }

    /** 부드러운 지도 색(외곽선·대비를 낮춤). 밝은/어두운 지도 위에 덧씌운다. */
    var mapSoft: Boolean
        get() = sp.getBoolean("map_soft", false)
        set(v) = sp.edit { putBoolean("map_soft", v) }

    /** 고도 파일로 산의 굴곡을 음영으로 표시. */
    var mapHills: Boolean
        get() = sp.getBoolean("map_hills", false)
        set(v) = sp.edit { putBoolean("map_hills", v) }

    /** 건물을 입체로 세우고 지도를 기울일 수 있게 한다. */
    var mapBuildings3d: Boolean
        get() = sp.getBoolean("map_buildings_3d", false)
        set(v) = sp.edit { putBoolean("map_buildings_3d", v) }

    /** 지도를 마지막으로 보던 중심("위도,경도"). 설정에서 고도 파일을 받을 위치로 쓴다. */
    var mapLastCenter: String
        get() = sp.getString("map_last_center", "").orEmpty()
        set(v) = sp.edit { putString("map_last_center", v) }

    /** 도구 탭 버튼 순서(경로 목록). 비어 있으면 기본 순서. */
    var toolOrder: List<String>
        get() = sp.getString("tool_order", "").orEmpty().split(',').filter { it.isNotBlank() }
        set(v) = sp.edit { putString("tool_order", v.joinToString(",")) }

    /** 홈 빠른 도구 칸마다 사용자가 직접 고른 도구의 경로. 빈 문자열인 칸은 기본 도구를 쓴다. */
    var homeSlots: List<String>
        get() = sp.getString("home_slots", "").orEmpty().split(',')
        set(v) = sp.edit { putString("home_slots", v.joinToString(",")) }

    /** 도구 탭에서 숨긴 도구의 경로. */
    var toolHidden: Set<String>
        get() = sp.getStringSet("tool_hidden", emptySet()) ?: emptySet()
        set(v) = sp.edit { putStringSet("tool_hidden", v) }

    /** 한 번만 보여 주는 넛지를 본 것으로 기록한다. 처음 본 경우에만 참을 돌려준다. */
    fun markNudgeSeen(key: String): Boolean {
        val seen = getSet("nudges_seen")
        if (key in seen) return false
        putSet("nudges_seen", seen + key)
        return true
    }

    fun getSet(key: String): Set<String> = sp.getStringSet(key, emptySet()) ?: emptySet()
    fun putSet(key: String, value: Set<String>) = sp.edit { putStringSet(key, value) }
    fun remove(key: String) = sp.edit { remove(key) }
    fun getString(key: String, def: String? = null): String? = sp.getString(key, def)
    fun putString(key: String, v: String) = sp.edit { putString(key, v) }
    fun getLong(key: String, def: Long = -1L) = sp.getLong(key, def)
    fun putLong(key: String, v: Long) = sp.edit { putLong(key, v) }

    /** 백업용. 저장된 모든 값을 그대로 돌려준다. 무엇을 내보낼지는 BackupLogic 이 고른다. */
    fun all(): Map<String, *> = sp.all

    /** 백업에서 읽은 값을 되돌린다. 넘겨받은 키만 바꾼다. */
    fun restore(values: Map<String, Any>, clear: List<String> = emptyList()) {
        val editor = sp.edit().apply {
            clear.forEach { remove(it) }
            values.forEach { (k, v) ->
                when (v) {
                    is String -> putString(k, v)
                    is Boolean -> putBoolean(k, v)
                    is Int -> putInt(k, v)
                    is Long -> putLong(k, v)
                    is Float -> putFloat(k, v)
                    is Set<*> -> putStringSet(k, v.filterIsInstance<String>().toSet())
                }
            }
        }
        check(editor.commit()) { "Cannot save restored settings" }
    }
}
