package net.jejer.hipda.feature.common

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import net.jejer.hipda.feature.threaddetail.body.TextColorContrastAdjuster

private const val MAX_HIGHLIGHT_KEYWORDS = 8
private val KEYWORD_SPLIT_REGEX = Regex("""[\s+]+""")

/** 当前正在定位的楼层，仅用于提示对应的全文搜索结果行。 */
internal val LocalResolvingSearchPostId = compositionLocalOf<String?> { null }

/** 当前帖子详情页来自搜索跳转时的关键词列表，用于在渲染期轻量叠加高亮。 */
val LocalSearchHighlightKeywords = compositionLocalOf<List<String>> { emptyList() }

/**
 * 将搜索词拆分为用于高亮的去重关键词（按长度降序，最多 8 个），
 * 过滤空白与单字符纯标点，避免干扰阅读。
 */
fun parseSearchHighlightKeywords(rawQuery: String?): List<String> {
    if (rawQuery.isNullOrBlank()) return emptyList()
    val seenLower = HashSet<String>()
    val result = ArrayList<String>()
    for (token in rawQuery.trim().split(KEYWORD_SPLIT_REGEX)) {
        val cleaned = token.trim()
        if (cleaned.isEmpty()) continue
        if (cleaned.length == 1 && !cleaned[0].isLetterOrDigit()) continue
        val key = cleaned.lowercase()
        if (seenLower.add(key)) {
            result.add(cleaned)
        }
    }
    return result
        .sortedByDescending { it.length }
        .take(MAX_HIGHLIGHT_KEYWORDS)
}

/** 根据当前主题（含墨水屏模式）生成关键词高亮样式。 */
fun resolveSearchHighlightStyle(cs: ColorScheme, eInkMode: Boolean, background: Color = cs.surface): SpanStyle =
    if (eInkMode) {
        SpanStyle(
            fontWeight = FontWeight.Bold,
            textDecoration = TextDecoration.Underline,
        )
    } else {
        val highlight = cs.primaryContainer.copy(alpha = 0.55f)
        SpanStyle(
            color = TextColorContrastAdjuster.adjustForBackground(cs.primary, highlight.compositeOver(background)),
            background = highlight,
            fontWeight = FontWeight.SemiBold,
        )
    }

/**
 * 在既有 [AnnotatedString] 上大小写不敏感地叠加关键词高亮，
 * 保留原有的样式、内联表情与 `LinkAnnotation` 链接。
 */
fun applySearchHighlight(
    base: AnnotatedString,
    keywords: List<String>,
    highlightStyle: SpanStyle,
): AnnotatedString {
    if (keywords.isEmpty() || base.text.isEmpty()) return base
    val text = base.text
    val ranges = ArrayList<IntRange>()
    for (keyword in keywords) {
        if (keyword.isEmpty()) continue
        var startIndex = 0
        while (startIndex < text.length) {
            val found = text.indexOf(keyword, startIndex = startIndex, ignoreCase = true)
            if (found < 0) break
            val end = found + keyword.length
            val overlaps = ranges.any { found <= it.last && end > it.first }
            if (!overlaps) {
                ranges.add(found until end)
            }
            startIndex = end
        }
    }
    if (ranges.isEmpty()) return base
    return AnnotatedString.Builder(base).apply {
        for (range in ranges) {
            addStyle(highlightStyle, range.first, range.last + 1)
        }
    }.toAnnotatedString()
}
