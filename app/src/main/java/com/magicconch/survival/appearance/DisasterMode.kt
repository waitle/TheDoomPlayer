package com.magicconch.survival.appearance

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.magicconch.survival.data.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 재난 표식 선택을 기기에 보관한다. 구조 신호나 비콘 송출과는 별개다. */
class DisasterMode internal constructor(
    initial: Boolean,
    private val applyIcon: (Boolean) -> Unit,
    private val save: (Boolean) -> Unit,
) {
    constructor(context: Context, prefs: Prefs) : this(
        prefs.disasterMode,
        { LauncherIcons.apply(context, it) },
        { prefs.disasterMode = it },
    )

    private val selected = MutableStateFlow(initial)
    val active = selected.asStateFlow()

    /** 업데이트·재실행 뒤에도 저장된 선택과 런처 설정을 맞춘다. */
    fun restoreIcon(): Boolean = try {
        applyIcon(selected.value)
        true
    } catch (_: Exception) {
        false
    }

    fun setEnabled(enabled: Boolean): Boolean {
        if (enabled == selected.value) return true
        return try {
            applyIcon(enabled)
            save(enabled)
            selected.value = enabled
            true
        } catch (_: Exception) {
            // Android 12 이하의 두 단계 전환 중 실패했어도 이전 아이콘을 복구한다.
            restoreIcon()
            false
        }
    }
}

private object LauncherIcons {
    fun apply(context: Context, disaster: Boolean) {
        val pm = context.packageManager
        // 별칭 클래스 이름은 applicationId 가 아니라 코드 패키지(namespace) 아래에 있다. 둘은 다르다.
        val classPackage = com.magicconch.survival.MainActivity::class.java.name.substringBeforeLast('.')
        val normal = ComponentName(context, "$classPackage.NormalLauncher")
        val emergency = ComponentName(context, "$classPackage.DisasterLauncher")
        val enabled = PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        val disabled = PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        // 기존 아이콘을 끄기 전에 새 아이콘부터 켜, 실행할 아이콘이 없는 순간을 피한다.
        val desired = if (disaster) listOf(emergency to enabled, normal to disabled)
            else listOf(normal to enabled, emergency to disabled)
        val changes = desired.filter { (component, state) ->
            val current = pm.getComponentEnabledSetting(component)
            val effective = if (current == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT) {
                if (component == normal) enabled else disabled
            } else current
            effective != state
        }
        if (changes.isEmpty()) return
        if (Build.VERSION.SDK_INT >= 33) {
            pm.setComponentEnabledSettings(changes.map { (component, state) ->
                PackageManager.ComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
            })
        } else {
            changes.forEach { (component, state) ->
                pm.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
            }
        }
    }
}
