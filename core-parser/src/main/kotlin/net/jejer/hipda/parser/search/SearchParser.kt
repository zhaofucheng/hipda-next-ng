package net.jejer.hipda.parser.search

import net.jejer.hipda.parser.common.DiscuzCommonParser
import net.jejer.hipda.parser.common.DiscuzPageMeta
import net.jejer.hipda.parser.common.DiscuzStyleParser
import net.jejer.hipda.parser.common.DiscuzTextDecoder
import net.jejer.hipda.parser.common.DiscuzUrlHelper
import net.jejer.hipda.parser.common.firstMatch
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * 标题搜索（兼服务今日新帖与 TA 的帖子）与全文搜索纯 JVM 解析器
 * （对照旧 `HiParser.java:525-669`）。
 */
object SearchParser {

    fun parse(html: String, fullText: Boolean = false, avatarBaseUrl: String? = null): SearchPage =
        parse(Jsoup.parse(html), fullText = fullText, avatarBaseUrl = avatarBaseUrl)

    fun parse(
        doc: Document,
        fullText: Boolean = false,
        avatarBaseUrl: String? = null,
        meta: DiscuzPageMeta = DiscuzCommonParser.parsePageMeta(doc),
    ): SearchPage =
        if (fullText) {
            parseFullTextSearch(doc, avatarBaseUrl, meta)
        } else {
            parseTitleSearch(doc, avatarBaseUrl, meta)
        }

    fun parseTitleSearch(html: String, avatarBaseUrl: String? = null): SearchPage =
        parseTitleSearch(Jsoup.parse(html), avatarBaseUrl)

    fun parseTitleSearch(
        doc: Document,
        avatarBaseUrl: String? = null,
        meta: DiscuzPageMeta = DiscuzCommonParser.parsePageMeta(doc),
    ): SearchPage {
        val (searchId, maxPage) = parsePagination(doc)

        val items = buildList {
            for (tbody in doc.select("tbody")) {
                val titleLink = tbody.firstMatch("th.subject a[href*=tid=]") ?: continue
                val authorLink = tbody.firstMatch("tr td.author cite a") ?: continue

                val tid = DiscuzUrlHelper.extractQueryParam(titleLink.attr("href"), "tid") ?: continue
                val title = DiscuzTextDecoder.decodeDoubleEscapedEntities(titleLink.text())
                val titleStyle = titleLink.attr("style")
                val titleColor = DiscuzStyleParser.extractStyleColor(titleStyle)
                val isTitleBold = DiscuzStyleParser.isStyleBold(titleStyle)
                val author = authorLink.text()
                val authorUid = DiscuzUrlHelper.extractQueryParam(authorLink.attr("href"), "uid")
                val avatarUrl = DiscuzUrlHelper.avatarUrlForUid(authorUid, avatarBaseUrl)
                val time = tbody.firstMatch("tr td.author em")?.let(DiscuzCommonParser::listTime)
                val forumCell = tbody.firstMatch("tr td.forum")
                val forumName = forumCell?.text()
                val fid = forumCell?.firstMatch("a")?.attr("href")
                    ?.let { DiscuzUrlHelper.extractQueryParam(it, "fid")?.toIntOrNull() }
                val replyCount = tbody.firstMatch("tr td.nums strong")?.text()?.let(::parseNonNegativeCount)
                val viewCount = tbody.firstMatch("tr td.nums em")?.text()?.let(::parseNonNegativeCount)
                val lastPostTime = tbody.firstMatch("tr td.lastpost em")?.let(DiscuzCommonParser::listTime)?.ifEmpty { null }
                var hasImage = false
                var hasAttachment = false
                for (img in tbody.select("tr th.subject img.attach")) {
                    val src = img.attr("src")
                    val alt = img.attr("alt")
                    if (src.substringBefore('?').substringAfterLast('/').startsWith("image", ignoreCase = true) || alt.contains("图片")) {
                        hasImage = true
                    } else {
                        hasAttachment = true
                    }
                }

                add(
                    SearchItem(
                        tid = tid,
                        pid = null,
                        title = title,
                        snippet = null,
                        author = author,
                        authorUid = authorUid,
                        avatarUrl = avatarUrl,
                        time = time,
                        forumName = forumName,
                        titleColor = titleColor,
                        isTitleBold = isTitleBold,
                        fid = fid,
                        replyCount = replyCount,
                        viewCount = viewCount,
                        lastPostTime = lastPostTime,
                        hasImage = hasImage,
                        hasAttachment = hasAttachment,
                    ),
                )
            }
        }

        val (totalCount, isTruncatedTo1000) = parseSummaryHeader(doc, maxPage, items.size)
        return SearchPage(
            searchId = searchId,
            maxPage = maxPage,
            items = items,
            meta = meta,
            totalCount = totalCount,
            isTruncatedTo1000 = isTruncatedTo1000,
        )
    }

    fun parseFullTextSearch(html: String, avatarBaseUrl: String? = null): SearchPage =
        parseFullTextSearch(Jsoup.parse(html), avatarBaseUrl)

    fun parseFullTextSearch(
        doc: Document,
        avatarBaseUrl: String? = null,
        meta: DiscuzPageMeta = DiscuzCommonParser.parsePageMeta(doc),
    ): SearchPage {
        val (searchId, maxPage) = parsePagination(doc)

        val items = buildList {
            for (row in doc.select("table.datatable tr")) {
                val subjectLink = row.firstMatch("div.sp_title a") ?: continue
                val postUrl = subjectLink.attr("href")
                val pid = DiscuzUrlHelper.extractQueryParam(postUrl, "pid")
                    ?.takeIf { it.all { ch -> ch in '0'..'9' } && (it.toLongOrNull() ?: 0) > 0 } ?: continue
                val tid = DiscuzUrlHelper.extractQueryParam(postUrl, "tid")
                    ?: DiscuzUrlHelper.extractQueryParam(postUrl, "ptid")

                val contentElements = row.select("div.sp_content")
                val snippet = if (contentElements.isNotEmpty()) {
                    cleanFullTextSnippet(contentElements.text()).ifEmpty { null }
                } else {
                    null
                }

                // 版块模板和注销用户的元数据可能缺项或换序，不能按固定列数过滤有效楼层。
                val info = row.firstMatch("div.sp_theard")
                val forumAnchor = info?.firstMatch("a[href*=forumdisplay.php]")
                val forumName = forumAnchor?.text()
                val fid = DiscuzUrlHelper.extractQueryParam(forumAnchor?.attr("href"), "fid")?.toIntOrNull()
                val authorLink = info?.firstMatch("a[href*=space.php]")
                val author = authorLink?.text()
                val authorUid = DiscuzUrlHelper.extractQueryParam(authorLink?.attr("href"), "uid")
                val avatarUrl = DiscuzUrlHelper.avatarUrlForUid(authorUid, avatarBaseUrl)
                val fields = info?.select("span")?.map { it.text() }.orEmpty()
                val viewCount = fields.firstOrNull { it.startsWith("查看") || it.startsWith("浏览") }
                    ?.let(::parseNonNegativeCount)
                val replyCount = fields.firstOrNull { it.startsWith("回复") }?.let(::parseNonNegativeCount)
                val time = fields.firstNotNullOfOrNull { FULL_TEXT_TIME_REGEX.find(it)?.groupValues?.get(1) }
                    ?.trim()?.ifEmpty { null }
                val titleStyle = subjectLink.attr("style")
                val rawTitle = DiscuzTextDecoder.decodeDoubleEscapedEntities(subjectLink.text())
                val cleanedTitle = stripReplyPrefix(rawTitle)

                add(
                    SearchItem(
                        tid = tid,
                        pid = pid,
                        title = cleanedTitle,
                        snippet = snippet,
                        author = author,
                        authorUid = authorUid,
                        avatarUrl = avatarUrl,
                        time = time,
                        forumName = forumName,
                        titleColor = DiscuzStyleParser.extractStyleColor(titleStyle),
                        isTitleBold = DiscuzStyleParser.isStyleBold(titleStyle),
                        fid = fid,
                        replyCount = replyCount,
                        viewCount = viewCount,
                        lastPostTime = time,
                    ),
                )
            }
        }

        val (totalCount, isTruncatedTo1000) = parseSummaryHeader(doc, maxPage, items.size)
        return SearchPage(
            searchId = searchId,
            maxPage = maxPage,
            items = items,
            meta = meta,
            totalCount = totalCount,
            isTruncatedTo1000 = isTruncatedTo1000,
        )
    }

    internal fun cleanFullTextSnippet(raw: String): String {
        val decoded = DiscuzTextDecoder.decodeDoubleEscapedEntities(raw)
        if (decoded.isBlank()) return ""
        val hadEllipsis = decoded.trimEnd().endsWith("...") || decoded.trimEnd().endsWith("…")
        val hadTruncatedTail = TRAILING_TRUNCATED_BBCODE_REGEX.containsMatchIn(decoded)
        var text = decoded
            .replace(BBCODE_MEDIA_BLOCK_REGEX, " ")
            .replace(QUOTE_HEADER_META_REGEX, " ")
            .replace(QUOTE_OPEN_TAG_REGEX, "「引用」")
            .replace(QUOTE_CLOSE_TAG_REGEX, " ")
            .replace(BBCODE_TAG_REGEX, "")
            .replace(TRAILING_TRUNCATED_BBCODE_REGEX, "")
        text = WHITESPACE_REGEX.replace(text, " ").trim()
        if (hadEllipsis && hadTruncatedTail && text.isNotEmpty() && !text.endsWith("...") && !text.endsWith("…")) {
            text = "$text ..."
        }
        return text
    }

    private fun stripReplyPrefix(title: String): String {
        val trimmed = title.trim()
        val match = REPLY_PREFIX_REGEX.find(trimmed) ?: return trimmed
        val rest = trimmed.substring(match.range.last + 1).trim()
        return if (rest.isNotEmpty()) rest else trimmed
    }

    private fun parseSummaryHeader(doc: Document, maxPage: Int, rowCount: Int): Pair<Int?, Boolean> {
        val headerEl = doc.firstMatch("div.searchlist h1") ?: doc.firstMatch("h1") ?: return null to false
        val headerText = headerEl.text()
        if (headerText.isBlank()) return null to false
        val countMatch = SUMMARY_COUNT_REGEX.find(headerText)
        val totalCount = countMatch?.groupValues?.getOrNull(1)?.toIntOrNull()
        // 现网全文页可能只给出匹配总数与分页栏。只在完整的 50 × 20 页结构下推断千条上限。
        val isTruncated = headerText.contains("仅显示前1000条") || headerText.contains("仅显示前 1000 条") ||
            ((totalCount ?: 0) > 1_000 && rowCount == 50 && maxPage == 20)
        return totalCount to isTruncated
    }

    private fun parseNonNegativeCount(raw: String): Int? {
        val digits = NUMBER_REGEX.find(raw)?.value ?: return null
        return digits.toIntOrNull()
    }

    private val SUMMARY_COUNT_REGEX = Regex("""相关主题\s*(\d+)\s*个""")
    private val FULL_TEXT_TIME_REGEX = Regex("""^(?:最后发表|最后回复|发表时间|发布时间|时间)\s*[:：]\s*([^&]+)""")
    private val NUMBER_REGEX = Regex("""\d+""")
    private val REPLY_PREFIX_REGEX = Regex("""^(?i)re\s*[:：]\s*""")
    private val BBCODE_MEDIA_BLOCK_REGEX = Regex("""(?is)\[(img|attach|attachimg)(?:=[^\]]*)?].*?\[/\1]""")
    private val QUOTE_HEADER_META_REGEX = Regex("""(?is)\[size=\d+]\s*\[color=[^\]]*][^\[/]*(?:发表于|posted)[^\[/]*(?:\[/color](?:\s*\[url=[^\]]*]\s*\[/url])?(?:\s*\[/size])?|\s*\[/size]|$)""")
    private val QUOTE_OPEN_TAG_REGEX = Regex("""(?i)\[quote(?:=[^\]]*)?]""")
    private val QUOTE_CLOSE_TAG_REGEX = Regex("""(?i)\[/quote]""")
    private val BBCODE_TAG_REGEX = Regex("""(?i)\[/?[a-z][a-z0-9]*(?:=[^\]\n]*)?]""")
    private val TRAILING_TRUNCATED_BBCODE_REGEX = Regex("""(?i)\[/?[a-z][a-z0-9]*[^\]]*$""")
    private val WHITESPACE_REGEX = Regex("""\s+""")

    private fun parsePagination(doc: Document): Pair<String?, Int> {
        var links: List<Element> = doc.select("div.pages_btns div.pages a")
        var strongs: List<Element> = doc.select("div.pages_btns div.pages strong")
        if (links.isEmpty() && strongs.isEmpty()) {
            links = doc.select("div.pages a")
            strongs = doc.select("div.pages strong")
        }

        val searchId = links.firstNotNullOfOrNull { anchor ->
            DiscuzUrlHelper.extractQueryParam(anchor.attr("href"), "searchid")
        }

        var lastPage = 1
        for (el in links) {
            val hrefPage = DiscuzUrlHelper.extractQueryParam(el.attr("href"), "page")?.let(DiscuzUrlHelper::parseIntOrZero) ?: 0
            val pageNum = maxOf(hrefPage, DiscuzUrlHelper.extractFirstIntOrZero(el.text()))
            if (pageNum > lastPage) lastPage = pageNum
        }
        for (el in strongs) {
            val pageNum = DiscuzUrlHelper.extractFirstIntOrZero(el.text())
            if (pageNum > lastPage) lastPage = pageNum
        }
        return searchId to lastPage
    }
}
