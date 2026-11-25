package com.magicconch.survival.tools

import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import com.magicconch.survival.ui.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import com.magicconch.survival.ui.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicconch.survival.R
import com.magicconch.survival.data.SafeFile
import com.magicconch.survival.ui.InfoCard
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.SectionTitle
import com.magicconch.survival.ui.Sos
import com.magicconch.survival.ui.SpeakButton
import com.magicconch.survival.ui.dial
import com.magicconch.survival.ui.shareText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class MedContact(val name: String, val phone: String, val relation: String = "")

/** 구조자·의료진에게 보여 줄 내 의료 정보. 모두 선택 입력이다. */
data class MedicalCard(
    val name: String = "",
    val birth: String = "",
    val blood: String = "",
    val allergies: String = "",
    val conditions: String = "",
    val meds: List<String> = emptyList(),
    val notes: String = "",
    val contacts: List<MedContact> = emptyList(),
) {
    val isEmpty: Boolean
        get() = name.isBlank() && birth.isBlank() && blood.isBlank() && allergies.isBlank() && conditions.isBlank() &&
            meds.isEmpty() && notes.isBlank() && contacts.isEmpty()
}

/** 카드 한 줄의 제목. 화면·공유 글·읽어 주기에 같은 순서로 쓴다. */
class MedicalLabels(
    val name: String, val birth: String, val blood: String, val allergies: String,
    val conditions: String, val meds: String, val notes: String, val contacts: String,
)

object MedicalLogic {
    val BLOOD_TYPES = listOf("A+", "A-", "B+", "B-", "O+", "O-", "AB+", "AB-")

    /** 이미 있는 약(대소문자·공백 무시)은 다시 넣지 않는다. */
    fun addMed(card: MedicalCard, med: String): MedicalCard {
        val m = med.trim()
        if (m.isEmpty() || card.meds.any { it.trim().equals(m, ignoreCase = true) }) return card
        return card.copy(meds = card.meds + m)
    }

    /** 내용이 있는 줄만 (제목, 값) 으로. */
    fun rows(card: MedicalCard, l: MedicalLabels): List<Pair<String, String>> = buildList {
        fun put(label: String, value: String) { if (value.isNotBlank()) add(label to value.trim()) }
        put(l.name, card.name)
        put(l.birth, card.birth)
        put(l.blood, card.blood)
        put(l.allergies, card.allergies)
        put(l.conditions, card.conditions)
        put(l.meds, card.meds.joinToString(", "))
        put(l.notes, card.notes)
        put(l.contacts, card.contacts.joinToString("\n") { c ->
            listOf(c.name, c.relation.takeIf { it.isNotBlank() }?.let { "($it)" }.orEmpty(), c.phone).filter { it.isNotBlank() }.joinToString(" ")
        })
    }

    fun text(card: MedicalCard, l: MedicalLabels, title: String): String =
        (listOf(title) + rows(card, l).map { "${it.first}: ${it.second}" }).joinToString("\n")
}

/** 의료 정보 카드를 앱 내부 JSON 파일로 저장한다. 기기 밖으로 나가지 않는다. */
class MedicalStore(ctx: Context) {
    private val file = File(ctx.filesDir, FILE)
    private val _card = MutableStateFlow(load())
    val card: StateFlow<MedicalCard> = _card

    private fun load(): MedicalCard = SafeFile.loadList(file) { listOf(parse(it)) }.firstOrNull() ?: MedicalCard()

    fun save(c: MedicalCard) {
        _card.value = c
        SafeFile.writeAtomic(file, toJson(c))
    }

    fun addMed(name: String): Boolean {
        val next = MedicalLogic.addMed(_card.value, name)
        if (next === _card.value) return false
        save(next)
        return true
    }

    companion object {
        const val FILE = "medical.json"

        fun toJson(c: MedicalCard): String = JSONObject()
            .put("name", c.name).put("birth", c.birth).put("blood", c.blood).put("allergies", c.allergies)
            .put("conditions", c.conditions).put("notes", c.notes)
            .put("meds", JSONArray(c.meds))
            .put("contacts", JSONArray().also { arr ->
                c.contacts.forEach { arr.put(JSONObject().put("name", it.name).put("phone", it.phone).put("relation", it.relation)) }
            }).toString()

        fun parse(text: String): MedicalCard {
            val o = JSONObject(text)
            val meds = o.optJSONArray("meds") ?: JSONArray()
            val cs = o.optJSONArray("contacts") ?: JSONArray()
            return MedicalCard(
                o.optString("name"), o.optString("birth"), o.optString("blood"), o.optString("allergies"), o.optString("conditions"),
                (0 until meds.length()).map { meds.getString(it) }, o.optString("notes"),
                (0 until cs.length()).map { cs.getJSONObject(it).let { c -> MedContact(c.optString("name"), c.optString("phone"), c.optString("relation")) } },
            )
        }
    }
}

@Composable
fun medicalLabels() = MedicalLabels(
    stringResource(R.string.md_name), stringResource(R.string.md_birth), stringResource(R.string.md_blood), stringResource(R.string.md_allergies),
    stringResource(R.string.md_conditions), stringResource(R.string.md_meds), stringResource(R.string.md_notes), stringResource(R.string.md_contacts),
)

@Composable
fun MedicalScreen(onOpenDrugs: () -> Unit) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val card by app.medical.card.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf(false) }
    val labels = medicalLabels()
    val title = stringResource(R.string.tool_medical)

    if (editing) {
        MedicalEdit(card, onSave = { app.medical.save(it); editing = false }, onCancel = { editing = false }, onOpenDrugs = onOpenDrugs)
        return
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        com.magicconch.survival.ui.ToolTitle(title)
        if (card.isEmpty) {
            Button(onClick = { editing = true }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.md_fill)) }
            return@Column
        }
        Text(stringResource(R.string.md_for_rescuer), fontSize = 13.sp, color = Sos, fontWeight = FontWeight.Bold)
        // 구조자가 한눈에 읽도록 글자를 크게 한다.
        MedicalLogic.rows(card.copy(contacts = emptyList()), labels).forEach { (label, value) ->
            InfoCard {
                Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Bold)
                Text(value, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        if (card.contacts.isNotEmpty()) {
            SectionTitle(labels.contacts)
            card.contacts.forEach { c ->
                InfoCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(listOf(c.name, c.relation).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                            Text(c.phone, fontSize = 18.sp)
                        }
                        if (c.phone.isNotBlank()) Button(onClick = { ctx.dial(c.phone) }) { Text(stringResource(R.string.md_open_dialer)) }
                    }
                }
            }
        }
        val shareBody = MedicalLogic.text(card, labels, title)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { editing = true }) { Text(stringResource(R.string.md_edit)) }
            OutlinedButton(onClick = { ctx.shareText(shareBody) }) { Text(stringResource(R.string.md_share)) }
            SpeakButton(shareBody)
        }
    }
}

@Composable
private fun MedicalEdit(initial: MedicalCard, onSave: (MedicalCard) -> Unit, onCancel: () -> Unit, onOpenDrugs: () -> Unit) {
    var c by remember { mutableStateOf(initial) }
    var newMed by remember { mutableStateOf("") }
    var cName by remember { mutableStateOf("") }
    var cPhone by remember { mutableStateOf("") }
    var cRel by remember { mutableStateOf("") }

    /** 입력 칸에 적어 두고 추가를 누르지 않은 약·연락처도 저장할 때 함께 넣는다. */
    fun withPending(): MedicalCard {
        var out = MedicalLogic.addMed(c, newMed)
        if (cName.isNotBlank() || cPhone.isNotBlank()) out = out.copy(contacts = out.contacts + MedContact(cName.trim(), cPhone.trim(), cRel.trim()))
        return out
    }

    // 화면이 시스템 막대 아래까지 그려지므로 키보드 높이만큼 직접 줄여야 아래 칸까지 스크롤된다.
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        com.magicconch.survival.ui.ToolTitle(stringResource(R.string.md_edit_title))
        OutlinedTextField(c.name, { c = c.copy(name = it) }, label = { Text(stringResource(R.string.md_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(c.birth, { c = c.copy(birth = it) }, label = { Text(stringResource(R.string.md_birth)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Text(stringResource(R.string.md_blood), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MedicalLogic.BLOOD_TYPES.forEach { b ->
                FilterChip(selected = c.blood == b, onClick = { c = c.copy(blood = if (c.blood == b) "" else b) }, label = { Text(b) })
            }
        }
        OutlinedTextField(c.allergies, { c = c.copy(allergies = it) }, label = { Text(stringResource(R.string.md_allergies)) }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(c.conditions, { c = c.copy(conditions = it) }, label = { Text(stringResource(R.string.md_conditions)) }, modifier = Modifier.fillMaxWidth())

        SectionTitle(stringResource(R.string.md_meds))
        c.meds.forEach { m ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(m, Modifier.weight(1f), fontSize = 15.sp)
                IconButton(onClick = { c = c.copy(meds = c.meds - m) }) { Icon(Icons.Default.Close, stringResource(R.string.common_delete)) }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(newMed, { newMed = it }, label = { Text(stringResource(R.string.md_med_hint)) }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = { c = MedicalLogic.addMed(c, newMed); newMed = "" }, enabled = newMed.isNotBlank()) { Text(stringResource(R.string.md_add)) }
        }
        TextButton(onClick = { onSave(withPending()); onOpenDrugs() }) { Text(stringResource(R.string.md_from_drugs)) }

        SectionTitle(stringResource(R.string.md_contacts))
        c.contacts.forEach { k ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(listOf(k.name, k.relation, k.phone).filter { it.isNotBlank() }.joinToString(" · "), Modifier.weight(1f), fontSize = 15.sp)
                IconButton(onClick = { c = c.copy(contacts = c.contacts - k) }) { Icon(Icons.Default.Close, stringResource(R.string.common_delete)) }
            }
        }
        OutlinedTextField(cName, { cName = it }, label = { Text(stringResource(R.string.md_c_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(cPhone, { v -> cPhone = v.filter { it.isDigit() || it in "+-() " }.take(24) }, label = { Text(stringResource(R.string.md_c_phone)) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.weight(1.4f))
            OutlinedTextField(cRel, { cRel = it }, label = { Text(stringResource(R.string.md_c_relation)) }, singleLine = true, modifier = Modifier.weight(1f))
        }
        OutlinedButton(onClick = {
            c = c.copy(contacts = c.contacts + MedContact(cName.trim(), cPhone.trim(), cRel.trim()))
            cName = ""; cPhone = ""; cRel = ""
        }, enabled = cName.isNotBlank() || cPhone.isNotBlank()) { Text(stringResource(R.string.md_c_add)) }

        OutlinedTextField(c.notes, { c = c.copy(notes = it) }, label = { Text(stringResource(R.string.md_notes)) }, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onSave(withPending()) }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.md_save)) }
            OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.common_cancel)) }
        }
    }
}
