package net.jejer.hipda.feature.threaddetail.chrome

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import net.jejer.hipda.R
import net.jejer.hipda.feature.common.SafeLinkPolicy
import net.jejer.hipda.feature.routing.AndroidExternalLinkOpener
import net.jejer.hipda.feature.routing.ExternalLinkOpener
import net.jejer.hipda.ui.designsystem.HiCappedFontScale
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.hiFloatingBorderColor
import net.jejer.hipda.ui.designsystem.feedback.hiPressScale
import net.jejer.hipda.ui.designsystem.feedback.rememberHiHaptics
import net.jejer.hipda.ui.designsystem.glass.HiGlassRegion
import net.jejer.hipda.ui.designsystem.glass.HiGlassState
import net.jejer.hipda.ui.designsystem.glass.HiGlassStyle
import net.jejer.hipda.ui.designsystem.glass.HiGlassSurface
import net.jejer.hipda.ui.designsystem.motion.*
import net.jejer.hipda.ui.shell.ScrollHideBarController

/** 帖子详情底部紧凑双胶囊高度。 */
val ThreadBottomToolbarHeight: Dp = 44.dp

/** 工具条距底部手势区/窗口底边间距。 */
val ThreadBottomToolbarBottomGap: Dp = 10.dp

/** 供楼层 `LazyColumn` 固定预留的底部留白，不随展开收起或 IME 弹出跳动。 */
val ThreadBottomToolbarClearance: Dp = ThreadBottomToolbarHeight + ThreadBottomToolbarBottomGap + 10.dp

private val ToolbarHorizontalMargin: Dp = 14.dp
private val PillDividerHeight: Dp = 16.dp

/** 保留供单测与内部调用使用的柔和槽底色计算函数。 */
internal fun resolveReplySlotBackground(colorScheme: ColorScheme, darkTheme: Boolean): Color =
    colorScheme.onSurface.copy(alpha = if (darkTheme) 0.08f else 0.05f)

/** 外部链接 scheme 安全白名单：委托至 [SafeLinkPolicy.sanitizeHttpUrl]，仅允许无 `rawUserInfo` 的 `http`/`https` URL。 */
fun sanitizeExternalHttpUrl(rawUrl: String?): String? = SafeLinkPolicy.sanitizeHttpUrl(rawUrl)

/** 根据论坛服务器地址、帖子 `tid` 与当前页码构造经 [sanitizeExternalHttpUrl] 校验的帖子链接。 */
fun buildSafeThreadUrl(forumServer: String, tid: String, page: Int = 1): String? {
    val cleanTid = tid.trim()
    if (cleanTid.isEmpty() || !cleanTid.all { it in '0'..'9' }) return null
    val trimmedServer = forumServer.trim().trimEnd('/')
    if (trimmedServer.isEmpty()) return null
    val forumBase = if (trimmedServer.endsWith("/forum", ignoreCase = true)) "$trimmedServer/" else "$trimmedServer/forum/"
    val resolvedPage = page.coerceAtLeast(1)
    val raw = if (resolvedPage > 1) "${forumBase}viewthread.php?tid=$cleanTid&page=$resolvedPage" else "${forumBase}viewthread.php?tid=$cleanTid"
    return sanitizeExternalHttpUrl(raw)
}

/** 严格仅使用 `ClipData.newPlainText` 复制经白名单校验的帖子纯文本链接。 */
fun copyThreadLinkPlainText(context: Context, label: String, rawUrl: String?): Boolean {
    val safeUrl = sanitizeExternalHttpUrl(rawUrl) ?: return false
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return false
    return runCatching { clipboard.setPrimaryClip(ClipData.newPlainText(label, safeUrl)) }.isSuccess
}

/** 仅允许经 [sanitizeExternalHttpUrl] 校验的 `http`/`https` URL 经 [AndroidExternalLinkOpener] 交给系统浏览器，危险 scheme 直接拦截。 */
fun openExternalHttpUrl(
    context: Context,
    rawUrl: String?,
    externalLinkOpener: ExternalLinkOpener? = null,
    startIntent: (Intent) -> Unit = { context.startActivity(it) },
): Boolean {
    val safeUrl = sanitizeExternalHttpUrl(rawUrl) ?: return false
    return (externalLinkOpener ?: AndroidExternalLinkOpener(context, startIntent)).open(safeUrl)
}

/** 仅允许经 [sanitizeExternalHttpUrl] 校验的 `http`/`https` URL 构造系统纯文本分享 Intent，危险 scheme 直接拦截。 */
fun shareExternalHttpUrl(
    context: Context,
    title: String,
    rawUrl: String?,
    chooserTitle: String,
    startIntent: (Intent) -> Unit = { context.startActivity(it) },
): Boolean {
    val safeUrl = sanitizeExternalHttpUrl(rawUrl) ?: return false
    val cleanTitle = title.trim()
    val payload = if (cleanTitle.isNotEmpty()) "$cleanTitle\n$safeUrl" else safeUrl
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        if (cleanTitle.isNotEmpty()) putExtra(Intent.EXTRA_SUBJECT, cleanTitle)
        putExtra(Intent.EXTRA_TEXT, payload)
    }
    val chooser = Intent.createChooser(sendIntent, chooserTitle).apply {
        if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return runCatching { startIntent(chooser) }.isSuccess
}

/**
 * 精简版帖子详情底部高透悬浮控制栏：
 * - 不显示易有偏差的楼层号，统一紧凑呈现 `[ ⤒ | 1/5 | ⤓ ]` + `[ ✎ ]`；
 * - 左翼直达顶楼、右翼直达最新回复；中段显示服务端精确页码（单页柔和显示 `1/1`，多页点按立即展开 [InlinePageJumpBar] 滑块/输入选页）；
 * - 展开态切换为单块 `HiGlassRegion` + `HiGlassSurface` 承载 [InlinePageJumpBar]。
 */
@Composable
fun ThreadBottomToolbar(
    page: Int,
    lastPage: Int,
    @Suppress("UNUSED_PARAMETER") isFavorited: Boolean = false,
    @Suppress("UNUSED_PARAMETER") isAttention: Boolean = false,
    glassState: HiGlassState,
    suppressBottomGlass: Boolean,
    isJumpBarExpanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onReplyClick: () -> Unit,
    onJumpToPage: (Int) -> Unit,
    @Suppress("UNUSED_PARAMETER") onToggleFavorite: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onRefreshClick: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onToggleAttention: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onCopyLinkClick: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onOpenInBrowserClick: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onShareClick: () -> Unit = {},
    modifier: Modifier = Modifier,
    bottomInset: Dp = 0.dp,
    currentFloor: Int = 1,
    totalFloors: Int = currentFloor.coerceAtLeast(1),
    @Suppress("UNUSED_PARAMETER") isAuthorOnly: Boolean = false,
    isAtTop: Boolean = page <= 1 && currentFloor <= 1,
    isAtBottom: Boolean = if (lastPage > 1) page >= lastPage else currentFloor >= totalFloors.coerceAtLeast(1),
    @Suppress("UNUSED_PARAMETER") onToggleAuthorOnly: () -> Unit = {},
    onJumpToFirstFloor: () -> Unit = { onJumpToPage(1) },
    onJumpToLatestReply: () -> Unit = { onJumpToPage(lastPage.coerceAtLeast(1)) },
    onJumpToFloorNumber: (Int) -> Unit = {},
    scrollController: ScrollHideBarController? = null,
    @Suppress("UNUSED_PARAMETER") onMoreMenuExpandedChange: (Boolean) -> Unit = {},
    @Suppress("UNUSED_PARAMETER") isPinned: Boolean = false,
    @Suppress("UNUSED_PARAMETER") onTogglePin: (() -> Unit)? = null,
) {
    if (suppressBottomGlass) return

    val safeLastPage = lastPage.coerceAtLeast(1)
    val safePage = page.coerceIn(1, safeLastPage)
    val safeFloor = currentFloor.coerceAtLeast(1)
    val safeTotalFloors = totalFloors.coerceAtLeast(1)
    val isMultiPage = safeLastPage > 1
    var toolbarHasFocus by remember { mutableStateOf(false) }
    val haptics = rememberHiHaptics()
    val focusManager = LocalFocusManager.current
    val isFullyHidden by remember(scrollController) { derivedStateOf { scrollController?.isFullyHidden == true } }
    LaunchedEffect(isFullyHidden) { if (isFullyHidden && toolbarHasFocus) focusManager.clearFocus() }
    BackHandler(enabled = isJumpBarExpanded) { onExpandedChange(false) }

    val cs = MaterialTheme.colorScheme
    val themeState = HiTheme.state
    val eInkMode = themeState.eInkMode
    val darkTheme = themeState.darkTheme
    val replyLabel = stringResource(R.string.thread_detail_toolbar_reply)
    val firstFloorDesc = stringResource(R.string.thread_detail_jump_first_floor)
    val latestReplyDesc = stringResource(R.string.thread_detail_jump_latest_reply)
    val pageLabel = "$safePage/$safeLastPage"
    val pageCapsuleDesc = stringResource(R.string.thread_detail_page_capsule_description_jumpable, safePage, safeLastPage)
    val tabularLabelStyle = MaterialTheme.typography.labelLarge.let { style ->
        remember(style) { style.copy(fontFeatureSettings = "tnum", fontWeight = FontWeight.Medium) }
    }

    val pillBg = when {
        eInkMode -> net.jejer.hipda.ui.designsystem.HiEInkTokens.PaperWhite
        darkTheme -> cs.surfaceContainerHigh.copy(alpha = if (themeState.pureBlack) 0.90f else 0.84f)
        else -> Color.White.copy(alpha = 0.86f)
    }
    val pillBorder = if (eInkMode) net.jejer.hipda.ui.designsystem.HiEInkTokens.WireframeBorder else hiFloatingBorderColor(cs, themeState)
    val pillBorderWidth = if (eInkMode) 1.dp else 0.75.dp
    val pillShadow = if (eInkMode) 0.dp else 4.dp
    val pillDividerColor = if (eInkMode) net.jejer.hipda.ui.designsystem.HiEInkTokens.SubtleDivider else cs.outlineVariant.copy(alpha = if (themeState.pureBlack) 0.70f else if (darkTheme) 0.58f else 0.50f)

    Box(modifier = modifier.fillMaxSize()) {
        if (isJumpBarExpanded) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(remember { MutableInteractionSource() }, indication = null) { onExpandedChange(false) },
            )
        }

        val imeBottomDp = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
        val effectiveBottomInset = maxOf(bottomInset, imeBottomDp)
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(bottom = effectiveBottomInset + ThreadBottomToolbarBottomGap)
                .padding(horizontal = ToolbarHorizontalMargin),
            contentAlignment = Alignment.BottomCenter,
        ) {
            HiCappedFontScale {
                BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                    val availableWidth = maxWidth
                    val containerWidth = availableWidth + ToolbarHorizontalMargin * 2
                    val isTwoRowJumpBar = isMultiPage && containerWidth < InlinePageJumpCompactBreakpoint
                    val expandedJumpHeight = if (isTwoRowJumpBar) InlinePageJumpTwoRowHeight else InlinePageJumpSingleRowHeight

                    AnimatedContent(
                        targetState = isJumpBarExpanded,
                        modifier = Modifier
                            .graphicsLayer { translationY = scrollController?.hiddenOffsetPx ?: 0f }
                            .onFocusChanged { toolbarHasFocus = it.hasFocus }
                            .focusProperties {
                                val hidden = scrollController?.isFullyHidden == true
                                canFocus = false
                                onEnter = { if (hidden) cancelFocusChange() }
                            }
                            .focusGroup()
                            .then(if (isFullyHidden) Modifier.clearAndSetSemantics { hideFromAccessibility() } else Modifier),
                        transitionSpec = {
                            (
                                hiFadeIn(HiMotion.effectsFast()) togetherWith
                                    hiFadeOut(HiMotion.exit(HiMotion.effectsFast()))
                                ).using(null)
                        },
                        contentAlignment = Alignment.BottomCenter,
                        label = "ThreadBottomToolbarContent",
                    ) { expanded ->
                        if (expanded) {
                            HiGlassRegion(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.BottomCenter,
                            ) {
                                HiGlassSurface(
                                    state = glassState,
                                    style = HiGlassStyle.Toolbar,
                                    shape = if (isTwoRowJumpBar) HiShapeTokens.Large else HiShapeTokens.Full,
                                    floating = true,
                                    modifier = Modifier.fillMaxWidth().height(expandedJumpHeight),
                                ) {
                                    Box(Modifier.requiredSize(availableWidth, expandedJumpHeight), contentAlignment = Alignment.Center) {
                                        InlinePageJumpBar(
                                            currentPage = safePage,
                                            lastPage = safeLastPage,
                                            containerWidth = containerWidth,
                                            onJumpToPage = { targetPage -> onExpandedChange(false); onJumpToPage(targetPage) },
                                            onCollapse = { onExpandedChange(false) },
                                            currentFloor = safeFloor,
                                            totalFloors = safeTotalFloors,
                                            isAtTop = isAtTop,
                                            isAtBottom = isAtBottom,
                                            onJumpToFirstFloor = { onExpandedChange(false); onJumpToFirstFloor() },
                                            onJumpToLatestReply = { onExpandedChange(false); onJumpToLatestReply() },
                                            onJumpToFloorNumber = { targetFloor -> onExpandedChange(false); onJumpToFloorNumber(targetFloor) },
                                        )
                                    }
                                }
                            }
                        } else {
                            // 底部居中高透悬浮控制栏：[ ⤒ | 楼层/页码 | ⤓ ]   [ ✎ ]
                            // 严格 1 个 HiGlassRegion + 1 个 HiGlassSurface（楼层主胶囊享实时液态毛玻璃，回复圆钮高透磨砂匹配，严守玻璃预算与单测拓扑）
                            HiGlassRegion(
                                contentAlignment = Alignment.BottomCenter,
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    // 胶囊一：实时液态玻璃快速导航 [ ⤒ | 1/5 | ⤓ ]（无楼层号；多页点按中段展开选页条，单页柔和显示 1/1）
                                    HiGlassSurface(
                                        state = glassState,
                                        style = HiGlassStyle.Toolbar,
                                        shape = CircleShape,
                                        floating = true,
                                        modifier = Modifier.height(ThreadBottomToolbarHeight),
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxHeight()
                                                .padding(horizontal = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            val topInteraction = remember { MutableInteractionSource() }
                                            Box(
                                                modifier = Modifier
                                                    .size(width = 40.dp, height = ThreadBottomToolbarHeight)
                                                    .hiPressScale(topInteraction)
                                                    .clip(CircleShape)
                                                    .clickable(topInteraction, LocalIndication.current, enabled = !isFullyHidden && !isAtTop, role = Role.Button) {
                                                        haptics.tap()
                                                        onJumpToFirstFloor()
                                                    },
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(
                                                    imageVector = ToolbarVectorIcons.QuickJumpToTop,
                                                    contentDescription = firstFloorDesc,
                                                    tint = cs.onSurface.copy(alpha = if (isAtTop) 0.30f else 0.85f),
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            }

                                            Box(Modifier.width(0.5.dp).height(PillDividerHeight).background(pillDividerColor))

                                            val pageInteraction = remember { MutableInteractionSource() }
                                            Box(
                                                modifier = Modifier
                                                    .defaultMinSize(minWidth = 52.dp)
                                                    .height(ThreadBottomToolbarHeight)
                                                    .then(if (isMultiPage) Modifier.hiPressScale(pageInteraction) else Modifier)
                                                    .clip(CircleShape)
                                                    .then(
                                                        if (isMultiPage) {
                                                            Modifier
                                                                .clickable(pageInteraction, LocalIndication.current, enabled = !isFullyHidden, role = Role.Button) {
                                                                    haptics.tap()
                                                                    onExpandedChange(true)
                                                                }
                                                                .semantics(mergeDescendants = true) { contentDescription = pageCapsuleDesc }
                                                        } else {
                                                            Modifier
                                                        },
                                                    )
                                                    .padding(horizontal = 10.dp),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Text(
                                                    text = pageLabel,
                                                    style = tabularLabelStyle,
                                                    color = if (isMultiPage) cs.onSurface else cs.onSurfaceVariant.copy(alpha = 0.72f),
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    modifier = if (isMultiPage) Modifier.clearAndSetSemantics {} else Modifier,
                                                )
                                            }

                                            Box(Modifier.width(0.5.dp).height(PillDividerHeight).background(pillDividerColor))

                                            val bottomInteraction = remember { MutableInteractionSource() }
                                            Box(
                                                modifier = Modifier
                                                    .size(width = 40.dp, height = ThreadBottomToolbarHeight)
                                                    .hiPressScale(bottomInteraction)
                                                    .clip(CircleShape)
                                                    .clickable(bottomInteraction, LocalIndication.current, enabled = !isFullyHidden && !isAtBottom, role = Role.Button) {
                                                        haptics.tap()
                                                        onJumpToLatestReply()
                                                    },
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(
                                                    imageVector = ToolbarVectorIcons.QuickJumpToBottom,
                                                    contentDescription = latestReplyDesc,
                                                    tint = cs.onSurface.copy(alpha = if (isAtBottom) 0.30f else 0.85f),
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            }
                                        }
                                    }

                                    // 按钮二：独立圆形紧凑快捷回复 [ ✎ ]（「更多」菜单已移至标题栏右上角）
                                    val replyInteraction = remember { MutableInteractionSource() }
                                    Box(
                                        modifier = Modifier
                                            .size(ThreadBottomToolbarHeight)
                                            .then(if (pillShadow > 0.dp) Modifier.shadow(elevation = pillShadow, shape = CircleShape, ambientColor = Color.Black.copy(alpha = 0.08f), spotColor = Color.Black.copy(alpha = 0.12f)) else Modifier)
                                            .hiPressScale(replyInteraction)
                                            .clip(CircleShape)
                                            .background(pillBg, CircleShape)
                                            .border(pillBorderWidth, pillBorder, CircleShape)
                                            .clickable(replyInteraction, LocalIndication.current, enabled = !isFullyHidden, role = Role.Button) {
                                                haptics.tap()
                                                onReplyClick()
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Edit,
                                            contentDescription = replyLabel,
                                            tint = cs.onSurface.copy(alpha = 0.88f),
                                            modifier = Modifier.size(19.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private object ToolbarVectorIcons {
    private val strokeBrush = SolidColor(Color.Black)

    val QuickJumpToTop: ImageVector = ImageVector.Builder(
        name = "ThreadToolbar.QuickJumpToTop", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f,
    ).apply {
        path(stroke = strokeBrush, strokeLineWidth = 2.0f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(5.5f, 4.75f); lineTo(18.5f, 4.75f)
            moveTo(12f, 8.75f); lineTo(12f, 19.5f)
            moveTo(7.5f, 13.25f); lineTo(12f, 8.75f); lineTo(16.5f, 13.25f)
        }
    }.build()

    val QuickJumpToBottom: ImageVector = ImageVector.Builder(
        name = "ThreadToolbar.QuickJumpToBottom", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f,
    ).apply {
        path(stroke = strokeBrush, strokeLineWidth = 2.0f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(5.5f, 19.25f); lineTo(18.5f, 19.25f)
            moveTo(12f, 4.5f); lineTo(12f, 15.25f)
            moveTo(7.5f, 10.75f); lineTo(12f, 15.25f); lineTo(16.5f, 10.75f)
        }
    }.build()
}
