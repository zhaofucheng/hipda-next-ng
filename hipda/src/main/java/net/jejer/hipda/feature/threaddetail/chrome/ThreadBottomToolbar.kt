package net.jejer.hipda.feature.threaddetail.chrome

import net.jejer.hipda.feature.common.ReaderButtons
import net.jejer.hipda.feature.common.followPress
import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import kotlinx.coroutines.delay
import net.jejer.hipda.data.settings.HapticAction
import net.jejer.hipda.R
import net.jejer.hipda.feature.common.SafeLinkPolicy
import net.jejer.hipda.feature.routing.AndroidExternalLinkOpener
import net.jejer.hipda.feature.routing.ExternalLinkOpener
import net.jejer.hipda.ui.designsystem.copyPlainTextToClipboard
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
import net.jejer.hipda.ui.designsystem.state.HiLoadingSpinner
import net.jejer.hipda.ui.shell.ScrollHideBarController

/** 帖子详情底部紧凑双胶囊高度。 */
val ThreadBottomToolbarHeight: Dp = 44.dp

/** 工具条距底部手势区/窗口底边间距。 */
val ThreadBottomToolbarBottomGap: Dp = 10.dp

/** 供楼层 `LazyColumn` 固定预留的底部留白，不随展开收起或 IME 弹出跳动。 */
val ThreadBottomToolbarClearance: Dp = ThreadBottomToolbarHeight + ThreadBottomToolbarBottomGap + 10.dp

private val ToolbarHorizontalMargin: Dp = 14.dp
private val PillDividerHeight: Dp = 16.dp

internal fun replyButtonBackground(colors: ColorScheme, darkTheme: Boolean, pureBlack: Boolean): Color =
    if (darkTheme) colors.surfaceContainerHigh.copy(alpha = if (pureBlack) 0.90f else 0.84f)
    else colors.surfaceContainerLowest.copy(alpha = 0.86f)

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
    return copyPlainTextToClipboard(context, label, safeUrl)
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
 * - 左右键按可见页 [page] 翻页，长按直达顶楼或最新回复。没有相邻页时，点按直达对应首尾，抵达后禁用。
 * - 多页时点按中间页码展开 [InlinePageJumpBar]，单页静态显示 `1`。
 * - 展开态切换为单块 `HiGlassRegion` + `HiGlassSurface` 承载 [InlinePageJumpBar]。
 */
@Composable
fun ThreadBottomToolbar(
    page: Int,
    lastPage: Int,
    glassState: HiGlassState,
    suppressBottomGlass: Boolean,
    isJumpBarExpanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onReplyClick: () -> Unit,
    onJumpToPage: (Int) -> Unit,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 0.dp,
    pageLoading: Boolean = false,
    isAtTop: Boolean = page <= 1,
    isAtBottom: Boolean = page >= lastPage,
    onJumpToFirstFloor: () -> Unit = { onJumpToPage(1) },
    onJumpToLatestReply: () -> Unit = { onJumpToPage(lastPage.coerceAtLeast(1)) },
    scrollController: ScrollHideBarController? = null,
    buttons: ReaderButtons = ReaderButtons(),
    preview: Boolean = false,
) {
    if (suppressBottomGlass) return

    val safeLastPage = lastPage.coerceAtLeast(1)
    val safePage = page.coerceIn(1, safeLastPage)
    val isMultiPage = safeLastPage > 1
    var toolbarHasFocus by remember { mutableStateOf(false) }
    val haptics = rememberHiHaptics(HapticAction.READING)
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
    val pageLabel = if (isMultiPage) "$safePage/$safeLastPage" else "1"
    // 只提示实际翻页的等待，命中预读或很快返回时不闪动、不改变胶囊宽度。
    val showProgress by produceState(false, pageLoading) {
        if (pageLoading) delay(200)
        value = pageLoading
    }
    val pageCapsuleDesc = if (showProgress) stringResource(R.string.state_loading)
        else stringResource(R.string.thread_detail_page_capsule_description_jumpable, safePage, safeLastPage)
    val tabularLabelStyle = MaterialTheme.typography.labelLarge.let { style ->
        remember(style) { style.copy(fontFeatureSettings = "tnum", fontWeight = FontWeight.Medium) }
    }

    val scale = buttons.scale
    val controlHeight = ThreadBottomToolbarHeight * scale
    var pressed by remember { mutableStateOf(false) }
    val opacity = if (eInkMode) 1f else buttons.opacity(pressed)
    val baseStyle = HiGlassStyle.Toolbar
    val buttonGlass = baseStyle.copy(
        lightTintAlpha = opacity,
        darkTintAlpha = opacity,
        fallbackAlpha = opacity,
        blurRadius = 0.dp,
        refractionHeight = 0.dp,
        refractionAmount = 0.dp,
        vibrancyEnabled = false,
        saturation = 1f,
        lightShadowAlpha = baseStyle.lightShadowAlpha * opacity,
        darkShadowAlpha = baseStyle.darkShadowAlpha * opacity,
    )
    val pillBg = buttons.surfaceColor(cs, themeState, pressed)
    val pillBorder = if (eInkMode) net.jejer.hipda.ui.designsystem.HiEInkTokens.WireframeBorder else buttons.borderColor(cs, themeState, pressed)
    val pillBorderWidth = if (eInkMode) 1.dp else 0.75.dp
    val pillShadow = if (eInkMode) 0.dp else 4.dp * opacity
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
        val effectiveBottomInset = if (preview) 0.dp else maxOf(bottomInset, imeBottomDp)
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

                    HiAnimatedContent(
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
                                            isAtTop = isAtTop,
                                            isAtBottom = isAtBottom,
                                            onJumpToFirstFloor = { onExpandedChange(false); onJumpToFirstFloor() },
                                            onJumpToLatestReply = { onExpandedChange(false); onJumpToLatestReply() },
                                        )
                                    }
                                }
                            }
                        } else {
                            // 导航胶囊和回复圆钮共用一个 HiGlassRegion，仅导航胶囊挂载 HiGlassSurface。
                            HiGlassRegion(
                                contentAlignment = Alignment.BottomCenter,
                            ) {
                                Row(
                                    modifier = Modifier.followPress { pressed = it },
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    HiGlassSurface(
                                        state = glassState,
                                        style = buttonGlass,
                                        shape = CircleShape,
                                        floating = true,
                                        surfaceColor = buttons.baseSurfaceColor(cs, themeState),
                                        modifier = Modifier
                                            .weight(1f, fill = false)
                                            .height(controlHeight)
                                            .border(pillBorderWidth, pillBorder, CircleShape),
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxHeight()
                                                .padding(horizontal = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            ToolbarPageButton(
                                                scale = scale,
                                                adjacentPage = if (safePage > 1) safePage - 1 else null,
                                                pageIcon = ToolbarVectorIcons.ArrowUpward,
                                                pageLabel = stringResource(R.string.thread_detail_toolbar_previous_page),
                                                edgeIcon = ToolbarVectorIcons.QuickJumpToTop,
                                                edgeLabel = firstFloorDesc,
                                                isFullyHidden = isFullyHidden,
                                                onJumpToPage = onJumpToPage,
                                                onJumpToEdge = if (isAtTop) null else onJumpToFirstFloor,
                                            )

                                            Box(Modifier.width(0.5.dp).height(PillDividerHeight).background(pillDividerColor))

                                            val pageInteraction = remember { MutableInteractionSource() }
                                            Box(
                                                modifier = Modifier
                                                    .weight(1f, fill = false).defaultMinSize(minWidth = 52.dp)
                                                    .height(controlHeight)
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
                                                    color = when {
                                                        showProgress -> Color.Transparent
                                                        isMultiPage -> cs.onSurface
                                                        else -> cs.onSurfaceVariant.copy(alpha = 0.72f)
                                                    },
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    modifier = if (isMultiPage) Modifier.clearAndSetSemantics {} else Modifier,
                                                )
                                                if (showProgress) HiLoadingSpinner(Modifier.size(16.dp), color = cs.onSurface)
                                            }

                                            Box(Modifier.width(0.5.dp).height(PillDividerHeight).background(pillDividerColor))

                                            ToolbarPageButton(
                                                scale = scale,
                                                adjacentPage = if (safePage < safeLastPage) safePage + 1 else null,
                                                pageIcon = ToolbarVectorIcons.ArrowDownward,
                                                pageLabel = stringResource(R.string.thread_detail_toolbar_next_page),
                                                edgeIcon = ToolbarVectorIcons.QuickJumpToBottom,
                                                edgeLabel = latestReplyDesc,
                                                isFullyHidden = isFullyHidden,
                                                onJumpToPage = onJumpToPage,
                                                onJumpToEdge = if (isAtBottom) null else onJumpToLatestReply,
                                            )
                                        }
                                    }

                                    // 按钮二：独立圆形紧凑快捷回复 [ ✎ ]（「更多」菜单已移至标题栏右上角）
                                    val replyInteraction = remember { MutableInteractionSource() }
                                    Box(
                                        modifier = Modifier
                                            .size(controlHeight)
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
                                            modifier = Modifier.size(19.dp * scale),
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

@Composable
private fun ToolbarPageButton(
    scale: Float,
    adjacentPage: Int?,
    pageIcon: ImageVector,
    pageLabel: String,
    edgeIcon: ImageVector,
    edgeLabel: String,
    isFullyHidden: Boolean,
    onJumpToPage: (Int) -> Unit,
    onJumpToEdge: (() -> Unit)?,
) {
    val interaction = remember { MutableInteractionSource() }
    val haptics = rememberHiHaptics(HapticAction.READING)
    val enabled = !isFullyHidden && (adjacentPage != null || onJumpToEdge != null)
    // 首尾已是点按动作时，不再向无障碍服务重复提供同一个长按动作。
    val longClick = if (adjacentPage != null && enabled) onJumpToEdge else null
    Box(
        modifier = Modifier
            .size(width = maxOf(40.dp, 40.dp * scale), height = ThreadBottomToolbarHeight * scale)
            .hiPressScale(interaction)
            .clip(CircleShape)
            .combinedClickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onLongClickLabel = if (longClick != null) edgeLabel else null,
                onLongClick = longClick,
                onClick = {
                    haptics.tap()
                    if (adjacentPage != null) onJumpToPage(adjacentPage) else onJumpToEdge?.invoke()
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (adjacentPage != null) pageIcon else edgeIcon,
            contentDescription = if (adjacentPage != null) pageLabel else edgeLabel,
            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 0.85f else 0.30f),
            modifier = Modifier.size(18.dp * scale),
        )
    }
}

private object ToolbarVectorIcons {
    private val strokeBrush = SolidColor(Color.Black)

    val ArrowUpward = pageArrow("ArrowUpward", tipY = 4f, wingY = 11f, tailY = 20f)
    val ArrowDownward = pageArrow("ArrowDownward", tipY = 20f, wingY = 13f, tailY = 4f)

    private fun pageArrow(name: String, tipY: Float, wingY: Float, tailY: Float): ImageVector = ImageVector.Builder(
        name = "ThreadToolbar.$name", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f,
    ).apply {
        path(stroke = strokeBrush, strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(12f, tailY); lineTo(12f, tipY)
            moveTo(5f, wingY); lineTo(12f, tipY); lineTo(19f, wingY)
        }
    }.build()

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
