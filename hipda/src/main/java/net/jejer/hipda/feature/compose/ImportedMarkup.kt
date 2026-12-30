package net.jejer.hipda.feature.compose

import androidx.compose.runtime.Immutable

/** 只记录原文与可见正文不重合的部分。原文区间固定，offset 随输入移动。 */
@Immutable
data class SourceMark(
    val offset: Int,
    val rawStart: Int,
    val rawEnd: Int,
    val kind: RichFormatKind? = null,
    val pairStart: Int = rawStart,
    val width: Int = 0,
) {
    val closing: Boolean get() = pairStart != rawStart
}

/** 输入只平移边界。无法安全拆开的段落、文件标签保持原状，由编辑器提示。 */
internal fun List<SourceMark>.shifted(base: Int, edit: TextChange): List<SourceMark>? {
    if (isEmpty()) return this
    val start = base + edit.start
    val end = base + edit.oldEnd
    val delta = edit.newEnd - edit.oldEnd
    var shift = false
    val result = ArrayList<SourceMark>(size)
    for (mark in this) {
        val pos = mark.offset
        if (mark.width != 0 && pos < end && pos + mark.width > start) {
            if (pos < start || pos + mark.width > end || mark.rawStart == mark.rawEnd) return null
            continue // 完整移除可见标签，仅移除该次引用。
        }
        if (pos > start && pos < end) return null
        // 光标在段首时放在段落内、富文本样式外；段末同理。边界原有的相对顺序不变。
        if (pos > start || pos == start && start == end &&
            (mark.width > 0 || mark.closing == (mark.kind == null))
        ) shift = true
        result += if (shift && delta != 0) mark.copy(offset = pos + delta) else mark
    }
    return result
}

/**
 * 原有标签按原顺序输出（包括相邻的引用、嵌套字号及空段）。
 * 只有用户改变了一个格式槽时才拆掉该槽受影响的配对，沿用常规序列化器补写局部样式。
 */
internal fun EditorBodyDocument.ImportedBody.render(text: String, spans: List<RichFormatSpan>): String {
    if (marks.isEmpty()) return serializeRichTextToBbcode(text, spans)
    val slots = normalizeRichSpans(text.length, spans).groupBy { it.kind.slotOrder }.values.toList()
    val replaced = mutableSetOf<Int>()
    val active = mutableListOf<SourceMark>()
    fun visit(output: StringBuilder?) {
        var cursor = 0
        val first = IntArray(slots.size)
        active.clear()
        fun writeTo(end: Int) {
            if (cursor >= end) return
            val local = mutableListOf<RichFormatSpan>()
            for ((index, slot) in slots.withIndex()) {
                var i = first[index]
                while (i < slot.size && slot[i].end <= cursor) i++
                first[index] = i
                while (i < slot.size && slot[i].start < end) local += slot[i++]
            }
            if (output == null) {
                // 同一格式槽的最内层才是所见样式。外层参数即使被遮盖仍需原样保存。
                val covered = mutableSetOf<Int>()
                for (mark in active.asReversed()) {
                    val kind = mark.kind ?: continue
                    val slot = kind.slotOrder
                    if (covered.add(slot) && local.none { it.kind == kind && it.start <= cursor && it.end >= end }) {
                        for (tag in active) if (tag.kind?.slotOrder == slot) replaced += tag.pairStart
                    }
                }
            } else {
                local.removeAll { span -> active.any { it.kind?.slotOrder == span.kind.slotOrder } }
                if (local.isEmpty()) output.append(text, cursor, end)
                else output.append(serializeRichTextToBbcode(text.substring(cursor, end), shiftAndSliceRichSpans(local, cursor, end)))
            }
        }
        for (mark in marks) {
            if (output != null && mark.pairStart in replaced && mark.kind != null) continue
            writeTo(mark.offset)
            if (mark.kind != null) {
                if (mark.closing) active.removeAt(active.lastIndex) else active.add(mark)
            }
            output?.append(raw, mark.rawStart, mark.rawEnd)
            cursor = mark.offset + mark.width
        }
        writeTo(text.length)
    }
    if (marks.any { it.kind != null }) visit(null)
    return buildString(raw.length) { visit(this) }
}
