package com.magicconch.survival.tools

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Warning
import com.magicconch.survival.ui.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.llm.ModelManager
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.TrackLocation

enum class ReadyLevel { OK, WARN, FAIL }

enum class ReadyItem { MAP, MODEL, LOCATION, GPS_FIX, BLUETOOTH, NOTIFICATIONS, BATTERY, MEDICAL, CONTACT, PLACES, SUPPLIES }

/** 점검에 쓰는 기기·앱 상태 한 장. 화면과 떼어 놓아 판정을 단위 테스트한다. */
data class ReadySnapshot(
    val maps: Int,
    val modelInstalled: Boolean,
    val locationPermission: Boolean,
    val gpsEnabled: Boolean,
    /** 마지막 위치를 받은 지 지난 시간. 받은 적이 없으면 null. */
    val fixAgeMs: Long?,
    val bluetoothOn: Boolean,
    val blePermission: Boolean,
    val notifications: Boolean,
    val batteryPercent: Int,
    val charging: Boolean,
    val medicalFilled: Boolean,
    val contacts: Int,
    val placePack: Boolean,
    val supplies: Int,
    val suppliesLow: Int,
    val suppliesExpiring: Int,
)

data class ReadyRow(val item: ReadyItem, val level: ReadyLevel)

object ReadinessLogic {
    const val FIX_FRESH_MS = 10 * 60_000L
    const val BATTERY_WARN = 50
    const val BATTERY_FAIL = 20

    /**
     * 통신이 끊긴 뒤에는 고칠 수 없는 것(지도·권한·위치)이 FAIL, 없어도 앱의 핵심은 돌아가는 것이 WARN 이다.
     * 순서는 화면에 보여 주는 순서다.
     */
    fun evaluate(s: ReadySnapshot): List<ReadyRow> = listOf(
        ReadyRow(ReadyItem.MAP, if (s.maps > 0) ReadyLevel.OK else ReadyLevel.FAIL),
        ReadyRow(ReadyItem.LOCATION, if (s.locationPermission && s.gpsEnabled) ReadyLevel.OK else ReadyLevel.FAIL),
        ReadyRow(
            ReadyItem.GPS_FIX,
            when {
                !s.locationPermission || !s.gpsEnabled -> ReadyLevel.FAIL
                s.fixAgeMs != null && s.fixAgeMs in 0..FIX_FRESH_MS -> ReadyLevel.OK
                else -> ReadyLevel.WARN
            },
        ),
        ReadyRow(
            ReadyItem.BATTERY,
            when {
                s.batteryPercent < BATTERY_FAIL && !s.charging -> ReadyLevel.FAIL
                s.batteryPercent < BATTERY_WARN -> ReadyLevel.WARN
                else -> ReadyLevel.OK
            },
        ),
        ReadyRow(ReadyItem.BLUETOOTH, if (s.bluetoothOn && s.blePermission) ReadyLevel.OK else ReadyLevel.WARN),
        ReadyRow(ReadyItem.NOTIFICATIONS, if (s.notifications) ReadyLevel.OK else ReadyLevel.WARN),
        ReadyRow(ReadyItem.MEDICAL, if (s.medicalFilled) ReadyLevel.OK else ReadyLevel.WARN),
        ReadyRow(ReadyItem.CONTACT, if (s.contacts > 0) ReadyLevel.OK else ReadyLevel.WARN),
        ReadyRow(ReadyItem.MODEL, if (s.modelInstalled) ReadyLevel.OK else ReadyLevel.WARN),
        ReadyRow(ReadyItem.PLACES, if (s.placePack) ReadyLevel.OK else ReadyLevel.WARN),
        ReadyRow(
            ReadyItem.SUPPLIES,
            if (s.supplies > 0 && s.suppliesLow == 0 && s.suppliesExpiring == 0) ReadyLevel.OK else ReadyLevel.WARN,
        ),
    )

    fun worst(rows: List<ReadyRow>): ReadyLevel = rows.maxOfOrNull { it.level } ?: ReadyLevel.OK

    fun count(rows: List<ReadyRow>, level: ReadyLevel): Int = rows.count { it.level == level }

    /** 항목을 눌렀을 때 고치러 가는 화면. */
    fun route(item: ReadyItem): String? = when (item) {
        ReadyItem.MAP -> "settings/data/maps"
        ReadyItem.MODEL -> "settings/ai/model"
        ReadyItem.LOCATION, ReadyItem.GPS_FIX -> "locate"
        ReadyItem.BLUETOOTH -> "tool/beacon"
        ReadyItem.NOTIFICATIONS -> "tool/checkin"
        ReadyItem.BATTERY -> "tool/optimize"
        ReadyItem.MEDICAL, ReadyItem.CONTACT -> "tool/medical"
        ReadyItem.PLACES -> "settings/data/places"
        ReadyItem.SUPPLIES -> "tool/supplies"
    }
}

private fun title(item: ReadyItem): Int = when (item) {
    ReadyItem.MAP -> R.string.rd_map
    ReadyItem.MODEL -> R.string.rd_model
    ReadyItem.LOCATION -> R.string.rd_location
    ReadyItem.GPS_FIX -> R.string.rd_fix
    ReadyItem.BLUETOOTH -> R.string.rd_bluetooth
    ReadyItem.NOTIFICATIONS -> R.string.rd_notifications
    ReadyItem.BATTERY -> R.string.rd_battery
    ReadyItem.MEDICAL -> R.string.rd_medical
    ReadyItem.CONTACT -> R.string.rd_contact
    ReadyItem.PLACES -> R.string.rd_places
    ReadyItem.SUPPLIES -> R.string.rd_supplies
}

@Composable
private fun detail(row: ReadyRow, s: ReadySnapshot): String = when (row.item) {
    ReadyItem.MAP -> if (s.maps > 0) stringResource(R.string.rd_map_ok, s.maps) else stringResource(R.string.rd_map_fail)
    ReadyItem.MODEL -> stringResource(if (s.modelInstalled) R.string.rd_model_ok else R.string.rd_model_warn)
    ReadyItem.LOCATION -> stringResource(
        when {
            !s.locationPermission -> R.string.rd_location_perm
            !s.gpsEnabled -> R.string.rd_location_off
            else -> R.string.rd_location_ok
        },
    )
    ReadyItem.GPS_FIX -> when {
        row.level == ReadyLevel.OK -> stringResource(R.string.rd_fix_ok)
        row.level == ReadyLevel.FAIL -> stringResource(R.string.rd_fix_fail)
        s.fixAgeMs == null -> stringResource(R.string.rd_fix_none)
        else -> stringResource(R.string.rd_fix_old, (s.fixAgeMs / 60_000L).toInt())
    }
    ReadyItem.BLUETOOTH -> stringResource(
        when {
            !s.blePermission -> R.string.rd_bluetooth_perm
            !s.bluetoothOn -> R.string.rd_bluetooth_off
            else -> R.string.rd_bluetooth_ok
        },
    )
    ReadyItem.NOTIFICATIONS -> stringResource(if (s.notifications) R.string.rd_notifications_ok else R.string.rd_notifications_warn)
    ReadyItem.BATTERY -> stringResource(
        when (row.level) {
            ReadyLevel.OK -> R.string.rd_battery_ok
            ReadyLevel.WARN -> R.string.rd_battery_warn
            ReadyLevel.FAIL -> R.string.rd_battery_fail
        },
        s.batteryPercent,
    )
    ReadyItem.MEDICAL -> stringResource(if (s.medicalFilled) R.string.rd_medical_ok else R.string.rd_medical_warn)
    ReadyItem.CONTACT -> if (s.contacts > 0) stringResource(R.string.rd_contact_ok, s.contacts) else stringResource(R.string.rd_contact_warn)
    ReadyItem.PLACES -> stringResource(if (s.placePack) R.string.rd_places_ok else R.string.rd_places_warn)
    ReadyItem.SUPPLIES -> when {
        s.supplies == 0 -> stringResource(R.string.rd_supplies_none)
        row.level == ReadyLevel.OK -> stringResource(R.string.rd_supplies_ok, s.supplies)
        else -> stringResource(R.string.rd_supplies_warn, s.suppliesLow, s.suppliesExpiring)
    }
}

@Composable
fun ReadinessScreen(onNav: (String) -> Unit) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    // 설정 화면에 다녀오면 권한·GPS 상태가 바뀌어 있을 수 있어 돌아올 때마다 다시 읽는다.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LifecycleResumeEffect(Unit) {
        now = System.currentTimeMillis()
        onPauseOrDispose {}
    }
    val locationPermission = remember(now) { app.location.hasPermission() }
    TrackLocation("readiness", 5_000L, locationPermission)

    val maps by app.maps.installed.collectAsStateWithLifecycle()
    val model by app.models.state.collectAsStateWithLifecycle(ModelManager.State.NotInstalled)
    val fix by app.location.fix.collectAsStateWithLifecycle()
    val btOn by app.beacon.btOn.collectAsStateWithLifecycle()
    val battery by app.battery.state.collectAsStateWithLifecycle()
    val card by app.medical.card.collectAsStateWithLifecycle()
    val pack by app.places.info.collectAsStateWithLifecycle()
    val supplies by app.supplies.items.collectAsStateWithLifecycle()

    val snapshot = ReadySnapshot(
        maps = maps.size,
        modelInstalled = model is ModelManager.State.Installed,
        locationPermission = locationPermission,
        gpsEnabled = remember(now) { app.location.gpsEnabled() },
        fixAgeMs = fix?.ageMs(),
        bluetoothOn = btOn,
        blePermission = remember(now) { app.beacon.hasBlePermission() },
        notifications = remember(now) {
            Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        },
        batteryPercent = battery.percent,
        charging = battery.charging,
        medicalFilled = !card.isEmpty,
        contacts = card.contacts.size,
        placePack = pack != null,
        supplies = supplies.size,
        suppliesLow = supplies.count { SupplyLogic.isLow(it) },
        suppliesExpiring = app.prefs.supplyExpiryDays.toLong().let { days -> supplies.count { SupplyLogic.isExpiring(it, days = days) } },
    )
    val rows = ReadinessLogic.evaluate(snapshot)
    val fails = ReadinessLogic.count(rows, ReadyLevel.FAIL)
    val warns = ReadinessLogic.count(rows, ReadyLevel.WARN)

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        com.magicconch.survival.ui.ToolTitle(stringResource(R.string.tool_readiness))
        Text(
            when {
                fails > 0 -> stringResource(R.string.rd_summary_fail, fails)
                warns > 0 -> stringResource(R.string.rd_summary_warn, warns)
                else -> stringResource(R.string.rd_summary_ok)
            },
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            color = if (fails > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
        rows.forEach { row ->
            val route = ReadinessLogic.route(row.item)
            Card(Modifier.fillMaxWidth().clickable(enabled = route != null) { route?.let(onNav) }) {
                Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        when (row.level) {
                            ReadyLevel.OK -> Icons.Default.CheckCircle
                            ReadyLevel.WARN -> Icons.Default.Warning
                            ReadyLevel.FAIL -> Icons.Default.Error
                        },
                        contentDescription = stringResource(
                            when (row.level) {
                                ReadyLevel.OK -> R.string.rd_level_ok
                                ReadyLevel.WARN -> R.string.rd_level_warn
                                ReadyLevel.FAIL -> R.string.rd_level_fail
                            },
                        ),
                        modifier = Modifier.size(28.dp),
                        tint = when (row.level) {
                            ReadyLevel.OK -> MaterialTheme.colorScheme.primary
                            ReadyLevel.WARN -> MaterialTheme.colorScheme.tertiary
                            ReadyLevel.FAIL -> MaterialTheme.colorScheme.error
                        },
                    )
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(title(row.item)), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text(detail(row, snapshot), fontSize = 14.sp)
                    }
                }
            }
        }
    }
}
