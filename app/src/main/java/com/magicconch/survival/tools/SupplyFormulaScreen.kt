package com.magicconch.survival.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.Moss
import com.magicconch.survival.ui.OutlinedButton
import com.magicconch.survival.ui.ToolTitle

/**
 * 남은 일수를 세는 식을 고치는 화면. 바꾸는 즉시 저장되고, 물품 목록·홈 위젯·추천 물품 권장량이 함께 바뀐다.
 * 식 자체를 글로 보여 주고 지금 값을 넣은 예를 같이 보여 줘, 어느 칸이 결과를 어떻게 바꾸는지 바로 보이게 한다.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SupplyFormulaScreen() {
    val app = LocalApp.current
    val f by app.supplies.formula.collectAsStateWithLifecycle()
    val items by app.supplies.items.collectAsStateWithLifecycle()
    fun set(n: SupplyFormula) = app.supplies.setFormula(n)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp).imePadding(),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ToolTitle(stringResource(R.string.tl_sup_formula))

        InfoCard {
            Text(stringResource(R.string.tl_sup_f_formula_label), fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = MaterialTheme.colorScheme.secondary)
            Text(stringResource(R.string.tl_sup_f_formula), fontSize = 14.sp)
            Text(stringResource(R.string.tl_sup_f_people_formula, fmtQty(f.childW), fmtQty(f.infantW), fmtQty(f.elderW),
                fmtQty(SupplyLogic.round(f.effectivePeople))), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            // 예: 생수 9 L, 성인 하루 3 L 를 지금 기준으로 센 결과.
            val example = 9.0 * f.usableShare() / (3.0 * f.dailyMultiplier("식수"))
            Text(stringResource(R.string.tl_sup_f_example, fmtDays(example)), fontWeight = FontWeight.Bold, color = Moss, fontSize = 14.sp)
        }

        FieldLabel(stringResource(R.string.tl_sup_f_people))
        PersonRow(stringResource(R.string.tl_sup_f_adults), f.adults, null, minCount = if (f.heads - f.adults == 0) 1 else 0,
            onCount = { set(f.copy(adults = it)) }, onWeight = {})
        PersonRow(stringResource(R.string.tl_sup_f_children), f.children, f.childW, minCount = if (f.heads - f.children == 0) 1 else 0,
            onCount = { set(f.copy(children = it)) }, onWeight = { set(f.copy(childW = it)) })
        PersonRow(stringResource(R.string.tl_sup_f_infants), f.infants, f.infantW, minCount = if (f.heads - f.infants == 0) 1 else 0,
            onCount = { set(f.copy(infants = it)) }, onWeight = { set(f.copy(infantW = it)) })
        PersonRow(stringResource(R.string.tl_sup_f_elderly), f.elderly, f.elderW, minCount = if (f.heads - f.elderly == 0) 1 else 0,
            onCount = { set(f.copy(elderly = it)) }, onWeight = { set(f.copy(elderW = it)) })
        HorizontalDivider()

        FieldLabel(stringResource(R.string.tl_sup_f_factor))
        Text(stringResource(R.string.tl_sup_f_factor_sub), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.Center) {
            SupplyFormula.FACTOR_CHOICES.forEach { v ->
                FilterChip(selected = f.factor == v, onClick = { set(f.copy(factor = v)) }, label = { Text("×" + fmtQty(v)) })
            }
            NumField(f.factor, Modifier.width(96.dp), label = stringResource(R.string.tl_sup_f_factor_custom), positive = true) { set(f.copy(factor = it)) }
        }
        HorizontalDivider()

        FieldLabel(stringResource(R.string.tl_sup_f_cat))
        val cats = (SupplyCategories.all + items.map { it.category } + f.catFactor.keys).distinct()
        cats.forEach { c ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(categoryLabel(c), Modifier.weight(1f), fontSize = 15.sp)
                NumField(f.catFactorOf(c), Modifier.width(96.dp), prefix = "×", positive = true) { v ->
                    set(f.copy(catFactor = if (v == 1.0) f.catFactor - c else f.catFactor + (c to v)))
                }
            }
        }
        HorizontalDivider()

        FieldLabel(stringResource(R.string.tl_sup_f_reserve))
        Text(stringResource(R.string.tl_sup_f_reserve_sub), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SupplyFormula.RESERVE_CHOICES.forEach { v ->
                FilterChip(selected = f.reservePct == v, onClick = { set(f.copy(reservePct = v)) }, label = { Text("$v%") })
            }
        }
        HorizontalDivider()

        FieldLabel(stringResource(R.string.tl_sup_f_target))
        Text(stringResource(R.string.tl_sup_f_target_sub), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (SupplyFormula.TARGET_CHOICES + f.targetDays).distinct().sorted().forEach { v ->
                FilterChip(selected = f.targetDays == v, onClick = { set(f.copy(targetDays = v)) }, label = { Text(stringResource(R.string.tl_sup_f_days, v)) })
            }
        }
        Spacer(Modifier.height(4.dp))
        OutlinedButton(onClick = { set(SupplyFormula(adults = f.heads.coerceAtLeast(1))) }, Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.tl_sup_f_reset))
        }
    }
}

/** 사람 한 갈래: [−] 수 [+] 와 환산 비율. 성인은 기준이라 비율 칸 대신 '기준 1'. */
@Composable
private fun PersonRow(label: String, count: Int, weight: Double?, minCount: Int, onCount: (Int) -> Unit, onWeight: (Double) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        IconButton(onClick = { onCount(count - 1) }, enabled = count > minCount) { Icon(Icons.Default.Remove, stringResource(R.string.tl_sup_people_less)) }
        Text("$count", Modifier.widthIn(min = 28.dp), textAlign = TextAlign.Center, fontWeight = FontWeight.Bold, fontSize = 18.sp)
        IconButton(onClick = { onCount(count + 1) }, enabled = count < SupplyFormula.MAX_COUNT) { Icon(Icons.Default.Add, stringResource(R.string.tl_sup_people_more)) }
        if (weight == null) Text(stringResource(R.string.tl_sup_f_adult_fixed), Modifier.width(96.dp), textAlign = TextAlign.Center,
            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        else NumField(weight, Modifier.width(96.dp), prefix = "×", label = stringResource(R.string.tl_sup_f_weight), positive = false, onValue = onWeight)
    }
}

/** 숫자 칸. 치는 동안에는 글자를 그대로 두고, 읽을 수 있는 값일 때만 바로 저장한다. */
@Composable
private fun NumField(value: Double, modifier: Modifier, prefix: String? = null, label: String? = null, positive: Boolean, onValue: (Double) -> Unit) {
    var text by remember { mutableStateOf(editQty(value)) }
    // 칩을 눌러 밖에서 값이 바뀌면 칸도 따라간다. '1.' 처럼 치는 중이면 읽은 값이 같아 그대로 둔다.
    LaunchedEffect(value) { if (SupplyLogic.parseNum(text) != value) text = editQty(value) }
    val parsed = SupplyLogic.parseNum(text)
    val bad = parsed == null || (positive && parsed <= 0) || parsed > SupplyFormula.MAX_WEIGHT
    OutlinedTextField(text, { t ->
        text = SupplyLogic.numInput(t).take(5)
        SupplyLogic.parseNum(text)?.let { v -> if ((!positive || v > 0) && v <= SupplyFormula.MAX_WEIGHT) onValue(v) }
    }, modifier, singleLine = true, isError = bad,
        prefix = prefix?.let { { Text(it) } }, label = label?.let { { Text(it, fontSize = 11.sp) } },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
}
