package net.jejer.hipda.feature.threaddetail

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import net.jejer.hipda.R
import net.jejer.hipda.feature.common.LocalRemarks
import net.jejer.hipda.feature.common.applySearchHighlight
import net.jejer.hipda.feature.common.rememberSearchHighlightStyle
import net.jejer.hipda.feature.threaddetail.interact.extractFloorPlainText
import net.jejer.hipda.parser.threaddetail.PostFloor
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiTheme

internal data class ThreadHit(val pid: String, val floor: Int, val page: Int, val author: String, val snippet: String)

internal fun findThreadHit(floor: PostFloor, keyword: String): ThreadHit? {
    if (keyword.isBlank() || floor.postId.isBlank()) return null
    val text = extractFloorPlainText(floor)
    val at = text.indexOf(keyword, ignoreCase = true)
    if (at < 0 && !floor.author.contains(keyword, ignoreCase = true)) return null
    val start = (at - 28).coerceAtLeast(0)
    val excerpt = text.substring(start, (start + 128).coerceAtMost(text.length)).replace('\n', ' ')
    return ThreadHit(floor.postId, floor.floor, floor.page, floor.author, if (start > 0) "…$excerpt" else excerpt)
}

/** 只保留命中摘要，任务和状态随当前帖子一起释放。 */
@Stable
internal class ThreadSearch {
    var open by mutableStateOf(false)
    var input by mutableStateOf("")
    var query by mutableStateOf("")
    var running by mutableStateOf(false)
    var total by mutableIntStateOf(0)
    var failedPage by mutableStateOf<Int?>(null)
    var selected by mutableStateOf<String?>(null)
    val done = mutableStateMapOf<Int, Unit>()
    val hits = mutableStateListOf<ThreadHit>()
    private val ids = hashSetOf<String>()

    fun append(page: Int, matches: List<ThreadHit>) {
        val fresh = matches.filter { ids.add(it.pid) }
        if (fresh.isNotEmpty()) {
            val index = if (hits.isEmpty() || hits.last().page <= page) hits.size else hits.indexOfFirst { it.page > page }
            hits.addAll(index, fresh)
        }
        done[page] = Unit
    }

    fun reset(value: String = "") {
        running = false
        input = value
        query = ""
        total = 0
        selected = null
        failedPage = null
        done.clear()
        hits.clear()
        ids.clear()
    }

    fun submit() {
        if (input.isBlank()) return
        if (query != input.trim()) reset(input.trim())
        query = input.trim()
        failedPage = null
        running = true
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ThreadSearchOverlay(search: ThreadSearch, vm: ThreadDetailViewModel, bottom: Dp, obscured: Boolean) {
    val keyboard = LocalSoftwareKeyboardController.current
    val results = search.hits
    val selected = search.selected?.let { pid -> results.indexOfFirst { it.pid == pid } } ?: -1
    fun locate(hit: ThreadHit) {
        search.running = false
        search.selected = hit.pid
        search.open = false
        vm.jumpToFloor(hit.pid)
    }
    LaunchedEffect(search, search.running, search.query) {
        if (search.running) {
            val query = search.query
            vm.scanThread(search)
            if (query == search.query) search.running = false
        }
    }
    if (!search.open) {
        if (selected < 0 || obscured) return
        val eInkMode = HiTheme.state.eInkMode
        Box(Modifier.fillMaxSize().padding(bottom = bottom + 76.dp), contentAlignment = Alignment.BottomCenter) {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = if (eInkMode) HiEInkTokens.PaperWhite else MaterialTheme.colorScheme.surfaceContainerHigh,
                border = if (eInkMode) BorderStroke(1.dp, HiEInkTokens.WireframeBorder) else null,
                tonalElevation = if (eInkMode) 0.dp else 6.dp,
                shadowElevation = if (eInkMode) 0.dp else 3.dp,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ results.getOrNull(selected - 1)?.let(::locate) }, enabled = selected > 0) { Text(stringResource(R.string.thread_find_previous)) }
                    TextButton({ search.open = true }) { Text("${selected + 1}/${results.size}") }
                    TextButton({ results.getOrNull(selected + 1)?.let(::locate) }, enabled = selected < results.lastIndex) { Text(stringResource(R.string.thread_find_next)) }
                    IconButton({ search.reset() }) { Icon(Icons.Rounded.Close, stringResource(R.string.thread_find_clear)) }
                }
            }
        }
        return
    }
    ModalBottomSheet(onDismissRequest = { search.open = false; search.running = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        val focusRequester = remember { FocusRequester() }
        LaunchedEffect(search.open) {
            if (search.open && search.input.isEmpty()) {
                runCatching { focusRequester.requestFocus() }
            }
        }
        Column(Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = search.input, onValueChange = { search.reset(it) }, singleLine = true,
                    modifier = Modifier.weight(1f).focusRequester(focusRequester), label = { Text(stringResource(R.string.thread_find_hint)) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { keyboard?.hide(); search.submit() }),
                )
                TextButton({
                    keyboard?.hide()
                    if (search.running) search.running = false else search.submit()
                }, enabled = search.input.isNotBlank()) {
                    Text(stringResource(when {
                        search.running -> R.string.thread_find_stop
                        search.failedPage != null -> R.string.common_action_retry
                        search.query.isNotEmpty() && search.done.size < search.total -> R.string.thread_find_continue
                        else -> R.string.thread_find_go
                    }))
                }
            }
            if (search.query.isNotEmpty()) {
                Text(stringResource(R.string.thread_find_progress, search.done.size, search.total, results.size), Modifier.padding(vertical = 8.dp))
                search.failedPage?.let { Text(stringResource(R.string.thread_find_retry, it), color = MaterialTheme.colorScheme.error) }
                if (!search.running && results.isEmpty() && search.done.size == search.total && search.total > 0) Text(stringResource(R.string.thread_find_empty))
            }
            val highlight = rememberSearchHighlightStyle(MaterialTheme.colorScheme, HiTheme.state.eInkMode)
            val remarksMap = LocalRemarks.current?.items
            val remarksByName = remember(remarksMap) {
                remarksMap?.values?.filter { it.username.isNotBlank() }?.associateBy { it.username.trim().lowercase() }.orEmpty()
            }
            LazyColumn(Modifier.fillMaxWidth().heightIn(min = 100.dp, max = 440.dp)) {
                items(results, key = { it.pid }, contentType = { "hit" }) { hit ->
                    val displayAuthor = remarksByName[hit.author.trim().lowercase()]?.let { "${it.remark} (${hit.author})" } ?: hit.author
                    val metaHighlighted = remember(hit.pid, hit.floor, displayAuthor, hit.page, search.query, highlight) {
                        applySearchHighlight(AnnotatedString("${hit.floor}楼 · $displayAuthor · 第${hit.page}页"), listOf(search.query), highlight)
                    }
                    val snippetHighlighted = remember(hit.pid, hit.snippet, search.query, highlight) {
                        applySearchHighlight(AnnotatedString(hit.snippet), listOf(search.query), highlight)
                    }
                    Column(Modifier.fillMaxWidth().clickable { locate(hit) }.padding(vertical = 10.dp)) {
                        Text(metaHighlighted, style = MaterialTheme.typography.labelMedium)
                        Text(snippetHighlighted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
