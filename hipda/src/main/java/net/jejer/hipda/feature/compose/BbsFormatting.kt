package net.jejer.hipda.feature.compose

import net.jejer.hipda.feature.common.SafeLinkPolicy
import net.jejer.hipda.parser.threaddetail.ContentBlock
import net.jejer.hipda.parser.threaddetail.InlineSpan
import net.jejer.hipda.parser.threaddetail.TextFormat

internal data class BbsRange(
    val tag: String, val parameter: String?, val start: Int, val contentStart: Int, val contentEnd: Int, val end: Int,
)

private val tagToken = Regex("""\[(/?)(b|i|u|s|url|color|size|quote|code|hide|img)(?:=([^\]\r\n]+))?]""", RegexOption.IGNORE_CASE)

/** 只识别完整配对，代码块原样处理。编辑光标与本地预览共享范围计算。 */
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
        } else if (top == name && token.groups[3] == null) {
            val open = stack.removeLast()
            ranges += BbsRange(name, open.groups[3]?.value, open.range.first, open.range.last + 1, token.range.first, token.range.last + 1)
        } else stack.clear()
    }
    return ranges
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
                spans += InlineSpan.Plain(text.substring(pos, end), style)
                pos = end
                continue
            }
            val inner = text.substring(pair.contentStart, pair.contentEnd)
            when (pair.tag) {
                "code" -> { flush(); blocks += ContentBlock.Code(inner) }
                "quote" -> { flush(); blocks += ContentBlock.Quote("", "", inner, null, null) }
                "img" -> {
                    val url = SafeLinkPolicy.sanitizeHttpUrl(inner)
                    if (url != null) { flush(); blocks += ContentBlock.Image(url, null, 0L) }
                    else spans += InlineSpan.Plain(inner)
                }
                "url" -> spans += InlineSpan.Link(inner, pair.parameter ?: inner)
                else -> {
                    if (pair.tag == "hide") spans += InlineSpan.Plain("【回复可见】", style)
                    val nested = when (pair.tag) {
                        "b" -> style.copy(bold = true)
                        "i" -> style.copy(italic = true)
                        "u" -> style.copy(underline = true)
                        "s" -> style.copy(strikethrough = true)
                        "color" -> style.copy(rawColor = pair.parameter)
                        "size" -> style.copy(
                            smallFont = pair.parameter == "1" || pair.parameter == "2",
                            relativeSize = when (pair.parameter) { "4" -> 1.15f; "5" -> 1.35f; else -> 1f },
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
