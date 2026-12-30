package net.jejer.hipda.feature.compose

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.jejer.hipda.R
import net.jejer.hipda.feature.common.SafeLinkPolicy
import net.jejer.hipda.feature.threaddetail.body.PostBodyRenderer
import net.jejer.hipda.feature.threaddetail.media.LocalVideoCardEnabled
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme

@Composable
internal fun ReplyExcerpt(mode: FullEditorMode) {
    val text = when (mode) {
        is FullEditorMode.ReplyPost -> mode.targetExcerpt
        is FullEditorMode.QuotePost -> mode.targetExcerpt
        else -> null
    }?.takeIf { it.isNotBlank() } ?: return
    ReplyExcerptBar(text)
}

@Composable
internal fun ReplyExcerptBar(text: String) {
    var expanded by remember(text) { mutableStateOf(false) }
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

internal fun normalizeLinkInput(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val candidate = if ("://" !in trimmed && !trimmed.startsWith("mailto:", ignoreCase = true)) {
        "https://$trimmed"
    } else {
        trimmed
    }
    return SafeLinkPolicy.sanitizeHttpUrl(candidate)?.takeUnless { '[' in it || ']' in it }
}

@Composable
internal fun BbsLinkInsertDialog(
    initialLabel: String,
    onDismiss: () -> Unit,
    onInsert: (url: String, label: String) -> Unit,
) {
    var address by remember { mutableStateOf("") }
    var label by remember(initialLabel) { mutableStateOf(initialLabel) }
    val url = normalizeLinkInput(address)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.post_format_link)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(address, { address = it }, singleLine = true, label = { Text(stringResource(R.string.bbs_link_address)) })
                OutlinedTextField(label, { label = it }, singleLine = true, label = { Text(stringResource(R.string.bbs_link_text)) })
            }
        },
        confirmButton = {
            TextButton({ if (url != null) onInsert(url, label.ifBlank { url }) }, enabled = url != null) {
                Text(stringResource(R.string.bbs_insert))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}

@Composable
internal fun EditorFormatDrawer(
    activeParams: Map<String, String?>,
    selectedTextProvider: () -> String,
    onFormat: (BBCode) -> Unit,
    onApplyTag: (tag: String, parameter: String?, label: String?, removeOnly: Boolean) -> Unit,
    onOpenPreview: (() -> Unit)? = null,
) {
    var link by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    val activeColor = activeParams["color"]?.trim()
    val activeSize = activeParams["size"]?.trim()
    val tools = listOf(
        BBCode.Bold to R.string.post_format_bold,
        BBCode.Quote to R.string.post_format_quote,
        BBCode.Link to R.string.post_format_link,
    )
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            tools.forEach { (format, title) ->
                val isActive = format.tag in activeParams
                TextButton(
                    onClick = {
                        if (format == BBCode.Link && !isActive) link = true
                        else onFormat(format)
                    },
                    modifier = Modifier.weight(1f).semantics { selected = isActive },
                    border = if (isActive && HiTheme.state.eInkMode) BorderStroke(1.dp, HiEInkTokens.InkBlack) else null,
                    contentPadding = PaddingValues(2.dp),
                    colors = ButtonDefaults.textButtonColors(
                        containerColor = if (isActive) cs.primaryContainer else Color.Transparent,
                        contentColor = if (isActive) cs.onPrimaryContainer else cs.onSurface,
                    ),
                ) { Text(stringResource(title), style = MaterialTheme.typography.labelMedium) }
            }
            if (onOpenPreview != null) {
                TextButton(
                    onClick = onOpenPreview,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(2.dp),
                ) {
                    Text(stringResource(R.string.bbs_preview), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.bbs_color), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            TextButton(
                onClick = { onApplyTag("color", null, null, true) },
                enabled = activeColor != null,
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) { Text(stringResource(R.string.bbs_clear_color), style = MaterialTheme.typography.labelMedium) }
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            palette.forEach { hex ->
                val isSelected = activeColor.equals("#$hex", ignoreCase = true)
                val swatchColor = Color(0xFF000000L + hex.toLong(16))
                IconButton(
                    onClick = { onApplyTag("color", "#$hex", null, false) },
                    modifier = Modifier.semantics { contentDescription = "文字颜色 #$hex"; selected = isSelected },
                ) {
                    Box(
                        modifier = Modifier
                            .size(if (isSelected) 28.dp else 22.dp)
                            .then(
                                if (isSelected) Modifier.border(2.dp, cs.onSurface, CircleShape).padding(2.dp)
                                else Modifier,
                            )
                            .background(swatchColor, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isSelected) {
                            Icon(Icons.Rounded.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(
                Triple("小", 2, 12.sp),
                Triple("正常", 3, 14.sp),
                Triple("大", 4, 16.sp),
                Triple("特大", 5, 18.sp),
            ).forEach { (title, size, labelSize) ->
                val isSelected = (size == 3 && (activeSize == null || activeSize == "3")) || activeSize == size.toString()
                TextButton(
                    onClick = { onApplyTag("size", size.toString(), null, size == 3) },
                    modifier = Modifier.weight(1f).semantics { selected = isSelected },
                    border = if (isSelected && HiTheme.state.eInkMode) BorderStroke(1.dp, HiEInkTokens.InkBlack) else null,
                    contentPadding = PaddingValues(2.dp),
                    colors = ButtonDefaults.textButtonColors(
                        containerColor = if (isSelected) cs.primaryContainer else Color.Transparent,
                        contentColor = if (isSelected) cs.onPrimaryContainer else cs.onSurface,
                    ),
                ) { Text(title, fontSize = labelSize, maxLines = 1) }
            }
        }
    }
    if (link) {
        BbsLinkInsertDialog(
            initialLabel = remember { selectedTextProvider() },
            onDismiss = { link = false },
            onInsert = { url, label ->
                onApplyTag("url", url, label, false)
                link = false
            },
        )
    }
}

@Composable
internal fun EditorPreview(state: FullEditorUiState, images: Map<String, Uri>, dismiss: () -> Unit) {
    val excerpt = when (val mode = state.mode) {
        is FullEditorMode.ReplyPost -> mode.targetExcerpt
        is FullEditorMode.QuotePost -> mode.targetExcerpt
        else -> null
    }
    EditorTextPreviewSheet(
        subject = state.subject,
        excerpt = excerpt,
        blocks = state.body.blocks,
        images = images,
        dismiss = dismiss,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditorTextPreviewSheet(
    subject: String,
    excerpt: String?,
    blocks: List<EditorBodyBlock>,
    images: Map<String, Uri>,
    dismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val eInkMode = HiTheme.state.eInkMode
    val hasContent = subject.isNotBlank() || blocks.any { it is EditorBodyBlock.Image || (it is EditorBodyBlock.Text && it.text.isNotBlank()) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val cardBg = if (eInkMode) HiEInkTokens.PaperWhite else cs.surface
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = sheetState) {
        val list = rememberLazyListState()
        CompositionLocalProvider(LocalVideoCardEnabled provides false) {
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f, fill = false),
                state = list,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item("note") {
                    Text(stringResource(R.string.bbs_preview_note), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
                item("card") {
                    Surface(
                        shape = HiShapeTokens.Medium,
                        color = cardBg,
                        border = BorderStroke(if (eInkMode) 1.dp else 0.5.dp, if (eInkMode) HiEInkTokens.WireframeBorder else cs.outlineVariant.copy(alpha = 0.65f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        MaterialTheme(colorScheme = cs.copy(background = cardBg)) {
                            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (!excerpt.isNullOrBlank()) {
                                    ReplyExcerptBar(excerpt)
                                }
                                if (subject.isNotBlank()) {
                                    Text(subject, style = HiTheme.typography.threadTitle, color = cs.onSurface)
                                    HorizontalDivider(thickness = 0.5.dp, color = cs.outlineVariant.copy(alpha = 0.5f))
                                }
                                if (!hasContent) {
                                    Text(stringResource(R.string.bbs_preview_empty), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                                } else {
                                    blocks.forEach { block ->
                                        when (block) {
                                            is EditorBodyBlock.Text -> {
                                                if (block.text.isNotBlank()) {
                                                    val parsed = remember(block.text, block.spans) {
                                                        previewBlocks(serializeRichTextToBbcode(block.text, block.spans))
                                                    }
                                                    PostBodyRenderer(parsed, "preview-${block.id}", list, {}, onLinkClick = {})
                                                }
                                            }
                                            is EditorBodyBlock.Image -> {
                                                val uri = images[block.imageId]
                                                ThumbnailPreviewImage(uri, 320, Modifier.fillMaxWidth().heightIn(min = 96.dp, max = 320.dp), androidx.compose.ui.layout.ContentScale.Fit)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        TextButton(dismiss, Modifier.fillMaxWidth().navigationBarsPadding()) { Text(stringResource(R.string.bbs_preview_back)) }
    }
}

@Composable
internal fun formatButtonColors(selected: Boolean): androidx.compose.material3.IconButtonColors {
    val cs = MaterialTheme.colorScheme
    val invert = selected && HiTheme.state.eInkMode
    return IconButtonDefaults.iconButtonColors(
        containerColor = if (invert) HiEInkTokens.InkBlack else Color.Transparent,
        contentColor = when {
            invert -> HiEInkTokens.PaperWhite
            selected -> cs.primary
            else -> cs.onSurface
        },
    )
}
