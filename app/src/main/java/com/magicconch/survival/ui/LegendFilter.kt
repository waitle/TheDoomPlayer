package com.magicconch.survival.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.magicconch.survival.R
import com.magicconch.survival.map.LegendItem
import com.magicconch.survival.map.MapLayerKey

/** 범례를 비슷한 것끼리 묶은 목록. 새 범례가 빠지지 않도록 SettingsStructureTest 가 확인한다. */
val LEGEND_GROUPS: List<Pair<Int, List<LegendItem>>> = listOf(
    R.string.ui_lg_emergency to listOf(LegendItem.EVAC, LegendItem.HOSPITAL, LegendItem.PHARMACY, LegendItem.POLICE, LegendItem.FIRE, LegendItem.AED),
    R.string.ui_lg_supplies to listOf(LegendItem.WATER, LegendItem.FOOD, LegendItem.MART, LegendItem.SHOP, LegendItem.FUEL, LegendItem.TOILET),
    R.string.ui_lg_stay to listOf(LegendItem.SHELTER, LegendItem.CAMP, LegendItem.LODGING),
    R.string.ui_lg_transport to listOf(LegendItem.PARKING, LegendItem.BUS, LegendItem.RAIL, LegendItem.AIR, LegendItem.TRAFFIC),
    R.string.ui_lg_services to listOf(LegendItem.BANK, LegendItem.POST, LegendItem.PHONE, LegendItem.SCHOOL, LegendItem.WORSHIP),
    R.string.ui_lg_places to listOf(LegendItem.TOURISM, LegendItem.HISTORIC, LegendItem.SPORT, LegendItem.NATURE, LegendItem.OTHER),
)

/**
 * 지도에 보이는 것을 켜고 끄는 칩 목록. 여러 개를 고르는 항목이라 칩을 쓴다. 설정 화면과 지도의 레이어 시트가 같이 쓴다.
 * [hidden] 은 저장된 숨김 이름들이고, 바뀌면 [onToggle]/[onAll] 로 알려 준다(저장은 호출한 쪽이 한다).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LegendFilterList(
    hidden: Set<String>,
    onToggle: (key: String, shown: Boolean) -> Unit,
    onAll: (shown: Boolean) -> Unit,
    beaconStatus: String? = null,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionTitle(stringResource(R.string.lg_mine))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            LayerChip(stringResource(R.string.mp_filter_beacon), MapLayerKey.BEACON !in hidden) { onToggle(MapLayerKey.BEACON, it) }
            LayerChip(stringResource(R.string.lg_waypoints), MapLayerKey.WAYPOINT !in hidden) { onToggle(MapLayerKey.WAYPOINT, it) }
            LayerChip(stringResource(R.string.lg_tracks), MapLayerKey.TRACK !in hidden) { onToggle(MapLayerKey.TRACK, it) }
            LayerChip(stringResource(R.string.lg_drawings), MapLayerKey.DRAWING !in hidden) { onToggle(MapLayerKey.DRAWING, it) }
        }
        if (beaconStatus != null) Text(beaconStatus, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.lg_symbols), Modifier.weight(1f), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary)
            TextButton(onClick = { onAll(true) }) { Text(stringResource(R.string.lg_all_on), fontSize = 13.sp) }
            TextButton(onClick = { onAll(false) }) { Text(stringResource(R.string.lg_all_off), fontSize = 13.sp) }
        }
        LEGEND_GROUPS.forEach { (title, items) ->
            Text(stringResource(title), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items.forEach { g -> LayerChip("${g.emoji} ${stringResource(g.labelRes)}", g.name !in hidden) { onToggle(g.name, it) } }
            }
        }
    }
}

@Composable
private fun LayerChip(label: String, shown: Boolean, onChange: (Boolean) -> Unit) {
    FilterChip(selected = shown, onClick = { onChange(!shown) }, label = { Text(label, fontSize = 12.sp) })
}

/** 범례를 전부 켜거나(숨김 목록에서 빼거나) 전부 끈다. 내 데이터(비콘·장소·경로·그림) 항목은 그대로 둔다. */
fun legendAll(hidden: Set<String>, shown: Boolean): Set<String> {
    val names = LegendItem.entries.map { it.name }
    return if (shown) hidden - names.toSet() else hidden + names
}
