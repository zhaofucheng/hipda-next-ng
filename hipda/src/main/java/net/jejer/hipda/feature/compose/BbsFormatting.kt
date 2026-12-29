package net.jejer.hipda.feature.compose

import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.sp
import net.jejer.hipda.emoji.EmojiMap
import net.jejer.hipda.feature.common.SafeLinkPolicy
import net.jejer.hipda.feature.threaddetail.body.TextColorContrastAdjuster
import net.jejer.hipda.parser.threaddetail.ContentBlock
import net.jejer.hipda.parser.threaddetail.InlineSpan
import net.jejer.hipda.parser.threaddetail.TextFormat
import net.jejer.hipda.ui.designsystem.HiEInkTokens

internal data class BbsRange(
    val tag: String, val parameter: String?, val start: Int, val contentStart: Int, val contentEnd: Int, val end: Int,
)

private val tagToken = Regex("""\[(/?)(b|i|u|s|url|color|size|quote|code|hide|img)(?:=([^\]\r\n]+))?]""", RegexOption.IGNORE_CASE)

private val forumEmojiRegex: Regex by lazy {
    val codes = EmojiMap.groups.flatMap { it.codes }.sortedByDescending { it.length }
    Regex(codes.joinToString("|") { Regex.escape(it) })
}

/** 单一字号比例源，供实时编辑器与本地预览共同使用。 */
internal fun bbsRelativeFontScale(parameter: String?): Float = when (parameter?.trim()) {
    "1" -> 0.78f
    "2" -> 0.86f
    "4" -> 1.22f
    "5" -> 1.48f
    "6" -> 1.75f
    "7" -> 2.0f
    else -> 1f
}

/** 只识别完整配对，代码块原样处理。未闭合的内部孤立标签不会清除外层合法配对。 */
internal fun bbsRanges(text: String): List<BbsRange> {
    val stack = ArrayDeque<MatchResult>()
    val ranges = mutableListOf<BbsRange>()
    for (token in tagToken.findAll(text)) {
        val name = token.groupValues[2].lowercase()
        val closing = token.groupValues[1].isNotEmpty()
        val top = stack.lastOrNull()?.groupValues?.get(2)?.lowercase()
        if (top == "code" && !(closing && name == "code")) continue
        if (!closing) {
            stack.addLast(token)
        } else if (token.groups[3] == null) {
            val matchIdx = stack.indexOfLast { it.groupValues[2].lowercase() == name }
            if (matchIdx >= 0) {
                while (stack.size > matchIdx + 1) stack.removeLast()
                val open = stack.removeLast()
                ranges += BbsRange(name, open.groups[3]?.value, open.range.first, open.range.last + 1, token.range.first, token.range.last + 1)
            }
        }
    }
    return ranges
}

@Composable
internal fun rememberBbsOutputTransformation(
    baseFontSizeSp: Float,
    backgroundColor: Color,
    defaultTextColor: Color,
    linkColor: Color,
    mutedTagColor: Color,
    codeBgColor: Color,
    quoteBgColor: Color,
    hideBgColor: Color,
    eInkMode: Boolean,
): OutputTransformation = remember(
    baseFontSizeSp,
    backgroundColor,
    defaultTextColor,
    linkColor,
    mutedTagColor,
    codeBgColor,
    quoteBgColor,
    hideBgColor,
    eInkMode,
) {
    val tagStyle = SpanStyle(
        color = if (eInkMode) HiEInkTokens.InkSecondary else mutedTagColor,
        fontSize = (baseFontSizeSp * if (eInkMode) 0.70f else 0.68f).sp,
        fontFamily = FontFamily.Monospace,
    )
    val boldStyle = SpanStyle(fontWeight = FontWeight.Bold)
    val italicStyle = SpanStyle(fontStyle = FontStyle.Italic)
    val underlineStyle = SpanStyle(textDecoration = TextDecoration.Underline)
    val strikeStyle = SpanStyle(textDecoration = TextDecoration.LineThrough)
    val bothDecoStyle = SpanStyle(textDecoration = TextDecoration.combine(listOf(TextDecoration.Underline, TextDecoration.LineThrough)))
    val linkStyle = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)
    val codeStyle = SpanStyle(fontFamily = FontFamily.Monospace, background = codeBgColor)
    val quoteStyle = SpanStyle(color = mutedTagColor.copy(alpha = 0.85f), fontStyle = FontStyle.Italic, background = quoteBgColor)
    val hideStyle = SpanStyle(background = hideBgColor)

    OutputTransformation {
        val text = asCharSequence().toString()
        if ('[' !in text) return@OutputTransformation
        val len = length
        val ranges = bbsRanges(text)
        if (ranges.isEmpty()) return@OutputTransformation

        fun safeStyle(style: SpanStyle, start: Int, end: Int) {
            val s = start.coerceIn(0, len)
            val e = end.coerceIn(0, len)
            if (s < e) addStyle(style, s, e)
        }

        val underlineRanges = ArrayList<IntRange>()
        val strikeRanges = ArrayList<IntRange>()
        val orderedRanges = ranges.sortedBy { it.start }

        for (range in orderedRanges) {
            if (range.contentStart >= range.contentEnd) continue
            when (range.tag) {
                "b" -> safeStyle(boldStyle, range.contentStart, range.contentEnd)
                "i" -> safeStyle(italicStyle, range.contentStart, range.contentEnd)
                "u" -> underlineRanges += range.contentStart until range.contentEnd
                "s" -> strikeRanges += range.contentStart until range.contentEnd
                "color" -> {
                    val color = if (eInkMode) {
                        defaultTextColor
                    } else {
                        TextColorContrastAdjuster.resolveCssTextColor(range.parameter, backgroundColor, defaultTextColor)
                    }
                    safeStyle(SpanStyle(color = color), range.contentStart, range.contentEnd)
                }
                "size" -> {
                    val scale = bbsRelativeFontScale(range.parameter)
                    if (scale != 1f) {
                        safeStyle(SpanStyle(fontSize = (baseFontSizeSp * scale).sp), range.contentStart, range.contentEnd)
                    }
                }
                "url" -> safeStyle(linkStyle, range.contentStart, range.contentEnd)
                "code" -> safeStyle(codeStyle, range.contentStart, range.contentEnd)
                "quote" -> safeStyle(quoteStyle, range.contentStart, range.contentEnd)
                "hide" -> safeStyle(hideStyle, range.contentStart, range.contentEnd)
            }
        }

        // Apply muted delimiter styling last so outer [size]/[color] cannot enlarge or tint inner tag markers.
        for (range in orderedRanges) {
            safeStyle(tagStyle, range.start, range.contentStart)
            safeStyle(tagStyle, range.contentEnd, range.end)
        }

        if (underlineRanges.isNotEmpty() || strikeRanges.isNotEmpty()) {
            val points = sortedSetOf<Int>()
            underlineRanges.forEach { points += it.first; points += it.last + 1 }
            strikeRanges.forEach { points += it.first; points += it.last + 1 }
            val list = points.toList()
            for (i in 0 until list.lastIndex) {
                val segStart = list[i]
                val segEnd = list[i + 1]
                if (segStart >= segEnd) continue
                val hasU = underlineRanges.any { segStart >= it.first && segEnd <= it.last + 1 }
                val hasS = strikeRanges.any { segStart >= it.first && segEnd <= it.last + 1 }
                when {
                    hasU && hasS -> safeStyle(bothDecoStyle, segStart, segEnd)
                    hasU -> safeStyle(underlineStyle, segStart, segEnd)
                    hasS -> safeStyle(strikeStyle, segStart, segEnd)
                }
            }
        }
    }
}

private val picture = Regex("""https?://[^\s\[\]]+\.(?:jpe?g|gif|png|webp)(?:\?[^\s\[\]]*)?""", RegexOption.IGNORE_CASE)
private val markdownLink = Regex("""\[([^\]\n]+)]\((https?://[^\s()\[\]]+)\)""")
private val markdownBold = Regex("""\*\*([^*\n]+)\*\*""")

internal data class PasteChange(val id: String, val expected: String, val start: Int, val end: Int, val replacement: String) {
    fun apply(body: EditorBodyDocument): EditorBodyDocument {
        if (body.activeTextBlockId != id || body.activeText().text != expected) return body
        val caret = start + replacement.length
        return body.updateTextBlock(id, expected.replaceRange(start, end, replacement), caret, caret)
    }
}

internal fun suggestPaste(block: EditorBodyBlock.Text, next: String, caret: Int): PasteChange? {
    if (next.length - block.text.length < 4 || caret !in 1..next.length) return null
    val start = block.text.commonPrefixWith(next).length
    if (start >= caret) return null
    val added = next.substring(start, caret)
    val converted = if (picture.matches(added) && SafeLinkPolicy.sanitizeHttpUrl(added) != null) "[img]$added[/img]" else {
        markdownBold.replace(markdownLink.replace(added) {
            val url = SafeLinkPolicy.sanitizeHttpUrl(it.groupValues[2])
            if (url == null) it.value else "[url=$url]${it.groupValues[1]}[/url]"
        }) { "[b]${it.groupValues[1]}[/b]" }
    }
    return if (converted == added) null else PasteChange(block.id, next, start, caret, converted)
}

private fun appendPlainWithEmojis(raw: String, style: TextFormat, out: MutableList<InlineSpan>) {
    var cursor = 0
    for (match in forumEmojiRegex.findAll(raw)) {
        if (match.range.first > cursor) {
            out += InlineSpan.Plain(raw.substring(cursor, match.range.first), style)
        }
        val imageSrc = EmojiMap.imageSrcForCode(match.value)
        if (imageSrc != null) {
            out += InlineSpan.Emoji(normalizedKey = imageSrc, rawSrc = match.value)
        } else {
            out += InlineSpan.Plain(match.value, style)
        }
        cursor = match.range.last + 1
    }
    if (cursor < raw.length) {
        out += InlineSpan.Plain(raw.substring(cursor), style)
    }
}

internal fun previewBlocks(text: String): List<ContentBlock> {
    val pairs = bbsRanges(text).associateBy { it.start }
    val blocks = mutableListOf<ContentBlock>()
    val spans = mutableListOf<InlineSpan>()
    fun flush() {
        if (spans.isNotEmpty()) blocks += ContentBlock.Text(spans.toList())
        spans.clear()
    }
    fun visit(from: Int, to: Int, style: TextFormat, depth: Int) {
        var pos = from
        while (pos < to) {
            val pair = pairs[pos]
            if (pair == null || depth >= 32 || pair.end > to) {
                var end = pos + 1
                while (end < to && text[end] != '[') end++
                appendPlainWithEmojis(text.substring(pos, end), style, spans)
                pos = end
                continue
            }
            val inner = text.substring(pair.contentStart, pair.contentEnd)
            when (pair.tag) {
                "code" -> { flush(); blocks += ContentBlock.Code(inner) }
                "quote" -> {
                    flush()
                    val quoteSpans = mutableListOf<InlineSpan>()
                    val innerBlocks = previewBlocks(inner)
                    innerBlocks.forEachIndexed { idx, innerBlock ->
                        if (idx > 0 && quoteSpans.isNotEmpty() && quoteSpans.last() != InlineSpan.LineBreak) {
                            quoteSpans += InlineSpan.LineBreak
                        }
                        when (innerBlock) {
                            is ContentBlock.Text -> quoteSpans += innerBlock.spans
                            is ContentBlock.Code -> quoteSpans += InlineSpan.Plain(innerBlock.text)
                            is ContentBlock.Quote -> quoteSpans += innerBlock.spans.ifEmpty {
                                listOf(InlineSpan.Plain(innerBlock.contentText))
                            }
                            is ContentBlock.Notice -> quoteSpans += InlineSpan.Plain(innerBlock.message)
                            is ContentBlock.Image -> quoteSpans += InlineSpan.Plain("[图片]")
                            is ContentBlock.Attachment -> quoteSpans += InlineSpan.Plain(innerBlock.title)
                            is ContentBlock.GoToFloor -> quoteSpans += InlineSpan.Plain(innerBlock.label)
                        }
                    }
                    val plainText = buildString {
                        quoteSpans.forEach { sp ->
                            when (sp) {
                                is InlineSpan.Plain -> append(sp.text)
                                is InlineSpan.Link -> append(sp.label)
                                is InlineSpan.Email -> append(sp.email)
                                is InlineSpan.Emoji -> append(sp.rawSrc)
                                is InlineSpan.SmallImage -> append(sp.rawSrc)
                                InlineSpan.LineBreak -> append('\n')
                            }
                        }
                    }
                    blocks += ContentBlock.Quote("", "", plainText, null, null, spans = quoteSpans.toList())
                }
                "hide" -> {
                    flush()
                    blocks += ContentBlock.Notice("回复可见")
                    visit(pair.contentStart, pair.contentEnd, style, depth + 1)
                    flush()
                }
                "img" -> {
                    val url = SafeLinkPolicy.sanitizeHttpUrl(inner)
                    if (url != null) { flush(); blocks += ContentBlock.Image(url, null, 0L) }
                    else appendPlainWithEmojis(inner, style, spans)
                }
                "url" -> {
                    val target = pair.parameter ?: inner
                    spans += InlineSpan.Link(inner.ifBlank { target }, target, isSmallFont = style.smallFont, format = style)
                }
                else -> {
                    val nested = when (pair.tag) {
                        "b" -> style.copy(bold = true)
                        "i" -> style.copy(italic = true)
                        "u" -> style.copy(underline = true)
                        "s" -> style.copy(strikethrough = true)
                        "color" -> style.copy(rawColor = pair.parameter)
                        "size" -> style.copy(
                            smallFont = pair.parameter == "1" || pair.parameter == "2",
                            relativeSize = bbsRelativeFontScale(pair.parameter),
                        )
                        else -> style
                    }
                    visit(pair.contentStart, pair.contentEnd, nested, depth + 1)
                }
            }
            pos = pair.end
        }
    }
    visit(0, text.length, TextFormat.PLAIN, 0)
    flush()
    return blocks
}
