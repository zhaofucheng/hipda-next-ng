package net.jejer.hipda.feature.compose

import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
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

private val tagToken = Regex("""\[(/?)(b|i|u|s|url|color|size|quote|code|hide|img|indent|align|font|p|list|attach)(?:=([^\]\r\n]+))?]""", RegexOption.IGNORE_CASE)

// 论坛可视化编辑器写入的段落与字号。字体参数可能包含转义实体，绝不对正文重复解码。
private val webSize = Regex("""([0-9]{1,3}(?:\.[0-9]+)?)(px|pt)""", RegexOption.IGNORE_CASE)
private val webLayoutTags = setOf("p", "indent", "align", "font", "list")
private const val FORMAT_SLOT_COUNT = 5

private fun webSizeScale(parameter: String): Float? {
    val size = webSize.matchEntire(parameter) ?: return null
    val points = size.groupValues[2].equals("pt", ignoreCase = true)
    val value = size.groupValues[1].toFloatOrNull()?.takeIf { it > 0 } ?: return null
    return (value / if (points) 12f else 16f).coerceIn(0.78f, 2f)
}

private val forumEmojiRegex: Regex by lazy {
    val codes = EmojiMap.codesByLengthDesc
    Regex(codes.joinToString("|") { Regex.escape(it) })
}

/** 编辑器内支持的 5 类所见即所得样式（规范嵌套顺序：quote → size → color → b → url）。 */
@Immutable
sealed interface RichFormatKind {
    val slotOrder: Int

    data object Quote : RichFormatKind {
        override val slotOrder: Int = 0
    }

    data class Size(val level: Int, val parameter: String = level.toString()) : RichFormatKind {
        override val slotOrder: Int = 1
    }

    data class Color(val hex: String) : RichFormatKind {
        override val slotOrder: Int = 2
    }

    data object Bold : RichFormatKind {
        override val slotOrder: Int = 3
    }

    data class Link(val url: String, val originalTag: String? = null) : RichFormatKind {
        override val slotOrder: Int = 4
    }
}

@Immutable
data class RichFormatSpan(
    val start: Int,
    val end: Int,
    val kind: RichFormatKind,
)

@Immutable
data class RichTypingStyle(
    val bold: Boolean = false,
    val color: String? = null,
    val size: Int? = null,
    val quote: Boolean = false,
) {
    val isEmpty: Boolean get() = !bold && color == null && size == null && !quote

    fun toActiveParams(): Map<String, String?> = buildMap {
        val fontSize = this@RichTypingStyle.size
        if (quote) put("quote", null)
        fontSize?.let { put("size", it.toString()) }
        color?.let { put("color", it) }
        if (bold) put("b", null)
    }

    fun toKinds(): List<RichFormatKind> = buildList {
        val fontSize = this@RichTypingStyle.size
        if (quote) add(RichFormatKind.Quote)
        fontSize?.takeIf { it in 1..7 && it != 3 }?.let { add(RichFormatKind.Size(it)) }
        color?.takeIf { it.isNotBlank() }?.let { add(RichFormatKind.Color(it)) }
        if (bold) add(RichFormatKind.Bold)
    }
}

@Immutable
internal data class RichTextParseResult(
    val text: String,
    val spans: List<RichFormatSpan>,
    val selectionStart: Int,
    val selectionEnd: Int,
    val sourceMarks: List<SourceMark>? = null,
)

@Immutable
internal data class RichTextEditResult(
    val text: String,
    val spans: List<RichFormatSpan>,
    val selectionStart: Int,
    val selectionEnd: Int,
    val typingStyle: RichTypingStyle?,
    val change: TextChange? = null,
)

/** 单一字号比例源，供实时编辑器与本地预览共同使用。 */
internal fun bbsRelativeFontScale(parameter: String?): Float = when (parameter?.trim()) {
    "1" -> 0.78f
    "2" -> 0.86f
    "4" -> 1.22f
    "5" -> 1.48f
    "6" -> 1.75f
    "7" -> 2.0f
    else -> parameter?.trim()?.let(::webSizeScale) ?: 1f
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
    // 截断的网页源码可能只缺最外层 [/indent]，仅在包含实际段落时识别。
    val indent = stack.firstOrNull()
    if (indent != null && indent.groupValues[2].equals("indent", ignoreCase = true) &&
        ranges.any { it.tag == "p" && it.start > indent.range.last }
    ) {
        ranges += BbsRange("indent", null, indent.range.first, indent.range.last + 1, text.length, text.length)
    }
    return ranges
}

private fun sameRichKind(a: RichFormatKind, b: RichFormatKind): Boolean = when {
    a is RichFormatKind.Color && b is RichFormatKind.Color -> a.hex.equals(b.hex, ignoreCase = true)
    else -> a == b
}

internal fun normalizeRichSpans(textLength: Int, spans: List<RichFormatSpan>): List<RichFormatSpan> {
    if (textLength <= 0 || spans.isEmpty()) return emptyList()
    val bySlot = Array(FORMAT_SLOT_COUNT) { mutableListOf<RichFormatSpan>() }
    for (raw in spans) {
        val s = raw.start.coerceIn(0, textLength)
        val e = raw.end.coerceIn(0, textLength)
        if (s < e) {
            bySlot[raw.kind.slotOrder] += RichFormatSpan(s, e, raw.kind)
        }
    }
    val out = ArrayList<RichFormatSpan>(spans.size)
    for (slot in bySlot) {
        if (slot.isEmpty()) continue
        // 已排序的不相交区间和网页中同区间的内外字号都可直接追加或覆盖。
        val resolved = ArrayList<RichFormatSpan>(slot.size)
        var maxEnd = 0
        for (incoming in slot) {
            val last = resolved.lastOrNull()
            if (incoming.start >= maxEnd) {
                resolved += incoming
                maxEnd = incoming.end
                continue
            }
            if (last != null && last.start == incoming.start && last.end == incoming.end) {
                resolved[resolved.lastIndex] = incoming
                continue
            }
            maxEnd = maxOf(maxEnd, incoming.end)
            val nextResolved = ArrayList<RichFormatSpan>(resolved.size + 1)
            for (existing in resolved) {
                if (existing.end <= incoming.start || existing.start >= incoming.end) {
                    nextResolved += existing
                } else {
                    if (existing.start < incoming.start) nextResolved += existing.copy(end = incoming.start)
                    if (existing.end > incoming.end) nextResolved += existing.copy(start = incoming.end)
                }
            }
            nextResolved += incoming
            resolved.clear()
            resolved.addAll(nextResolved)
        }
        resolved.sortWith(compareBy<RichFormatSpan> { it.start }.thenBy { it.end })
        var prev: RichFormatSpan? = null
        for (cur in resolved) {
            val p = prev
            if (p != null && sameRichKind(p.kind, cur.kind) && p.end >= cur.start) {
                prev = p.copy(end = maxOf(p.end, cur.end))
            } else {
                if (p != null) out += p
                prev = cur
            }
        }
        if (prev != null) out += prev
    }
    return out
}

internal fun shiftAndSliceRichSpans(spans: List<RichFormatSpan>, from: Int, to: Int): List<RichFormatSpan> {
    if (spans.isEmpty() || from >= to) return emptyList()
    val sliced = ArrayList<RichFormatSpan>(spans.size)
    for (span in spans) {
        val s = maxOf(span.start, from)
        val e = minOf(span.end, to)
        if (s < e) sliced += RichFormatSpan(s - from, e - from, span.kind)
    }
    return normalizeRichSpans(to - from, sliced)
}

private fun toRichFormatKind(range: BbsRange, rawText: String): RichFormatKind? = when (range.tag) {
    "b" -> if (range.parameter == null) RichFormatKind.Bold else null
    "quote" -> if (range.parameter == null) RichFormatKind.Quote else null
    "color" -> range.parameter?.trim()?.takeIf { it.isNotEmpty() }?.let { RichFormatKind.Color(it) }
    "size" -> range.parameter?.trim()?.let { parameter ->
        parameter.toIntOrNull()?.takeIf { it in 1..7 }?.let { RichFormatKind.Size(it) }
            ?: webSizeScale(parameter)?.let { scale ->
                val nearest = (1..7).minBy { kotlin.math.abs(bbsRelativeFontScale(it.toString()) - scale) }
                RichFormatKind.Size(nearest, parameter)
            }
    }
    "url" -> {
        val target = range.parameter?.trim()?.takeIf { it.isNotEmpty() }
            ?: rawText.substring(range.contentStart, range.contentEnd).trim()
        SafeLinkPolicy.sanitizeHttpUrl(target)?.let { RichFormatKind.Link(it, rawText.substring(range.start, range.contentStart)) }
    }
    else -> null
}

/** 网页排版转换为段落和样式，代码示例及未识别的标签保持原文。 */
internal fun parseBbcodeToRichText(
    raw: String,
    rawSelectionStart: Int? = null,
    rawSelectionEnd: Int? = null,
    preserveSource: Boolean = false,
    importLayout: Boolean = false,
): RichTextParseResult {
    val rawS = (rawSelectionStart ?: raw.length).coerceIn(0, raw.length)
    val rawE = (rawSelectionEnd ?: rawS).coerceIn(0, raw.length)
    val allRanges = if ('[' in raw) bbsRanges(raw) else emptyList()
    if (allRanges.isEmpty()) return RichTextParseResult(raw, emptyList(), rawS, rawE)
    val rangeByStart = allRanges.associateBy { it.start }
    val marks = if (preserveSource || importLayout && allRanges.any {
        it.tag in webLayoutTags || it.tag == "attach" || it.tag == "size" && it.parameter?.matches(webSize) == true
    }) mutableListOf<SourceMark>() else null
    val sb = StringBuilder(raw.length)
    val spans = mutableListOf<RichFormatSpan>()
    var mappedS: Int? = null
    var mappedE: Int? = null

    fun recordSelectionAt(rawIndex: Int, plainIndex: Int) {
        if (mappedS == null && rawIndex >= rawS) mappedS = plainIndex
        if (mappedE == null && rawIndex >= rawE) mappedE = plainIndex
    }

    fun emitLiteral(from: Int, to: Int) {
        if (from >= to) return
        val basePlain = sb.length
        if (mappedS == null && rawS in from until to) mappedS = basePlain + (rawS - from)
        if (mappedE == null && rawE in from until to) mappedE = basePlain + (rawE - from)
        sb.append(raw, from, to)
    }

    fun display(start: Int, end: Int, label: String) {
        marks?.add(SourceMark(sb.length, start, end, width = label.length))
        sb.append(label)
    }

    fun visit(from: Int, to: Int, depth: Int = 0, inList: Boolean = false) {
        if (depth >= 64) {
            emitLiteral(from, to)
            return
        }
        var pos = from
        while (pos < to) {
            recordSelectionAt(pos, sb.length)
            if (inList && raw.startsWith("[*]", pos)) {
                display(pos, pos + 3, if (sb.isEmpty() || sb.last() == '\n') "• " else "\n• ")
                pos += 3
                continue
            }
            val pair = rangeByStart[pos]
            if (pair == null || pair.end > to) {
                var next = pos + 1
                while (next < to && raw[next] != '[') next++
                emitLiteral(pos, next)
                pos = next
                continue
            }
            if (marks != null && pair.tag == "attach" && pair.contentEnd > pair.contentStart &&
                (pair.contentStart until pair.contentEnd).all { raw[it] in '0'..'9' }
            ) {
                display(pair.start, pair.end, "〔附件 ${raw.substring(pair.contentStart, pair.contentEnd)}〕")
                pos = pair.end
                continue
            }
            val kind = toRichFormatKind(pair, raw)
            val layout = pair.tag in webLayoutTags && (marks != null || pair.tag != "list")
            if (kind != null || layout) {
                if (pair.tag == "p" && sb.isNotEmpty() && sb.last() != '\n' && raw.getOrNull(pair.contentStart) != '\n') {
                    display(pair.start, pair.start, "\n")
                }
                marks?.add(SourceMark(sb.length, pair.start, pair.contentStart, kind))
                val plainStart = sb.length
                if (mappedS == null && rawS in pair.start until pair.contentStart) mappedS = plainStart
                if (mappedE == null && rawE in pair.start until pair.contentStart) mappedE = plainStart
                val spanIndex = spans.size
                if (kind != null) spans += RichFormatSpan(plainStart, plainStart, kind)
                visit(pair.contentStart, pair.contentEnd, depth + 1, inList || pair.tag == "list")
                marks?.add(SourceMark(sb.length, pair.contentEnd, pair.end, kind, pair.start))
                val plainEnd = sb.length
                if (mappedS == null && rawS in pair.contentEnd until pair.end) mappedS = plainEnd
                if (mappedE == null && rawE in pair.contentEnd until pair.end) mappedE = plainEnd
                // 先登记外层，再填终点，使嵌套 size/color 的内层覆盖外层。
                if (kind != null) spans[spanIndex] = RichFormatSpan(plainStart, plainEnd, kind)
                if (pair.tag == "p" && sb.isNotEmpty() && sb.last() != '\n' &&
                    pair.end < to && raw[pair.end] != '\n' && raw[pair.end] != '\r'
                ) display(pair.end, pair.end, "\n")
            } else {
                if (pair.tag == "code") emitLiteral(pair.start, pair.end)
                else {
                    emitLiteral(pair.start, pair.contentStart)
                    visit(pair.contentStart, pair.contentEnd, depth + 1, inList)
                    emitLiteral(pair.contentEnd, pair.end)
                }
            }
            pos = pair.end
        }
        recordSelectionAt(to, sb.length)
    }

    visit(0, raw.length)
    val plain = sb.toString()
    val finalS = (mappedS ?: plain.length).coerceIn(0, plain.length)
    val finalE = (mappedE ?: finalS).coerceIn(0, plain.length)
    return RichTextParseResult(plain, normalizeRichSpans(plain.length, spans), finalS, finalE, marks)
}

private fun openingTag(kind: RichFormatKind): String = when (kind) {
    RichFormatKind.Quote -> "[quote]"
    is RichFormatKind.Size -> "[size=${kind.parameter}]"
    is RichFormatKind.Color -> "[color=${kind.hex}]"
    RichFormatKind.Bold -> "[b]"
    is RichFormatKind.Link -> kind.originalTag ?: "[url=${kind.url}]"
}

private fun closingTag(kind: RichFormatKind): String = when (kind) {
    RichFormatKind.Quote -> "[/quote]"
    is RichFormatKind.Size -> "[/size]"
    is RichFormatKind.Color -> "[/color]"
    RichFormatKind.Bold -> "[/b]"
    is RichFormatKind.Link -> "[/url]"
}

/** 将纯可见文本与样式区间序列化为规范嵌套的 Discuz! BBCode。 */
internal fun serializeRichTextToBbcode(text: String, spans: List<RichFormatSpan>): String =
    serializeRichTextToBbcodeWithSelection(text, spans, text.length, text.length).first

internal fun serializeRichTextToBbcodeWithSelection(
    text: String,
    spans: List<RichFormatSpan>,
    selectionStart: Int,
    selectionEnd: Int,
): Triple<String, Int, Int> {
    val cleanSelS = selectionStart.coerceIn(0, text.length)
    val cleanSelE = selectionEnd.coerceIn(0, text.length)
    val normalized = normalizeRichSpans(text.length, spans)
    if (normalized.isEmpty()) return Triple(text, cleanSelS, cleanSelE)

    val boundaries = sortedSetOf(0, text.length)
    normalized.forEach {
        boundaries += it.start
        boundaries += it.end
    }
    val points = boundaries.toList()
    val sb = StringBuilder(text.length + normalized.size * 12)
    val openStack = mutableListOf<RichFormatKind>()
    // 同一槽的区间已互斥。按起点推进一次，避免每个段落反复扫描整帖样式。
    val ordered = normalized.sortedBy { it.start }
    val active = arrayOfNulls<RichFormatSpan>(FORMAT_SLOT_COUNT)
    val desired = ArrayList<RichFormatKind>(FORMAT_SLOT_COUNT)
    var next = 0
    var outS: Int? = null
    var outE: Int? = null

    for (i in 0 until points.lastIndex) {
        val segStart = points[i]
        val segEnd = points[i + 1]
        if (segStart >= segEnd) continue
        while (next < ordered.size && ordered[next].start <= segStart) {
            val span = ordered[next++]
            active[span.kind.slotOrder] = span
        }
        desired.clear()
        for (span in active) if (span != null && span.end >= segEnd) desired += span.kind
        var common = 0
        while (common < openStack.size && common < desired.size && sameRichKind(openStack[common], desired[common])) {
            common++
        }
        for (j in openStack.lastIndex downTo common) {
            sb.append(closingTag(openStack.removeAt(j)))
        }
        for (j in common until desired.size) {
            val k = desired[j]
            sb.append(openingTag(k))
            openStack += k
        }
        val baseOut = sb.length
        if (outS == null && cleanSelS in segStart until segEnd) outS = baseOut + (cleanSelS - segStart)
        if (outE == null && cleanSelE in segStart until segEnd) outE = baseOut + (cleanSelE - segStart)
        sb.append(text, segStart, segEnd)
    }
    for (j in openStack.lastIndex downTo 0) {
        sb.append(closingTag(openStack[j]))
    }
    val result = sb.toString()
    return Triple(
        result,
        (outS ?: result.length).coerceIn(0, result.length),
        (outE ?: result.length).coerceIn(0, result.length),
    )
}

private fun spansCoveringRange(spans: List<RichFormatSpan>, start: Int, end: Int): List<RichFormatSpan> {
    if (start >= end) return emptyList()
    val result = mutableListOf<RichFormatSpan>()
    for (slot in 0 until FORMAT_SLOT_COUNT) {
        val inSlot = spans.filter { it.kind.slotOrder == slot && it.end > start && it.start < end }
            .sortedBy { it.start }
        if (inSlot.isEmpty()) continue
        var coveredUntil = start
        val firstKind = inSlot.first().kind
        var uniform = true
        for (s in inSlot) {
            if (s.start > coveredUntil || !sameRichKind(s.kind, firstKind)) {
                uniform = false
                break
            }
            coveredUntil = maxOf(coveredUntil, s.end)
        }
        if (uniform && coveredUntil >= end) {
            result += RichFormatSpan(start, end, firstKind)
        }
    }
    return result
}

private fun styleStrictlyEnclosing(spans: List<RichFormatSpan>, cursor: Int): RichTypingStyle {
    var bold = false
    var quote = false
    var color: String? = null
    var size: Int? = null
    for (s in spans) {
        if (s.start < cursor && cursor < s.end) {
            when (val k = s.kind) {
                RichFormatKind.Bold -> bold = true
                RichFormatKind.Quote -> quote = true
                is RichFormatKind.Color -> color = k.hex
                is RichFormatKind.Size -> size = k.level
                is RichFormatKind.Link -> Unit
            }
        }
    }
    return RichTypingStyle(bold = bold, color = color, size = size, quote = quote)
}

internal fun activeRichTagParams(
    spans: List<RichFormatSpan>,
    selectionStart: Int,
    selectionEnd: Int,
    typingStyle: RichTypingStyle?,
): Map<String, String?> {
    val start = minOf(selectionStart, selectionEnd)
    val end = maxOf(selectionStart, selectionEnd)
    if (start < end) {
        val out = LinkedHashMap<String, String?>()
        spansCoveringRange(spans, start, end).forEach { s ->
            when (val k = s.kind) {
                RichFormatKind.Quote -> out["quote"] = null
                is RichFormatKind.Size -> out["size"] = k.level.toString()
                is RichFormatKind.Color -> out["color"] = k.hex
                RichFormatKind.Bold -> out["b"] = null
                is RichFormatKind.Link -> out["url"] = k.url
            }
        }
        return out
    }
    val out = LinkedHashMap<String, String?>()
    val effectiveStyle = typingStyle ?: styleStrictlyEnclosing(spans, start)
    out.putAll(effectiveStyle.toActiveParams())
    spans.firstOrNull { it.kind is RichFormatKind.Link && it.start < start && start < it.end }?.let {
        out["url"] = (it.kind as RichFormatKind.Link).url
    }
    return out
}

internal data class TextChange(val start: Int, val oldEnd: Int, val newEnd: Int)

internal fun textChange(
    oldText: String, newText: String, oldSelStart: Int, oldSelEnd: Int, s: Int, e: Int,
): TextChange {
    // Equal neighbours make the longest common prefix ambiguous. Prefer the actual selection
    // or caret when it describes an exact replacement, otherwise fall back to the text diff.
    val oldStart = minOf(oldSelStart, oldSelEnd).coerceIn(0, oldText.length)
    val oldLimit = maxOf(oldSelStart, oldSelEnd).coerceIn(0, oldText.length)
    val selected = oldLimit > oldStart && s == e && s >= oldStart &&
        oldText.length - oldLimit == newText.length - s &&
        oldText.regionMatches(0, newText, 0, oldStart) &&
        oldText.regionMatches(oldLimit, newText, s, newText.length - s)
    val caretStart = s - (newText.length - oldText.length).coerceAtLeast(0)
    val prefixLen = when {
        selected -> oldStart
        s == e && caretStart in 0..minOf(oldText.length, newText.length) &&
            oldText.regionMatches(0, newText, 0, caretStart) &&
            oldText.regionMatches(oldText.length - (newText.length - s), newText, s, newText.length - s) -> caretStart
        else -> oldText.commonPrefixWith(newText).length
    }
    var oldEnd = oldText.length
    var newEnd = newText.length
    val suffixLimit = if (selected) oldLimit else prefixLen
    while (oldEnd > suffixLimit && newEnd > prefixLen && oldText[oldEnd - 1] == newText[newEnd - 1]) {
        oldEnd--
        newEnd--
    }
    return TextChange(prefixLen, oldEnd, newEnd)
}

/** 增量纯文本编辑：平滑调整已有样式区间，新输入文字自然继承 `explicitTypingStyle` 或光标处样式。 */
internal fun applyPlainTextEdit(
    oldText: String,
    oldSpans: List<RichFormatSpan>,
    newText: String,
    newSelStart: Int,
    newSelEnd: Int,
    explicitTypingStyle: RichTypingStyle?,
    oldSelStart: Int = 0,
    oldSelEnd: Int = oldSelStart,
): RichTextEditResult {
    val s = newSelStart.coerceIn(0, newText.length)
    val e = newSelEnd.coerceIn(0, newText.length)
    if (oldText == newText) {
        return RichTextEditResult(newText, normalizeRichSpans(newText.length, oldSpans), s, e, explicitTypingStyle)
    }
    val change = textChange(oldText, newText, oldSelStart, oldSelEnd, s, e)
    val (editStart, oldEnd, newEnd) = change
    val delta = newEnd - oldEnd
    val adjusted = ArrayList<RichFormatSpan>(oldSpans.size + 4)

    for (span in oldSpans) {
        when {
            span.end <= editStart -> adjusted += span
            span.start >= oldEnd -> adjusted += span.copy(start = span.start + delta, end = span.end + delta)
            else -> {
                val keepContinuous = (explicitTypingStyle == null || span.kind is RichFormatKind.Link) && span.start < editStart && span.end > oldEnd
                if (keepContinuous && newEnd > editStart) {
                    adjusted += span.copy(end = span.end + delta)
                } else {
                    if (span.start < editStart) adjusted += span.copy(end = editStart)
                    if (span.end > oldEnd) adjusted += span.copy(start = oldEnd + delta, end = span.end + delta)
                }
            }
        }
    }

    if (newEnd > editStart) {
        val inheritKinds = if (explicitTypingStyle != null) {
            explicitTypingStyle.toKinds()
        } else if (oldEnd > editStart) {
            spansCoveringRange(oldSpans, editStart, oldEnd).map { it.kind }
        } else {
            oldSpans.filter { it.start < editStart && editStart < it.end }.map { it.kind }
        }
        for (kind in inheritKinds) {
            adjusted += RichFormatSpan(editStart, newEnd, kind)
        }
    }

    return RichTextEditResult(
        text = newText,
        spans = normalizeRichSpans(newText.length, adjusted),
        selectionStart = s,
        selectionEnd = e,
        typingStyle = explicitTypingStyle,
        change = change,
    )
}

/** 对选区或光标应用所见即所得格式（绝不往输入框里插入原始 `[b]` 等标签）。 */
internal fun applyRichFormat(
    text: String,
    spans: List<RichFormatSpan>,
    selectionStart: Int,
    selectionEnd: Int,
    typingStyle: RichTypingStyle?,
    tag: String,
    parameter: String? = null,
    label: String? = null,
    removeOnly: Boolean = false,
): RichTextEditResult {
    val start = minOf(selectionStart, selectionEnd).coerceIn(0, text.length)
    val end = maxOf(selectionStart, selectionEnd).coerceIn(0, text.length)

    if (tag == "url" && label != null && parameter != null) {
        val safeUrl = SafeLinkPolicy.sanitizeHttpUrl(parameter)
            ?: return RichTextEditResult(text, spans, start, end, typingStyle)
        val linkText = label.ifBlank { safeUrl }
        val nextText = text.replaceRange(start, end, linkText)
        val nextSpans = replaceStyledSelection(
            spans, start, end, linkText.length, listOf(RichFormatSpan(0, linkText.length, RichFormatKind.Link(safeUrl))),
            preserveText = text.substring(start, end) == linkText,
        )
        val caret = start + linkText.length
        return RichTextEditResult(
            text = nextText,
            spans = normalizeRichSpans(nextText.length, nextSpans),
            selectionStart = caret,
            selectionEnd = caret,
            typingStyle = RichTypingStyle(),
        )
    }

    if (start < end) {
        val active = spansCoveringRange(spans, start, end)
        fun stripSlot(slot: Int): List<RichFormatSpan> = spans.flatMap { s ->
            if (s.kind.slotOrder != slot || s.end <= start || s.start >= end) {
                listOf(s)
            } else {
                buildList {
                    if (s.start < start) add(s.copy(end = start))
                    if (s.end > end) add(s.copy(start = end))
                }
            }
        }
        val nextSpans = when (tag) {
            "b" -> {
                val has = active.any { it.kind is RichFormatKind.Bold }
                if (removeOnly || has) stripSlot(RichFormatKind.Bold.slotOrder)
                else spans + RichFormatSpan(start, end, RichFormatKind.Bold)
            }
            "quote" -> {
                val has = active.any { it.kind is RichFormatKind.Quote }
                if (removeOnly || has) stripSlot(RichFormatKind.Quote.slotOrder)
                else spans + RichFormatSpan(start, end, RichFormatKind.Quote)
            }
            "color" -> {
                val hex = parameter?.trim()?.takeIf { it.isNotEmpty() }
                val current = (active.firstOrNull { it.kind is RichFormatKind.Color }?.kind as? RichFormatKind.Color)?.hex
                if (removeOnly || hex == null || current.equals(hex, ignoreCase = true)) {
                    stripSlot(RichFormatKind.Color("").slotOrder)
                } else {
                    stripSlot(RichFormatKind.Color("").slotOrder) + RichFormatSpan(start, end, RichFormatKind.Color(hex))
                }
            }
            "size" -> {
                val level = parameter?.trim()?.toIntOrNull()?.takeIf { it in 1..7 }
                val current = (active.firstOrNull { it.kind is RichFormatKind.Size }?.kind as? RichFormatKind.Size)?.level
                if (removeOnly || level == null || level == 3 || current == level) {
                    stripSlot(RichFormatKind.Size(3).slotOrder)
                } else {
                    stripSlot(RichFormatKind.Size(3).slotOrder) + RichFormatSpan(start, end, RichFormatKind.Size(level))
                }
            }
            "url" -> stripSlot(RichFormatKind.Link("").slotOrder)
            else -> spans
        }
        return RichTextEditResult(
            text = text,
            spans = normalizeRichSpans(text.length, nextSpans),
            selectionStart = start,
            selectionEnd = end,
            typingStyle = null,
        )
    }

    // Collapsed cursor: toggle typing style (or unlink when inside a link), never insert raw BBCode brackets!
    if (tag == "url") {
        val targetLink = spans.firstOrNull { it.kind is RichFormatKind.Link && it.start < start && start < it.end }
            ?: spans.firstOrNull { it.kind is RichFormatKind.Link && it.start <= start && start <= it.end }
        val nextSpans = if (targetLink != null) spans - targetLink else spans
        return RichTextEditResult(text, nextSpans, start, start, typingStyle)
    }
    val baseStyle = typingStyle ?: styleStrictlyEnclosing(spans, start)
    val nextStyle = when (tag) {
        "b" -> baseStyle.copy(bold = if (removeOnly) false else !baseStyle.bold)
        "quote" -> baseStyle.copy(quote = if (removeOnly) false else !baseStyle.quote)
        "color" -> {
            val hex = parameter?.trim()?.takeIf { it.isNotEmpty() }
            if (removeOnly || hex == null || baseStyle.color.equals(hex, ignoreCase = true)) {
                baseStyle.copy(color = null)
            } else {
                baseStyle.copy(color = hex)
            }
        }
        "size" -> {
            val level = parameter?.trim()?.toIntOrNull()?.takeIf { it in 1..7 }
            if (removeOnly || level == null || level == 3 || baseStyle.size == level) {
                baseStyle.copy(size = null)
            } else {
                baseStyle.copy(size = level)
            }
        }
        else -> baseStyle
    }
    return RichTextEditResult(text, spans, start, start, nextStyle)
}

/** 1:1 偏移所见即所得渲染：仅叠加 `SpanStyle`，永不修改文本长度，光标可自由滑到任意位置和末尾。 */
@Composable
internal fun rememberRichTextOutputTransformation(
    spans: List<RichFormatSpan>,
    baseFontSizeSp: Float,
    backgroundColor: Color,
    defaultTextColor: Color,
    linkColor: Color,
    mutedQuoteColor: Color,
    quoteBgColor: Color,
    eInkMode: Boolean,
): OutputTransformation = remember(
    spans,
    baseFontSizeSp,
    backgroundColor,
    defaultTextColor,
    linkColor,
    mutedQuoteColor,
    quoteBgColor,
    eInkMode,
) {
    val boldStyle = SpanStyle(fontWeight = FontWeight.Bold)
    val linkStyle = SpanStyle(color = if (eInkMode) HiEInkTokens.InkBlack else linkColor, textDecoration = TextDecoration.Underline)
    val quoteStyle = SpanStyle(
        color = if (eInkMode) HiEInkTokens.InkBlack else mutedQuoteColor,
        fontStyle = FontStyle.Italic,
        background = if (eInkMode) HiEInkTokens.PaperWhite else quoteBgColor,
    )
    OutputTransformation {
        if (spans.isEmpty()) return@OutputTransformation
        val len = length
        for (span in spans) {
            val s = span.start.coerceIn(0, len)
            val e = span.end.coerceIn(0, len)
            if (s >= e) continue
            when (val k = span.kind) {
                RichFormatKind.Bold -> addStyle(boldStyle, s, e)
                RichFormatKind.Quote -> addStyle(quoteStyle, s, e)
                is RichFormatKind.Color -> {
                    val color = if (eInkMode) {
                        defaultTextColor
                    } else {
                        TextColorContrastAdjuster.resolveCssTextColor(k.hex, backgroundColor, defaultTextColor)
                    }
                    addStyle(SpanStyle(color = color), s, e)
                }
                is RichFormatKind.Size -> {
                    val scale = bbsRelativeFontScale(k.parameter)
                    if (scale != 1f) {
                        addStyle(SpanStyle(fontSize = (baseFontSizeSp * scale).sp), s, e)
                    }
                }
                is RichFormatKind.Link -> addStyle(linkStyle, s, e)
            }
        }
    }
}

private val picture = Regex("""https?://[^\s\[\]]+\.(?:jpe?g|gif|png|webp)(?:\?[^\s\[\]]*)?""", RegexOption.IGNORE_CASE)
private val markdownLink = Regex("""\[([^\]\n]+)]\((https?://[^\s()\[\]]+)\)""")
private val markdownBold = Regex("""\*\*([^*\n]+)\*\*""")

private fun replaceStyledSelection(
    spans: List<RichFormatSpan>,
    start: Int,
    end: Int,
    length: Int,
    inserted: List<RichFormatSpan>,
    preserveText: Boolean = false,
): List<RichFormatSpan> = buildList {
    val delta = length - (end - start)
    for (span in spans) {
        when {
            span.end <= start || preserveText && span.kind !is RichFormatKind.Link -> add(span)
            span.start >= end -> add(span.copy(start = span.start + delta, end = span.end + delta))
            else -> {
                if (span.start < start) add(span.copy(end = start))
                if (span.end > end) add(span.copy(start = start + length, end = span.end + delta))
            }
        }
    }
    for (span in inserted) add(span.copy(start = start + span.start, end = start + span.end))
}

internal data class PasteChange(val id: String, val expected: String, val start: Int, val end: Int, val replacement: String) {
    fun apply(body: EditorBodyDocument): EditorBodyDocument {
        val active = body.activeText()
        if (body.activeTextBlockId != id || active.text != expected) return body
        val parsed = parseBbcodeToRichText(replacement)
        val nextText = expected.replaceRange(start, end, parsed.text)
        val mergedSpans = replaceStyledSelection(active.spans, start, end, parsed.text.length, parsed.spans)
        val caret = start + parsed.text.length
        return body.replaceTextBlockRich(id, nextText, normalizeRichSpans(nextText.length, mergedSpans), caret, caret, null)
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
