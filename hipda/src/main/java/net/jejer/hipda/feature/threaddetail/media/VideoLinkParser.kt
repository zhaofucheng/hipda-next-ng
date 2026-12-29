package net.jejer.hipda.feature.threaddetail.media

import net.jejer.hipda.feature.common.SafeLinkPolicy
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 列表和正文只做本地解析。B 站短链点按后再解析，番剧和直播保留原网址。 */
object VideoLinkParser {
    private val shortCode = Regex("[a-zA-Z0-9_-]{1,64}")
    private val bvId = Regex("""(?i)BV[0-9a-z]{10}""")
    private val avPath = Regex("""(?i)/video/av([0-9]+)(?:/|$)""")
    private val bangumiPath = Regex("""(?i)/bangumi/play/((?:ep|ss)[1-9][0-9]*)/?""")
    private val livePath = Regex("""/(?:blanc/)?([1-9][0-9]*)/?""")
    private val youtubeId = Regex("""[A-Za-z0-9_-]{11}""")
    private val youtubePaths = setOf("shorts", "embed", "live")
    private val timestamp = Regex("""(?i)(?:([0-9]{1,10})h)?(?:([0-9]{1,10})m)?(?:([0-9]{1,10})s)?""")
    private val acfunPath = Regex("""(?i)/v/ac([0-9]+)""")
    private val directExtensions = setOf("mp4", "m3u8", "webm", "mov")

    fun parse(rawUrl: String?): ParsedVideoLink? {
        val safeUrl = SafeLinkPolicy.sanitizeHttpUrl(rawUrl) ?: return null
        val url = safeUrl.toHttpUrlOrNull() ?: return null
        val host = url.host
        val path = url.encodedPath
        when {
            host == "b23.tv" -> {
                val code = path.removePrefix("/").removeSuffix("/")
                if (!shortCode.matches(code) || url.port != HttpUrl.defaultPort(url.scheme)) return null
                return ParsedVideoLink(VideoPlatform.BILIBILI, safeUrl, "b23.tv/$code", shortCode = code)
            }
            host == "bilibili.com" || host.endsWith(".bilibili.com") -> {
                parseBilibili(url)?.let { return it }
            }
            host == "youtu.be" || host == "youtube.com" || host.endsWith(".youtube.com") ||
                host == "www.youtube-nocookie.com" -> {
                val id = when {
                    host == "youtu.be" -> url.pathSegments.first()
                    url.pathSegments.first() in youtubePaths -> url.pathSegments.getOrNull(1)
                    else -> url.queryParameter("v")
                }
                if (id != null && youtubeId.matches(id)) return youtube(url, id)
            }
            host == "acfun.cn" || host.endsWith(".acfun.cn") -> {
                acfunPath.find(path)?.groupValues?.get(1)?.let { id ->
                    return ParsedVideoLink(
                        VideoPlatform.ACFUN, safeUrl, "ac$id",
                        embedUrl = "https://www.acfun.cn/player/ac$id",
                    )
                }
            }
        }
        if (path.substringAfterLast('.', "").lowercase() !in directExtensions) return null
        return ParsedVideoLink(VideoPlatform.DIRECT, safeUrl, path.substringAfterLast('/'), directVideoUrl = safeUrl)
    }

    private const val BV_XOR_CODE = 23442827791579L
    private const val BV_MAX_AID = 1L shl 51
    private const val BV_BASE = 58L
    private const val BV_ALPHABET = "FcwAPNKTMug3GV5Lj7EJnHpWsx4tb8haYeviqBz6rkCy12mUSDQX9RdoZf"

    /** Pure local Bilibili av -> BV1 conversion (2023+ algorithm). */
    internal fun avToBv(aid: Long): String {
        val bytes = "BV1000000000".toCharArray()
        var bvIdx = bytes.lastIndex
        var tmp = (BV_MAX_AID or aid) xor BV_XOR_CODE
        while (tmp != 0L && bvIdx >= 3) {
            bytes[bvIdx--] = BV_ALPHABET[(tmp % BV_BASE).toInt()]
            tmp /= BV_BASE
        }
        bytes[3] = bytes[9].also { bytes[9] = bytes[3] }
        bytes[4] = bytes[7].also { bytes[7] = bytes[4] }
        return String(bytes)
    }

    internal fun extractBilibiliAid(rawUrl: String?): String? {
        val url = SafeLinkPolicy.sanitizeHttpUrl(rawUrl)?.toHttpUrlOrNull() ?: return null
        val playerAid = url.queryParameter("aid")?.takeIf { it.isDecimal() && (it.toLongOrNull() ?: 0L) > 0 }
        if (playerAid != null) return playerAid
        return avPath.find(url.encodedPath)?.groupValues?.get(1)?.takeIf { it.isDecimal() && (it.toLongOrNull() ?: 0L) > 0 }
    }

    private fun parseBilibili(url: HttpUrl): ParsedVideoLink? {
        val path = url.encodedPath
        if (url.host == "live.bilibili.com") {
            val room = livePath.matchEntire(path)?.groupValues?.get(1) ?: return null
            return ParsedVideoLink(VideoPlatform.BILIBILI, url.toString(), "直播 $room")
        }
        bangumiPath.matchEntire(path)?.let {
            return ParsedVideoLink(VideoPlatform.BILIBILI, url.toString(), it.groupValues[1])
        }
        val player = url.host == "player.bilibili.com" && path == "/player.html"
        val bvid = if (player) {
            url.queryParameter("bvid")?.takeIf(bvId::matches)
        } else {
            url.pathSegments.firstOrNull(bvId::matches)
        }
        val rawAid = if (player) url.queryParameter("aid") else avPath.find(path)?.groupValues?.get(1)
        val aidLong = rawAid?.takeIf { it.isDecimal() }?.toLongOrNull()?.takeIf { it in 1L until BV_MAX_AID }
        val resolvedBvid = bvid ?: aidLong?.let(::avToBv)
        val id = resolvedBvid ?: rawAid?.takeIf { it.isDecimal() && (it.toLongOrNull() ?: 0L) > 0 } ?: return null
        val parameter = if (resolvedBvid != null) "bvid" else "aid"
        val part = url.queryParameter("p").positiveInt()
            ?: if (player) url.queryParameter("page").positiveInt() else null
        val cid = if (player) url.queryParameter("cid")?.takeIf { it.isDecimal() && (it.toLongOrNull() ?: 0L) > 0 } else null
        val time = url.queryParameter("t").positiveInt()
        val options = buildList {
            if (cid != null) add("cid=$cid") else if (part != null) add("p=$part")
            if (time != null) add("t=$time")
        }.joinToString("&")
        return ParsedVideoLink(
            platform = VideoPlatform.BILIBILI,
            originalUrl = url.toString(),
            videoIdOrLabel = bvid ?: rawAid?.let { "av$it" } ?: id,
            // 移动播放器只把字面量 true 识别为开启，弹幕开关也与桌面版不同；av 统一转 bvid 减少重定向。
            embedUrl = "https://player.bilibili.com/player.html?$parameter=$id&danmaku=0&danmakuClosed=true&autoplay=true" +
                if (options.isEmpty()) "" else "&$options",
            appDeepLink = "bilibili://video/${bvid ?: rawAid ?: id}" + if (options.isEmpty()) "" else "?$options",
        )
    }

    private fun youtube(url: HttpUrl, id: String): ParsedVideoLink {
        val start = youtubeSeconds(url.queryParameter("t"))
            ?: url.queryParameter("start").positiveInt()
            ?: youtubeSeconds(url.fragment?.takeIf { it.startsWith("t=") }?.drop(2)?.substringBefore('&'))
        return ParsedVideoLink(
            platform = VideoPlatform.YOUTUBE,
            originalUrl = url.toString(),
            videoIdOrLabel = id,
            embedUrl = "https://www.youtube-nocookie.com/embed/$id?autoplay=1&playsinline=1" +
                if (start == null) "" else "&start=$start",
            coverUrl = "https://i.ytimg.com/vi/$id/hqdefault.jpg",
            appDeepLink = if (start == null) "vnd.youtube:$id" else "https://www.youtube.com/watch?v=$id&t=$start",
        )
    }

    private fun youtubeSeconds(raw: String?): Int? {
        if (raw.isNullOrEmpty()) return null
        raw.positiveInt()?.let { return it }
        val (h, m, s) = timestamp.matchEntire(raw)?.destructured ?: return null
        val total = (h.toLongOrNull() ?: 0L) * 3600 + (m.toLongOrNull() ?: 0L) * 60 + (s.toLongOrNull() ?: 0L)
        return total.takeIf { it in 1..Int.MAX_VALUE.toLong() }?.toInt()
    }

    private fun String.isDecimal() = isNotEmpty() && all { it in '0'..'9' }

    private fun String?.positiveInt() = this?.takeIf { it.isDecimal() }?.toIntOrNull()?.takeIf { it > 0 }
}
