package com.magicconch.survival.appearance

import com.magicconch.survival.data.Prefs
import com.magicconch.survival.power.PowerSaver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 재난 모드가 켜져 있는 동안의 상태. 모드를 켜면 앱 절전을 함께 켜고 재난 종류를 묻고, 끄면 절전을 켜기 전 상태로 되돌린다.
 * 고른 종류는 기기에 저장해 AI 답변 때 현재 상황으로 넘긴다.
 */
class DisasterState(
    private val prefs: Prefs,
    private val mode: DisasterMode,
    private val power: PowerSaver,
) {
    private val _type = MutableStateFlow(prefs.getString(KEY_TYPE, "")?.takeIf { it.isNotEmpty() })

    /** 고른 재난 종류(`DisasterGuides` 의 id 또는 [OTHER]). 고르지 않았거나 모드가 꺼져 있으면 null. */
    val type: StateFlow<String?> = _type.asStateFlow()

    private val _ask = MutableStateFlow(false)

    /** 재난 종류를 고르라는 창을 띄워야 하는지. */
    val askType: StateFlow<Boolean> = _ask.asStateFlow()

    /** 재난 모드를 켠다. 앱 절전을 켜고, 종류를 아직 안 골랐으면 고르게 한다. 아이콘 전환에 실패하면 false 이고 아무것도 바꾸지 않는다. */
    fun activate(): Boolean {
        val wasActive = mode.active.value
        if (!mode.setEnabled(true)) return false
        if (!wasActive) {
            // 켜기 전 절전 상태를 기억해 두었다가 끌 때 되돌린다.
            prefs.putString(KEY_PREV_SAVER, if (power.manual.value) "1" else "0")
            power.setManual(true)
        }
        if (_type.value == null) _ask.value = true
        return true
    }

    /** 재난 모드를 끈다. 켤 때 우리가 켠 절전만 되돌리고, 고른 종류는 지운다. */
    fun deactivate(): Boolean {
        if (!mode.setEnabled(false)) return false
        prefs.getString(KEY_PREV_SAVER, "")?.takeIf { it.isNotEmpty() }?.let { power.setManual(it == "1") }
        prefs.putString(KEY_PREV_SAVER, "")
        setType(null)
        _ask.value = false
        return true
    }

    fun setType(id: String?) {
        prefs.putString(KEY_TYPE, id.orEmpty())
        _type.value = id
        _ask.value = false
    }

    /** 종류를 고르지 않고 창을 닫는다. 나중에 설정에서 고를 수 있다. */
    fun dismissAsk() {
        _ask.value = false
    }

    /** 설정에서 종류를 바꾸려고 창을 다시 띄운다. */
    fun askAgain() {
        if (mode.active.value) _ask.value = true
    }

    companion object {
        const val OTHER = "other"
        private const val KEY_TYPE = "disaster_type"
        private const val KEY_PREV_SAVER = "disaster_prev_saver"
    }
}
