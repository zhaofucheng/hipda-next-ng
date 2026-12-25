package net.jejer.hipda.feature.threaddetail.media

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlinx.coroutines.launch
import net.jejer.hipda.R
import net.jejer.hipda.feature.common.LocalPaneSnackbarController
import net.jejer.hipda.feature.common.PaneSnackbarTarget
import net.jejer.hipda.feature.common.SafeLinkPolicy
import net.jejer.hipda.parser.threaddetail.InlineSpan
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.feedback.rememberHiHaptics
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
 * 帖内第三方分享文案 / 短链 / 口令识别器（小红书、闲鱼、淘宝、抖音）：
 * - 同时覆盖 `InlineSpan.Plain` 与 `InlineSpan.Link`（如带前导标题的完整小红书/闲鱼/淘宝分享文案）；
 * - 区分共用短链域名 `m.tb.cn` / `e.tb.cn`（结合上下文 `【闲鱼】` vs `【淘宝】` 归属）；
 * - 仅在用户主动点击卡片时读写剪贴板与拉起 App，浏览期零剪贴板访问。
 */
object ExternalShareParser {

    private val URL_REGEX = Regex("""https?://[^\s"'<>\]】）)，。、~～]+""", RegexOption.IGNORE_CASE)
    private val SHARE_CODE_REGEX = Regex("""【#@红果[^】]{2,80}】|#@[^#\n]{4,60}#|[￥₴《₤€$¢¥🔐][0-9A-Za-z]{6,18}[￥₴《₤€$¢¥🔐/]""")
    private val QUOTED_TITLE_REGEX = Regex("""「([^」]{2,60})」""")
    private val XHS_NOISE_REGEX = Regex("""(?:戳进|打开|复制后打开|打开\s*)【?\s*小红书\s*】?.*$""")
    private val TB_NOISE_REGEX = Regex("""(?:打开|复制后打开|复制整段).*?(?:【?(?:闲鱼|淘宝|天猫)】?|App|APP).*$""")
    private val HONGGUO_NOISE_REGEX = Regex("""(?:戳进|打开|复制后打开|复制整段|来).*?(?:【?\s*红果(?:免费)?短剧\s*】?|红果(?:APP|App)).*$""")
    private val XIANYU_MARKER_REGEX = Regex("""【\s*闲鱼\s*】|闲鱼\s*(?:二手|APP|App|口令|链接|打开)|(?:来自|我在)闲鱼""")
    private val TAOBAO_MARKER_REGEX = Regex("""【\s*(?:淘宝|天猫)\s*】|淘口令|淘宝\s*(?:APP|App|打开)|天猫\s*(?:APP|App)""")
    private val HONGGUO_MARKER_REGEX = Regex("""【\s*红果(?:免费)?短剧\s*】|红果(?:免费)?短剧|红果\s*(?:APP|App|短剧|口令|链接|打开)""")

    fun extractFromSpans(
        spans: List<InlineSpan>,
        excludedUrls: Set<String> = emptySet(),
    ): List<ParsedExternalShare> {
        if (spans.isEmpty()) return emptyList()
        val combinedText = buildString {
            for (span in spans) {
                when (span) {
                    is InlineSpan.Plain -> append(span.text)
                    is InlineSpan.Link -> {
                        val safe = SafeLinkPolicy.sanitizeHttpUrl(span.url)
                        if (safe != null && !span.label.contains(safe)) {
                            append(span.label).append(' ').append(safe)
                        } else {
                            append(span.label.ifBlank { span.url })
                        }
                    }
                    InlineSpan.LineBreak -> append('\n')
                    else -> Unit
                }
            }
        }.trim()
        if (combinedText.isEmpty()) return emptyList()
        return parseText(combinedText, excludedUrls)
    }

    fun parseText(
        rawText: String,
        excludedUrls: Set<String> = emptySet(),
    ): List<ParsedExternalShare> {
        val text = rawText.trim()
        if (text.isEmpty()) return emptyList()

        val results = ArrayList<ParsedExternalShare>(2)
        val seenKeys = HashSet<String>()

        // 1. 逐段/整段按 URL 识别第三方平台分享链接
        for (match in URL_REGEX.findAll(text)) {
            val cleanedUrl = match.value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}')
            val safeUrl = SafeLinkPolicy.sanitizeHttpUrl(cleanedUrl) ?: continue
            if (safeUrl in excludedUrls) continue
            val httpUrl = safeUrl.toHttpUrlOrNull() ?: continue
            val host = httpUrl.host.lowercase(Locale.ROOT)
            val path = httpUrl.encodedPath

            val surrounding = extractContextAround(text, match.range.first, match.range.last + 1)
            val platform = classifyUrlPlatform(host, path, surrounding) ?: continue

            val key = "${platform.name}:$safeUrl"
            if (!seenKeys.add(key)) continue

            val deepLink = when (platform) {
                ExternalSharePlatform.TAOBAO -> {
                    val itemId = httpUrl.queryParameter("id")?.takeIf { it.all(Char::isDigit) && it.length in 6..18 }
                    itemId?.let { "taobao://item.taobao.com/item.htm?id=$it" }
                }
                else -> null
            }
            val token = SHARE_CODE_REGEX.find(surrounding)?.value?.trim()
            val cleanTitle = extractCleanTitle(surrounding, safeUrl, token, platform)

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
                            shareText = text,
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

    private fun classifyUrlPlatform(host: String, path: String, contextText: String): ExternalSharePlatform? = when {
        host == "xhslink.com" ->
            if (path.length > 1) ExternalSharePlatform.XIAOHONGSHU else null

        (host == "xiaohongshu.com" || host.endsWith(".xiaohongshu.com")) &&
            (path.startsWith("/explore/") || path.startsWith("/discovery/item/")) ->
            ExternalSharePlatform.XIAOHONGSHU

        host == "goofish.com" || host.endsWith(".goofish.com") ->
            if (path.length > 1 || contextText.contains("?")) ExternalSharePlatform.XIANYU else null

        host == "2.taobao.com" ->
            if (path.length > 1 || contextText.contains("?")) ExternalSharePlatform.XIANYU else null

        host == "m.tb.cn" || host == "e.tb.cn" || host == "tb.cn" ->
            if (path.length <= 1) null
            else if (XIANYU_MARKER_REGEX.containsMatchIn(contextText)) ExternalSharePlatform.XIANYU
            else ExternalSharePlatform.TAOBAO

        host == "item.taobao.com" || host == "detail.tmall.com" ||
            host == "s.click.taobao.com" || host == "h5.m.taobao.com" ->
            if (XIANYU_MARKER_REGEX.containsMatchIn(contextText)) ExternalSharePlatform.XIANYU
            else ExternalSharePlatform.TAOBAO

        host == "hongguoduanju.com" || host.endsWith(".hongguoduanju.com") ||
            host == "hongguoweb.com" || host.endsWith(".hongguoweb.com") ||
            host == "hongguoapp.com" || host.endsWith(".hongguoapp.com") ||
            host == "hongguoapp.cn" || host.endsWith(".hongguoapp.cn") ||
            host == "hongguo.com" || host.endsWith(".hongguo.com") ->
            ExternalSharePlatform.HONGGUO

        host == "novelquickapp.com" || host.endsWith(".novelquickapp.com") ->
            if (path.length > 1) ExternalSharePlatform.HONGGUO else null

        host == "changdunovel.com" || host.endsWith(".changdunovel.com") ||
            host == "fqnovel.com" || host.endsWith(".fqnovel.com") ||
            host == "snssdk.com" || host.endsWith(".snssdk.com") ->
            if (HONGGUO_MARKER_REGEX.containsMatchIn(contextText)) ExternalSharePlatform.HONGGUO else null

        host == "v.douyin.com" ->
            when {
                path.length <= 1 -> null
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
            ExternalSharePlatform.DOUYIN -> cleaned
        }
        cleaned = cleaned
            .replace(Regex("""【\s*(?:闲鱼|淘宝|天猫|小红书|抖音|红果(?:免费)?短剧)\s*】"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim(' ', '-', '—', '·', '：', ':', '，', ',', '。', '~', '～')
        return cleaned.take(42).ifEmpty {
            when (platform) {
                ExternalSharePlatform.XIAOHONGSHU -> "查看小红书分享笔记"
                ExternalSharePlatform.XIANYU -> "查看闲鱼宝贝"
                ExternalSharePlatform.TAOBAO -> "查看淘宝商品"
                ExternalSharePlatform.HONGGUO -> "查看红果短剧分享"
                ExternalSharePlatform.DOUYIN -> "查看抖音分享视频"
            }
        }
    }
}

/** 仅在用户主动点击时执行第三方 App 唤起：支持直链、包名定向跳转、复制口令拉起与网页回退。 */
internal enum class ExternalShareLaunchOutcome {
    OPENED_DIRECT,
    COPIED_AND_OPENED_APP,
    COPIED_ONLY,
    FALLBACK_WEB,
}

internal fun launchExternalShare(
    context: Context,
    share: ParsedExternalShare,
    onFallbackOpenUrl: (String) -> Unit,
): ExternalShareLaunchOutcome {
    val pm = context.packageManager

    // 1. 显式 DeepLink 直达（如淘宝 item ID -> taobao://item.taobao.com/item.htm?id=...）
    share.appDeepLink?.let { deep ->
        val intent = Intent(Intent.ACTION_VIEW, deep.toUri()).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { context.startActivity(intent); true }.getOrDefault(false)) {
            return ExternalShareLaunchOutcome.OPENED_DIRECT
        }
    }

    // 2. 红果短剧：仅在已安装目标包时写入剪贴板供口令兜底，优先定向 ACTION_VIEW，失败直接拉起 App
    val url = share.targetUrl
    if (share.platform == ExternalSharePlatform.HONGGUO) {
        for (pkg in share.platform.targetPackages) {
            val launchIntent = runCatching { pm.getLaunchIntentForPackage(pkg) }.getOrNull() ?: continue
            copyShareTextToClipboard(context, share.platform.displayName, share.shareText)
            if (url != null) {
                val viewIntent = Intent(Intent.ACTION_VIEW, url.toUri()).apply {
                    setPackage(pkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (runCatching { context.startActivity(viewIntent); true }.getOrDefault(false)) {
                    return ExternalShareLaunchOutcome.COPIED_AND_OPENED_APP
                }
            }
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(launchIntent); true }.getOrDefault(false)) {
                return ExternalShareLaunchOutcome.COPIED_AND_OPENED_APP
            }
        }
        if (url != null) {
            onFallbackOpenUrl(url)
            return ExternalShareLaunchOutcome.FALLBACK_WEB
        }
        copyShareTextToClipboard(context, share.platform.displayName, share.shareText)
        return ExternalShareLaunchOutcome.COPIED_ONLY
    }

    // 3. 小红书 / 抖音：优先包名定向 ACTION_VIEW 直达链接
    if (url != null && (share.platform == ExternalSharePlatform.XIAOHONGSHU || share.platform == ExternalSharePlatform.DOUYIN)) {
        for (pkg in share.platform.targetPackages) {
            val intent = Intent(Intent.ACTION_VIEW, url.toUri()).apply {
                setPackage(pkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(intent); true }.getOrDefault(false)) {
                return ExternalShareLaunchOutcome.OPENED_DIRECT
            }
        }
    }

    // 3. 闲鱼 / 淘宝（或定向 VIEW 失败的小红书）：仅在检测到对应 App 已安装时写入剪贴板并拉起 App 识别口令
    for (pkg in share.platform.targetPackages) {
        val launchIntent = runCatching { pm.getLaunchIntentForPackage(pkg) }.getOrNull()
        if (launchIntent != null) {
            copyShareTextToClipboard(context, share.platform.displayName, share.shareText)
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(launchIntent); true }.getOrDefault(false)) {
                return ExternalShareLaunchOutcome.COPIED_AND_OPENED_APP
            }
        }
    }

    // 4. 未安装目标 App：有链接则回退应用内/浏览器打开，纯口令则复制提示
    if (url != null) {
        onFallbackOpenUrl(url)
        return ExternalShareLaunchOutcome.FALLBACK_WEB
    }
    copyShareTextToClipboard(context, share.platform.displayName, share.shareText)
    return ExternalShareLaunchOutcome.COPIED_ONLY
}

private fun copyShareTextToClipboard(context: Context, label: String, text: String) {
    runCatching {
        context.getSystemService(ClipboardManager::class.java)
            ?.setPrimaryClip(ClipData.newPlainText(label, text))
    }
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
    val copiedLinkMsg = stringResource(R.string.thread_detail_snackbar_link_copied)
    val copyActionCd = stringResource(R.string.thread_detail_more_copy_link)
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
            when (launchExternalShare(context, share, onFallbackOpenUrl)) {
                ExternalShareLaunchOutcome.COPIED_AND_OPENED_APP -> {
                    scope.launch {
                        snackbarController.show(
                            String.format(copiedOpeningFmt, share.platform.displayName),
                            PaneSnackbarTarget.DetailPane,
                        )
                    }
                }
                ExternalShareLaunchOutcome.COPIED_ONLY -> {
                    scope.launch {
                        snackbarController.show(
                            String.format(copiedOnlyFmt, share.platform.displayName),
                            PaneSnackbarTarget.DetailPane,
                        )
                    }
                }
                ExternalShareLaunchOutcome.OPENED_DIRECT,
                ExternalShareLaunchOutcome.FALLBACK_WEB,
                -> Unit
            }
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
                IconButton(
                    onClick = {
                        haptics.tap()
                        copyShareTextToClipboard(context, share.platform.displayName, share.targetUrl ?: share.shareText)
                        scope.launch {
                            snackbarController.show(
                                if (share.targetUrl != null) copiedLinkMsg else String.format(copiedOnlyFmt, share.platform.displayName),
                                PaneSnackbarTarget.DetailPane,
                            )
                        }
                    },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = ShareCopyLinkIcon,
                        contentDescription = copyActionCd,
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Surface(
                    shape = HiShapeTokens.Full,
                    color = if (eInkMode) HiEInkTokens.PaperWhite else cs.primary.copy(alpha = 0.12f),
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
                            color = cs.primary,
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
