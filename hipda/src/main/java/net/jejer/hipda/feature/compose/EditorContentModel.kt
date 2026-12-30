package net.jejer.hipda.feature.compose

import android.net.Uri
import net.jejer.hipda.feature.common.SafeLinkPolicy
import androidx.compose.runtime.Immutable
import net.jejer.hipda.feature.compose.emoji.previousEmojiOrGraphemeOffset

internal enum class BBCode(val tag: String) {
    Bold("b"), Quote("quote"), Link("url"),
}

/** 编辑器正文块模型：文本块保存纯可见文本与所见即所得样式区间，UI 永不暴露 `[attachimg]` 或格式标签。 */
@Immutable
sealed interface EditorBodyBlock {
    val id: String
    @Immutable data class Text(
        override val id: String,
        val text: String,
        val spans: List<RichFormatSpan> = emptyList(),
    ) : EditorBodyBlock
    @Immutable data class Image(
        override val id: String,
        val imageId: String,
        val markup: String? = null,
        val spans: List<RichFormatSpan> = emptyList(),
        val externalUrl: String? = null,
    ) : EditorBodyBlock
}

/** 编辑器正文不可变文档（首尾必为 [EditorBodyBlock.Text]，BBCode / `[attachimg]` 无损双射解析与序列化）。 */
@Immutable
data class EditorBodyDocument(
    val blocks: List<EditorBodyBlock>,
    val activeTextBlockId: String,
    val activeSelectionStart: Int,
    val activeSelectionEnd: Int,
    val nextBlockSeq: Int,
    val typingStyle: RichTypingStyle? = null,
    private val imported: ImportedBody? = null,
    internal val unsafeEdit: Boolean = false,
) {
    /** 共用原文和首次解析的不可变块。只改标题、分类、选区时，原网页的字体和段落设置原样提交。 */
    @Immutable
    data class ImportedBody(val raw: String, val blocks: List<EditorBodyBlock>, val marks: List<SourceMark>)

    private fun changed(index: Int, edit: TextChange?, next: EditorBodyDocument): EditorBodyDocument {
        if (imported == null) return next
        if (edit == null || imported.marks.isEmpty()) return next.copy(imported = imported)
        var offset = 0
        for (i in 0 until index) offset += when (val block = blocks[i]) {
            is EditorBodyBlock.Text -> block.text.length
            is EditorBodyBlock.Image -> block.markup.orEmpty().length
        }
        val marks = imported.marks.shifted(offset, edit) ?: return copy(unsafeEdit = true)
        return next.copy(imported = imported.copy(marks = marks))
    }

    val firstTextBlockId: String get() = (blocks.first() as EditorBodyBlock.Text).id
    val lastTextBlockId: String get() = (blocks.last() as EditorBodyBlock.Text).id

    fun activeTextBlockOrdinal(): Int = blocks.filterIsInstance<EditorBodyBlock.Text>().indexOfFirst { it.id == activeTextBlockId }.coerceAtLeast(0)

    fun selectTextBlockByOrdinal(ordinal: Int, selectionStart: Int, selectionEnd: Int): EditorBodyDocument {
        val textBlocks = blocks.filterIsInstance<EditorBodyBlock.Text>()
        val target = textBlocks.getOrNull(ordinal) ?: textBlocks.last()
        return updateSelection(target.id, selectionStart, selectionEnd)
    }

    fun insertedImageIds(): Set<String> = blocks.mapNotNullTo(LinkedHashSet()) { (it as? EditorBodyBlock.Image)?.takeIf { image -> image.externalUrl == null }?.imageId }

    fun plainTextTrimmedCodePoints(): Int = buildString { blocks.forEach { if (it is EditorBodyBlock.Text) append(it.text) } }.trim().let { if (it.isEmpty()) 0 else it.codePointCount(0, it.length) }

    fun isVisuallyEmpty(): Boolean = blocks.all { it is EditorBodyBlock.Text && it.text.isBlank() }

    internal fun matchesSource(raw: String): Boolean =
        if (imported != null && imported.raw == raw) blocks == imported.blocks else serialize() == raw

    /** 透明序列化为含 BBCode 与 `[attachimg]{imageId}[/attachimg]` 的 Discuz! 正文。 */
    fun serialize(): String {
        if (imported != null && blocks == imported.blocks) return imported.raw
        val source = StringBuilder()
        val styles = mutableListOf<RichFormatSpan>()
        fun append(text: String, spans: List<RichFormatSpan>) {
            val offset = source.length
            source.append(text)
            spans.forEach { styles += it.copy(start = it.start + offset, end = it.end + offset) }
        }
        blocks.forEachIndexed { i, block ->
            when (block) {
                is EditorBodyBlock.Text -> append(block.text, block.spans)
                is EditorBodyBlock.Image -> {
                    if (block.markup != null) append(block.markup, block.spans)
                    else {
                        if (source.isNotEmpty() && !source.endsWith("\n")) source.append('\n')
                        source.append("[attachimg]").append(block.imageId).append("[/attachimg]")
                        if ((blocks.getOrNull(i + 1) as? EditorBodyBlock.Text)?.text?.isNotEmpty() == true) source.append('\n')
                    }
                }
            }
        }
        val text = source.toString()
        return imported?.render(text, styles) ?: serializeRichTextToBbcode(text, styles)
    }

    fun updateTextBlock(blockId: String, newText: String, selectionStart: Int, selectionEnd: Int): EditorBodyDocument {
        val idx = blocks.indexOfFirst { it.id == blockId && it is EditorBodyBlock.Text }
        if (idx < 0) return this
        val existing = blocks[idx] as EditorBodyBlock.Text
        val edited = applyPlainTextEdit(
            oldText = existing.text,
            oldSelStart = activeSelectionStart, oldSelEnd = activeSelectionEnd,
            oldSpans = existing.spans,
            newText = newText,
            newSelStart = selectionStart,
            newSelEnd = selectionEnd,
            explicitTypingStyle = if (activeTextBlockId == blockId) typingStyle else null,
        )
        if (edited.change != null && '[' in newText && ATTACH_IMG_REGEX.findAll(newText).any { it.groups[1] != null || it.groups[2] != null }) {
            val parsed = if (imported == null) parse(newText, selectionStart, selectionEnd, seqStart = nextBlockSeq)
            else fromParsed(newText, RichTextParseResult(newText, edited.spans, edited.selectionStart, edited.selectionEnd), nextBlockSeq, true)
            return changed(idx, edited.change, normalize(
                blocks.subList(0, idx) + parsed.blocks + blocks.subList(idx + 1, blocks.size),
                parsed.activeTextBlockId, parsed.activeSelectionStart, parsed.activeSelectionEnd, parsed.nextBlockSeq,
            ))
        }
        if (existing.text == edited.text &&
            existing.spans == edited.spans &&
            activeTextBlockId == blockId &&
            activeSelectionStart == edited.selectionStart &&
            activeSelectionEnd == edited.selectionEnd &&
            typingStyle == edited.typingStyle
        ) return this
        return changed(idx, edited.change, copy(
            blocks = blocks.toMutableList().apply { this[idx] = existing.copy(text = edited.text, spans = edited.spans) },
            activeTextBlockId = blockId,
            activeSelectionStart = edited.selectionStart,
            activeSelectionEnd = edited.selectionEnd,
            typingStyle = edited.typingStyle,
        ))
    }

    internal fun replaceTextBlockRich(
        blockId: String,
        newText: String,
        newSpans: List<RichFormatSpan>,
        selectionStart: Int,
        selectionEnd: Int,
        nextTypingStyle: RichTypingStyle?,
    ): EditorBodyDocument {
        val idx = blocks.indexOfFirst { it.id == blockId && it is EditorBodyBlock.Text }
        if (idx < 0) return this
        val existing = blocks[idx] as EditorBodyBlock.Text
        val s = selectionStart.coerceIn(0, newText.length)
        val e = selectionEnd.coerceIn(0, newText.length)
        val cleanSpans = normalizeRichSpans(newText.length, newSpans)
        val edit = if (existing.text == newText) null
        else textChange(existing.text, newText, activeSelectionStart, activeSelectionEnd, s, e)
        return changed(idx, edit, copy(
            blocks = blocks.toMutableList().apply { this[idx] = existing.copy(text = newText, spans = cleanSpans) },
            activeTextBlockId = blockId,
            activeSelectionStart = s,
            activeSelectionEnd = e,
            typingStyle = nextTypingStyle,
        ))
    }

    fun updateSelection(blockId: String, selectionStart: Int, selectionEnd: Int): EditorBodyDocument {
        val block = blocks.firstOrNull { it.id == blockId } as? EditorBodyBlock.Text ?: return this
        val s = selectionStart.coerceIn(0, block.text.length)
        val e = selectionEnd.coerceIn(0, block.text.length)
        if (activeTextBlockId == blockId && activeSelectionStart == s && activeSelectionEnd == e) return this
        return copy(
            activeTextBlockId = blockId,
            activeSelectionStart = s,
            activeSelectionEnd = e,
            typingStyle = null,
        )
    }

    fun insertImageAtCursor(imageId: String): EditorBodyDocument {
        val cleanId = imageId.trim()
        if (cleanId.isEmpty()) return this
        val idx = activeTextBlockIndex()
        val cur = blocks[idx] as EditorBodyBlock.Text
        val start = minOf(activeSelectionStart, activeSelectionEnd).coerceIn(0, cur.text.length)
        val end = maxOf(activeSelectionStart, activeSelectionEnd).coerceIn(0, cur.text.length)
        var seq = nextBlockSeq
        val beforeText = cur.text.substring(0, start)
        val beforeSpans = shiftAndSliceRichSpans(cur.spans, 0, start)
        val afterText = cur.text.substring(end)
        val afterSpans = shiftAndSliceRichSpans(cur.spans, end, cur.text.length)
        val markup = if (imported == null) null else buildString {
            if (beforeText.isNotEmpty() && beforeText.last() != '\n') append('\n')
            append("[attachimg]").append(cleanId).append("[/attachimg]")
            if (afterText.isNotEmpty() && afterText.first() != '\n') append('\n')
        }
        val imgBlock = EditorBodyBlock.Image("i${seq++}", cleanId, markup)
        val afterBlock = EditorBodyBlock.Text("t${seq++}", afterText, afterSpans)
        val updated = buildList(blocks.size + 2) {
            addAll(blocks.subList(0, idx))
            add(cur.copy(text = beforeText, spans = beforeSpans))
            add(imgBlock)
            add(afterBlock)
            addAll(blocks.subList(idx + 1, blocks.size))
        }
        return changed(idx, TextChange(start, end, start + markup.orEmpty().length), copy(
            blocks = updated, activeTextBlockId = afterBlock.id, activeSelectionStart = 0, activeSelectionEnd = 0, nextBlockSeq = seq, typingStyle = null,
        ))
    }

    fun removeImageBlock(blockId: String): EditorBodyDocument {
        val idx = blocks.indexOfFirst { it.id == blockId && it is EditorBodyBlock.Image }
        if (idx < 0) return this
        val prevText = blocks.getOrNull(idx - 1) as? EditorBodyBlock.Text
        val seam = prevText?.text?.length ?: 0
        val length = (blocks[idx] as EditorBodyBlock.Image).markup.orEmpty().length
        return changed(idx, TextChange(0, length, 0), normalize(
            blocks.filterIndexed { i, _ -> i != idx }, prevText?.id ?: "t$nextBlockSeq", seam, seam, nextBlockSeq,
        ))
    }

    fun removeImagesByImageId(imageId: String): EditorBodyDocument {
        var next = this
        for (block in blocks.asReversed()) {
            if (block is EditorBodyBlock.Image && block.imageId == imageId) next = next.removeImageBlock(block.id)
        }
        return next
    }

    fun insertTextAtCursor(snippet: String): EditorBodyDocument {
        if (snippet.isEmpty()) return this
        val cur = blocks[activeTextBlockIndex()] as EditorBodyBlock.Text
        val start = minOf(activeSelectionStart, activeSelectionEnd).coerceIn(0, cur.text.length)
        val end = maxOf(activeSelectionStart, activeSelectionEnd).coerceIn(0, cur.text.length)
        val cursor = start + snippet.length
        return updateTextBlock(cur.id, cur.text.substring(0, start) + snippet + cur.text.substring(end), cursor, cursor)
    }

    internal fun wrapSelection(format: BBCode) = applyTag(format.tag)

    internal fun activeText() = blocks[activeTextBlockIndex()] as EditorBodyBlock.Text

    internal fun activeTagParams(): Map<String, String?> =
        activeRichTagParams(activeText().spans, activeSelectionStart, activeSelectionEnd, typingStyle)

    internal fun activeTags(): Set<String> = activeTagParams().keys

    internal fun applyTag(tag: String, parameter: String? = null, label: String? = null, removeOnly: Boolean = false): EditorBodyDocument {
        val block = activeText()
        val res = applyRichFormat(
            text = block.text,
            spans = block.spans,
            selectionStart = activeSelectionStart,
            selectionEnd = activeSelectionEnd,
            typingStyle = typingStyle,
            tag = tag,
            parameter = parameter,
            label = label,
            removeOnly = removeOnly,
        )
        return replaceTextBlockRich(block.id, res.text, res.spans, res.selectionStart, res.selectionEnd, res.typingStyle)
    }

    fun backspaceAtCursor(): EditorBodyDocument {
        val idx = activeTextBlockIndex()
        val cur = blocks[idx] as EditorBodyBlock.Text
        val start = minOf(activeSelectionStart, activeSelectionEnd).coerceIn(0, cur.text.length)
        val end = maxOf(activeSelectionStart, activeSelectionEnd).coerceIn(0, cur.text.length)
        return when {
            start != end -> updateTextBlock(cur.id, cur.text.substring(0, start) + cur.text.substring(end), start, start)
            start > 0 -> previousEmojiOrGraphemeOffset(cur.text, start).let { prev -> updateTextBlock(cur.id, cur.text.substring(0, prev) + cur.text.substring(start), prev, prev) }
            else -> (blocks.getOrNull(idx - 1) as? EditorBodyBlock.Image)?.let { removeImageBlock(it.id) } ?: this
        }
    }

    private fun activeTextBlockIndex(): Int = blocks.indexOfFirst { it.id == activeTextBlockId && it is EditorBodyBlock.Text }.takeIf { it >= 0 } ?: blocks.lastIndex

    companion object {
        private val ATTACH_IMG_REGEX = Regex("""\[code(?:=[^\]]*)?\][\s\S]*?\[/code\]|\[attachimg\](\d+)\[/attachimg\]|\[img(?:=[^\]]+)?\](https?://[^\s\[\]]+)\[/img\]""", RegexOption.IGNORE_CASE)

        fun empty(): EditorBodyDocument = EditorBodyDocument(listOf(EditorBodyBlock.Text("t0", "")), "t0", 0, 0, 1)

        fun parse(raw: String, selectionStart: Int? = null, selectionEnd: Int? = null, seqStart: Int = 0, preserveSource: Boolean = false): EditorBodyDocument {
            // Parse styles once across the whole post. Slice both text and media from the same
            // coordinates, including the original line separators and any spanning styles.
            val parsed = parseBbcodeToRichText(raw, selectionStart, selectionEnd, preserveSource, importLayout = true)
            return fromParsed(raw, parsed, seqStart, preserveSource || parsed.sourceMarks != null)
        }

        private fun fromParsed(raw: String, parsed: RichTextParseResult, seqStart: Int, preserve: Boolean): EditorBodyDocument {
            val text = parsed.text
            val out = mutableListOf<EditorBodyBlock>()
            var seq = seqStart
            var cursor = 0
            var active: EditorBodyBlock.Text? = null
            var start = 0
            var end = 0
            fun addText(limit: Int, last: Boolean) {
                val block = EditorBodyBlock.Text("t${seq++}", text.substring(cursor, limit), shiftAndSliceRichSpans(parsed.spans, cursor, limit))
                out += block
                if (active == null && (last || parsed.selectionStart <= limit)) {
                    active = block
                    start = (parsed.selectionStart - cursor).coerceIn(0, block.text.length)
                    end = (parsed.selectionEnd - cursor).coerceIn(0, block.text.length)
                }
            }
            for (match in ATTACH_IMG_REGEX.findAll(text)) {
                val id = match.groupValues[1]
                val external = match.groups[2]?.value?.let { SafeLinkPolicy.sanitizeHttpUrl(it) }
                if (id.isEmpty() && external == null) continue
                val from = if (preserve) match.range.first else trimTrailingNl(text, cursor, match.range.first)
                val to = if (preserve) match.range.last + 1 else trimLeadingNl(text, match.range.last + 1, text.length)
                addText(from, false)
                out += EditorBodyBlock.Image("i${seq++}", external ?: id, text.substring(from, to),
                    shiftAndSliceRichSpans(parsed.spans, from, to), external)
                cursor = to
            }
            addText(text.length, true)
            val imported = if (preserve) ImportedBody(raw, out, parsed.sourceMarks.orEmpty()) else null
            return EditorBodyDocument(out, checkNotNull(active).id, start, end, seq, imported = imported)
        }

        private fun normalize(rawBlocks: List<EditorBodyBlock>, preferredId: String, selStart: Int, selEnd: Int, seqStart: Int): EditorBodyDocument {
            var seq = seqStart
            val res = ArrayList<EditorBodyBlock>(rawBlocks.size + 2)
            for (b in rawBlocks) when (b) {
                is EditorBodyBlock.Text -> {
                    val last = res.lastOrNull()
                    if (last is EditorBodyBlock.Text) {
                        val mergedText = last.text + b.text
                        val offset = last.text.length
                        val mergedSpans = normalizeRichSpans(mergedText.length, last.spans + b.spans.map { it.copy(start = it.start + offset, end = it.end + offset) })
                        res[res.lastIndex] = last.copy(text = mergedText, spans = mergedSpans)
                    } else {
                        res += b
                    }
                }
                is EditorBodyBlock.Image -> {
                    if (res.isEmpty() || res.last() !is EditorBodyBlock.Text) res += EditorBodyBlock.Text("t${seq++}", "")
                    res += b
                }
            }
            if (res.isEmpty() || res.last() !is EditorBodyBlock.Text) res += EditorBodyBlock.Text("t${seq++}", "")
            val active = (res.firstOrNull { it.id == preferredId } as? EditorBodyBlock.Text) ?: (res.last() as EditorBodyBlock.Text)
            return EditorBodyDocument(res, active.id, selStart.coerceIn(0, active.text.length), selEnd.coerceIn(0, active.text.length), seq)
        }

        private fun trimLeadingNl(raw: String, s: Int, e: Int): Int = if (s + 1 < e && raw[s] == '\r' && raw[s + 1] == '\n') s + 2 else if (s < e && raw[s] == '\n') s + 1 else s
        private fun trimTrailingNl(raw: String, s: Int, e: Int): Int = if (e - 2 >= s && raw[e - 2] == '\r' && raw[e - 1] == '\n') e - 2 else if (e - 1 >= s && raw[e - 1] == '\n') e - 1 else e
    }
}

/** 选图 URI 安全白名单：仅允许带非空 authority 的 `content://` URI，拒绝 `file://`/`javascript:`/`intent:`/`data:`/`http(s):`/`mailto:` 等危险 scheme。 */
fun isAllowedUploadContentUri(uri: Uri?): Boolean =
    uri != null && "content".equals(uri.scheme, ignoreCase = true) && !uri.authority.isNullOrBlank() &&
        uri.toString().none { it.isISOControl() || it.isWhitespace() || Character.isSpaceChar(it) }
