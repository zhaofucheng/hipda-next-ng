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
import androidx.compose.material.icons.rounded.MoreVert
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
 * 参照 `lucaslus/LinDo` 设计的帖子详情右下角高透双胶囊悬浮控制栏：
 * - 收起态靠右下角紧凑排布，左侧完全留白不遮挡楼层正文与作者信息：
 *   - 胶囊一（三段式楼层导航）：`[ ⤒ | 当前 / 总楼 楼 | ⤓ ]`，左翼顶楼、右翼末楼、中段点按原地展开精确跳楼/跳页条、上下拖拽快刷楼层；
 *   - 胶囊二（两键操作）：`[ ⋮ | ✎ ]`，左侧收拢收藏/本地固定/只看楼主/刷新/链接操作，右侧一键快速回复。
 * - 展开态切换为单块 `HiGlassRegion` + `HiGlassSurface` 承载 [InlinePageJumpBar]。
 */
@Composable
fun ThreadBottomToolbar(
    page: Int,
    lastPage: Int,
    isFavorited: Boolean,
    isAttention: Boolean,
    glassState: HiGlassState,
    suppressBottomGlass: Boolean,
    isJumpBarExpanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onReplyClick: () -> Unit,
    onJumpToPage: (Int) -> Unit,
    onToggleFavorite: () -> Unit,
    onRefreshClick: () -> Unit,
    onToggleAttention: () -> Unit,
    onCopyLinkClick: () -> Unit,
    onOpenInBrowserClick: () -> Unit,
    onShareClick: () -> Unit,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 0.dp,
    currentFloor: Int = 1,
    totalFloors: Int = currentFloor.coerceAtLeast(1),
    isAuthorOnly: Boolean = false,
    isAtTop: Boolean = page <= 1 && currentFloor <= 1,
    isAtBottom: Boolean = if (lastPage > 1) page >= lastPage else currentFloor >= totalFloors.coerceAtLeast(1),
    onToggleAuthorOnly: () -> Unit = {},
    onJumpToFirstFloor: () -> Unit = { onJumpToPage(1) },
    onJumpToLatestReply: () -> Unit = { onJumpToPage(lastPage.coerceAtLeast(1)) },
    onJumpToFloorNumber: (Int) -> Unit = {},
    scrollController: ScrollHideBarController? = null,
    onMoreMenuExpandedChange: (Boolean) -> Unit = {},
    @Suppress("UNUSED_PARAMETER") isRefreshing: Boolean = false,
    isPinned: Boolean = false,
    onTogglePin: (() -> Unit)? = null,
) {
    if (suppressBottomGlass) return

    val safeLastPage = lastPage.coerceAtLeast(1)
    val safePage = page.coerceIn(1, safeLastPage)
    val safeFloor = currentFloor.coerceAtLeast(1)
    val safeTotalFloors = totalFloors.coerceAtLeast(1)
    val hasJumpSlider = safeLastPage > 1 || safeTotalFloors > 1
    var moreMenuExpanded by remember { mutableStateOf(false) }
    var toolbarHasFocus by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val isFullyHidden by remember(scrollController) { derivedStateOf { scrollController?.isFullyHidden == true } }
    val latestOnMoreMenuExpandedChange by rememberUpdatedState(onMoreMenuExpandedChange)
    LaunchedEffect(isJumpBarExpanded) { if (isJumpBarExpanded) moreMenuExpanded = false }
    LaunchedEffect(isFullyHidden) { if (isFullyHidden && toolbarHasFocus) focusManager.clearFocus() }
    DisposableEffect(moreMenuExpanded) {
        latestOnMoreMenuExpandedChange(moreMenuExpanded)
        onDispose { latestOnMoreMenuExpandedChange(false) }
    }
    BackHandler(enabled = isJumpBarExpanded) { onExpandedChange(false) }

    val cs = MaterialTheme.colorScheme
    val darkTheme = HiTheme.state.darkTheme
    val replyLabel = stringResource(R.string.thread_detail_toolbar_reply)
    val firstFloorDesc = stringResource(R.string.thread_detail_jump_first_floor)
    val latestReplyDesc = stringResource(R.string.thread_detail_jump_latest_reply)
    val moreDesc = stringResource(R.string.thread_detail_toolbar_more)
    val floorLabel = if (safeTotalFloors > 1) "$safeFloor / $safeTotalFloors 楼" else stringResource(R.string.common_floor_badge, safeFloor)
    val capsuleDesc = stringResource(R.string.thread_detail_floor_capsule_description_jumpable, safeFloor)
    val tabularLabelStyle = MaterialTheme.typography.labelLarge.let { style ->
        remember(style) { style.copy(fontFeatureSettings = "tnum", fontWeight = FontWeight.Medium) }
    }

    var dragScrubFloor by remember { mutableStateOf<Int?>(null) }
    val latestSafeFloor by rememberUpdatedState(safeFloor)
    val latestSafeTotalFloors by rememberUpdatedState(safeTotalFloors)
    val latestOnJumpToFloorNumber by rememberUpdatedState(onJumpToFloorNumber)

    val pillBg = if (darkTheme) cs.surfaceContainerHigh.copy(alpha = 0.80f) else Color.White.copy(alpha = 0.86f)
    val pillBorder = cs.outlineVariant.copy(alpha = if (darkTheme) 0.42f else 0.55f)
    val pillDividerColor = cs.outlineVariant.copy(alpha = if (darkTheme) 0.35f else 0.50f)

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
                .align(Alignment.BottomEnd)
                .fillMaxWidth()
                .padding(bottom = effectiveBottomInset + ThreadBottomToolbarBottomGap)
                .padding(horizontal = ToolbarHorizontalMargin),
            contentAlignment = Alignment.BottomEnd,
        ) {
            HiCappedFontScale {
                BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomEnd) {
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
                        contentAlignment = Alignment.BottomEnd,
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
                            // 参照 LinDo 右下角紧凑高透双胶囊：[ ⤒ | 5 / 26 楼 | ⤓ ]   [ ⋮ | ✎ ]
                            // 严格 1 个 HiGlassRegion + 1 个 HiGlassSurface（楼层主胶囊享实时液态毛玻璃，操作胶囊高透磨砂匹配，严守玻璃预算与单测拓扑）
                            HiGlassRegion(
                                contentAlignment = Alignment.BottomEnd,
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
                                            val displayFloorLabel = dragScrubFloor?.let { "$it / $safeTotalFloors 楼" } ?: floorLabel
                                            Box(
                                                modifier = Modifier
                                                    .height(ThreadBottomToolbarHeight)
                                                    .hiPressScale(floorInteraction)
                                                    .clip(CircleShape)
                                                    .pointerInput(hasJumpSlider, isFullyHidden) {
                                                        if (!hasJumpSlider || isFullyHidden) return@pointerInput
                                                        var accDy = 0f
                                                        var startFloor = 1
                                                        detectVerticalDragGestures(
                                                            onDragStart = {
                                                                accDy = 0f
                                                                startFloor = latestSafeFloor
                                                                dragScrubFloor = startFloor
                                                            },
                                                            onDragCancel = { dragScrubFloor = null },
                                                            onDragEnd = {
                                                                val target = dragScrubFloor
                                                                dragScrubFloor = null
                                                                if (target != null && target != latestSafeFloor) {
                                                                    latestOnJumpToFloorNumber(target)
                                                                }
                                                            },
                                                            onVerticalDrag = { change, dragAmount ->
                                                                change.consume()
                                                                accDy += dragAmount
                                                                val total = latestSafeTotalFloors.coerceAtLeast(1)
                                                                val stepPx = 14.dp.toPx().coerceAtLeast(12f)
                                                                val deltaFloors = (-accDy / stepPx).roundToInt()
                                                                dragScrubFloor = (startFloor + deltaFloors).coerceIn(1, total)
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
                                                    style = if (dragScrubFloor != null) tabularLabelStyle.copy(fontWeight = FontWeight.SemiBold) else tabularLabelStyle,
                                                    color = if (dragScrubFloor != null) cs.primary else cs.onSurface,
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

                                    // 胶囊二：两键紧凑操作胶囊 [ ⋮ | ✎ ]（收藏/固定/只看楼主/刷新/链接 + 一键快速回复）
                                    Row(
                                        modifier = Modifier
                                            .height(ThreadBottomToolbarHeight)
                                            .shadow(elevation = 4.dp, shape = CircleShape, ambientColor = Color.Black.copy(alpha = 0.08f), spotColor = Color.Black.copy(alpha = 0.12f))
                                            .clip(CircleShape)
                                            .background(pillBg, CircleShape)
                                            .border(0.75.dp, pillBorder, CircleShape)
                                            .padding(horizontal = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        val moreInteraction = remember { MutableInteractionSource() }
                                        Box(
                                            modifier = Modifier.size(width = 40.dp, height = ThreadBottomToolbarHeight),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .hiPressScale(moreInteraction)
                                                    .clip(CircleShape)
                                                    .clickable(moreInteraction, LocalIndication.current, enabled = !isFullyHidden, role = Role.Button) { moreMenuExpanded = true },
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.MoreVert,
                                                    contentDescription = moreDesc,
                                                    tint = cs.onSurface.copy(alpha = 0.88f),
                                                    modifier = Modifier.size(19.dp),
                                                )
                                                if (isFavorited || isPinned) {
                                                    Box(
                                                        modifier = Modifier
                                                            .align(Alignment.TopEnd)
                                                            .padding(top = 9.dp, end = 7.dp)
                                                            .size(5.dp)
                                                            .clip(CircleShape)
                                                            .background(cs.primary),
                                                    )
                                                }
                                            }
                                            ThreadMoreDropdownMenu(
                                                expanded = moreMenuExpanded,
                                                isAuthorOnly = isAuthorOnly,
                                                isFavorited = isFavorited,
                                                isAttention = isAttention,
                                                isPinned = isPinned,
                                                onDismiss = { moreMenuExpanded = false },
                                                onToggleAuthorOnly = onToggleAuthorOnly,
                                                onToggleFavorite = onToggleFavorite,
                                                onTogglePin = onTogglePin,
                                                onRefresh = onRefreshClick,
                                                onToggleAttention = onToggleAttention,
                                                onCopyLink = onCopyLinkClick,
                                                onOpenInBrowser = onOpenInBrowserClick,
                                                onShare = onShareClick,
                                            )
                                        }

                                        Box(Modifier.width(0.5.dp).height(PillDividerHeight).background(pillDividerColor))

                                        val replyInteraction = remember { MutableInteractionSource() }
                                        Box(
                                            modifier = Modifier
                                                .size(width = 40.dp, height = ThreadBottomToolbarHeight)
                                                .hiPressScale(replyInteraction)
                                                .clip(CircleShape)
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
}

@Composable
private fun ThreadMoreDropdownMenu(
    expanded: Boolean,
    isAuthorOnly: Boolean,
    isFavorited: Boolean,
    isAttention: Boolean,
    isPinned: Boolean,
    onDismiss: () -> Unit,
    onToggleAuthorOnly: () -> Unit,
    onToggleFavorite: () -> Unit,
    onTogglePin: (() -> Unit)?,
    onRefresh: () -> Unit,
    onToggleAttention: () -> Unit,
    onCopyLink: () -> Unit,
    onOpenInBrowser: () -> Unit,
    onShare: () -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        ThreadMoreMenuItem(
            stringResource(if (isAuthorOnly) R.string.thread_detail_action_view_all else R.string.thread_detail_action_author_only),
        ) {
            onDismiss()
            onToggleAuthorOnly()
        }
        ThreadMoreMenuItem(
            stringResource(if (isFavorited) R.string.thread_detail_toolbar_unfavorite else R.string.thread_detail_toolbar_favorite),
        ) {
            onDismiss()
            onToggleFavorite()
        }
        if (onTogglePin != null) {
            ThreadMoreMenuItem(
                stringResource(if (isPinned) R.string.thread_detail_more_unpin else R.string.thread_detail_more_pin),
            ) {
                onDismiss()
                onTogglePin()
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
        ThreadMoreMenuItem(stringResource(R.string.common_action_refresh)) { onDismiss(); onRefresh() }
        ThreadMoreMenuItem(stringResource(if (isAttention) R.string.thread_detail_more_unattention else R.string.thread_detail_more_attention)) { onDismiss(); onToggleAttention() }
        ThreadMoreMenuItem(stringResource(R.string.thread_detail_more_copy_link)) { onDismiss(); onCopyLink() }
        ThreadMoreMenuItem(stringResource(R.string.thread_detail_more_open_in_browser)) { onDismiss(); onOpenInBrowser() }
        ThreadMoreMenuItem(stringResource(R.string.thread_detail_more_share)) { onDismiss(); onShare() }
    }
}

@Composable
private fun ThreadMoreMenuItem(label: String, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(label, maxLines = 1) }, onClick = onClick, modifier = Modifier.heightIn(min = 48.dp))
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
