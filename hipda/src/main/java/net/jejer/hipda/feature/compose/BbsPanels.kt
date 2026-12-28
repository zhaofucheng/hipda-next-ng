package net.jejer.hipda.feature.compose

import androidx.compose.ui.semantics.selected
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import net.jejer.hipda.R
import net.jejer.hipda.feature.common.SafeLinkPolicy
import net.jejer.hipda.feature.common.currentHiImageLoader
import net.jejer.hipda.feature.threaddetail.body.PostBodyRenderer
import net.jejer.hipda.feature.threaddetail.media.LocalVideoCardEnabled

@Composable
internal fun ReplyExcerpt(mode: FullEditorMode) {
    val text = when (mode) {
        is FullEditorMode.ReplyPost -> mode.targetExcerpt
        is FullEditorMode.QuotePost -> mode.targetExcerpt
        else -> null
    }?.takeIf { it.isNotBlank() } ?: return
    var expanded by remember(mode) { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow)
            .clickable { expanded = !expanded }.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f), maxLines = if (expanded) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
        Text(stringResource(if (expanded) R.string.bbs_collapse else R.string.bbs_expand), color = MaterialTheme.colorScheme.primary)
    }
}

private val palette = listOf("C62828", "AD4800", "737000", "2E7D32", "00695C", "1565C0", "4527A0", "8E247B")

@Composable
internal fun EditorFormatDrawer(body: EditorBodyDocument, vm: FullEditorViewModel, active: Set<String>) {
    var link by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    val tools = listOf(
        BBCode.Bold to R.string.post_format_bold, BBCode.Italic to R.string.bbs_italic,
        BBCode.Underline to R.string.bbs_underline, BBCode.Strike to R.string.post_format_strike,
        BBCode.Link to R.string.post_format_link, BBCode.Code to R.string.post_format_code,
        BBCode.Quote to R.string.post_format_quote, BBCode.Hide to R.string.bbs_hide,
    )
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp)) {
        tools.chunked(4).forEach { group ->
            Row(Modifier.fillMaxWidth()) {
                group.forEach { (format, title) ->
                    TextButton(
                        onClick = {
                            if (format == BBCode.Link && format.tag !in active) link = true
                            else vm.onFormat(format)
                        },
                        modifier = Modifier.weight(1f).semantics { selected = format.tag in active },
                        contentPadding = PaddingValues(2.dp),
                        colors = ButtonDefaults.textButtonColors(
                            containerColor = if (format.tag in active) cs.primaryContainer else Color.Transparent,
                            contentColor = if (format.tag in active) cs.onPrimaryContainer else cs.onSurface,
                        ),
                    ) { Text(stringResource(title), style = MaterialTheme.typography.labelMedium) }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.bbs_color), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
            TextButton({ vm.applyTag("color", removeOnly = true) }, enabled = "color" in active) { Text(stringResource(R.string.bbs_clear_color)) }
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            palette.forEach { hex ->
                IconButton({ vm.applyTag("color", "#$hex") }, Modifier.semantics { contentDescription = "文字颜色 #$hex" }) {
                    Box(Modifier.size(22.dp).background(Color(0xFF000000L + hex.toLong(16)), CircleShape))
                }
            }
        }
        Row(Modifier.fillMaxWidth()) {
            listOf("小" to 2, "正常" to 3, "大" to 4, "特大" to 5).forEach { (title, size) ->
                TextButton(
                    { vm.applyTag("size", size.toString(), removeOnly = size == 3) },
                    Modifier.weight(1f), contentPadding = PaddingValues(2.dp),
                ) { Text(title) }
            }
        }
    }
    if (link) {
        var address by remember { mutableStateOf("") }
        var label by remember { mutableStateOf(body.activeText().text.substring(minOf(body.activeSelectionStart, body.activeSelectionEnd), maxOf(body.activeSelectionStart, body.activeSelectionEnd))) }
        val url = SafeLinkPolicy.sanitizeHttpUrl(address)?.takeUnless { '[' in it || ']' in it }
        AlertDialog(
            onDismissRequest = { link = false },
            text = {
                Column {
                    OutlinedTextField(address, { address = it }, singleLine = true, label = { Text(stringResource(R.string.bbs_link_address)) })
                    OutlinedTextField(label, { label = it }, singleLine = true, label = { Text(stringResource(R.string.bbs_link_text)) })
                }
            },
            confirmButton = {
                TextButton({ if (url != null) { vm.applyTag("url", url, label.ifBlank { url }); link = false } }, enabled = url != null) {
                    Text(stringResource(R.string.bbs_insert))
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditorPreview(state: FullEditorUiState, images: Map<String, Uri>, dismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = dismiss) {
        val list = rememberLazyListState()
        CompositionLocalProvider(LocalVideoCardEnabled provides false) {
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false), state = list, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item { Text(stringResource(R.string.bbs_preview_note), style = MaterialTheme.typography.bodySmall) }
                if (state.subject.isNotBlank()) item { Text(state.subject, style = MaterialTheme.typography.titleLarge) }
                items(state.body.blocks, key = { it.id }) { block ->
                    when (block) {
                        is EditorBodyBlock.Text -> PostBodyRenderer(
                            remember(block.text) { previewBlocks(block.text) }, "preview-${block.id}", list, {}, onLinkClick = {},
                        )
                        is EditorBodyBlock.Image -> {
                            val uri = images[block.imageId]
                            if (uri != null) AsyncImage(uri, null, currentHiImageLoader(), Modifier.fillMaxWidth().heightIn(max = 320.dp))
                            else Text("【已上传图片 ${block.imageId}】")
                        }
                    }
                }
            }
        }
        TextButton(dismiss, Modifier.fillMaxWidth().navigationBarsPadding()) { Text(stringResource(R.string.bbs_preview_back)) }
    }
}
