package com.magicconch.survival.data

import android.content.Context; import android.content.SharedPreferences; import androidx.core.content.edit; import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** 기기 안에만 저장하는 설정. 키 문자열은 기존 저장값 호환을 위해 바꾸지 않는다. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("magic_conch", Context.MODE_PRIVATE)

    private fun <T> pref(key: String, def: T, commit: Boolean, get: SharedPreferences.(String, T) -> T, put: SharedPreferences.Editor.(String, T) -> Unit) =
        object : ReadWriteProperty<Any, T> {
            override fun getValue(thisRef: Any, property: KProperty<*>) = sp.get(key, def)
            override fun setValue(thisRef: Any, property: KProperty<*>, value: T) = sp.edit(commit) { this.put(key, value) }
        }
    private fun bool(key: String, def: Boolean, commit: Boolean = false) = pref(key, def, commit, SharedPreferences::getBoolean, { k, v -> putBoolean(k, v) })
    private fun str(key: String, def: String, commit: Boolean = false) = pref(key, def, commit, { k, d -> getString(k, d) ?: d }, { k, v -> putString(k, v) })
    private fun long(key: String) = pref(key, -1L, false, SharedPreferences::getLong, { k, v -> putLong(k, v) })

    var backendMode by str("backend", "auto") // auto(GPU→CPU) | cpu | gpu
    // 네이티브 크래시 가드: 초기화 직전·직후 상태를 동기(commit) 저장해 다음 실행에서 판별한다.
    var llmInitPending by bool("llm_init_pending", false, commit = true)
    var llmInitBackend by str("llm_init_backend", "", commit = true)
    var gpuBroken by bool("gpu_broken", false, commit = true)
    var thinking by bool("thinking", false)
    var maxOutputTokens by pref("max_out", 700, false, SharedPreferences::getInt, { k, v -> putInt(k, v) })
    var useRag by bool("use_rag", true)
    var coordDms by bool("coord_dms", false)
    var powerSaver by bool("power_saver", false)
    var wifiOnly by bool("wifi_only", true)
    var disclaimerAccepted by bool("disclaimer", false)
    var modelDownloadId by long("model_dl_id")
    var modelOkLength by long("model_ok_len") // 설치 완료 시 파일 크기. 현재 크기와 같을 때만 '설치됨'

    fun getSet(key: String): Set<String> = sp.getStringSet(key, emptySet()) ?: emptySet()
    fun putSet(key: String, value: Set<String>) = sp.edit { putStringSet(key, value) }
    fun getLong(key: String, def: Long = -1L) = sp.getLong(key, def)
    fun putLong(key: String, v: Long) = sp.edit { putLong(key, v) }
}
