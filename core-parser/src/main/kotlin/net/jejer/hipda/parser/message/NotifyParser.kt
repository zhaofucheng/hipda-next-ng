package net.jejer.hipda.parser.message

import net.jejer.hipda.parser.common.DiscuzCommonParser
import net.jejer.hipda.parser.common.DiscuzTextDecoder
import net.jejer.hipda.parser.common.DiscuzUrlHelper
import net.jejer.hipda.parser.common.firstMatch
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * 提醒列表（`notice.php`）纯 JVM 解析器（对照旧 `HiParser.java:278-452`）。
 * 绝不修改调用方传入的 [Document] DOM，也不耦合 Android 本地系统头像文件路径。
 */
object NotifyParser {

    private const val TITLE_SYSTEM = "系统信息"
    private const val TITLE_FRIEND = "好友信息"
    private const val PHRASE_FAVORITE_REPLY = "回复了您关注的主题"
    private const val PHRASE_THREAD_REPLY = "回复了您的帖子 "

    fun parseNotifyList(html: String, avatarBaseUrl: String? = null): NotifyListPage =
        parseNotifyList(Jsoup.parse(html), avatarBaseUrl)

    fun parseNotifyList(doc: Document, avatarBaseUrl: String? = null): NotifyListPage {
        val meta = DiscuzCommonParser.parsePageMeta(doc)
        // A page may contain one sibling feed per day. Ignore lists embedded in a summary or sidebar.
        val content = doc.selectFirst(".content ul.feed")?.closest(".content") ?: doc
        val feeds = content.select("ul.feed").filter { it.parents().none { parent -> parent.hasClass("feed") || parent.hasClass("sidebar") } }
        val items = buildList {
            for (feed in feeds) for (li in feed.children()) {
                if (li.tagName() != "li") continue
                val root = li.children().firstOrNull { it.tagName() == "div" } ?: continue
                val parsed = when {
                    root.hasClass("f_thread") -> parsePostNotice(root, NotifyKind.THREAD, avatarBaseUrl)
                    root.hasClass("f_quote") -> parsePostNotice(root, NotifyKind.QUOTE, avatarBaseUrl)
                    root.hasClass("f_reply") -> parsePostNotice(root, NotifyKind.REPLY, avatarBaseUrl)
                    root.hasClass("f_manage") -> parseSystemInfo(root)
                    root.hasClass("f_buddy") -> parseFriendInfo(root, avatarBaseUrl)
                    else -> null
                }
                if (parsed != null) add(parsed)
            }
        }
        return NotifyListPage(items = items, meta = meta, hasFeedContainer = feeds.isNotEmpty())
    }

    private fun hasNewIcon(root: Element): Boolean =
        root.select("img[src]").any {
            DiscuzUrlHelper.isNewPmIcon(it.attr("src")) && it.closest(".summary") == null
        } || root.parent()?.children()?.any {
            it.tagName() == "img" && DiscuzUrlHelper.isNewPmIcon(it.attr("src"))
        } == true

    private fun parsePostNotice(root: Element, kind: NotifyKind, avatarBaseUrl: String?): NotifyItem? {
        val isThread = kind == NotifyKind.THREAD
        val names = if (isThread) StringBuilder() else null
        var author: String? = null
        var authorUid: String? = null
        var title = ""
        var tid: String? = null
        var pid: String? = null
        for (anchor in root.select("a[href]")) {
            if (anchor.closest(".summary") != null) continue
            val href = anchor.attr("href")
            if (href.contains("space.php")) {
                if (names != null) {
                    if (title.isBlank()) names.append(anchor.text()).append(' ')
                } else {
                    authorUid = DiscuzUrlHelper.extractQueryParam(href, "uid")
                    author = anchor.text()
                }
                continue
            }
            // 标题链接和「查看」链接分别提供 TID 和 PID 时，只合并同一主题的目标。
            val redirect = href.contains("redirect.php?")
            if (!redirect && !href.contains("viewthread.php?")) continue
            val target = DiscuzUrlHelper.extractQueryParam(href, "ptid") ?: DiscuzUrlHelper.extractQueryParam(href, "tid")
            if (tid != null && target != null && tid != target) continue
            if (tid == null) tid = target
            if (pid == null || redirect) pid = DiscuzUrlHelper.extractQueryParam(href, "pid") ?: pid
            if (!redirect || (isThread && title.isBlank())) {
                title = DiscuzTextDecoder.decodeDoubleEscapedEntities(anchor.text())
            }
            if (isThread && title.isNotBlank() && pid != null && tid != null) break
        }
        if (tid.isNullOrBlank() && pid.isNullOrBlank()) return null
        if (isThread && title.isBlank()) return null

        var quoteOriginal: String? = null
        var quoteReply: String? = null
        var info = ""
        val summaryElement = if (isThread) null else root.firstMatch(".summary")
        if (names != null) {
            names.append(if (root.text().contains(PHRASE_FAVORITE_REPLY)) PHRASE_FAVORITE_REPLY else PHRASE_THREAD_REPLY)
            info = DiscuzTextDecoder.decodeDoubleEscapedEntities(names.toString())
        } else if (summaryElement != null) {
            val ddElements = summaryElement.select("dd")
            if (ddElements.size == 2) {
                val originalText = DiscuzTextDecoder.decodeDoubleEscapedEntities(ddElements[0].text())
                val replyText = DiscuzTextDecoder.decodeDoubleEscapedEntities(ddElements[1].text())
                quoteOriginal = originalText
                quoteReply = replyText
                info = "<u>您的帖子:</u>$originalText<br><u>${author.orEmpty()} 说:</u>$replyText"
            } else {
                info = DiscuzTextDecoder.decodeDoubleEscapedEntities(summaryElement.text())
            }
        }

        if (title.isBlank() && info.isBlank()) return null
        return NotifyItem(
            kind = kind,
            title = title,
            info = info,
            author = author,
            authorUid = authorUid,
            avatarUrl = DiscuzUrlHelper.avatarUrlForUid(authorUid, avatarBaseUrl),
            tid = tid,
            pid = pid,
            time = root.firstMatch("em")?.let(DiscuzCommonParser::listTime),
            isNew = hasNewIcon(root),
            quoteOriginal = quoteOriginal,
            quoteReply = quoteReply,
        )
    }

    // Keep absolute dates in existing keys, but never hash relative times embedded in a notice body.
    private fun noticeBody(root: Element, stripFriendAction: Boolean = false): Pair<String, String?> {
        val copy = root.clone()
        if (stripFriendAction) copy.select("a").getOrNull(1)?.remove()
        val timestamp = copy.firstMatch("em")
        val relative = timestamp?.text()?.takeIf {
            it.endsWith("前") || it == "刚刚" || it.startsWith("昨天") || it.startsWith("前天") || it.startsWith("今天")
        }
        if (relative != null) timestamp.remove()
        return DiscuzTextDecoder.decodeDoubleEscapedEntities(copy.text()) to relative
    }

    private fun parseSystemInfo(root: Element): NotifyItem {
        val (info, time) = noticeBody(root)
        val target = root.select("a[href]").firstOrNull {
            it.attr("href").contains("viewthread.php") || it.attr("href").contains("redirect.php")
        }?.attr("href")
        val tid = DiscuzUrlHelper.extractQueryParam(target, "tid") ?: DiscuzUrlHelper.extractQueryParam(target, "ptid")
        return NotifyItem(
            kind = NotifyKind.SYSTEM,
            title = TITLE_SYSTEM,
            info = info,
            author = null,
            authorUid = null,
            avatarUrl = null,
            tid = tid,
            pid = DiscuzUrlHelper.extractQueryParam(target, "pid"),
            time = time,
            isNew = hasNewIcon(root),
        )
    }

    private fun parseFriendInfo(root: Element, avatarBaseUrl: String?): NotifyItem {
        val anchors = root.select("a")
        var author: String? = null
        var authorUid: String? = null
        var avatarUrl: String? = null
        if (anchors.isNotEmpty()) {
            val firstAnchor = anchors[0]
            authorUid = DiscuzUrlHelper.extractQueryParam(firstAnchor.attr("href"), "uid")
            author = firstAnchor.text()
            avatarUrl = DiscuzUrlHelper.avatarUrlForUid(authorUid, avatarBaseUrl)
        }

        val (info, time) = noticeBody(root, stripFriendAction = true)
        return NotifyItem(
            kind = NotifyKind.FRIEND,
            title = TITLE_FRIEND,
            info = info,
            author = author,
            authorUid = authorUid,
            avatarUrl = avatarUrl,
            tid = null,
            pid = null,
            time = time,
            isNew = hasNewIcon(root),
        )
    }
}
