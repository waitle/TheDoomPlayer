package com.magicconch.survival.tools

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import com.magicconch.survival.ui.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import com.magicconch.survival.ui.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.magicconch.survival.R
import com.magicconch.survival.ui.Amber
import com.magicconch.survival.ui.Moss
import com.magicconch.survival.ui.Sos
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

/** 찾기 탭의 조건과 결과. 탭을 옮겨도 다시 받지 않도록 라디오 화면이 들고 있는다. */
internal class BrowseState(country: String) {
    var text by mutableStateOf("")
    var country by mutableStateOf(country)
    var tag by mutableStateOf("")
    var order by mutableStateOf(RadioOrder.VOTES)

    var results by mutableStateOf(emptyList<Station>())
    var loading by mutableStateOf(false)
    var failed by mutableStateOf(false)
    var hasMore by mutableStateOf(false)
    var loadedFor: RadioQuery? = null
    private var offset = 0
    private var seq = 0

    val query get() = RadioQuery(text.trim(), country, tag, order)

    /**
     * 응답을 기다리는 사이 조건이 바뀌었으면 그 응답은 버린다.
     * 도는 표시는 가장 나중 요청만 끈다. 취소된 요청은 네트워크 호출이 끝난 뒤에야 빠져나오므로, 그 사이 시작한 새 요청의 표시를 끄면 안 된다.
     * 취소돼도 끈다(조건을 바꿨다가 이미 받아 둔 조건으로 되돌리면 새로 받지 않아 표시가 남는다).
     */
    suspend fun load(q: RadioQuery, more: Boolean) {
        val t = ++seq
        loading = true
        failed = false
        val from = if (more) offset else 0
        try {
            val page = RadioDirectory.search(q, from)
            if (query != q) return
            results = if (more) StationOps.added(results, page) else StationOps.added(emptyList(), page)
            offset = from + RadioDirectory.PAGE
            hasMore = page.isNotEmpty()
            loadedFor = q
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (query != q) return
            // "더 보기" 실패면 받아 둔 결과를 두고 알리기만 한다. 새 조건이 실패하면 옛 조건의 결과가 남아 보이지 않게 비운다.
            if (!more) {
                results = emptyList()
                hasMore = false
                loadedFor = null
            }
            failed = true
        } finally {
            if (t == seq) loading = false
        }
    }
}

private val GENRES = listOf(
    "news" to R.string.rd_tag_news,
    "talk" to R.string.rd_tag_talk,
    "pop" to R.string.rd_tag_pop,
    "rock" to R.string.rd_tag_rock,
    "jazz" to R.string.rd_tag_jazz,
    "classical" to R.string.rd_tag_classical,
    "sports" to R.string.rd_tag_sports,
)

private fun orderLabel(o: RadioOrder) = when (o) {
    RadioOrder.VOTES -> R.string.rd_order_votes
    RadioOrder.CLICKS -> R.string.rd_order_clicks
    RadioOrder.TREND -> R.string.rd_order_trend
    RadioOrder.NAME -> R.string.rd_order_name
}

/** 나라 이름은 앱 언어로 보여 준다. 시스템이 모르는 코드면 목록이 준 영어 이름을 쓴다. */
private fun countryName(code: String, locale: Locale, fallback: String = code): String = runCatching {
    Locale.Builder().setRegion(code).build().getDisplayCountry(locale).takeIf { it.isNotBlank() && it != code }
}.getOrNull() ?: fallback

@Composable
internal fun BrowseTab(modifier: Modifier, st: BrowseState, play: (Station, List<Station>) -> Unit) {
    val ctx = LocalContext.current
    val locale = LocalResources.current.configuration.locales[0]
    val scope = rememberCoroutineScope()
    val q = st.query
    var retry by remember { mutableIntStateOf(0) }
    var picking by remember { mutableStateOf(false) }
    var orderMenu by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    LaunchedEffect(q, retry) {
        // 이미 받은 조건이면 다시 받지 않는다. "더 보기"만 실패했으면 받아 둔 결과를 지키고 그 자리의 다시 시도에 맡긴다.
        if (st.loadedFor == q && (!st.failed || st.results.isNotEmpty())) return@LaunchedEffect
        // 입력 중에는 글자마다 요청하지 않는다.
        if (st.loadedFor?.text != q.text) delay(400)
        st.load(q, more = false)
        if (st.query == q) listState.scrollToItem(0)
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = st.text, onValueChange = { st.text = it }, singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text(stringResource(R.string.rd_search_hint)) },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            trailingIcon = {
                if (st.text.isNotEmpty()) IconButton(onClick = { st.text = "" }) { Icon(Icons.Default.Close, stringResource(R.string.rd_close)) }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = { picking = true }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 10.dp)) {
                Text(
                    if (st.country.isEmpty()) "🌐 " + stringResource(R.string.rd_country_all)
                    else flagEmoji(st.country) + " " + countryName(st.country, locale),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                Icon(Icons.Default.ArrowDropDown, null)
            }
            Box {
                TextButton(onClick = { orderMenu = true }) {
                    Text(stringResource(orderLabel(st.order)), maxLines = 1)
                    Icon(Icons.Default.ArrowDropDown, null)
                }
                DropdownMenu(expanded = orderMenu, onDismissRequest = { orderMenu = false }) {
                    RadioOrder.entries.forEach { o ->
                        DropdownMenuItem(text = { Text(stringResource(orderLabel(o))) }, onClick = { orderMenu = false; st.order = o })
                    }
                }
            }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item { FilterChip(selected = st.tag.isEmpty(), onClick = { st.tag = "" }, label = { Text(stringResource(R.string.rd_all)) }) }
            items(GENRES) { (tag, label) ->
                FilterChip(selected = st.tag == tag, onClick = { st.tag = tag }, label = { Text(stringResource(label)) })
            }
        }

        LazyColumn(
            Modifier.weight(1f),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            items(st.results, key = { it.id }) { s -> ResultRow(s, onPlay = {
                if (!RadioPlayer.toggle(ctx, s)) play(s, st.results)
            }) }
            // 키를 주지 않는다. 키가 있으면 결과가 들어올 때 목록이 이 항목을 따라가 맨 아래로 내려간다.
            item {
                Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when {
                        st.loading -> CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                        st.failed -> {
                            Text(stringResource(R.string.rd_err_net), fontSize = 13.sp, color = Sos)
                            OutlinedButton(onClick = {
                                if (st.results.isEmpty()) retry++ else scope.launch { st.load(q, more = true) }
                            }) { Text(stringResource(R.string.rd_retry)) }
                        }
                        st.results.isEmpty() -> Text(stringResource(R.string.rd_no_results), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        st.hasMore -> OutlinedButton(onClick = { scope.launch { st.load(q, more = true) } }) { Text(stringResource(R.string.rd_load_more)) }
                    }
                }
            }
        }
    }

    if (picking) CountryPicker(st.country, onDismiss = { picking = false }) { code ->
        picking = false
        st.country = code
        RadioLibrary.chooseCountry(ctx, code)
    }
}

@Composable
private fun ResultRow(s: Station, onPlay: () -> Unit) {
    val ctx = LocalContext.current
    val on = RadioPlayer.isOn(s)
    val inLib = StationOps.contains(RadioLibrary.stations, s)
    Surface(onClick = onPlay, shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StationAvatar(s, on, ctx)
            Column(Modifier.weight(1f)) {
                Text(s.label(ctx), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(s.detail().ifEmpty { " " }, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = {
                val list = RadioLibrary.stations
                RadioLibrary.update(ctx, if (inLib) list.filterNot { it.id == s.id || it.url == s.url } else StationOps.added(list, listOf(s)))
            }) {
                if (inLib) Icon(Icons.Default.Check, stringResource(R.string.rd_remove_mine), tint = Moss)
                else Icon(Icons.Default.Add, stringResource(R.string.rd_add_mine))
            }
        }
    }
}

@Composable
private fun CountryPicker(selected: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val locale = LocalResources.current.configuration.locales[0]
    var countries by remember { mutableStateOf<List<RadioCountry>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    var filter by remember { mutableStateOf("") }

    LaunchedEffect(retry) {
        failed = false
        try {
            countries = RadioDirectory.countries()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.rd_country_title)) },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = filter, onValueChange = { filter = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(stringResource(R.string.rd_country_filter)) },
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                )
                val needle = filter.trim()
                val shown = countries.orEmpty().map { it to countryName(it.code, locale, it.name) }.filter { (c, name) ->
                    needle.isEmpty() || name.contains(needle, ignoreCase = true) || c.name.contains(needle, ignoreCase = true) || c.code.equals(needle, ignoreCase = true)
                }.sortedBy { (c, _) -> !c.code.equals(needle, ignoreCase = true) } // "KR" 처럼 코드를 치면 그 나라를 맨 위에(안정 정렬이라 나머지 순서는 그대로)
                LazyColumn(Modifier.fillMaxWidth().height(380.dp)) {
                    if (needle.isEmpty()) item(key = "all") {
                        CountryRow("🌐", stringResource(R.string.rd_country_all), null, selected.isEmpty()) { onPick("") }
                    }
                    items(shown, key = { it.first.code }) { (c, name) ->
                        CountryRow(flagEmoji(c.code), name, c.count, selected == c.code) { onPick(c.code) }
                    }
                    item {
                        when {
                            failed -> Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(stringResource(R.string.rd_err_net), fontSize = 13.sp, color = Sos)
                                TextButton(onClick = { retry++ }) { Text(stringResource(R.string.rd_retry)) }
                            }
                            countries == null -> Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                            }
                        }
                    }
                }
            }
        },
    )
}

@Composable
private fun CountryRow(flag: String, name: String, count: Int?, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(flag, fontSize = 18.sp)
        Text(name, Modifier.weight(1f), fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, color = if (selected) Moss else MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (count != null) Text("$count", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
