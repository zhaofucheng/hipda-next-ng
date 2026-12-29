package net.jejer.hipda.feature.threaddetail.body

import androidx.compose.ui.unit.em
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.jejer.hipda.R
import net.jejer.hipda.feature.common.ImageViewerLaunchArgs
import net.jejer.hipda.feature.common.LocalAttachmentDownloadHandler
import net.jejer.hipda.feature.common.LocalPostLinkDispatcher
import net.jejer.hipda.feature.common.LocalSearchHighlightKeywords
import net.jejer.hipda.feature.common.SafeLinkPolicy
import net.jejer.hipda.feature.common.applySearchHighlight
import net.jejer.hipda.feature.common.contentAccentOn
import net.jejer.hipda.feature.common.rememberSearchHighlightStyle
import net.jejer.hipda.feature.threaddetail.interact.QuoteBlock
import net.jejer.hipda.feature.threaddetail.media.ExternalShareParser
import net.jejer.hipda.feature.threaddetail.media.LocalFloorImageIndex
import net.jejer.hipda.feature.threaddetail.media.LocalVideoCardEnabled
import net.jejer.hipda.feature.threaddetail.media.ParsedExternalShare
import net.jejer.hipda.feature.threaddetail.media.ParsedVideoLink
import net.jejer.hipda.feature.threaddetail.media.PostExternalShareCard
import net.jejer.hipda.feature.threaddetail.media.PostImageBlock
import net.jejer.hipda.feature.threaddetail.media.PostVideoCard
import net.jejer.hipda.feature.threaddetail.media.VideoLinkParser
import net.jejer.hipda.feature.threaddetail.media.hasValidGalleryViewerUrl
import net.jejer.hipda.parser.threaddetail.ContentBlock
import net.jejer.hipda.parser.threaddetail.InlineSpan
import net.jejer.hipda.parser.threaddetail.TextFormat
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme

private const val SMALL_FONT_SCALE: Float = 0.85f
private const val EMOJI_INLINE_SCALE: Float = 1.4f
private const val SMALL_IMAGE_INLINE_SCALE: Float = 0.9f

/** 帖子正文链接严格 scheme 白名单纯函数（委托统一 [SafeLinkPolicy.sanitizeLinkUrl]）。 */
fun sanitizePostUrl(rawUrl: String?): String? = SafeLinkPolicy.sanitizeLinkUrl(rawUrl)

@Immutable
internal data class BuiltPostTextBlock(
    val annotatedString: AnnotatedString,
    val inlineSpecs: Map<String, InlineDrawableSpec>,
)

/** [linkColor] 已按当前主题解析。正文 CSS 色仍需按背景独立校准。 */
internal fun buildPostTextBlock(
    spans: List<InlineSpan>,
    baseFontSize: TextUnit,
    backgroundColor: Color,
    defaultTextColor: Color,
    linkColor: Color,
    fallbackMutedColor: Color,
    darkTheme: Boolean,
    onLinkClick: ((String) -> Unit)? = null,
    eInkMode: Boolean = false,
): BuiltPostTextBlock {
    val inlineSpecs = LinkedHashMap<String, InlineDrawableSpec>()
    val smallFontSize = (baseFontSize.value * SMALL_FONT_SCALE).sp

    val linkStyle by lazy(LazyThreadSafetyMode.NONE) {
        SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)
    }
    val annotated = buildAnnotatedString {
        for (span in spans) {
            when (span) {
                is InlineSpan.Plain -> if (span.format.isPlain) {
                    append(span.text)
                } else {
                    withStyle(span.format.toSpanStyle(baseFontSize, smallFontSize, backgroundColor, defaultTextColor, eInkMode)) { append(span.text) }
                }
                is InlineSpan.Link -> {
                    val safeUrl = sanitizePostUrl(span.url)
                    val formatted = span.format.toSpanStyle(baseFontSize, smallFontSize, backgroundColor, defaultTextColor, eInkMode)
                    if (safeUrl == null) {
                        val fallbackStyle = if (span.isSmallFont) formatted.copy(fontSize = smallFontSize) else formatted
                        if (fallbackStyle != SpanStyle()) withStyle(fallbackStyle) { append(span.label) } else append(span.label)
                    } else {
                        val style = formatted.copy(
                            color = if (eInkMode || formatted.color == Color.Unspecified) linkColor else formatted.color,
                            textDecoration = if (span.format.strikethrough) {
                                TextDecoration.combine(listOf(TextDecoration.Underline, TextDecoration.LineThrough))
                            } else {
                                TextDecoration.Underline
                            },
                            fontSize = if (formatted.fontSize != TextUnit.Unspecified) {
                                formatted.fontSize
                            } else if (span.isSmallFont) {
                                smallFontSize
                            } else {
                                TextUnit.Unspecified
                            },
                        )
                        val annotation = LinkAnnotation.Url(safeUrl, TextLinkStyles(style = style), LinkInteractionListener { onLinkClick?.invoke(safeUrl) })
                        withLink(annotation) { append(span.label) }
                    }
                }
                is InlineSpan.Email -> {
                    val safeMailto = sanitizePostUrl("mailto:${span.email}")
                    if (safeMailto == null) {
                        append(span.email)
                    } else {
                        val annotation = LinkAnnotation.Url(safeMailto, TextLinkStyles(style = linkStyle), LinkInteractionListener { onLinkClick?.invoke(safeMailto) })
                        withLink(annotation) { append(span.email) }
                    }
                }
                is InlineSpan.Emoji -> when (val resolved = resolveForumEmoji(span.normalizedKey, darkTheme)) {
                    is ResolvedForumEmoji.Drawable -> {
                        val id = "emoji:${span.normalizedKey}"
                        inlineSpecs.putIfAbsent(id, InlineDrawableSpec(resolved.drawableResId, resolved.code ?: span.normalizedKey, EMOJI_INLINE_SCALE))
                        appendInlineContent(id, resolved.code ?: "[${span.normalizedKey}]")
                    }
                    is ResolvedForumEmoji.FallbackText -> withStyle(SpanStyle(color = fallbackMutedColor)) { append(resolved.text) }
                }
                is InlineSpan.SmallImage -> resolveSmallImageDrawable(span.key)?.let { resId ->
                    val id = "small_img:${span.key}"
                    inlineSpecs.putIfAbsent(id, InlineDrawableSpec(resId, span.key, SMALL_IMAGE_INLINE_SCALE))
                    appendInlineContent(id, "[${span.key}]")
                }
                InlineSpan.LineBreak -> append('\n')
            }
        }
    }
    return BuiltPostTextBlock(annotated, inlineSpecs)
}

private fun TextFormat.toSpanStyle(
    baseFontSize: TextUnit,
    smallFontSize: TextUnit,
    backgroundColor: Color,
    defaultTextColor: Color,
    eInkMode: Boolean = false,
): SpanStyle = SpanStyle(
    color = when {
        rawColor == null -> Color.Unspecified
        eInkMode -> HiEInkTokens.InkBlack
        else -> TextColorContrastAdjuster.resolveCssTextColor(rawColor, backgroundColor, defaultTextColor)
    },
    fontWeight = if (bold) FontWeight.Bold else null,
    fontStyle = if (italic) FontStyle.Italic else null,
    textDecoration = when {
        underline && strikethrough -> TextDecoration.combine(listOf(TextDecoration.Underline, TextDecoration.LineThrough))
        underline -> TextDecoration.Underline
        strikethrough -> TextDecoration.LineThrough
        else -> null
    },
    fontSize = when {
        relativeSize != 1f -> (baseFontSize.value * relativeSize).sp
        smallFont -> smallFontSize
        else -> TextUnit.Unspecified
    },
)

/** 帖子楼层正文 Compose 原生渲染器（tech-plan §5 `T6`；`Image` 路由至 `media/PostImageBlock`，`Quote`/`GoToFloor` 路由至 `interact/QuoteBlock` 与跳楼回调）。 */
@Composable
fun PostBodyRenderer(
    blocks: List<ContentBlock>,
    floorPostId: String,
    listState: LazyListState,
    onOpenImageViewer: (ImageViewerLaunchArgs) -> Unit,
    modifier: Modifier = Modifier,
    onLinkClick: ((String) -> Unit)? = null,
    onJumpToFloor: ((targetPid: String, targetTid: String?) -> Unit)? = null,
) {
    if (blocks.isEmpty()) return
    val uriHandler = LocalUriHandler.current
    val postLinkDispatcher = LocalPostLinkDispatcher.current
    val attachmentDownloadHandler = LocalAttachmentDownloadHandler.current
    val resolvedLinkHandler: (String) -> Unit = remember(onLinkClick, postLinkDispatcher, uriHandler) {
        { rawUrl ->
            SafeLinkPolicy.sanitizeLinkUrl(rawUrl)?.let { safeUrl ->
                when {
                    onLinkClick != null -> onLinkClick(safeUrl)
                    postLinkDispatcher != null -> postLinkDispatcher.dispatch(safeUrl)
                    else -> runCatching { uriHandler.openUri(safeUrl) }
                }
            }
        }
    }
    val resolvedAttachmentHandler: (ContentBlock.Attachment) -> Unit = remember(onLinkClick, attachmentDownloadHandler, postLinkDispatcher, uriHandler) {
        { attachment ->
            SafeLinkPolicy.sanitizeHttpUrl(attachment.url)?.let { safeUrl ->
                when {
                    onLinkClick != null -> onLinkClick(safeUrl)
                    attachmentDownloadHandler != null -> attachmentDownloadHandler.download(safeUrl, attachment.title)
                    postLinkDispatcher != null -> postLinkDispatcher.dispatch(safeUrl)
                    else -> runCatching { uriHandler.openUri(safeUrl) }
                }
            }
        }
    }
    val videoCardEnabled = LocalVideoCardEnabled.current
    val mediaExtractions = remember(blocks, videoCardEnabled) {
        if (!videoCardEnabled) emptyMap()
        else buildMap {
            blocks.forEachIndexed { index, block ->
                if (block is ContentBlock.Text) {
                    val inlineVideos = extractBlockVideoCards(block.spans)
                    val externalShares = ExternalShareParser.extractFromSpans(block.spans, excludedUrls = inlineVideos.keys)
                    if (inlineVideos.isNotEmpty() || externalShares.isNotEmpty()) {
                        put(
                            index,
                            BlockMediaExtraction(
                                videoEntries = inlineVideos,
                                externalShares = externalShares,
                            ),
                        )
                    }
                }
            }
        }
    }

    val blockSpacing = (((HiTheme.typography.lineHeightMultiplier - 1.10f) / 0.50f) * 4f + 6f).coerceIn(6f, 12f).dp
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(blockSpacing)) {
        var validImageIndex = 0
        blocks.forEachIndexed { blockIndex, block ->
            when (block) {
                is ContentBlock.Text -> {
                    // 先保留正文和原链接，媒体卡片只提供附加操作。
                    PostTextBlockView(block.spans, resolvedLinkHandler)
                    mediaExtractions[blockIndex]?.let { extraction ->
                        extraction.videoEntries.values.forEachIndexed { videoIdx, entry ->
                            PostVideoCard(
                                video = entry.video,
                                slotKey = "$floorPostId:b$blockIndex:v$videoIdx:${entry.video.originalUrl}",
                                customLabel = entry.customLabel,
                                onFallbackOpenUrl = resolvedLinkHandler,
                            )
                        }
                        extraction.externalShares.forEach { share ->
                            PostExternalShareCard(
                                share = share,
                                onFallbackOpenUrl = resolvedLinkHandler,
                            )
                        }
                    }
                }
                is ContentBlock.Code -> PostCodeBlock(block.text)
                is ContentBlock.Quote -> QuoteBlock(block, onJumpToFloor = onJumpToFloor, onLinkClick = resolvedLinkHandler)
                is ContentBlock.GoToFloor -> PostGoToFloorBlockView(block, onJumpToFloor)
                is ContentBlock.Image -> {
                    val floorImageIdx = if (hasValidGalleryViewerUrl(block)) validImageIndex++ else null
                    CompositionLocalProvider(LocalFloorImageIndex provides floorImageIdx) {
                        PostImageBlock(block, floorPostId, listState, onOpenImageViewer)
                    }
                }
                is ContentBlock.Attachment -> PostAttachmentBlockView(block, resolvedAttachmentHandler)
                is ContentBlock.Notice -> PostNoticeBlockView(block)
            }
        }
    }
}

@Immutable
internal data class BlockVideoEntry(
    val video: ParsedVideoLink,
    val customLabel: String?,
)

@Immutable
private data class BlockMediaExtraction(
    val videoEntries: Map<String, BlockVideoEntry>,
    val externalShares: List<ParsedExternalShare>,
)

/** 按首次出现顺序去重，键同时供第三方分享卡片排除视频链接。 */
internal fun extractBlockVideoCards(spans: List<InlineSpan>): Map<String, BlockVideoEntry> = buildMap(1) {
    for (span in spans) {
        if (span !is InlineSpan.Link || containsKey(span.url)) continue
        val parsed = VideoLinkParser.parse(span.url) ?: continue
        getOrPut(parsed.originalUrl) { BlockVideoEntry(parsed, span.label) }
    }
}

@Composable
private fun PostTextBlockView(spans: List<InlineSpan>, onLinkClick: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val eInkMode = HiTheme.state.eInkMode
    val darkTheme = HiTheme.state.darkTheme
    val bodyStyle = HiTheme.typography.postBody
    val highlightKeywords = LocalSearchHighlightKeywords.current
    val linkColor = cs.contentAccentOn(cs.background)
    val built = remember(spans, bodyStyle.fontSize, cs.background, cs.onSurface, linkColor, cs.onSurfaceVariant, darkTheme, onLinkClick, eInkMode) {
        buildPostTextBlock(spans, bodyStyle.fontSize, cs.background, cs.onSurface, linkColor, cs.onSurfaceVariant, darkTheme, onLinkClick, eInkMode)
    }
    if (built.annotatedString.isEmpty()) return
    val displayAnnotated = if (highlightKeywords.isEmpty()) built.annotatedString else {
        val highlight = rememberSearchHighlightStyle(cs, eInkMode, cs.surface)
        remember(built.annotatedString, highlightKeywords, highlight) { applySearchHighlight(built.annotatedString, highlightKeywords, highlight) }
    }
    val hasEnlargedSpan = remember(spans) {
        spans.any {
            (it is InlineSpan.Plain && it.format.relativeSize > 1.01f) ||
                (it is InlineSpan.Link && it.format.relativeSize > 1.01f)
        }
    }
    val effectiveStyle = if (hasEnlargedSpan) bodyStyle.copy(lineHeight = TextUnit.Unspecified) else bodyStyle
    val inlineContent = remember(built.inlineSpecs, bodyStyle.fontSize) { buildInlineTextContentMap(built.inlineSpecs, bodyStyle.fontSize) }
    Text(text = displayAnnotated, inlineContent = inlineContent, style = effectiveStyle, color = cs.onSurface, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun PostGoToFloorBlockView(
    goTo: ContentBlock.GoToFloor,
    onJumpToFloor: ((targetPid: String, targetTid: String?) -> Unit)?,
) {
    val cs = MaterialTheme.colorScheme
    val themeState = HiTheme.state
    val eInkMode = themeState.eInkMode
    val targetPid = goTo.targetPid?.takeIf { it.isNotBlank() }
    val canJump = targetPid != null && onJumpToFloor != null
    val displayText = if (goTo.floor > 0 && goTo.author.isNotBlank()) {
        stringResource(R.string.thread_detail_floor_title, goTo.floor, goTo.author)
    } else {
        goTo.label
    }
    val pillColor = when {
        eInkMode -> HiEInkTokens.PaperWhite
        themeState.darkTheme -> cs.primary.copy(alpha = 0.16f)
        else -> cs.primary.copy(alpha = 0.10f)
    }
    val pillBorder = if (eInkMode) BorderStroke(1.dp, HiEInkTokens.WireframeBorder) else null
    val fgColor = if (canJump) cs.contentAccentOn(pillColor) else cs.onSurfaceVariant
    val pillContent: @Composable () -> Unit = {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = ReplyTargetFloorVectorIcon,
                contentDescription = null,
                tint = fgColor,
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = displayText,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                color = fgColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    if (canJump) {
        val jump = { onJumpToFloor(targetPid, goTo.targetTid) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(
                onClick = jump,
                modifier = Modifier.weight(1f, fill = false),
                shape = RoundedCornerShape(6.dp),
                color = pillColor,
                border = pillBorder,
                content = pillContent,
            )
            LocalReplyPreviewLoader.current?.let { load ->
                ReplyPreviewButton(targetPid, goTo.targetTid, displayText, load, jump)
            }
        }
    } else {
        Surface(
            shape = RoundedCornerShape(6.dp),
            color = pillColor,
            border = pillBorder,
            content = pillContent,
        )
    }
}

private val ReplyTargetFloorVectorIcon: ImageVector by lazy {
    ImageVector.Builder("PostBody.ReplyTargetFloor", 24.dp, 24.dp, 24f, 24f).apply {
        path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(9f, 14f); lineTo(4f, 9f); lineTo(9f, 4f)
            moveTo(4f, 9f); horizontalLineTo(15f)
            quadTo(20f, 9f, 20f, 14f); verticalLineTo(19f)
        }
    }.build()
}

@Composable
private fun PostAttachmentBlockView(attachment: ContentBlock.Attachment, onClickAttachment: (ContentBlock.Attachment) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val safeUrl = remember(attachment.url) { SafeLinkPolicy.sanitizeHttpUrl(attachment.url) }
    val titleColor = if (safeUrl == null) cs.onSurface else cs.contentAccentOn(cs.surfaceContainerLow)
    val content: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(attachment.title, style = MaterialTheme.typography.labelLarge, color = titleColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
            attachment.description?.trim()?.takeIf { it.isNotEmpty() }?.let { desc ->
                Text(desc, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    val mod = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
    if (safeUrl != null) {
        Surface(onClick = { onClickAttachment(attachment) }, modifier = mod, shape = HiShapeTokens.Small, color = cs.surfaceContainerLow, content = content)
    } else {
        Surface(modifier = mod, shape = HiShapeTokens.Small, color = cs.surfaceContainerLow, content = content)
    }
}

@Composable
private fun PostNoticeBlockView(notice: ContentBlock.Notice) {
    val cs = MaterialTheme.colorScheme
    Surface(modifier = Modifier.fillMaxWidth(), shape = HiShapeTokens.Small, color = cs.surfaceContainerLow) {
        Text(notice.message, style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic, color = cs.onSurfaceVariant, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
    }
}
