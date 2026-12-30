package net.jejer.hipda.feature.threaddetail.media

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import kotlinx.coroutines.launch
import net.jejer.hipda.R
import net.jejer.hipda.feature.common.LocalPaneSnackbarController
import net.jejer.hipda.feature.common.PaneSnackbarTarget
import net.jejer.hipda.feature.common.SafeLinkPolicy
import net.jejer.hipda.feature.common.contentAccentOn
import net.jejer.hipda.parser.threaddetail.InlineSpan
import net.jejer.hipda.parser.threaddetail.ThreadDetailParser
import net.jejer.hipda.parser.threaddetail.ThreadDetailParser.PlainTextLink
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.copyPlainTextToClipboard
import net.jejer.hipda.ui.designsystem.feedback.rememberHiHaptics
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

enum class ExternalSharePlatform(
    val displayName: String,
    val badgeText: String,
    val brandColor: Color,
    val targetPackages: List<String>,
) {
    XIAOHONGSHU("小红书", "红", Color(0xFFFF2442), listOf("com.xingin.xhs")),
    XIANYU("闲鱼", "鱼", Color(0xFFFFC300), listOf("com.taobao.idlefish")),
    TAOBAO("淘宝", "淘", Color(0xFFFF5000), listOf("com.taobao.taobao")),
    HONGGUO("红果短剧", "果", Color(0xFFFF3B30), listOf("com.phoenix.read", "com.kylin.read")),
    DOUYIN("抖音", "抖", Color(0xFF161823), listOf("com.ss.android.ugc.aweme", "com.ss.android.ugc.aweme.lite")),
    JD("京东", "京", Color(0xFFE1251B), listOf("com.jingdong.app.mall")),
    SMZDM("什么值得买", "值", Color(0xFFE62828), listOf("com.smzdm.client.android")),
    PINDUODUO("拼多多", "拼", Color(0xFFE02E24), listOf("com.xunmeng.pinduoduo")),
    WEIBO("微博", "微", Color(0xFFE6162D), listOf("com.sina.weibo")),
    ZHIHU("知乎", "知", Color(0xFF0066FF), listOf("com.zhihu.android")),
}

@Immutable
data class ParsedExternalShare(
    val platform: ExternalSharePlatform,
    val title: String,
    val shareText: String,
    val targetUrl: String?,
    val appDeepLink: String?,
    val tokenSnippet: String?,
)

/**
 * 帖内第三方分享文案 / 短链 / 口令识别器：
 * - 同时覆盖 `InlineSpan.Plain` 与 `InlineSpan.Link`（如带前导标题的完整小红书/闲鱼/淘宝分享文案）；
 * - 区分共用短链域名 `m.tb.cn` / `e.tb.cn`（结合上下文 `【闲鱼】` vs `【淘宝】` 归属）；
 * - 仅在用户主动点击时写入剪贴板或拉起 App。
 */
object ExternalShareParser {

    private val PLATFORM_TAG_REGEX = Regex("""【\s*(?:闲鱼|淘宝|天猫|小红书|抖音|红果(?:免费)?短剧|京东|什么值得买|拼多多|微博|知乎)\s*】""")
    private val WHITESPACE_REGEX = Regex("""\s+""")
    private val JD_ITEM_PATH = Regex("""/[0-9]+\.html/?""")
    private val JD_MOBILE_PATH = Regex("""/(?:product/)?[0-9]+\.html/?""")
    private val SMZDM_DEAL_HOSTS = setOf("www.smzdm.com", "m.smzdm.com", "smzdm.com")
    private val SMZDM_DEAL_PATH = Regex("""/p/[1-9][0-9]{0,17}/?""")
    private val SMZDM_CONTENT_PATH = Regex("""/p/[a-zA-Z0-9]{5,18}/?""")
    private val SHORT_CODE_PATH = Regex("""/[a-zA-Z0-9_-]+/?""")
    private val PDD_HOSTS = setOf(
        "yangkeduo.com", "www.yangkeduo.com", "mobile.yangkeduo.com",
        "pinduoduo.com", "www.pinduoduo.com", "mobile.pinduoduo.com",
    )
    private val PDD_GOODS_PATH = Regex("""/goods[12]?\.html""")
    private val NUMERIC_ID = Regex("""[0-9]+""")
    private val WEIBO_POST_PATH = Regex("""/[0-9]+/[a-zA-Z0-9]+/?""")
    private val WEIBO_MOBILE_PATH = Regex("""/(?:status|detail)/[a-zA-Z0-9]+/?""")
    private val ZHIHU_QUESTION_PATH = Regex("""/question/[0-9]+(?:/answer/[0-9]+)?/?""")
    private val ZHIHU_ARTICLE_PATH = Regex("""/p/[0-9]+/?""")
    private val XHS_NOTE_PATH = Regex("""/(?:explore|discovery/item|notes)/[a-zA-Z0-9_-]+/?""")
    private val SHARE_CODE_REGEX = Regex("""【#@红果[^】]{2,80}】|#@[^#\n]{4,60}#|[￥₴《₤€$¢¥🔐][0-9A-Za-z]{6,18}[￥₴《₤€$¢¥🔐/]""")
    private val QUOTED_TITLE_REGEX = Regex("""「([^」]{2,60})」""")
    private val XHS_NOISE_REGEX = Regex("""(?:戳进|打开|复制后打开|打开\s*)【?\s*小红书\s*】?.*$""")
    private val TB_NOISE_REGEX = Regex("""(?:打开|复制后打开|复制整段).*?(?:【?(?:闲鱼|淘宝|天猫)】?|App|APP).*$""")
    private val HONGGUO_NOISE_REGEX = Regex("""(?:戳进|打开|复制后打开|复制整段|来).*?(?:【?\s*红果(?:免费)?短剧\s*】?|红果(?:APP|App)).*$""")
    private val XIANYU_MARKER_REGEX = Regex("""【\s*闲鱼\s*】|闲鱼\s*(?:二手|APP|App|口令|链接|打开)|(?:来自|我在)闲鱼""")
    private val TAOBAO_MARKER_REGEX = Regex("""【\s*(?:淘宝|天猫)\s*】|淘口令|淘宝\s*(?:APP|App|打开)|天猫\s*(?:APP|App)""")
    private val HONGGUO_MARKER_REGEX = Regex("""【\s*红果(?:免费)?短剧\s*】|红果(?:免费)?短剧|红果\s*(?:APP|App|短剧|口令|链接|打开)""")

    fun parseText(
        rawText: String,
        excludedUrls: Set<String> = emptySet(),
    ): List<ParsedExternalShare> = extractFromSpans(listOf(InlineSpan.Plain(rawText)), excludedUrls)

    fun extractFromSpans(
        spans: List<InlineSpan>,
        excludedUrls: Set<String> = emptySet(),
    ): List<ParsedExternalShare> {
        if (spans.isEmpty()) return emptyList()
        // 只在纯文本内推断 URL 边界。已有链接以实际目标为准，不将标签或紧邻正文当成 URL 的一部分。
        val links = ArrayList<PlainTextLink>()
        val text = buildString {
            for (span in spans) {
                when (span) {
                    is InlineSpan.Plain -> {
                        for (link in ThreadDetailParser.findPlainTextLinks(span.text)) {
                            if (!link.isEmail) links.add(link.copy(start = length + link.start))
                        }
                        append(span.text)
                    }
                    is InlineSpan.Link -> {
                        if (span.label.isNotBlank() && span.label != span.url) {
                            append(span.label).append(' ')
                        }
                        links.add(PlainTextLink(length, span.url))
                        append(span.url)
                    }
                    InlineSpan.LineBreak -> append('\n')
                    else -> Unit
                }
            }
        }
        if (text.isBlank()) return emptyList()

        val results = ArrayList<ParsedExternalShare>(2)
        val seenKeys = HashSet<String>()

        // 1. 逐段/整段按 URL 识别第三方平台分享链接
        for (match in links) {
            val safeUrl = SafeLinkPolicy.sanitizeHttpUrl(match.value) ?: continue
            if (safeUrl in excludedUrls) continue
            val httpUrl = safeUrl.toHttpUrlOrNull() ?: continue
            val surrounding = extractContextAround(text, match.start, match.start + match.value.length)
            val platform = classifyUrlPlatform(httpUrl, surrounding) ?: continue

            val key = "${platform.name}:$safeUrl"
            if (!seenKeys.add(key)) continue

            val deepLink = when (platform) {
                ExternalSharePlatform.TAOBAO -> {
                    val itemId = httpUrl.queryParameter("id")?.takeIf { it.all(Char::isDigit) && it.length in 6..18 }
                    itemId?.let { "taobao://item.taobao.com/item.htm?id=$it" }
                }
                // 好价才有 youhui 路由。社区、百科、众测即使是数字 ID 也须保留各自的原链接。
                ExternalSharePlatform.SMZDM -> if (httpUrl.host in SMZDM_DEAL_HOSTS) {
                    "smzdm://youhui/${httpUrl.pathSegments[1]}"
                } else null
                else -> null
            }
            val token = SHARE_CODE_REGEX.find(surrounding)?.value?.trim()
            val cleanTitle = extractCleanTitle(surrounding, match.value, token, platform)

            results.add(
                ParsedExternalShare(
                    platform = platform,
                    title = cleanTitle,
                    shareText = surrounding.ifBlank { safeUrl },
                    targetUrl = safeUrl,
                    appDeepLink = deepLink,
                    tokenSnippet = token,
                ),
            )
        }

        // 2. 兜底识别无 URL 的纯口令（如闲鱼口令 / 淘口令）
        if (results.isEmpty()) {
            val codeMatch = SHARE_CODE_REGEX.find(text)
            if (codeMatch != null) {
                val platform = when {
                    XIANYU_MARKER_REGEX.containsMatchIn(text) -> ExternalSharePlatform.XIANYU
                    TAOBAO_MARKER_REGEX.containsMatchIn(text) -> ExternalSharePlatform.TAOBAO
                    HONGGUO_MARKER_REGEX.containsMatchIn(text) -> ExternalSharePlatform.HONGGUO
                    else -> null
                }
                if (platform != null) {
                    val token = codeMatch.value.trim()
                    val cleanTitle = extractCleanTitle(text, null, token, platform)
                    results.add(
                        ParsedExternalShare(
                            platform = platform,
                            title = cleanTitle,
                            shareText = text.trim(),
                            targetUrl = null,
                            appDeepLink = null,
                            tokenSnippet = token,
                        ),
                    )
                }
            }
        }

        return results
    }

    private fun classifyUrlPlatform(url: HttpUrl, contextText: String): ExternalSharePlatform? {
        val path = url.encodedPath
        if (path.all { it == '/' } || url.port != HttpUrl.defaultPort(url.scheme)) return null
        return when (url.host) {
            "item.jd.com" -> ExternalSharePlatform.JD.takeIf { JD_ITEM_PATH.matches(path) }
            "item.m.jd.com" -> ExternalSharePlatform.JD.takeIf { JD_MOBILE_PATH.matches(path) }
            "3.cn", "u.jd.com" -> ExternalSharePlatform.JD.takeIf { SHORT_CODE_PATH.matches(path) }
            in SMZDM_DEAL_HOSTS, "test.smzdm.com" -> ExternalSharePlatform.SMZDM.takeIf { SMZDM_DEAL_PATH.matches(path) }
            "post.smzdm.com", "post.m.smzdm.com" -> ExternalSharePlatform.SMZDM.takeIf { SMZDM_CONTENT_PATH.matches(path.removePrefix("/talk")) }
            "wiki.smzdm.com", "wiki.m.smzdm.com" -> ExternalSharePlatform.SMZDM.takeIf { SMZDM_CONTENT_PATH.matches(path) }
            "p.pinduoduo.com" -> ExternalSharePlatform.PINDUODUO.takeIf { SHORT_CODE_PATH.matches(path) }
            in PDD_HOSTS -> ExternalSharePlatform.PINDUODUO.takeIf {
                PDD_GOODS_PATH.matches(path) && (
                    NUMERIC_ID.matches(url.queryParameter("goods_id").orEmpty()) ||
                        !url.queryParameter("ps").isNullOrBlank()
                    )
            }
            "weibo.com", "www.weibo.com" -> ExternalSharePlatform.WEIBO.takeIf { WEIBO_POST_PATH.matches(path) }
            "m.weibo.cn" -> ExternalSharePlatform.WEIBO.takeIf { WEIBO_MOBILE_PATH.matches(path) }
            "zhihu.com", "www.zhihu.com" -> ExternalSharePlatform.ZHIHU.takeIf { ZHIHU_QUESTION_PATH.matches(path) }
            "zhuanlan.zhihu.com" -> ExternalSharePlatform.ZHIHU.takeIf { ZHIHU_ARTICLE_PATH.matches(path) }
            else -> classifyAppShare(url.host, path, contextText)
        }
    }

    private fun classifyAppShare(host: String, path: String, contextText: String): ExternalSharePlatform? = when {
        host == "xhslink.com" ->
            ExternalSharePlatform.XIAOHONGSHU

        (host == "xiaohongshu.com" || host.endsWith(".xiaohongshu.com")) && XHS_NOTE_PATH.matches(path) ->
            ExternalSharePlatform.XIAOHONGSHU

        host == "goofish.com" || host.endsWith(".goofish.com") || host == "2.taobao.com" ->
            ExternalSharePlatform.XIANYU

        host == "m.tb.cn" || host == "e.tb.cn" || host == "tb.cn" ||
            host == "item.taobao.com" || host == "detail.tmall.com" ||
            host == "s.click.taobao.com" || host == "h5.m.taobao.com" ->
            if (XIANYU_MARKER_REGEX.containsMatchIn(contextText)) ExternalSharePlatform.XIANYU
            else ExternalSharePlatform.TAOBAO

        host == "hongguoduanju.com" || host.endsWith(".hongguoduanju.com") ||
            host == "hongguoweb.com" || host.endsWith(".hongguoweb.com") ||
            host == "hongguoapp.com" || host.endsWith(".hongguoapp.com") ||
            host == "hongguoapp.cn" || host.endsWith(".hongguoapp.cn") ||
            host == "hongguo.com" || host.endsWith(".hongguo.com") ||
            host == "novelquickapp.com" || host.endsWith(".novelquickapp.com") ->
            ExternalSharePlatform.HONGGUO

        host == "changdunovel.com" || host.endsWith(".changdunovel.com") ||
            host == "fqnovel.com" || host.endsWith(".fqnovel.com") ||
            host == "snssdk.com" || host.endsWith(".snssdk.com") ->
            if (HONGGUO_MARKER_REGEX.containsMatchIn(contextText)) ExternalSharePlatform.HONGGUO else null

        host == "v.douyin.com" ->
            when {
                // 字节系共用 v.douyin.com 短链，含红果上下文时优先归属红果短剧
                HONGGUO_MARKER_REGEX.containsMatchIn(contextText) -> ExternalSharePlatform.HONGGUO
                else -> ExternalSharePlatform.DOUYIN
            }

        host == "douyin.com" || host.endsWith(".douyin.com") ||
            host == "iesdouyin.com" || host.endsWith(".iesdouyin.com") -> {
            val isSharePath = path.startsWith("/video/") || path.startsWith("/note/") ||
                path.startsWith("/share/video/") || path.startsWith("/share/note/")
            when {
                !isSharePath -> null
                HONGGUO_MARKER_REGEX.containsMatchIn(contextText) -> ExternalSharePlatform.HONGGUO
                else -> ExternalSharePlatform.DOUYIN
            }
        }

        else -> null
    }

    private fun extractContextAround(text: String, urlStart: Int, urlEnd: Int): String {
        if (text.length <= 300) return text.trim()
        // 取前一行 + 当前行 + 后一行，兼容红果短剧等多行文案与链接分行的分享格式
        val curLineStart = text.lastIndexOf('\n', startIndex = (urlStart - 1).coerceAtLeast(0)).let { if (it < 0) 0 else it + 1 }
        val prevLineStart = if (curLineStart > 1) {
            text.lastIndexOf('\n', startIndex = curLineStart - 2).let { if (it < 0) 0 else it + 1 }
        } else 0
        val curLineEnd = text.indexOf('\n', startIndex = urlEnd).let { if (it < 0) text.length else it }
        val nextLineEnd = if (curLineEnd < text.length) {
            text.indexOf('\n', startIndex = curLineEnd + 1).let { if (it < 0) text.length else it }
        } else text.length
        return text.substring(prevLineStart, nextLineEnd).trim()
    }

    private fun extractCleanTitle(
        rawContext: String,
        url: String?,
        token: String?,
        platform: ExternalSharePlatform,
    ): String {
        QUOTED_TITLE_REGEX.find(rawContext)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }?.let {
            return it.take(42)
        }
        var cleaned = rawContext
        if (url != null) cleaned = cleaned.replace(url, " ")
        if (token != null) cleaned = cleaned.replace(token, " ")
        cleaned = when (platform) {
            ExternalSharePlatform.XIAOHONGSHU -> XHS_NOISE_REGEX.replace(cleaned, "")
            ExternalSharePlatform.XIANYU, ExternalSharePlatform.TAOBAO -> TB_NOISE_REGEX.replace(cleaned, "")
            ExternalSharePlatform.HONGGUO -> HONGGUO_NOISE_REGEX.replace(cleaned, "")
            else -> cleaned
        }
        cleaned = cleaned
            .replace(PLATFORM_TAG_REGEX, "")
            .replace(WHITESPACE_REGEX, " ")
            .trim(' ', '-', '—', '·', '：', ':', '，', ',', '。', '~', '～')
        return cleaned.take(42).ifEmpty {
            when (platform) {
                ExternalSharePlatform.XIAOHONGSHU -> "查看小红书分享笔记"
                ExternalSharePlatform.XIANYU -> "查看闲鱼宝贝"
                ExternalSharePlatform.TAOBAO -> "查看淘宝商品"
                ExternalSharePlatform.HONGGUO -> "查看红果短剧分享"
                ExternalSharePlatform.DOUYIN -> "查看抖音分享视频"
                ExternalSharePlatform.JD -> "查看京东商品"
                ExternalSharePlatform.SMZDM -> "查看什么值得买分享"
                ExternalSharePlatform.PINDUODUO -> "查看拼多多商品"
                ExternalSharePlatform.WEIBO -> "查看微博"
                ExternalSharePlatform.ZHIHU -> "查看知乎分享"
            }
        }
    }
}

/** 仅在用户主动点击时执行第三方 App 唤起：支持直链、包名定向跳转、复制口令拉起与网页回退。 */
internal enum class ExternalShareLaunchOutcome {
    OPENED_DIRECT,
    COPIED_AND_OPENED_APP,
    COPIED_ONLY,
    COPY_FAILED,
    FALLBACK_WEB,
}

internal fun launchExternalShare(
    context: Context,
    share: ParsedExternalShare,
    onFallbackOpenUrl: (String) -> Unit,
): ExternalShareLaunchOutcome {
    val label = share.platform.displayName

    fun copyCode(): ExternalShareLaunchOutcome =
        if (copyPlainTextToClipboard(context, label, share.shareText)) ExternalShareLaunchOutcome.COPIED_ONLY
        else ExternalShareLaunchOutcome.COPY_FAILED

    // 只交给目标应用，避免其他应用注册同名 scheme 后截获。
    fun openInPackage(pkg: String, target: String): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, target.toUri()).apply {
            setPackage(pkg)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(intent); true }.getOrDefault(false)
    }

    // 红果短剧仅在已安装目标包时写入剪贴板供口令兜底。
    val url = share.targetUrl
    if (share.platform == ExternalSharePlatform.HONGGUO) {
        for (pkg in share.platform.targetPackages) {
            val launchIntent = runCatching { context.packageManager.getLaunchIntentForPackage(pkg) }.getOrNull() ?: continue
            val copied = copyPlainTextToClipboard(context, label, share.shareText)
            if (url != null && openInPackage(pkg, url)) {
                return if (copied) ExternalShareLaunchOutcome.COPIED_AND_OPENED_APP else ExternalShareLaunchOutcome.OPENED_DIRECT
            }
            if (!copied) break
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(launchIntent); true }.getOrDefault(false)) {
                return ExternalShareLaunchOutcome.COPIED_AND_OPENED_APP
            }
        }
        if (url != null) {
            onFallbackOpenUrl(url)
            return ExternalShareLaunchOutcome.FALLBACK_WEB
        }
        return copyCode()
    }

    // 有经校验的直达地址时优先使用，原网页始终保留作回退。
    val tokenPlatform = share.platform == ExternalSharePlatform.XIANYU || share.platform == ExternalSharePlatform.TAOBAO
    val target = share.appDeepLink ?: url?.takeUnless { tokenPlatform }
    if (target != null && share.platform.targetPackages.any { openInPackage(it, target) }) {
        return ExternalShareLaunchOutcome.OPENED_DIRECT
    }
    if (url != null && !tokenPlatform && share.platform != ExternalSharePlatform.XIAOHONGSHU && share.platform != ExternalSharePlatform.DOUYIN) {
        onFallbackOpenUrl(url)
        return ExternalShareLaunchOutcome.FALLBACK_WEB
    }

    // 闲鱼 / 淘宝（或定向 VIEW 失败的小红书 / 抖音）：仅在已安装对应 App 时复制并拉起识别口令。
    for (pkg in share.platform.targetPackages) {
        val launchIntent = runCatching { context.packageManager.getLaunchIntentForPackage(pkg) }.getOrNull()
        if (launchIntent != null) {
            if (!copyPlainTextToClipboard(context, label, share.shareText)) break
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(launchIntent); true }.getOrDefault(false)) {
                return ExternalShareLaunchOutcome.COPIED_AND_OPENED_APP
            }
        }
    }

    // 未安装目标 App：有链接则回退应用内/浏览器打开，纯口令则复制提示
    if (url != null) {
        onFallbackOpenUrl(url)
        return ExternalShareLaunchOutcome.FALLBACK_WEB
    }
    return copyCode()
}

/**
 * 紧凑 `64dp` 第三方分享链接 / 口令快捷卡片（视觉风格与 [PostVideoCard] 统一）。
 */
@Composable
fun PostExternalShareCard(
    share: ParsedExternalShare,
    onFallbackOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val themeState = HiTheme.state
    val eInkMode = themeState.eInkMode
    val context = LocalContext.current
    val snackbarController = LocalPaneSnackbarController.current
    val scope = rememberCoroutineScope()
    val haptics = rememberHiHaptics()
    val copiedOpeningFmt = stringResource(R.string.thread_share_copied_opening)
    val copiedOnlyFmt = stringResource(R.string.thread_share_copied_only)
    val copyFailedMsg = stringResource(R.string.thread_detail_copy_failed)
    val actionLabel = if (share.targetUrl != null) {
        stringResource(R.string.thread_share_open_app, share.platform.displayName)
    } else {
        stringResource(R.string.thread_share_copy_code)
    }
    val subtitle = remember(share) {
        val tail = share.targetUrl?.toHttpUrlOrNull()?.host ?: share.tokenSnippet?.take(18) ?: ""
        if (tail.isNotEmpty()) "${share.platform.displayName} · $tail" else share.platform.displayName
    }
    val border = if (eInkMode) {
        BorderStroke(1.dp, HiEInkTokens.WireframeBorder)
    } else {
        BorderStroke(0.5.dp, cs.outlineVariant.copy(alpha = 0.5f))
    }
    val badgeBg = if (eInkMode) {
        HiEInkTokens.PaperWhite
    } else {
        share.platform.brandColor.copy(alpha = if (themeState.darkTheme) 0.28f else 0.16f)
    }
    val badgeFg = when {
        eInkMode -> HiEInkTokens.InkBlack
        share.platform == ExternalSharePlatform.XIANYU && !themeState.darkTheme -> Color(0xFF9A6B00)
        share.platform == ExternalSharePlatform.DOUYIN && themeState.darkTheme -> Color.White
        else -> share.platform.brandColor
    }

    Surface(
        onClick = {
            haptics.tap()
            val message = when (launchExternalShare(context, share, onFallbackOpenUrl)) {
                ExternalShareLaunchOutcome.COPIED_AND_OPENED_APP -> String.format(copiedOpeningFmt, share.platform.displayName)
                ExternalShareLaunchOutcome.COPIED_ONLY -> String.format(copiedOnlyFmt, share.platform.displayName)
                ExternalShareLaunchOutcome.COPY_FAILED -> copyFailedMsg
                ExternalShareLaunchOutcome.OPENED_DIRECT,
                ExternalShareLaunchOutcome.FALLBACK_WEB,
                -> null
            }
            if (message != null) scope.launch { snackbarController.show(message, PaneSnackbarTarget.DetailPane) }
        },
        shape = HiShapeTokens.Medium,
        color = if (eInkMode) HiEInkTokens.PaperWhite else cs.surfaceContainerLow,
        border = border,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(HiShapeTokens.Small)
                    .background(badgeBg),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = share.platform.badgeText,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = badgeFg,
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = share.title,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ShareCopyButton(
                    text = share.targetUrl ?: share.shareText,
                    label = share.platform.displayName,
                    isToken = share.targetUrl == null,
                )
                val actionBackground = if (eInkMode) HiEInkTokens.PaperWhite else cs.primary.copy(alpha = 0.12f)
                Surface(
                    shape = HiShapeTokens.Full,
                    color = actionBackground,
                    border = if (eInkMode) BorderStroke(0.75.dp, HiEInkTokens.InkBlack) else null,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = actionLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.contentAccentOn(actionBackground, cs.surfaceContainerLow),
                            maxLines = 1,
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                            contentDescription = null,
                            tint = cs.primary,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ShareCopyButton(text: String, label: String, isToken: Boolean = false, showText: Boolean = false) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbar = LocalPaneSnackbarController.current
    val scope = rememberCoroutineScope()
    val haptics = rememberHiHaptics()
    val action = stringResource(if (isToken) R.string.thread_share_copy_code else R.string.thread_detail_more_copy_link)
    val onCopy: () -> Unit = {
        haptics.tap()
        val message = when {
            !copyPlainTextToClipboard(context, label, text) -> resources.getString(R.string.thread_detail_copy_failed)
            isToken -> resources.getString(R.string.thread_share_copied_only, label)
            else -> resources.getString(R.string.thread_detail_snackbar_link_copied)
        }
        scope.launch { snackbar.show(message, PaneSnackbarTarget.DetailPane) }
    }
    if (showText) {
        TextButton(onClick = onCopy) { Text(action) }
    } else {
        IconButton(onClick = onCopy, modifier = Modifier.size(36.dp)) {
            Icon(
                imageVector = ShareCopyLinkIcon,
                contentDescription = action,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

private val ShareCopyLinkIcon: ImageVector by lazy {
    ImageVector.Builder("ExternalShare.Copy", 24.dp, 24.dp, 24f, 24f).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(9f, 9f); horizontalLineTo(18f); verticalLineTo(20f); horizontalLineTo(9f); close()
            moveTo(6f, 15f); horizontalLineTo(5f); verticalLineTo(4f); horizontalLineTo(14f); verticalLineTo(6f)
        }
    }.build()
}
