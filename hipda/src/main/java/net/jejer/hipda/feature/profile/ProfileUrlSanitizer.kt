package net.jejer.hipda.feature.profile

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.*
import androidx.compose.ui.text.style.TextDecoration
import net.jejer.hipda.feature.common.SafeLinkPolicy

/** 用户资料页链接、签名与头像/图片 URL 严格 scheme 白名单（委托统一 [SafeLinkPolicy]）。 */
object ProfileUrlSanitizer {
    private val BBCODE_URL_REGEX = Regex("""(?i)\[url=([^\]]+)](.*?)\[/url]""")
    private val SCHEME_TOKEN_REGEX = Regex("""([A-Za-z][A-Za-z0-9+.-]*:[^\s\u3000<>\]\)"']+)""")
    private val IMG_TAG_REGEX = Regex("""(?i)\[img]([^\[\]]+)\[/img]""")
    private val TRAILING_PUNCT = setOf('.', ',', ';', '!', '?', ')', ']', '，', '。', '；', '！', '？', '）', '】')

    fun sanitizeProfileLinkUrl(rawUrl: String?): String? = SafeLinkPolicy.sanitizeLinkUrl(rawUrl)

    fun sanitizeProfileImageUrl(rawUrl: String?): String? = SafeLinkPolicy.sanitizeHttpUrl(rawUrl)

    fun extractSafeSignatureImageUrls(text: String): List<String> =
        IMG_TAG_REGEX.findAll(text).mapNotNull { sanitizeProfileImageUrl(it.groupValues[1].trim()) }.distinct().toList()

    fun buildSafeAnnotatedText(rawText: String, linkColor: Color, onLinkClick: (String) -> Unit): AnnotatedString {
        val text = IMG_TAG_REGEX.replace(rawText, "").trim()
        if (text.isEmpty()) return AnnotatedString("")
        return buildAnnotatedString {
            var cursor = 0
            for (bb in BBCODE_URL_REGEX.findAll(text)) {
                if (bb.range.first > cursor) appendPlainWithLinks(text.substring(cursor, bb.range.first), linkColor, onLinkClick)
                val targetUrl = bb.groupValues[1].trim()
                val label = bb.groupValues[2].ifBlank { targetUrl }
                val safe = sanitizeProfileLinkUrl(targetUrl)
                if (safe != null) appendSafeLink(label, safe, linkColor, onLinkClick) else append(label)
                cursor = bb.range.last + 1
            }
            if (cursor < text.length) appendPlainWithLinks(text.substring(cursor), linkColor, onLinkClick)
        }
    }

    private fun AnnotatedString.Builder.appendPlainWithLinks(segment: String, linkColor: Color, onLinkClick: (String) -> Unit) {
        var cursor = 0
        for (m in SCHEME_TOKEN_REGEX.findAll(segment)) {
            val start = m.range.first
            var end = m.range.last + 1
            while (end > start && segment[end - 1] in TRAILING_PUNCT) end--
            if (start > cursor) append(segment.substring(cursor, start))
            val candidate = segment.substring(start, end)
            val safe = sanitizeProfileLinkUrl(candidate)
            if (safe != null) appendSafeLink(candidate, safe, linkColor, onLinkClick) else append(candidate)
            cursor = end
        }
        if (cursor < segment.length) append(segment.substring(cursor))
    }

    private fun AnnotatedString.Builder.appendSafeLink(label: String, safeUrl: String, linkColor: Color, onLinkClick: (String) -> Unit) {
        val annotation = LinkAnnotation.Url(
            url = safeUrl,
            styles = TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)),
            linkInteractionListener = LinkInteractionListener { onLinkClick(safeUrl) },
        )
        withLink(annotation) { append(label) }
    }
}

@Immutable
data class ProfileDetailSection(val title: String?, val lines: List<String>)

@Immutable
data class ParsedProfileDetails(
    val headerStats: List<String>,
    val sections: List<ProfileDetailSection>,
)

private val PROFILE_SECTION_BREAK = Regex("\n{2,}")
private val PROFILE_STAT = Regex("""^(帖子数?|积分)\s*[:：]\s*([+-]?[\d,]+)\s*(?:篇)?\s*(?:[(（].*[)）])?$""")
private val PROFILE_FIELD_ORDER = listOf("用户组", "注册日期", "帖子", "积分", "精华", "上次访问", "最后发表", "在线时间")

fun parseProfileDetails(detail: String): ParsedProfileDetails {
    val sections = mutableListOf<ProfileDetailSection>()
    var pendingTitle: String? = null
    for (block in detail.split(PROFILE_SECTION_BREAK).map(String::trim).filter(String::isNotEmpty)) {
        val lines = block.lines().map(String::trim).filter(String::isNotEmpty)
        if (lines.size == 1 && ':' !in lines[0] && '：' !in lines[0]) {
            pendingTitle = lines[0]
        } else {
            sections += ProfileDetailSection(pendingTitle, lines)
            pendingTitle = null
        }
    }
    val stats = mutableMapOf<String, String>()
    val visible = sections.mapNotNull { section ->
        val lines = section.lines.filter { line ->
            val stat = PROFILE_STAT.matchEntire(line)
            if (stat != null) {
                val (key, value) = stat.destructured
                stats[key.removeSuffix("数")] = value
            }
            stat == null && !line.endsWith(':') && !line.endsWith('：')
        }.sortedBy { line ->
            PROFILE_FIELD_ORDER.indexOfFirst { line.startsWith(it) }.takeIf { it >= 0 } ?: Int.MAX_VALUE
        }
        if (lines.isEmpty()) null else section.copy(lines = lines)
    }
    val header = listOf("帖子", "积分").mapNotNull { key -> stats[key]?.let { "$key $it" } }
    return ParsedProfileDetails(header, visible)
}
