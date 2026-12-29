package net.jejer.hipda.parser.user

import net.jejer.hipda.parser.common.DiscuzCommonParser
import net.jejer.hipda.parser.common.DiscuzPageMeta
import net.jejer.hipda.parser.common.DiscuzTextDecoder
import net.jejer.hipda.parser.common.DiscuzUrlHelper
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/** 4D4Y（Discuz! 7.2）好友 / 关注条目（只读）。 */
data class BuddyItem(
    val uid: String,
    val username: String,
    val comment: String,
    val avatarUrl: String?,
)

sealed interface BuddyListParseResult {
    data class Success(val items: List<BuddyItem>) : BuddyListParseResult
    data object LoginRequired : BuddyListParseResult
    data class InvalidPage(val message: String? = null) : BuddyListParseResult
}

/**
 * 解析 `my.php?item=buddylist` 与 `my.php?item=buddylist&type=fans` 页面（只读）。
 *
 * - 备注严格从 `span[id=commenthide_<uid>]` 提取，规避 Discuz! 7.2 畸形 `<input ... onBlur="..."/ size="30">` 写法；
 * - 仅处理包含 `div.friendinfo h5.buddyname a` 的单元格，自动忽略末尾空 `<tr></tr>` 与奇数空 `<td>`。
 */
object BuddyListParser {
    private val UID_REGEX = Regex("""uid=(\d+)""")

    fun parse(
        html: String,
        avatarBaseUrl: String? = null,
    ): BuddyListParseResult = parse(Jsoup.parse(html), avatarBaseUrl)

    fun parse(
        doc: Document,
        avatarBaseUrl: String? = null,
        meta: DiscuzPageMeta = DiscuzCommonParser.parsePageMeta(doc),
    ): BuddyListParseResult {
        if (!meta.session.isLoggedIn || doc.selectFirst("form[action*='logging.php?action=login']") != null) {
            return BuddyListParseResult.LoginRequired
        }
        val tables = doc.select("table.datatable")
        if (tables.isEmpty()) {
            val error = meta.errorMessage?.trim()?.takeIf { it.isNotEmpty() }
            return if (error != null) BuddyListParseResult.InvalidPage(error)
            else BuddyListParseResult.Success(emptyList())
        }
        val items = doc.select("table.datatable td").mapNotNull { td ->
            val nameLink = td.selectFirst("div.friendinfo h5.buddyname a") ?: return@mapNotNull null
            val uid = UID_REGEX.find(nameLink.attr("href"))?.groupValues?.get(1) ?: return@mapNotNull null
            val username = DiscuzTextDecoder.decodeDoubleEscapedEntities(nameLink.text()).trim()
            if (username.isEmpty()) return@mapNotNull null
            val comment = td.selectFirst("span[id=commenthide_$uid]")?.text()?.let {
                DiscuzTextDecoder.decodeDoubleEscapedEntities(it).trim()
            }.orEmpty()
            val rawAvatar = td.selectFirst("div.friendavatar img")?.attr("src")
            val avatarUrl = DiscuzUrlHelper.normalizeAvatarUrl(rawAvatar)
                ?: DiscuzUrlHelper.avatarUrlForUid(uid, avatarBaseUrl)
            BuddyItem(
                uid = uid,
                username = username,
                comment = comment,
                avatarUrl = avatarUrl,
            )
        }
        return BuddyListParseResult.Success(items)
    }
}
