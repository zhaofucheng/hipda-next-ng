package net.jejer.hipda.feature.common

import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import net.jejer.hipda.R
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.hiFloatingBorderColor
import net.jejer.hipda.ui.designsystem.hiTopSafeBar
import net.jejer.hipda.ui.designsystem.feedback.hiPressScale
import net.jejer.hipda.ui.designsystem.motion.HiMotion

private val FLOATING_REFRESH_SIZE: Dp = 46.dp
private val FLOATING_REFRESH_EDGE_MARGIN: Dp = 16.dp
private val FLOATING_REFRESH_UNIFIED_TOP_CLEARANCE: Dp = 60.dp
private val FLOATING_REFRESH_UNIFIED_BOTTOM_CLEARANCE: Dp = 76.dp

/** 由应用根容器单源下发的悬浮刷新按钮配置（默认关闭，拖拽停靠位置持久化至 DataStore）。 */
@Immutable
data class FloatingRefreshConfig(
    val enabled: Boolean = false,
    val onRight: Boolean = true,
    val yRatio: Float = AppSettings.DEFAULT_FLOATING_REFRESH_Y_RATIO,
    val onDockChanged: (onRight: Boolean, yRatio: Float) -> Unit = { _, _ -> },
)

val LocalFloatingRefreshConfig = staticCompositionLocalOf { FloatingRefreshConfig() }

private val ZeroSpinAngleState: State<Float> = object : State<Float> {
    override val value: Float get() = 0f
}

/** 统一刷新旋转角度动画状态：仅在绘制层 `graphicsLayer` 读取 `.value`，刷新旋转期间 0 重组，尊重「减少动态效果」。 */
@Composable
fun rememberRefreshSpinAngleState(isRefreshing: Boolean): State<Float> {
    val reducedMotion = HiTheme.isReducedMotion
    if (!isRefreshing || reducedMotion) return ZeroSpinAngleState
    val transition = rememberInfiniteTransition(label = "HiRefreshSpin")
    return transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = HiMotion.spinnerRepeatable(),
        label = "HiRefreshSpinAngle",
    )
}

/**
 * 可按需开启的高透悬浮圆形刷新球（默认隐藏）：
 * - 帖子列表与帖子详情统一纵向定位基准，进出帖子停靠位置严格一致、零跳动；
 * - 轻点直接刷新，长按后触发拖拽并带轻震反馈，松手自动吸附左/右侧并持久化高度；
 * - 列表/帖子向下滚动阅读时自动柔和隐去，向上滚动或回顶时重新浮现。
 */
@Composable
fun HiFloatingRefreshButton(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    topInset: Dp = Dp.Unspecified,
    bottomInset: Dp = Dp.Unspecified,
    visible: Boolean = true,
) {
    val config = LocalFloatingRefreshConfig.current
    val effectiveVisible = config.enabled && visible

    val cs = MaterialTheme.colorScheme
    val themeState = HiTheme.state
    val darkTheme = themeState.darkTheme
    val pureBlack = themeState.pureBlack
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val latestOnRefresh by rememberUpdatedState(onRefresh)
    val latestRefreshing by rememberUpdatedState(isRefreshing)
    val latestConfig by rememberUpdatedState(config)
    val refreshLabel = stringResource(R.string.common_action_refresh)

    var isDragging by remember { mutableStateOf(false) }
    var dragX by remember { mutableFloatStateOf(0f) }
    var dragY by remember { mutableFloatStateOf(0f) }
    // 松手到 DataStore 异步回流前的乐观停靠态，消除 1~2 帧回弹抖动
    var pendingDock by remember(config.onRight, config.yRatio) { mutableStateOf<Pair<Boolean, Float>?>(null) }
    val effectiveOnRight = pendingDock?.first ?: config.onRight
    val effectiveYRatio = pendingDock?.second ?: config.yRatio
    val latestOnRight by rememberUpdatedState(effectiveOnRight)
    val latestYRatio by rememberUpdatedState(effectiveYRatio)

    val visibilityAlpha by animateFloatAsState(
        targetValue = if (effectiveVisible) 1f else 0f,
        animationSpec = HiMotion.effectsDefault(),
        label = "FloatingRefreshAlpha",
    )
    if (visibilityAlpha <= 0.01f && !effectiveVisible) return

    val spinAngleState = rememberRefreshSpinAngleState(isRefreshing)

    val statusBarTop = WindowInsets.hiTopSafeBar.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val unifiedTop = statusBarTop + FLOATING_REFRESH_UNIFIED_TOP_CLEARANCE
    val unifiedBottom = navBarBottom + FLOATING_REFRESH_UNIFIED_BOTTOM_CLEARANCE
    val resolvedTopInset = if (topInset != Dp.Unspecified) maxOf(topInset, unifiedTop) else unifiedTop
    val resolvedBottomInset = if (bottomInset != Dp.Unspecified) maxOf(bottomInset, unifiedBottom) else unifiedBottom

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val containerW = constraints.maxWidth.toFloat()
        val containerH = constraints.maxHeight.toFloat()
        val sizePx = with(density) { FLOATING_REFRESH_SIZE.toPx() }
        val edgePx = with(density) { FLOATING_REFRESH_EDGE_MARGIN.toPx() }
        val topPx = with(density) { resolvedTopInset.toPx() }
        val bottomPx = with(density) { resolvedBottomInset.toPx() }

        val minX = edgePx.coerceAtLeast(0f)
        val maxX = (containerW - edgePx - sizePx).coerceAtLeast(minX)
        val minY = topPx.coerceAtLeast(0f)
        val maxY = (containerH - bottomPx - sizePx).coerceAtLeast(minY)

        val snappedX = if (effectiveOnRight) maxX else minX
        val snappedY = minY + effectiveYRatio.coerceIn(0.05f, 1f) * (maxY - minY)

        val animatedX by animateFloatAsState(
            targetValue = if (isDragging) dragX else snappedX,
            animationSpec = HiMotion.spatialSnap(),
            label = "FloatingRefreshX",
        )
        val animatedY by animateFloatAsState(
            targetValue = if (isDragging) dragY else snappedY,
            animationSpec = HiMotion.spatialSnap(),
            label = "FloatingRefreshY",
        )
        val posX = if (isDragging) dragX else animatedX
        val posY = if (isDragging) dragY else animatedY

        val surfaceBg = cs.surfaceContainerHigh.copy(alpha = when {
            pureBlack -> 0.86f
            darkTheme -> 0.70f
            else -> 0.68f
        })
        val borderColor = hiFloatingBorderColor(cs, themeState)
        val iconTint = if (isRefreshing) cs.primary else cs.onSurface.copy(alpha = 0.86f)
        val interaction = remember { MutableInteractionSource() }

        Box(
            modifier = Modifier
                .offset { IntOffset(posX.roundToInt(), posY.roundToInt()) }
                .size(FLOATING_REFRESH_SIZE)
                .graphicsLayer { alpha = visibilityAlpha }
                .hiPressScale(interaction)
                .clip(CircleShape)
                .background(surfaceBg, CircleShape)
                .border(0.75.dp, borderColor, CircleShape)
                .pointerInput(effectiveVisible, containerW, containerH, topPx, bottomPx) {
                    if (!effectiveVisible) return@pointerInput
                    var currentX = 0f
                    var currentY = 0f
                    detectDragGesturesAfterLongPress(
                        onDragStart = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            currentX = if (latestOnRight) maxX else minX
                            currentY = minY + latestYRatio.coerceIn(0.05f, 1f) * (maxY - minY)
                            dragX = currentX
                            dragY = currentY
                            isDragging = true
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            currentX = (currentX + dragAmount.x).coerceIn(minX, maxX)
                            currentY = (currentY + dragAmount.y).coerceIn(minY, maxY)
                            dragX = currentX
                            dragY = currentY
                        },
                        onDragCancel = {
                            isDragging = false
                        },
                        onDragEnd = {
                            val midX = minX + (maxX - minX) * 0.5f
                            val nextOnRight = currentX >= midX
                            val spanY = (maxY - minY).coerceAtLeast(1f)
                            val nextYRatio = ((currentY - minY) / spanY).coerceIn(0.05f, 1f)
                            pendingDock = nextOnRight to nextYRatio
                            isDragging = false
                            latestConfig.onDockChanged(nextOnRight, nextYRatio)
                        },
                    )
                }
                .clickable(
                    interactionSource = interaction,
                    indication = LocalIndication.current,
                    enabled = effectiveVisible && !isDragging,
                    role = Role.Button,
                    onClick = { if (!latestRefreshing) latestOnRefresh() },
                )
                .semantics { contentDescription = refreshLabel },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Refresh,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier
                    .size(21.dp)
                    .graphicsLayer { rotationZ = spinAngleState.value },
            )
        }
    }
}
