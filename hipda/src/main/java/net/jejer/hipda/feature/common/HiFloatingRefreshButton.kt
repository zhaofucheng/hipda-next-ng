package net.jejer.hipda.feature.common

import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerInputScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.isActive
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.input.pointer.PointerEventPass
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
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.VerticalDivider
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import net.jejer.hipda.ui.designsystem.hiHorizontalSafeInsets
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
    val reverseVolumePaging: Boolean = false,
    val eInkReadingGuide: Boolean = false,
    val swipePagingMode: SwipePagingMode = SwipePagingMode.OFF,
    val xRatio: Float = AppSettings.DEFAULT_FLOATING_REFRESH_X_RATIO,
    val yRatio: Float = AppSettings.DEFAULT_FLOATING_REFRESH_Y_RATIO,
    val onDockChanged: (xRatio: Float, yRatio: Float) -> Unit = { _, _ -> },
) {
    fun isSwipePagingActive(eInkMode: Boolean): Boolean =
        swipePagingMode == SwipePagingMode.ALWAYS ||
            (swipePagingMode == SwipePagingMode.EINK_ONLY && eInkMode)
}

val LocalFloatingRefreshConfig = compositionLocalOf { FloatingRefreshConfig() }

// 分栏可同时显示多组按钮。仅发布实际可见的按钮边界，待读浮窗在根窗口坐标中避让。
internal val LocalPagingBounds = androidx.compose.runtime.staticCompositionLocalOf<MutableMap<Any, Rect>?> { null }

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
suspend fun LazyListState.pageByViewport(down: Boolean, instant: Boolean): Float {
    val info = layoutInfo
    val netHeight = info.viewportSize.height - info.beforeContentPadding - info.afterContentPadding
    if (netHeight <= 0) return 0f
    val delta = netHeight * VIEWPORT_PAGE_STEP_FRACTION * (if (down) 1f else -1f)
    return if (instant) {
        scrollBy(delta)
    } else {
        animateScrollBy(delta, HiMotion.spatialFast())
    }
}

/**
 * 竖向整屏滑动翻页手势：
 * - 横滑（|dx| ≥ |dy|）立即放行，绝不干扰标签行切版块、整屏右滑返回、侧栏抽屉与代码块横滚；
 * - 未超过 touchSlop 的点击/长按不消费，链接、图片与楼层菜单正常响应；
 * - 达到翻屏距离立即翻一次，顶部下拉刷新仍等松手确认；
 * - 翻屏前落下第二指改用双指跟手滚动，抬起任一指即停，本次手势不再翻屏。
 */
@Composable
fun Modifier.hiSwipePaging(
    enabled: Boolean,
    listState: LazyListState,
    onPageUp: () -> Unit,
    onPageDown: () -> Unit,
    onPullRefresh: (() -> Unit)? = null,
    canScrollBackward: () -> Boolean = { listState.canScrollBackward },
    pagingConnection: NestedScrollConnection? = null,
): Modifier {
    if (!enabled) return this
    val density = LocalDensity.current
    val latestCanBack by rememberUpdatedState(canScrollBackward)
    val latestPageUp by rememberUpdatedState(onPageUp)
    val latestPageDown by rememberUpdatedState(onPageDown)
    val latestRefresh by rememberUpdatedState(onPullRefresh)
    val minSwipePx = with(density) { 40.dp.toPx() }
    val minRefreshPx = with(density) { 96.dp.toPx() }
    val latestConnection by rememberUpdatedState(pagingConnection)
    return this.pointerInput(listState, minSwipePx, minRefreshPx) {
        val touchSlop = viewConfiguration.touchSlop
        while (currentCoroutineContext().isActive) {
            var multiTouch = false
            val initialDrag = awaitPointerEventScope {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                var vertical = false
                var paged = false
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.changes.size > 1 && event.changes.none { it.isConsumed }) {
                        multiTouch = true
                        event.changes.forEach { it.consume() }
                        if (paged) break
                        return@awaitPointerEventScope awaitTwoFingerDrag(event, touchSlop)
                    }
                    val change = event.changes.singleOrNull() ?: break
                    if (change.id != down.id || change.isConsumed) break
                    val delta = change.position - down.position
                    if (!vertical) {
                        if (abs(delta.x) >= touchSlop && abs(delta.x) >= abs(delta.y)) {
                            // 横滑先交给版块、返回和代码块。无人接管时取消行点击。
                            awaitPointerEvent(PointerEventPass.Final)
                            if (!change.isConsumed) change.consume()
                            break
                        }
                        if (abs(delta.y) < touchSlop) {
                            if (!change.pressed) break
                            continue
                        }
                        vertical = true
                    }
                    change.consume()
                    if (!paged && abs(delta.y) >= minSwipePx) {
                        if (delta.y > 0 && latestRefresh != null && !latestCanBack()) {
                            if (!change.pressed && delta.y >= minRefreshPx) latestRefresh?.invoke()
                        } else {
                            paged = true
                            if (delta.y < 0) latestPageDown() else latestPageUp()
                        }
                    }
                    if (!change.pressed) break
                }
                null
            }
            if (initialDrag != null) {
                try {
                    dragWithTwoFingers(listState, initialDrag, latestConnection)
                } catch (_: CancellationException) {
                    // 列表定位可以接管滚动，控件离开组合时则立即退出。
                    currentCoroutineContext().ensureActive()
                }
            }
            // 第二指一旦落下，本次触摸就不会回到翻屏、刷新或触发余指下方的点击。
            awaitPointerEventScope {
                while (currentEvent.changes.any { it.pressed }) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (multiTouch) event.changes.forEach { it.consume() }
                }
            }
        }
    }
}

/** 第二指落下时重新取起点。捏合、横移或增加第三指均不触发垂直滚动。 */
private suspend fun AwaitPointerEventScope.awaitTwoFingerDrag(start: PointerEvent, slop: Float): Float? {
    if (start.changes.size != 2 || start.changes.any { !it.pressed }) return null
    val first = start.changes[0]
    val second = start.changes[1]
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        if (!event.consumeFingerPair()) return null
        val a = (event.changes.firstOrNull { it.id == first.id } ?: return null).position - first.position
        val b = (event.changes.firstOrNull { it.id == second.id } ?: return null).position - second.position
        val dy = (a.y + b.y) / 2f
        val dx = (a.x + b.x) / 2f
        if (abs(dx) >= slop && abs(dx) >= abs(dy)) return null
        if (abs(dy) > slop && a.y * b.y > 0f) return dy - kotlin.math.sign(dy) * slop
    }
}

private fun PointerEvent.consumeFingerPair(): Boolean {
    val pair = changes.size == 2 && changes.all { it.pressed && it.previousPressed && !it.isConsumed }
    changes.forEach { it.consume() }
    return pair
}

/** 跟手移动使用同一次列表滚动，抬手即停。只通知正文分页，不向外层下拉刷新传递余量。 */
private suspend fun PointerInputScope.dragWithTwoFingers(
    list: LazyListState,
    initialDrag: Float,
    connection: NestedScrollConnection?,
) {
    list.scroll(MutatePriority.UserInput) {
        fun dragBy(dy: Float) {
            if (dy == 0f) return
            val source = NestedScrollSource.UserInput
            connection?.onPreScroll(Offset(0f, dy), source)
            val moved = -scrollBy(-dy)
            connection?.onPostScroll(Offset(0f, moved), Offset(0f, dy - moved), source)
        }
        dragBy(initialDrag)
        awaitPointerEventScope {
            // 获取列表滚动权可能挂起，快速微调时抬指事件已送达，不能等到下次触摸才退出。
            while (currentEvent.changes.size == 2 && currentEvent.changes.all { it.pressed }) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (!event.consumeFingerPair()) break
                dragBy(event.calculateCentroid().y - event.calculateCentroid(useCurrent = false).y)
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
    val reverse by rememberUpdatedState(LocalFloatingRefreshConfig.current.reverseVolumePaging)
    DisposableEffect(activity, enabled, priority) {
        if (!enabled) return@DisposableEffect onDispose {}
        val token = activity.registerVolumeKeyPageHandler(priority) { down -> latestOnPage(down xor reverse) }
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
    refreshEnabled: Boolean = !isRefreshing,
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
    val latestRefreshEnabled by rememberUpdatedState(refreshEnabled)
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
    val divider = if (eInkMode) 0.75.dp else 0.5.dp
    val lines = divider * (slotCount - 1)
    val widgetHeightDp = if (showPaging) slotHeight * slotCount + lines else refreshSize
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
        compactSize = if (showPaging) DpSize(capsuleWidth * slotCount + lines, slotHeight) else null,
    ) { position, dragModifier, isDragging, horizontal ->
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
                            if (latestRefreshEnabled) {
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
            val lineColor = borderColor.copy(alpha = if (eInkMode) 1f else 0.45f)
            val capsule = position
                .graphicsLayer { alpha = visibilityAlpha }
                .clip(widgetShape)
                .background(surfaceBg, widgetShape)
                .border(borderWidth, borderColor, widgetShape)
                .followPress { pressed = it }.then(dragModifier)
            val controls: @Composable () -> Unit = {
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
                if (horizontal) VerticalDivider(thickness = divider, color = lineColor)
                else HorizontalDivider(thickness = divider, color = lineColor)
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
                    if (horizontal) VerticalDivider(thickness = divider, color = lineColor)
                    else HorizontalDivider(thickness = divider, color = lineColor)
                    val iconTint = if (isRefreshing && !eInkMode) cs.primary else baseIconTint
                    Box(
                        modifier = Modifier
                            .width(capsuleWidth)
                            .height(slotHeight)
                            .clickable(
                                enabled = effectiveVisible && !isDragging,
                                role = Role.Button,
                                onClick = {
                            if (latestRefreshEnabled) {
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
            if (horizontal) {
                Row(capsule.height(slotHeight), verticalAlignment = Alignment.CenterVertically) { controls() }
            } else {
                Column(capsule.width(capsuleWidth), horizontalAlignment = Alignment.CenterHorizontally) { controls() }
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
    compactSize: DpSize? = null,
    avoidPaging: Boolean = false,
    content: @Composable (position: Modifier, drag: Modifier, dragging: Boolean, horizontal: Boolean) -> Unit,
) {
    val density = LocalDensity.current
    val bounds = LocalPagingBounds.current
    val owner = remember { Any() }
    val reportBounds = bounds != null && !preview && !avoidPaging && effectiveVisible
    DisposableEffect(bounds, reportBounds) {
        onDispose { if (reportBounds) bounds.remove(owner) }
    }
    val latestConfig by rememberUpdatedState(config)
    var isDragging by remember { mutableStateOf(false) }
    var dragX by remember { mutableFloatStateOf(0f) }
    var dragY by remember { mutableFloatStateOf(0f) }
    var pendingDock by remember(config.xRatio, config.yRatio) { mutableStateOf<Pair<Float, Float>?>(null) }
    val effectiveXRatio = pendingDock?.first ?: config.xRatio
    val effectiveYRatio = pendingDock?.second ?: config.yRatio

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
        val compact = compactSize?.takeIf {
            maxHeight - resolvedTopInset - resolvedBottomInset < widgetHeightDp &&
                it.width + safeStartDp + safeEndDp + FLOATING_REFRESH_EDGE_MARGIN * 2 <= maxWidth
        }
        val widthPx = with(density) { (compact?.width ?: widgetWidthDp).toPx() }
        val heightPx = with(density) { (compact?.height ?: widgetHeightDp).toPx() }
        val edgePx = with(density) { FLOATING_REFRESH_EDGE_MARGIN.toPx() }
        val safeStartPx = if (preview) 0f else with(density) { safeStartDp.toPx() }
        val safeEndPx = if (preview) 0f else with(density) { safeEndDp.toPx() }
        val topPx = with(density) { resolvedTopInset.toPx() }
        val bottomPx = with(density) { resolvedBottomInset.toPx() }

        val minX = (safeStartPx + edgePx).coerceAtLeast(0f)
        val maxX = (containerW - safeEndPx - edgePx - widthPx).coerceAtLeast(minX)
        val maxY = (containerH - bottomPx - heightPx).coerceAtLeast(0f)
        val minY = topPx.coerceIn(0f, maxY)

        val x = minX + effectiveXRatio.coerceIn(0f, 1f) * (maxX - minX)
        val y = minY + effectiveYRatio.coerceIn(0.05f, 1f) * (maxY - minY)
        val rest = if (avoidPaging && !bounds.isNullOrEmpty()) {
            avoidDockOverlap(x, y, widthPx, heightPx, Rect(minX, minY, maxX, maxY), bounds.values, with(density) { 6.dp.toPx() })
        } else Offset(x, y)
        val latestRest by rememberUpdatedState(rest)

        val animatedX by animateFloatAsState(
            targetValue = if (isDragging) dragX else rest.x,
            animationSpec = HiMotion.spatialSnap(),
            label = "FloatingRefreshX",
        )
        val animatedY by animateFloatAsState(
            targetValue = if (isDragging) dragY else rest.y,
            animationSpec = HiMotion.spatialSnap(),
            label = "FloatingRefreshY",
        )
        val posX = if (isDragging) dragX else animatedX
        val posY = if (isDragging) dragY else animatedY

        val dragModifier = Modifier.pointerInput(effectiveVisible, containerW, containerH, topPx, bottomPx, widthPx, heightPx) {
            if (!effectiveVisible || preview) return@pointerInput
            var currentX = 0f
            var currentY = 0f
            val onStart: () -> Unit = {
                currentX = latestRest.x
                currentY = latestRest.y
                dragX = currentX
                dragY = currentY
                isDragging = true
            }
            val onMove: (Offset) -> Unit = { dragAmount ->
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
                detectDragGestures(
                    onDragStart = { onStart() },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        onMove(dragAmount)
                    },
                    onDragCancel = { isDragging = false },
                    onDragEnd = onEnd,
                )
            } finally {
                isDragging = false
            }
        }

        val position = Modifier.offset { IntOffset(posX.roundToInt(), posY.roundToInt()) }
        val tracked = if (reportBounds && !isDragging) {
            position.onGloballyPositioned { bounds[owner] = it.boundsInRoot() }
        } else position
        content(tracked, dragModifier, isDragging, compact != null)
    }
}

/** 取最近的空位。实际停靠比例不变，翻屏组移开后自动复位。 */
internal fun avoidDockOverlap(
    x: Float, y: Float, width: Float, height: Float, limits: Rect, buttons: Collection<Rect>, gap: Float,
): Offset {
    val desired = Offset(x, y)
    fun overlaps(p: Offset, r: Rect) = p.x < r.right + gap && p.x + width > r.left - gap &&
        p.y < r.bottom + gap && p.y + height > r.top - gap
    if (buttons.none { overlaps(desired, it) }) return desired
    var best = desired
    var distance = Float.POSITIVE_INFINITY
    fun consider(px: Float, py: Float) {
        if (px !in limits.left..limits.right || py !in limits.top..limits.bottom) return
        val candidate = Offset(px, py)
        val delta = (candidate - desired).getDistanceSquared()
        if (delta < distance && buttons.none { overlaps(candidate, it) }) {
            best = candidate
            distance = delta
        }
    }
    for (button in buttons) {
        consider(x, button.top - height - gap)
        consider(x, button.bottom + gap)
        consider(button.left - width - gap, y)
        consider(button.right + gap, y)
    }
    return best
}
