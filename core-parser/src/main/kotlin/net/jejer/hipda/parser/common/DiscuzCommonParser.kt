package net.jejer.hipda.parser.common

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Discuz! 通用页头与公共元信息纯 JVM 解析器。
 * 所有方法均为纯函数，绝不修改调用方传入的 [Document] DOM。
 */
object DiscuzCommonParser {
    private val postTimestamp = Regex("""\d{4}-\d{1,2}-\d{1,2}\s+(?:[01]?\d|2[0-3]):[0-5]\d(?::[0-5]\d)?""")

    fun absoluteTime(value: String?): String? = value?.takeIf(postTimestamp::matches)

    /** 部分模板只显示日期或相对时间，完整时间放在对应时间栏的 title 中。 */
    internal fun listTime(em: Element): String {
        val visible = em.text()
        absoluteTime(visible)?.let { return it }
        val title = em.attr("title").ifBlank {
            if (em.childrenSize() == 0) "" else em.selectFirst("[title]")?.attr("title").orEmpty()
        }
        return absoluteTime(title.trim()) ?: visible
    }

    fun parsePageMeta(html: String): DiscuzPageMeta = parsePageMeta(Jsoup.parse(html))

    fun parsePageMeta(doc: Document): DiscuzPageMeta {
        val prompts = Prompts(doc)
        return DiscuzPageMeta(
            session = parseSession(doc),
            formhash = parseFormhash(doc) ?: parseLogoutFormhash(doc),
            errorMessage = parseErrorMessage(doc),
            promptCounts = prompts.counts,
            hasCompleteNotifyCounts = prompts.complete,
            hasPmCount = prompts.pm != null,
        )
    }

    fun parseSession(doc: Document): DiscuzSessionInfo {
        val umenu = doc.firstMatch("div#umenu") ?: doc.firstMatch("#umenu")
            ?: return DiscuzSessionInfo(isLoggedIn = false, uid = null, username = null)
        val isLoggedIn = umenu.html().contains("space.php")
        if (!isLoggedIn) {
            return DiscuzSessionInfo(isLoggedIn = false, uid = null, username = null)
        }
        val userLink = umenu.firstMatch("cite a.noborder")
            ?: umenu.firstMatch("cite a")
            ?: umenu.firstMatch("a[href*=space.php]")
        val rawUid = DiscuzUrlHelper.extractQueryParam(userLink?.attr("href"), "uid")
        val uid = rawUid?.takeIf { it.all { ch -> ch in '0'..'9' } }
        val username = userLink?.text()?.trim()?.ifEmpty { null }
        return DiscuzSessionInfo(
            isLoggedIn = true,
            uid = uid,
            username = username,
        )
    }

    /**
     * 解析表单内的 `formhash`（优先 `input[name=formhash]`，次选 `input#formhash`），
     * 与旧 `HiParser.parseFormhash` 对齐。
     */
    fun parseFormhash(doc: Document): String? {
        val byName = doc.firstMatch("input[name=formhash]")
        if (byName != null) {
            return byName.attr("value").trim().ifEmpty { null }
        }
        val byId = doc.firstMatch("input#formhash")
        if (byId != null) {
            return byId.attr("value").trim().ifEmpty { null }
        }
        return null
    }

    /**
     * 从 `#umenu` 的退出等链接中提取 `formhash`（对齐旧 `HiParser.parseUserInfo`）。
     */
    fun parseLogoutFormhash(doc: Document): String? {
        for (link in doc.select("#umenu a")) {
            val hash = DiscuzUrlHelper.extractQueryParam(link.attr("href"), "formhash")
            if (!hash.isNullOrBlank()) return hash
        }
        return null
    }

    /**
     * 解析 `div.alert_error` 错误提示，排除其中 `<a>` 标签文本，但不修改传入 [doc] DOM。
     */
    fun parseErrorMessage(doc: Document): String? {
        val errorElement = doc.firstMatch("div.alert_error") ?: return null
        val cloned = errorElement.clone()
        cloned.select("a").remove()
        return DiscuzTextDecoder.decodeDoubleEscapedEntities(cloned.text())
    }

    /**
     * 解析 `div.promptcontent` 内 5 项提醒计数。
     */
    fun parsePromptCounts(doc: Document): PromptCounts = Prompts(doc).counts

    private class Prompts(doc: Document) {
        private val root = doc.firstMatch("div.promptcontent")
        val pm = count("prompt_pm")
        private val system = count("prompt_systempm")
        private val friend = count("prompt_friend")
        private val thread = count("prompt_threads")
        val complete = system != null && friend != null && thread != null
        val counts = PromptCounts(pm ?: 0, count("prompt_announcepm") ?: 0, system ?: 0, friend ?: 0, thread ?: 0)

        private fun count(id: String): Int? {
            val text = root?.firstMatch("a#$id")?.text() ?: return null
            return text.substringAfter('(', "").substringBefore(')', "").trim().toIntOrNull()?.takeIf { it >= 0 }
        }
    }
}
