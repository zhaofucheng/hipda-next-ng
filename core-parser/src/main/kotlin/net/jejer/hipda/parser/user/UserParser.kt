package net.jejer.hipda.parser.user

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import net.jejer.hipda.parser.common.DiscuzCommonParser
import net.jejer.hipda.parser.common.DiscuzPageMeta
import net.jejer.hipda.parser.common.DiscuzTextDecoder
import net.jejer.hipda.parser.common.DiscuzUrlHelper
import net.jejer.hipda.parser.common.firstMatch
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/**
 * 用户资料页与黑名单页纯 JVM 解析器（对照旧 `HiParser.java:726-784, 806-825`）。
 */
object UserParser {

    private const val EMPTY_BLACKLIST_MARKER = "暂无数据"
    private const val ERROR_BLACKLIST_DATA = "黑名单数据解析错误"
    private const val ERROR_INVALID_PAGE = "页面解析错误"
    private val privateAddress = Regex("""^(?:注册|上次访问|最后访问)\s*IP(?:地址)?\s*[:：]""", RegexOption.IGNORE_CASE)
    private val groupLabel = Regex("""^用户组\s*[:：]\s*(管理员|管理猿|超级版主|版主)$""")

    fun parseUserInfo(html: String): UserProfile = parseUserInfo(Jsoup.parse(html))

    fun parseUserInfo(doc: Document, meta: DiscuzPageMeta = DiscuzCommonParser.parsePageMeta(doc)): UserProfile {
        val username = doc.firstMatch("div#profilecontent div.itemtitle h1")
            ?.text()
            ?.trim()
            ?.ifEmpty { null }
        val isOnline = doc.firstMatch("div#profilecontent div.itemtitle img")
            ?.attr("src")
            ?.contains("online") == true
        val uid = doc.firstMatch("div#profilecontent div.itemtitle ul li")
            ?.let { DiscuzUrlHelper.middleString(it.text(), "(UID:", ")").trim().ifEmpty { null } }
        val avatarUrl = doc.firstMatch("div.side div.profile_side div.avatar img")
            ?.attr("src")
            ?.trim()
            ?.ifEmpty { null }
        val formhash = DiscuzCommonParser.parseLogoutFormhash(doc)

        val profile = doc.firstMatch("#profilecontent")?.takeIf { it.selectFirst("h3.blocktitle") != null }
            ?: doc.firstMatch("div.main")
        val fields = mutableListOf<String>()
        var managementRole: String? = null
        for (element in profile?.select("h3.blocktitle, div.s_clear ul.commonlist li, p").orEmpty()) {
            val text = DiscuzTextDecoder.decodeDoubleEscapedEntities(element.text()).trim()
            if (text.isBlank() || privateAddress.containsMatchIn(text)) continue
            when (element.tagName()) {
                "h3" -> {
                    if (text.startsWith("信用评价")) continue
                    // 身份只来自站点的用户组标题，不允许签名、备注等普通文本触发徽标。
                    val group = groupLabel.matchEntire(text)?.groupValues?.get(1)
                    if (group != null) {
                        managementRole = if (group == "管理猿") "管理员" else group
                        continue
                    }
                    if (text.startsWith("用户组") || text.startsWith("积分")) {
                        fields += text
                    } else if (fields.isEmpty()) {
                        fields += "$text\n"
                    }
                }
                "p" -> if (text.startsWith("在线时间")) fields += text
                else -> fields += text
            }
        }

        return UserProfile(
            uid = uid,
            username = username,
            isOnline = isOnline,
            avatarUrl = avatarUrl,
            formhash = formhash,
            detail = fields.joinToString("\n"),
            managementRole = managementRole,
            meta = meta,
        )
    }

    fun parseBlacklist(html: String): BlacklistParseResult = parseBlacklist(Jsoup.parse(html))

    fun parseBlacklist(doc: Document): BlacklistParseResult {
        val blacklistDivs = doc.select("div.blacklist")
        if (blacklistDivs.isEmpty()) {
            return BlacklistParseResult.InvalidPage(ERROR_INVALID_PAGE)
        }

        val usernames = LinkedHashSet<String>()
        for (anchor in blacklistDivs.select("ul.commonlist a")) {
            val spaceUrl = anchor.attr("href")
            if (spaceUrl.substringBefore('?').substringAfterLast('/') == "space.php") {
                val rawUsername = DiscuzUrlHelper.extractQueryParam(spaceUrl, "username")
                val anchorText = anchor.text().trim()
                val decoded = rawUsername?.let { decodeDiscuzUsernameParam(it, anchorText) }
                    ?.let(DiscuzTextDecoder::decodeDoubleEscapedEntities)
                    ?.trim()
                val username = decoded?.takeIf { it.isNotBlank() } ?: anchorText.takeIf { name ->
                    DiscuzUrlHelper.isValidId(DiscuzUrlHelper.extractQueryParam(spaceUrl, "uid")) &&
                        name.isNotBlank() && name.none(Char::isWhitespace) && !name.contains("…")
                }
                if (username != null) usernames.add(username)
            }
        }

        if (usernames.isEmpty()) {
            return if (blacklistDivs.text().contains(EMPTY_BLACKLIST_MARKER)) {
                BlacklistParseResult.Success(usernames = emptyList(), isEmptyConfirmed = true)
            } else {
                BlacklistParseResult.InvalidPage(ERROR_BLACKLIST_DATA)
            }
        }

        return BlacklistParseResult.Success(
            usernames = usernames.toList(),
            isEmptyConfirmed = false,
        )
    }

    private fun decodeDiscuzUsernameParam(raw: String, anchorHint: String = ""): String {
        if (!raw.contains('%') && !raw.contains('+')) return raw
        val bytes = ByteArray(raw.length)
        var outIdx = 0
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            when {
                ch == '+' -> {
                    bytes[outIdx++] = ' '.code.toByte()
                    i++
                }
                ch == '%' && i + 2 < raw.length -> {
                    val hi = raw[i + 1].digitToIntOrNull(16)
                    val lo = raw[i + 2].digitToIntOrNull(16)
                    if (hi != null && lo != null) {
                        bytes[outIdx++] = ((hi shl 4) or lo).toByte()
                        i += 3
                    } else {
                        bytes[outIdx++] = ch.code.toByte()
                        i++
                    }
                }
                ch.code < 0x80 -> {
                    bytes[outIdx++] = ch.code.toByte()
                    i++
                }
                else -> {
                    return runCatching {
                        java.net.URLDecoder.decode(raw, "GB18030")
                    }.getOrDefault(raw)
                }
            }
        }
        val slice = bytes.copyOf(outIdx)
        val gbkDecoded = runCatching { String(slice, Charset.forName("GB18030")) }.getOrNull()
        val utf8Decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val utf8Decoded = runCatching { utf8Decoder.decode(ByteBuffer.wrap(slice)).toString() }.getOrNull()
        val hintPrefix = anchorHint.substringBefore('…').trim()
        return when {
            hintPrefix.isNotEmpty() && utf8Decoded != null && utf8Decoded.startsWith(hintPrefix) &&
                (gbkDecoded == null || !gbkDecoded.startsWith(hintPrefix)) -> utf8Decoded
            gbkDecoded != null -> gbkDecoded
            utf8Decoded != null -> utf8Decoded
            else -> raw
        }
    }
}
