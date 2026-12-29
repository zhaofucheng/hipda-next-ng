package net.jejer.hipda.feature.threaddetail.interact

import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.*
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import net.jejer.hipda.R
import net.jejer.hipda.feature.common.LocalSearchHighlightKeywords
import net.jejer.hipda.feature.common.applySearchHighlight
import net.jejer.hipda.feature.common.contentAccentOn
import net.jejer.hipda.feature.common.rememberSearchHighlightStyle
import net.jejer.hipda.feature.threaddetail.body.buildInlineTextContentMap
import net.jejer.hipda.feature.threaddetail.body.buildPostTextBlock
import net.jejer.hipda.feature.threaddetail.body.sanitizePostUrl
import net.jejer.hipda.parser.threaddetail.ContentBlock
import net.jejer.hipda.parser.threaddetail.InlineSpan
import androidx.compose.ui.unit.TextUnit
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiNgClassicTokens
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.motion.HiMotion
import net.jejer.hipda.ui.designsystem.motion.hiAnimateContentSize

internal const val QUOTE_COLLAPSED_MAX_LINES = 4

private val QUOTE_URI_TOKEN_REGEX = Regex("""(?i)\b[a-z][a-z0-9+.-]*:[^\s<>"'\]）)]+""")
private val TRAILING_PUNCTUATION = charArrayOf('.', ',', '!', '?', '。', '，', '！', '？')

/** 将引用纯文本转为 `AnnotatedString`：对文本中出现的链接严格走 [sanitizePostUrl] 白名单，危险 scheme 退化为纯文本。 */
internal fun buildQuoteContentAnnotatedString(
    contentText: String,
    linkColor: Color,
    onLinkClick: ((String) -> Unit)? = null,
): AnnotatedString = buildAnnotatedString {
    var cursor = 0
    for (match in QUOTE_URI_TOKEN_REGEX.findAll(contentText)) {
        val trimmedToken = match.value.trimEnd(*TRAILING_PUNCTUATION)
        if (trimmedToken.isEmpty()) continue
        if (match.range.first > cursor) append(contentText.substring(cursor, match.range.first))
        val safeUrl = sanitizePostUrl(trimmedToken)
        if (safeUrl != null) {
            val style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)
            val annotation = LinkAnnotation.Url(safeUrl, TextLinkStyles(style = style), LinkInteractionListener { onLinkClick?.invoke(safeUrl) })
            withLink(annotation) { append(trimmedToken) }
        } else {
            append(trimmedToken)
        }
        val trailingStart = match.range.first + trimmedToken.length
        if (trailingStart <= match.range.last) append(contentText.substring(trailingStart, match.range.last + 1))
        cursor = match.range.last + 1
    }
    if (cursor < contentText.length) append(contentText.substring(cursor))
}

/**
 * 楼层引用块：超 4 行默认折叠并以 `HiMotion.spatialDefault()` 自顶向下展开（减动效 0ms）；
 * 作者行负责跳楼，右下角按钮负责展开和收起，正文中的链接独立响应点击。
 */
@Composable
fun QuoteBlock(
    quote: ContentBlock.Quote,
    modifier: Modifier = Modifier,
    onJumpToFloor: ((targetPid: String, targetTid: String?) -> Unit)? = null,
    onLinkClick: ((String) -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val reducedMotion = HiTheme.isReducedMotion
    val uriHandler = LocalUriHandler.current
    val resolvedLinkHandler: (String) -> Unit = remember(onLinkClick, uriHandler) {
        { rawUrl -> sanitizePostUrl(rawUrl)?.let { if (onLinkClick != null) onLinkClick(it) else runCatching { uriHandler.openUri(it) } } }
    }

    val content = remember(quote.contentText) { quote.contentText.trim() }
    val quoteKey = remember(quote.targetPid, quote.authorAndTime, content) { "${quote.targetPid.orEmpty()}:${quote.authorAndTime}:${content.hashCode()}" }
    var expanded by rememberSaveable(quoteKey) { mutableStateOf(false) }
    var isTruncated by remember(quoteKey) { mutableStateOf(false) }

    val targetPid = quote.targetPid?.takeIf { it.isNotBlank() }
    val canJump = targetPid != null && onJumpToFloor != null
    val jumpAction: () -> Unit = { if (targetPid != null) onJumpToFloor?.invoke(targetPid, quote.targetTid) }
    val sizeAnimModifier = if (reducedMotion) Modifier else Modifier.hiAnimateContentSize(HiMotion.spatialDefault(IntSize.VisibilityThreshold), Alignment.TopStart)

    val themeState = HiTheme.state
    val eInkMode = themeState.eInkMode
    val quoteBg = when {
        eInkMode -> HiEInkTokens.PaperWhite
        themeState.isNgClassic -> HiNgClassicTokens.QuoteBackground
        else -> cs.surfaceContainerLow
    }
    val linkColor = cs.contentAccentOn(quoteBg)
    val quoteBodyColor = if (eInkMode) HiEInkTokens.InkBlack else cs.onSurface.copy(alpha = 0.86f)
    val quoteBodyStyle = HiTheme.typography.postBody
    val darkTheme = themeState.darkTheme
    val builtSpans = remember(quote.spans, quoteBodyStyle.fontSize, quoteBg, quoteBodyColor, linkColor, cs.onSurfaceVariant, darkTheme, resolvedLinkHandler, eInkMode) {
        if (quote.spans.isEmpty()) null
        else buildPostTextBlock(quote.spans, quoteBodyStyle.fontSize, quoteBg, quoteBodyColor, linkColor, cs.onSurfaceVariant, darkTheme, resolvedLinkHandler, eInkMode)
    }
    val annotatedContent = builtSpans?.annotatedString
        ?: remember(content, linkColor, resolvedLinkHandler) { buildQuoteContentAnnotatedString(content, linkColor, resolvedLinkHandler) }
    val inlineContent = builtSpans?.let { remember(it.inlineSpecs, quoteBodyStyle.fontSize) { buildInlineTextContentMap(it.inlineSpecs, quoteBodyStyle.fontSize) } } ?: emptyMap()
    val hasEnlargedSpan = remember(quote.spans) {
        quote.spans.any {
            (it is InlineSpan.Plain && it.format.relativeSize > 1.01f) ||
                (it is InlineSpan.Link && it.format.relativeSize > 1.01f)
        }
    }
    val effectiveQuoteStyle = if (hasEnlargedSpan) quoteBodyStyle.copy(lineHeight = TextUnit.Unspecified) else quoteBodyStyle
    val highlightKeywords = LocalSearchHighlightKeywords.current
    val highlightedContent = if (highlightKeywords.isEmpty()) annotatedContent else {
        val highlight = rememberSearchHighlightStyle(cs, eInkMode, quoteBg)
        remember(annotatedContent, highlightKeywords, highlight) { applySearchHighlight(annotatedContent, highlightKeywords, highlight) }
    }
    val quoteBorder = if (eInkMode) BorderStroke(1.dp, HiEInkTokens.WireframeBorder) else null
    val accentBarColor = if (eInkMode) HiEInkTokens.InkBlack else cs.primary.copy(alpha = 0.55f)
    val formattedHeader = remember(quote.authorAndTime) {
        quote.authorAndTime.replace(" 发表于 ", " · ").trim()
    }

    Surface(
        modifier = modifier.fillMaxWidth().then(sizeAnimModifier),
        shape = HiShapeTokens.Medium,
        color = quoteBg,
        border = quoteBorder,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .padding(start = 10.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(2.dp))
                    .background(accentBarColor),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (formattedHeader.isNotBlank() || canJump) {
                    val headerJumpMod = if (canJump) {
                        Modifier.clickable(
                            role = Role.Button,
                            onClickLabel = stringResource(R.string.thread_detail_quote_jump),
                            onClick = jumpAction,
                        ).heightIn(min = 32.dp)
                    } else {
                        Modifier
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().then(headerJumpMod),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = formattedHeader,
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (canJump) {
                            Text(
                                text = stringResource(R.string.thread_detail_quote_jump_label),
                                style = MaterialTheme.typography.labelMedium,
                                color = linkColor,
                            )
                            Icon(
                                imageVector = QuoteJumpArrowVectorIcon,
                                contentDescription = null,
                                tint = linkColor,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                    }
                }
                if (content.isNotEmpty() || quote.spans.isNotEmpty()) {
                    Text(
                        text = highlightedContent,
                        inlineContent = inlineContent,
                        style = effectiveQuoteStyle,
                        color = quoteBodyColor,
                        maxLines = if (expanded) Int.MAX_VALUE else QUOTE_COLLAPSED_MAX_LINES,
                        overflow = TextOverflow.Ellipsis,
                        onTextLayout = { if (!expanded) isTruncated = it.hasVisualOverflow },
                    )
                }
                if (isTruncated || expanded) {
                    Text(
                        text = stringResource(if (expanded) R.string.thread_detail_quote_collapse else R.string.thread_detail_quote_expand),
                        style = MaterialTheme.typography.labelMedium,
                        color = linkColor,
                        modifier = Modifier.align(Alignment.End)
                            .clickable(role = Role.Button) { expanded = !expanded }
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

private val QuoteJumpArrowVectorIcon: ImageVector by lazy {
    ImageVector.Builder("QuoteBlock.JumpArrow", 24.dp, 24.dp, 24f, 24f).apply {
        path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(7f, 17f); lineTo(17f, 7f)
            moveTo(9f, 7f); horizontalLineTo(17f); verticalLineTo(15f)
        }
    }.build()
}
