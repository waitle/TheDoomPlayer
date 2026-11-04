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

    var gpuBroken: Boolean
        get() = sp.getBoolean("gpu_broken", false)
        set(v) = sp.edit(commit = true) { putBoolean("gpu_broken", v) }

    var thinking: Boolean
        get() = sp.getBoolean("thinking", false)
        set(v) = sp.edit { putBoolean("thinking", v) }

    var maxOutputTokens: Int
        get() = sp.getInt("max_out", 700)
        set(v) = sp.edit { putInt("max_out", v) }

    var useRag: Boolean
        get() = sp.getBoolean("use_rag", true)
        set(v) = sp.edit { putBoolean("use_rag", v) }

    var coordDms: Boolean
        get() = sp.getBoolean("coord_dms", false)
        set(v) = sp.edit { putBoolean("coord_dms", v) }

    var powerSaver: Boolean
        get() = sp.getBoolean("power_saver", false)
        set(v) = sp.edit { putBoolean("power_saver", v) }

    var wifiOnly: Boolean
        get() = sp.getBoolean("wifi_only", true)
        set(v) = sp.edit { putBoolean("wifi_only", v) }

    var disclaimerAccepted: Boolean
        get() = sp.getBoolean("disclaimer", false)
        set(v) = sp.edit { putBoolean("disclaimer", v) }

    var modelDownloadId: Long
        get() = sp.getLong("model_dl_id", -1L)
        set(v) = sp.edit { putLong("model_dl_id", v) }

    /** 다운로드/가져오기가 끝난 모델 파일의 크기. 현재 파일 크기와 같을 때만 '설치됨'으로 본다. */
    var modelOkLength: Long
        get() = sp.getLong("model_ok_len", -1L)
        set(v) = sp.edit { putLong("model_ok_len", v) }

    fun getSet(key: String): Set<String> = sp.getStringSet(key, emptySet()) ?: emptySet()
    fun putSet(key: String, value: Set<String>) = sp.edit { putStringSet(key, value) }
    fun getLong(key: String, def: Long = -1L) = sp.getLong(key, def)
    fun putLong(key: String, v: Long) = sp.edit { putLong(key, v) }
}
