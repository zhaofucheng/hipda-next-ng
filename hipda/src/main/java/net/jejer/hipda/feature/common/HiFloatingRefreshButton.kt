package net.jejer.hipda.feature.common

import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.positionChange
import kotlin.math.abs
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import net.jejer.hipda.ui.designsystem.hiHorizontalSafeInsets
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import net.jejer.hipda.data.settings.HapticAction
import net.jejer.hipda.R
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.SwipePagingMode
import net.jejer.hipda.feature.app.MainActivity
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.feedback.hiPressScale
import net.jejer.hipda.ui.designsystem.feedback.rememberHiHaptics
import net.jejer.hipda.ui.designsystem.findComponentActivity
import net.jejer.hipda.ui.designsystem.hiFloatingBorderColor
import net.jejer.hipda.ui.designsystem.hiTopSafeBar
import net.jejer.hipda.ui.designsystem.motion.HiMotion

private val FLOATING_REFRESH_SIZE: Dp = 46.dp
private val FLOATING_CAPSULE_WIDTH: Dp = 42.dp
private val FLOATING_CAPSULE_SLOT_HEIGHT: Dp = 40.dp
private val FLOATING_REFRESH_EDGE_MARGIN: Dp = 16.dp
private val FLOATING_REFRESH_UNIFIED_TOP_CLEARANCE: Dp = 60.dp
private val FLOATING_REFRESH_UNIFIED_BOTTOM_CLEARANCE: Dp = 76.dp
private const val VIEWPORT_PAGE_STEP_FRACTION: Float = 0.85f

/** 由应用根容器单源下发的统一高透悬浮快捷组配置（悬浮刷新 + 悬浮上下翻屏共用自由停靠坐标）。 */
@Immutable
data class FloatingRefreshConfig(
    val enabled: Boolean = false,
    val pagingEnabled: Boolean = false,
    val volumeKeyPagingEnabled: Boolean = false,
    val swipePagingMode: SwipePagingMode = SwipePagingMode.OFF,
    val xRatio: Float = AppSettings.DEFAULT_FLOATING_REFRESH_X_RATIO,
    val yRatio: Float = AppSettings.DEFAULT_FLOATING_REFRESH_Y_RATIO,
    val onDockChanged: (xRatio: Float, yRatio: Float) -> Unit = { _, _ -> },
) {
    val onRight: Boolean get() = xRatio >= 0.5f

    fun isSwipePagingActive(eInkMode: Boolean): Boolean =
        swipePagingMode == SwipePagingMode.ALWAYS ||
            (swipePagingMode == SwipePagingMode.EINK_ONLY && eInkMode)
}

val LocalFloatingRefreshConfig = compositionLocalOf { FloatingRefreshConfig() }

private val ZeroSpinAngleState: State<Float> = object : State<Float> {
    override val value: Float get() = 0f
}

/** 统一刷新旋转角度动画状态：仅在绘制层 `graphicsLayer` 读取 `.value`，刷新旋转期间 0 重组，尊重「减少动态效果」与墨水屏。 */
@Composable
fun rememberRefreshSpinAngleState(isRefreshing: Boolean): State<Float> {
    val reducedMotion = HiTheme.isReducedMotion || HiTheme.state.eInkMode
    if (!isRefreshing || reducedMotion) return ZeroSpinAngleState
    val transition = rememberInfiniteTransition(label = "HiRefreshSpin")
    return transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = HiMotion.spinnerRepeatable(),
        label = "HiRefreshSpinAngle",
    )
}

/** 按当前可视区净高度的 85% 翻动一屏（墨水屏或减动效模式下 0ms 瞬切无拖影，普通模式下轻快平滑滚动）。 */
suspend fun LazyListState.pageByViewport(down: Boolean, instant: Boolean) {
    val info = layoutInfo
    val netHeight = (info.viewportSize.height - info.beforeContentPadding - info.afterContentPadding).coerceAtLeast(240)
    val delta = netHeight * VIEWPORT_PAGE_STEP_FRACTION * (if (down) 1f else -1f)
    if (instant) {
        scrollBy(delta)
    } else {
        animateScrollBy(delta, HiMotion.spatialFast())
    }
}

/**
 * 竖向整屏滑动翻页手势（墨水屏默认开启，普通屏也可选用）：
 * - 横滑（|dx| ≥ |dy|）立即放行，绝不干扰标签行切版块、整屏右滑返回、侧栏抽屉与代码块横滚；
 * - 未超过 touchSlop 的点击/长按不消费，链接、图片与楼层菜单正常响应；
 * - 顶部大幅下拉（≥ 96dp）支持刷新列表，其余竖向滑动抬手后按整屏上/下翻页，杜绝墨水屏跟手微滑残影。
 */
@Composable
fun Modifier.hiSwipePaging(
    enabled: Boolean,
    canScrollBackward: () -> Boolean,
    onPageUp: () -> Unit,
    onPageDown: () -> Unit,
    onPullRefresh: (() -> Unit)? = null,
): Modifier {
    if (!enabled) return this
    val density = LocalDensity.current
    val latestCanBack by rememberUpdatedState(canScrollBackward)
    val latestPageUp by rememberUpdatedState(onPageUp)
    val latestPageDown by rememberUpdatedState(onPageDown)
    val latestRefresh by rememberUpdatedState(onPullRefresh)
    val minSwipePx = with(density) { 40.dp.toPx() }
    val minRefreshPx = with(density) { 96.dp.toPx() }
    return this.pointerInput(enabled, minSwipePx, minRefreshPx) {
        val touchSlop = viewConfiguration.touchSlop
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var decided = false
            var totalDx = 0f
            var totalDy = 0f
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.changes.count { it.pressed } > 1) {
                decided = false
                break
            }
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) {
                    if (decided) {
                        change.consume()
                        when {
                            totalDy <= -minSwipePx -> latestPageDown()
                            totalDy >= minRefreshPx && !latestCanBack() && latestRefresh != null -> latestRefresh?.invoke()
                            totalDy >= minSwipePx -> latestPageUp()
                        }
                    }
                    break
                }
                if (!decided && change.isConsumed) break
                val delta = change.positionChange()
                totalDx += delta.x
                totalDy += delta.y
                if (!decided) {
                    if (abs(totalDx) >= touchSlop && abs(totalDx) >= abs(totalDy)) {
                        // Horizontal gesture (swipe tabs / back / drawer / code scroll) owns this stream.
                        break
                    }
                    if (abs(totalDy) >= touchSlop && abs(totalDy) > abs(totalDx)) {
                        decided = true
                        change.consume()
                    }
                } else {
                    change.consume()
                }
            }
        }
    }
}

const val VOLUME_PAGING_PRIORITY_LIST: Int = 10
const val VOLUME_PAGING_PRIORITY_DETAIL: Int = 20

/** 绑定物理音量上/下键翻屏：按优先级栈管理（详情 20 > 列表 10），在弹窗/输入/播放视频时自动解绑交还系统媒体音量。 */
@Composable
fun BindVolumeKeyPaging(
    enabled: Boolean,
    priority: Int = VOLUME_PAGING_PRIORITY_LIST,
    onPage: (down: Boolean) -> Boolean,
) {
    val activity = LocalContext.current.findComponentActivity() as? MainActivity ?: return
    val latestOnPage by rememberUpdatedState(onPage)
    DisposableEffect(activity, enabled, priority) {
        if (!enabled) return@DisposableEffect onDispose {}
        val token = activity.registerVolumeKeyPageHandler(priority) { down -> latestOnPage(down) }
        onDispose {
            activity.unregisterVolumeKeyPageHandler(token)
        }
    }
}

/**
 * 统一高透悬浮快捷胶囊（默认隐藏，按开关组合展示「上一屏 / 下一屏 / 刷新」）：
 * - 只开刷新时为 `46dp` 正圆球，下滑阅读自动隐去；
 * - 开启上下翻屏时自动合体为 `42dp` 宽竖向胶囊，且**点按翻屏时保持常显不自隐**，确保可单手连续点按翻页；
 * - 长按任意位置触发拖拽并在屏幕安全范围内自由停靠持久化，墨水屏模式下自动切换为纯白实黑细线框。
 */
@Composable
fun HiFloatingRefreshButton(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    topInset: Dp = Dp.Unspecified,
    bottomInset: Dp = Dp.Unspecified,
    visible: Boolean = true,
    suppressForOverlay: Boolean = false,
    onPageUp: (() -> Unit)? = null,
    onPageDown: (() -> Unit)? = null,
    canPageUp: Boolean = true,
    canPageDown: Boolean = true,
    buttons: ReaderButtons? = null,
    preview: Boolean = false,
) {
    val config = LocalFloatingRefreshConfig.current
    val showRefresh = config.enabled
    val showPaging = config.pagingEnabled && onPageUp != null && onPageDown != null
    if (!showRefresh && !showPaging) return

    // 开启上下翻屏时，点按「下一屏」会导致列表下滚，因此翻屏态不因普通下滚隐藏，仅在弹层打开时避让
    val effectiveVisible = if (showPaging) !suppressForOverlay else (showRefresh && visible && !suppressForOverlay)

    val cs = MaterialTheme.colorScheme
    val themeState = HiTheme.state
    val eInkMode = themeState.eInkMode
    val darkTheme = themeState.darkTheme
    val pureBlack = themeState.pureBlack
    val pagingHaptics = rememberHiHaptics(HapticAction.READING)
    val haptics = rememberHiHaptics()
    val latestOnRefresh by rememberUpdatedState(onRefresh)
    val latestRefreshing by rememberUpdatedState(isRefreshing)
    val latestOnPageUp by rememberUpdatedState(onPageUp)
    val latestOnPageDown by rememberUpdatedState(onPageDown)
    val refreshLabel = stringResource(R.string.common_action_refresh)
    val prevScreenLabel = stringResource(R.string.common_screen_prev)
    val nextScreenLabel = stringResource(R.string.common_screen_next)

    val scale = buttons?.scale ?: 1f
    val capsuleWidth = FLOATING_CAPSULE_WIDTH * scale
    val slotHeight = FLOATING_CAPSULE_SLOT_HEIGHT * maxOf(1f, scale)
    val refreshSize = FLOATING_REFRESH_SIZE * scale
    var pressed by remember { mutableStateOf(false) }
    val slotCount = (if (showPaging) 2 else 0) + (if (showRefresh) 1 else 0)
    val widgetWidthDp = if (showPaging) capsuleWidth else refreshSize
    val widgetHeightDp = if (showPaging) slotHeight * slotCount else refreshSize
    val widgetShape = CircleShape

    val targetAlpha = when {
        !effectiveVisible -> 0f
        showPaging && !visible && !eInkMode -> 0.58f
        else -> 1f
    }
    val visibilityAlpha by animateFloatAsState(
        targetValue = targetAlpha,
        animationSpec = HiMotion.effectsDefault(),
        label = "FloatingRefreshAlpha",
    )
    if (visibilityAlpha <= 0.01f && !effectiveVisible) return

    val spinAngleState = rememberRefreshSpinAngleState(isRefreshing)

    EdgeDock(
        config, widgetWidthDp, widgetHeightDp, modifier, topInset, bottomInset, effectiveVisible, preview,
    ) { position, dragModifier, isDragging ->
        val surfaceBg = when {
            eInkMode -> HiEInkTokens.PaperWhite
            buttons != null -> buttons.surfaceColor(cs, themeState, pressed || isDragging)
            pureBlack -> cs.surfaceContainerHigh.copy(alpha = 0.86f)
            darkTheme -> cs.surfaceContainerHigh.copy(alpha = 0.72f)
            else -> cs.surfaceContainerHigh.copy(alpha = 0.70f)
        }
        val borderColor = if (buttons == null) hiFloatingBorderColor(cs, themeState)
            else buttons.borderColor(cs, themeState, pressed || isDragging)
        val borderWidth = if (eInkMode) 1.dp else 0.75.dp
        val baseIconTint = if (eInkMode) HiEInkTokens.InkBlack else cs.onSurface.copy(alpha = 0.86f)

        if (!showPaging) {
            val interaction = remember { MutableInteractionSource() }
            val iconTint = if (isRefreshing && !eInkMode) cs.primary else baseIconTint
            Box(
                modifier = position
                    .size(refreshSize)
                    .graphicsLayer { alpha = visibilityAlpha }
                    .hiPressScale(interaction)
                    .clip(widgetShape)
                    .background(surfaceBg, widgetShape)
                    .border(borderWidth, borderColor, widgetShape)
                    .followPress { pressed = it }.then(dragModifier)
                    .clickable(
                        interactionSource = interaction,
                        indication = LocalIndication.current,
                        enabled = effectiveVisible && !isDragging,
                        role = Role.Button,
                        onClick = {
                            if (!latestRefreshing) {
                                haptics.tap()
                                latestOnRefresh()
                            }
                        },
                    )
                    .semantics { contentDescription = refreshLabel },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier
                        .size(21.dp * scale)
                        .graphicsLayer { rotationZ = spinAngleState.value },
                )
            }
        } else {
            Column(
                modifier = position
                    .width(capsuleWidth)
                    .graphicsLayer { alpha = visibilityAlpha }
                    .clip(widgetShape)
                    .background(surfaceBg, widgetShape)
                    .border(borderWidth, borderColor, widgetShape)
                    .followPress { pressed = it }.then(dragModifier),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .width(capsuleWidth)
                        .height(slotHeight)
                        .clickable(
                            enabled = effectiveVisible && !isDragging && canPageUp,
                            role = Role.Button,
                            onClick = {
                                pagingHaptics.tap()
                                latestOnPageUp?.invoke()
                            },
                        )
                        .semantics { contentDescription = prevScreenLabel },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowUp,
                        contentDescription = null,
                        tint = baseIconTint,
                        modifier = Modifier.size(22.dp * scale).alpha(if (canPageUp) 1f else 0.35f),
                    )
                }
                HorizontalDivider(
                    thickness = if (eInkMode) 0.75.dp else 0.5.dp,
                    color = borderColor.copy(alpha = if (eInkMode) 1f else 0.45f),
                )
                Box(
                    modifier = Modifier
                        .width(capsuleWidth)
                        .height(slotHeight)
                        .clickable(
                            enabled = effectiveVisible && !isDragging && canPageDown,
                            role = Role.Button,
                            onClick = {
                                pagingHaptics.tap()
                                latestOnPageDown?.invoke()
                            },
                        )
                        .semantics { contentDescription = nextScreenLabel },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = null,
                        tint = baseIconTint,
                        modifier = Modifier.size(22.dp * scale).alpha(if (canPageDown) 1f else 0.35f),
                    )
                }
                if (showRefresh) {
                    HorizontalDivider(
                        thickness = if (eInkMode) 0.75.dp else 0.5.dp,
                        color = borderColor.copy(alpha = if (eInkMode) 1f else 0.45f),
                    )
                    val iconTint = if (isRefreshing && !eInkMode) cs.primary else baseIconTint
                    Box(
                        modifier = Modifier
                            .width(capsuleWidth)
                            .height(slotHeight)
                            .clickable(
                                enabled = effectiveVisible && !isDragging,
                                role = Role.Button,
                                onClick = {
                            if (!latestRefreshing) {
                                haptics.tap()
                                latestOnRefresh()
                            }
                        },
                            )
                            .semantics { contentDescription = refreshLabel },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            tint = iconTint,
                            modifier = Modifier
                                .size(19.dp * scale)
                                .graphicsLayer { rotationZ = spinAngleState.value },
                        )
                    }
                }
            }
        }
    }
}

/** 翻屏、刷新和待读共用的安全停靠范围与自由位置拖拽手势。 */
@Composable
internal fun EdgeDock(
    config: FloatingRefreshConfig,
    widgetWidthDp: Dp,
    widgetHeightDp: Dp,
    modifier: Modifier = Modifier,
    topInset: Dp = Dp.Unspecified,
    bottomInset: Dp = Dp.Unspecified,
    effectiveVisible: Boolean = true,
    preview: Boolean = false,
    directDrag: Boolean = true,
    content: @Composable (position: Modifier, drag: Modifier, dragging: Boolean) -> Unit,
) {
    val density = LocalDensity.current
    val haptic by rememberUpdatedState(LocalHapticFeedback.current)
    val latestConfig by rememberUpdatedState(config)
    var isDragging by remember { mutableStateOf(false) }
    var dragX by remember { mutableFloatStateOf(0f) }
    var dragY by remember { mutableFloatStateOf(0f) }
    var pendingDock by remember(config.xRatio, config.yRatio) { mutableStateOf<Pair<Float, Float>?>(null) }
    val effectiveXRatio = pendingDock?.first ?: config.xRatio
    val effectiveYRatio = pendingDock?.second ?: config.yRatio
    val latestXRatio by rememberUpdatedState(effectiveXRatio)
    val latestYRatio by rememberUpdatedState(effectiveYRatio)

    val statusBarTop = WindowInsets.hiTopSafeBar.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val hSafePadding = WindowInsets.hiHorizontalSafeInsets.asPaddingValues()
    val layoutDir = LocalLayoutDirection.current
    val safeStartDp = hSafePadding.calculateLeftPadding(layoutDir)
    val safeEndDp = hSafePadding.calculateRightPadding(layoutDir)
    val unifiedTop = statusBarTop + FLOATING_REFRESH_UNIFIED_TOP_CLEARANCE
    val unifiedBottom = navBarBottom + FLOATING_REFRESH_UNIFIED_BOTTOM_CLEARANCE
    val resolvedTopInset = if (preview) 2.dp else if (topInset != Dp.Unspecified) maxOf(topInset, unifiedTop) else unifiedTop
    val resolvedBottomInset = if (preview) 2.dp else if (bottomInset != Dp.Unspecified) maxOf(bottomInset, unifiedBottom) else unifiedBottom

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val containerW = constraints.maxWidth.toFloat()
        val containerH = constraints.maxHeight.toFloat()
        val widthPx = with(density) { widgetWidthDp.toPx() }
        val heightPx = with(density) { widgetHeightDp.toPx() }
        val edgePx = with(density) { FLOATING_REFRESH_EDGE_MARGIN.toPx() }
        val safeStartPx = if (preview) 0f else with(density) { safeStartDp.toPx() }
        val safeEndPx = if (preview) 0f else with(density) { safeEndDp.toPx() }
        val topPx = with(density) { resolvedTopInset.toPx() }
        val bottomPx = with(density) { resolvedBottomInset.toPx() }

        val minX = (safeStartPx + edgePx).coerceAtLeast(0f)
        val maxX = (containerW - safeEndPx - edgePx - widthPx).coerceAtLeast(minX)
        val minY = topPx.coerceAtLeast(0f)
        val maxY = (containerH - bottomPx - heightPx).coerceAtLeast(minY)

        val resolvedX = minX + effectiveXRatio.coerceIn(0f, 1f) * (maxX - minX)
        val resolvedY = minY + effectiveYRatio.coerceIn(0.05f, 1f) * (maxY - minY)

        val animatedX by animateFloatAsState(
            targetValue = if (isDragging) dragX else resolvedX,
            animationSpec = HiMotion.spatialSnap(),
            label = "FloatingRefreshX",
        )
        val animatedY by animateFloatAsState(
            targetValue = if (isDragging) dragY else resolvedY,
            animationSpec = HiMotion.spatialSnap(),
            label = "FloatingRefreshY",
        )
        val posX = if (isDragging) dragX else animatedX
        val posY = if (isDragging) dragY else animatedY

        val dragModifier = Modifier.pointerInput(effectiveVisible, directDrag, containerW, containerH, topPx, bottomPx, widthPx, heightPx) {
            if (!effectiveVisible || preview) return@pointerInput
            var currentX = 0f
            var currentY = 0f
            val onStart: () -> Unit = {
                if (!directDrag) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                currentX = minX + latestXRatio.coerceIn(0f, 1f) * (maxX - minX)
                currentY = minY + latestYRatio.coerceIn(0.05f, 1f) * (maxY - minY)
                dragX = currentX
                dragY = currentY
                isDragging = true
            }
            val onMove: (androidx.compose.ui.geometry.Offset) -> Unit = { dragAmount ->
                currentX = (currentX + dragAmount.x).coerceIn(minX, maxX)
                currentY = (currentY + dragAmount.y).coerceIn(minY, maxY)
                dragX = currentX
                dragY = currentY
            }
            val onEnd: () -> Unit = {
                val spanX = (maxX - minX).coerceAtLeast(1f)
                val spanY = (maxY - minY).coerceAtLeast(1f)
                val nextXRatio = ((currentX - minX) / spanX).coerceIn(0f, 1f)
                val nextYRatio = ((currentY - minY) / spanY).coerceIn(0.05f, 1f)
                pendingDock = nextXRatio to nextYRatio
                isDragging = false
                latestConfig.onDockChanged(nextXRatio, nextYRatio)
            }
            try {
                if (directDrag) {
                    detectDragGestures(
                        onDragStart = { onStart() },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            onMove(dragAmount)
                        },
                        onDragCancel = { isDragging = false },
                        onDragEnd = onEnd,
                    )
                } else {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { onStart() },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            onMove(dragAmount)
                        },
                        onDragCancel = { isDragging = false },
                        onDragEnd = onEnd,
                    )
                }
            } finally {
                isDragging = false
            }
        }

        content(Modifier.offset { IntOffset(posX.roundToInt(), posY.roundToInt()) }, dragModifier, isDragging)
    }
}
