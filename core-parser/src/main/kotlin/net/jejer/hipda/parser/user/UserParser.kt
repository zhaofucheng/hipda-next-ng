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
    private const val MAX_PROFILE_SECTIONS = 2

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

        val detailBuilder = StringBuilder()
        val titles = doc.select("h3.blocktitle")
        var sectionIndex = 0
        for (titleEl in titles) {
            detailBuilder.append(DiscuzTextDecoder.decodeDoubleEscapedEntities(titleEl.text())).append("\n\n")
            if (sectionIndex == 0) {
                for (detailEl in doc.select("div.main div.s_clear ul.commonlist li")) {
                    detailBuilder.append(DiscuzTextDecoder.decodeDoubleEscapedEntities(detailEl.text())).append('\n')
                }
            }
            sectionIndex++
            detailBuilder.append('\n')
            if (sectionIndex >= MAX_PROFILE_SECTIONS) {
                break
            }
        }

        return UserProfile(
            uid = uid,
            username = username,
            isOnline = isOnline,
            avatarUrl = avatarUrl,
            formhash = formhash,
            detail = detailBuilder.toString(),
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
