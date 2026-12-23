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
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.ui.input.pointer.pointerInput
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
import kotlin.math.roundToInt
import net.jejer.hipda.R
import net.jejer.hipda.feature.common.SafeLinkPolicy
import net.jejer.hipda.feature.routing.AndroidExternalLinkOpener
import net.jejer.hipda.feature.routing.ExternalLinkOpener
import net.jejer.hipda.ui.designsystem.HiCappedFontScale
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.hiFloatingBorderColor
import net.jejer.hipda.ui.designsystem.feedback.hiPressScale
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
 * 参照 `lucaslus/LinDo` 设计的帖子详情右下角高透悬浮控制栏：
 * - 收起态靠右下角紧凑排布，左侧完全留白不遮挡楼层正文与作者信息：
 *   - 胶囊一（三段式实时液态玻璃楼层/页码导航）：`[ ⤒ | 5 / 26 楼 (或 5 楼 · 1/5 页) | ⤓ ]`，左翼顶楼、右翼末楼、中段点按原地展开精确跳楼/跳页条、上下拖拽快刷楼层或页码；
 *   - 按钮二（独立圆形快捷回复）：`[ ✎ ]`，一键唤起快速回复（「更多」菜单已收拢至标题栏右上角 `⋮`）。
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
    val hasJumpSlider = isMultiPage || safeTotalFloors > 1
    var toolbarHasFocus by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val isFullyHidden by remember(scrollController) { derivedStateOf { scrollController?.isFullyHidden == true } }
    LaunchedEffect(isFullyHidden) { if (isFullyHidden && toolbarHasFocus) focusManager.clearFocus() }
    BackHandler(enabled = isJumpBarExpanded) { onExpandedChange(false) }

    val cs = MaterialTheme.colorScheme
    val themeState = HiTheme.state
    val darkTheme = themeState.darkTheme
    val replyLabel = stringResource(R.string.thread_detail_toolbar_reply)
    val firstFloorDesc = stringResource(R.string.thread_detail_jump_first_floor)
    val latestReplyDesc = stringResource(R.string.thread_detail_jump_latest_reply)
    val floorLabel = when {
        isMultiPage -> "$safeFloor 楼 · $safePage/$safeLastPage 页"
        safeTotalFloors > 1 -> "$safeFloor / $safeTotalFloors 楼"
        else -> stringResource(R.string.common_floor_badge, safeFloor)
    }
    val capsuleDesc = stringResource(R.string.thread_detail_floor_capsule_description_jumpable, safeFloor)
    val tabularLabelStyle = MaterialTheme.typography.labelLarge.let { style ->
        remember(style) { style.copy(fontFeatureSettings = "tnum", fontWeight = FontWeight.Medium) }
    }

    var dragScrubValue by remember { mutableStateOf<Int?>(null) }
    val latestIsMultiPage by rememberUpdatedState(isMultiPage)
    val latestSafePage by rememberUpdatedState(safePage)
    val latestSafeLastPage by rememberUpdatedState(safeLastPage)
    val latestSafeFloor by rememberUpdatedState(safeFloor)
    val latestSafeTotalFloors by rememberUpdatedState(safeTotalFloors)
    val latestOnJumpToPage by rememberUpdatedState(onJumpToPage)
    val latestOnJumpToFloorNumber by rememberUpdatedState(onJumpToFloorNumber)

    val pillBg = if (darkTheme) cs.surfaceContainerHigh.copy(alpha = if (themeState.pureBlack) 0.90f else 0.84f) else Color.White.copy(alpha = 0.86f)
    val pillBorder = hiFloatingBorderColor(cs, themeState)
    val pillDividerColor = cs.outlineVariant.copy(alpha = if (themeState.pureBlack) 0.70f else if (darkTheme) 0.58f else 0.50f)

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
                    val isTwoRowJumpBar = hasJumpSlider && containerWidth < InlinePageJumpCompactBreakpoint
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
                                    // 胶囊一：三段式实时液态玻璃楼层导航 [ ⤒ | 5 / 26 楼 | ⤓ ]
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
                                                    .size(width = 36.dp, height = ThreadBottomToolbarHeight)
                                                    .hiPressScale(topInteraction)
                                                    .clip(CircleShape)
                                                    .clickable(topInteraction, LocalIndication.current, enabled = !isFullyHidden && !isAtTop, role = Role.Button, onClick = onJumpToFirstFloor),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(
                                                    imageVector = ToolbarVectorIcons.QuickJumpToTop,
                                                    contentDescription = firstFloorDesc,
                                                    tint = cs.onSurface.copy(alpha = if (isAtTop) 0.30f else 0.85f),
                                                    modifier = Modifier.size(17.dp),
                                                )
                                            }

                                            Box(Modifier.width(0.5.dp).height(PillDividerHeight).background(pillDividerColor))

                                            val floorInteraction = remember { MutableInteractionSource() }
                                            val displayFloorLabel = dragScrubValue?.let { target ->
                                                if (isMultiPage) "第 $target / $safeLastPage 页" else "$target / $safeTotalFloors 楼"
                                            } ?: floorLabel
                                            Box(
                                                modifier = Modifier
                                                    .height(ThreadBottomToolbarHeight)
                                                    .hiPressScale(floorInteraction)
                                                    .clip(CircleShape)
                                                    .pointerInput(hasJumpSlider, isFullyHidden) {
                                                        if (!hasJumpSlider || isFullyHidden) return@pointerInput
                                                        var accDy = 0f
                                                        var startValue = 1
                                                        detectVerticalDragGestures(
                                                            onDragStart = {
                                                                accDy = 0f
                                                                startValue = if (latestIsMultiPage) latestSafePage else latestSafeFloor
                                                                dragScrubValue = startValue
                                                            },
                                                            onDragCancel = { dragScrubValue = null },
                                                            onDragEnd = {
                                                                val target = dragScrubValue
                                                                dragScrubValue = null
                                                                if (target != null) {
                                                                    if (latestIsMultiPage && target != latestSafePage) {
                                                                        latestOnJumpToPage(target)
                                                                    } else if (!latestIsMultiPage && target != latestSafeFloor) {
                                                                        latestOnJumpToFloorNumber(target)
                                                                    }
                                                                }
                                                            },
                                                            onVerticalDrag = { change, dragAmount ->
                                                                change.consume()
                                                                accDy += dragAmount
                                                                val maxValue = if (latestIsMultiPage) latestSafeLastPage else latestSafeTotalFloors.coerceAtLeast(1)
                                                                val stepPx = (if (latestIsMultiPage) 22.dp else 14.dp).toPx().coerceAtLeast(12f)
                                                                val delta = (-accDy / stepPx).roundToInt()
                                                                dragScrubValue = (startValue + delta).coerceIn(1, maxValue)
                                                            },
                                                        )
                                                    }
                                                    .clickable(floorInteraction, LocalIndication.current, enabled = !isFullyHidden, role = Role.Button) { onExpandedChange(true) }
                                                    .semantics(mergeDescendants = true) { contentDescription = capsuleDesc }
                                                    .padding(horizontal = 12.dp),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Text(
                                                    text = displayFloorLabel,
                                                    style = if (dragScrubValue != null) tabularLabelStyle.copy(fontWeight = FontWeight.SemiBold) else tabularLabelStyle,
                                                    color = if (dragScrubValue != null) cs.primary else cs.onSurface,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    modifier = Modifier.clearAndSetSemantics {},
                                                )
                                            }

                                            Box(Modifier.width(0.5.dp).height(PillDividerHeight).background(pillDividerColor))

                                            val bottomInteraction = remember { MutableInteractionSource() }
                                            Box(
                                                modifier = Modifier
                                                    .size(width = 36.dp, height = ThreadBottomToolbarHeight)
                                                    .hiPressScale(bottomInteraction)
                                                    .clip(CircleShape)
                                                    .clickable(bottomInteraction, LocalIndication.current, enabled = !isFullyHidden && !isAtBottom, role = Role.Button, onClick = onJumpToLatestReply),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(
                                                    imageVector = ToolbarVectorIcons.QuickJumpToBottom,
                                                    contentDescription = latestReplyDesc,
                                                    tint = cs.onSurface.copy(alpha = if (isAtBottom) 0.30f else 0.85f),
                                                    modifier = Modifier.size(17.dp),
                                                )
                                            }
                                        }
                                    }

                                    // 按钮二：独立圆形紧凑快捷回复 [ ✎ ]（「更多」菜单已移至标题栏右上角）
                                    val replyInteraction = remember { MutableInteractionSource() }
                                    Box(
                                        modifier = Modifier
                                            .size(ThreadBottomToolbarHeight)
                                            .shadow(elevation = 4.dp, shape = CircleShape, ambientColor = Color.Black.copy(alpha = 0.08f), spotColor = Color.Black.copy(alpha = 0.12f))
                                            .hiPressScale(replyInteraction)
                                            .clip(CircleShape)
                                            .background(pillBg, CircleShape)
                                            .border(0.75.dp, pillBorder, CircleShape)
                                            .clickable(replyInteraction, LocalIndication.current, enabled = !isFullyHidden, role = Role.Button, onClick = onReplyClick),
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
