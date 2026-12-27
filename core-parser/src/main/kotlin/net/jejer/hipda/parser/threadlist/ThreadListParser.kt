package net.jejer.hipda.parser.threadlist

import net.jejer.hipda.parser.common.DiscuzCommonParser
import net.jejer.hipda.parser.common.DiscuzPageMeta
import net.jejer.hipda.parser.common.DiscuzStyleParser
import net.jejer.hipda.parser.common.DiscuzTextDecoder
import net.jejer.hipda.parser.common.DiscuzUrlHelper
import net.jejer.hipda.parser.common.firstMatch
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.select.Selector

/**
 * 帖子列表纯 JVM 解析器（对照旧 `HiParserThreadList.java:21-202`）。
 *
 * 零 Android 依赖、绝不修改调用方传入的 [Document] DOM、不读写设置（不过滤置顶与黑名单）、不启动后台线程。
 */
object ThreadListParser {

    private const val STICKY_SRC_MARKER = "/pin_"
    private const val STICKY_ID_PREFIX = "stickthread_"
    private const val STICKY_TEXT_MARKER = "置顶"
    private const val FORUM_THREADS_SEPARATOR_TEXT = "版块主题"
    private const val NEW_SRC_MARKER = "new"
    private const val POLL_SRC_MARKER = "/poll"
    private const val ATTACH_IMAGE_SUFFIX = "image_s.gif"
    private const val MIN_USER_LINK_LENGTH = "space.php?uid=".length

    fun parse(html: String, avatarBaseUrl: String? = null): ThreadListPage =
        parse(Jsoup.parse(html), avatarBaseUrl)

    fun parse(
        doc: Document,
        avatarBaseUrl: String? = null,
        meta: DiscuzPageMeta = DiscuzCommonParser.parsePageMeta(doc),
    ): ThreadListPage {
        val (page, lastPage) = parsePagination(doc)
        val rules = RowSelectors()
        val allTbodies = doc.select("tbody")
        val separatorIndex = allTbodies.indexOfFirst { tbody ->
            tbody.selectFirst(rules.subject)?.text()?.trim() == FORUM_THREADS_SEPARATOR_TEXT
        }
        val hasThreadRows = allTbodies.any { it.hasAttr("id") }

        val threads = buildList {
            for ((tbodyIndex, tbody) in allTbodies.withIndex()) {
                if (tbody.id().isBlank()) continue
                val beforeSeparator = separatorIndex >= 0 && tbodyIndex < separatorIndex
                parseThreadRow(tbody, avatarBaseUrl, beforeSeparator, rules)?.let(::add)
            }
        }

        return ThreadListPage(
            threads = threads,
            hasThreadRows = hasThreadRows,
            page = page,
            lastPage = lastPage,
            meta = meta,
        )
    }

    // 每页编译一次。复杂选择器会暂存遍历状态，不在并发解析的页面间共享。
    private class RowSelectors {
        val subject = Selector.evaluatorOf("th.subject")
        val folder = Selector.evaluatorOf("td.folder")
        val icon = Selector.evaluatorOf("td.icon")
        val image = Selector.evaluatorOf("img")
        val title = Selector.evaluatorOf("span a")
        val type = Selector.evaluatorOf("em a")
        val author = Selector.evaluatorOf("td.author")
        val authorLink = Selector.evaluatorOf("cite a")
        val emphasis = Selector.evaluatorOf("em")
        val lastPostTime = Selector.evaluatorOf("td.lastpost em")
        val counts = Selector.evaluatorOf("td.nums")
        val strong = Selector.evaluatorOf("strong")
        val lastPostAuthor = Selector.evaluatorOf("td.lastpost cite")
        val attachment = Selector.evaluatorOf("img.attach")
        val page = Selector.evaluatorOf("span.threadpages a")
    }

    private fun parseThreadRow(
        tbody: Element,
        avatarBaseUrl: String?,
        beforeSeparator: Boolean,
        rules: RowSelectors,
    ): ThreadSummary? {
        val folderImg = tbody.selectFirst(rules.folder)?.selectFirst(rules.image)
        val folderImgSrc = folderImg?.attr("src").orEmpty()
        val folderImgAlt = folderImg?.attr("alt").orEmpty()
        val folderImgTitle = folderImg?.attr("title").orEmpty()
        val isSticky = beforeSeparator ||
            tbody.id().startsWith(STICKY_ID_PREFIX, ignoreCase = true) ||
            folderImgSrc.contains(STICKY_SRC_MARKER, ignoreCase = true) ||
            folderImgAlt.contains(STICKY_TEXT_MARKER) ||
            folderImgTitle.contains(STICKY_TEXT_MARKER)
        val isNew = folderImgSrc.contains(NEW_SRC_MARKER)

        val isPoll = tbody.selectFirst(rules.icon)
            ?.selectFirst(rules.image)
            ?.attr("src")
            ?.contains(POLL_SRC_MARKER) == true

        val subjectTh = tbody.selectFirst(rules.subject) ?: return null
        val titleLink = subjectTh.selectFirst(rules.title) ?: return null
        val tid = DiscuzUrlHelper.extractQueryParam(titleLink.attr("href"), "tid").orEmpty()
        val title = DiscuzTextDecoder.decodeDoubleEscapedEntities(titleLink.text())
        val titleStyle = titleLink.attr("style")
        val titleColor = DiscuzStyleParser.extractStyleColor(titleStyle)
        val isTitleBold = DiscuzStyleParser.isStyleBold(titleStyle)

        val typeElements = subjectTh.select(rules.type)
        val typeName = if (typeElements.isNotEmpty()) {
            DiscuzTextDecoder.decodeDoubleEscapedEntities(typeElements.text()).ifEmpty { null }
        } else {
            null
        }

        val authorTd = tbody.selectFirst(rules.author) ?: return null
        val authorLink = authorTd.selectFirst(rules.authorLink) ?: return null
        val author = authorLink.text()
        val userLink = authorLink.attr("href")
        if (userLink.length < MIN_USER_LINK_LENGTH) {
            return null
        }
        val authorId = DiscuzUrlHelper.extractQueryParam(userLink, "uid").orEmpty()
        val avatarUrl = DiscuzUrlHelper.avatarUrlForUid(authorId, avatarBaseUrl)

        val timeCreate = authorTd.selectFirst(rules.emphasis)?.let(DiscuzCommonParser::listTime) ?: return null
        val timeUpdate = tbody.selectFirst(rules.lastPostTime)?.let(DiscuzCommonParser::listTime)?.ifBlank { null }

        val numsTd = tbody.selectFirst(rules.counts) ?: return null
        val replyCountText = numsTd.selectFirst(rules.strong)?.text() ?: return null
        val viewCountText = numsTd.selectFirst(rules.emphasis)?.text() ?: return null

        val lastPostAuthor = tbody.selectFirst(rules.lastPostAuthor)?.text() ?: return null

        val withPic = tbody.select(rules.attachment).any { attach ->
            val src = attach.attr("src")
            src.isNotEmpty() && src.endsWith(ATTACH_IMAGE_SUFFIX)
        }

        val maxPage = extractThreadMaxPage(tbody, rules)

        return ThreadSummary(
            tid = tid,
            title = title,
            titleColor = titleColor,
            typeName = typeName,
            isSticky = isSticky,
            isNew = isNew,
            isPoll = isPoll,
            author = author,
            authorId = authorId,
            avatarUrl = avatarUrl,
            timeCreate = timeCreate,
            timeUpdate = timeUpdate,
            lastPostAuthor = lastPostAuthor,
            replyCountText = replyCountText,
            viewCountText = viewCountText,
            withPic = withPic,
            maxPage = maxPage,
            isTitleBold = isTitleBold,
        )
    }

    private fun extractThreadMaxPage(tbody: Element, rules: RowSelectors): Int {
        val lastPageLink = tbody.select(rules.page).lastOrNull() ?: return 1
        val pageParam = DiscuzUrlHelper.extractQueryParam(lastPageLink.attr("href"), "page") ?: return 1
        if (!pageParam.all { it in '0'..'9' }) return 1
        return pageParam.toIntOrNull()?.takeIf { it > 0 } ?: 1
    }

    /**
     * 解析版块分页栏 `div.pages`：
     * - `page` 取 `<strong>` 中的正整数页码（缺省 `1`）；
     * - `lastPage` 优先从 `<a>` 的 `href` 查询参数 `page=` 读取（遵循 Discuz! 实际可访问页数上限），
     *   若 `href` 不含正整数 `page=` 则回退读取文本数字，并与 `<strong>` 页码取最大值。
     */
    private fun parsePagination(doc: Document): Pair<Int, Int> {
        val pagesDiv = doc.firstMatch("div.pages_btns div.pages")
            ?: doc.firstMatch("div.pages")
            ?: return 1 to 1

        var currentPage = 1
        var lastPage = 1

        for (strong in pagesDiv.select("strong")) {
            val pageNum = DiscuzUrlHelper.extractFirstIntOrZero(strong.text())
            if (pageNum > 0) {
                currentPage = pageNum
                if (pageNum > lastPage) {
                    lastPage = pageNum
                }
            }
        }

        for (anchor in pagesDiv.select("a")) {
            val hrefPage = DiscuzUrlHelper.extractQueryParam(anchor.attr("href"), "page")
                ?.takeIf { it.all { ch -> ch in '0'..'9' } }
                ?.toIntOrNull()
                ?.takeIf { it > 0 }
            val pageNum = hrefPage ?: DiscuzUrlHelper.extractFirstIntOrZero(anchor.text())
            if (pageNum > lastPage) {
                lastPage = pageNum
            }
        }

        return currentPage to maxOf(lastPage, currentPage)
    }
}
