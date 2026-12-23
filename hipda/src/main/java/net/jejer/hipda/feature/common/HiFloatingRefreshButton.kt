package net.jejer.hipda.feature.common

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import net.jejer.hipda.R
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.feedback.hiPressScale

private val FLOATING_REFRESH_SIZE: Dp = 46.dp
private val FLOATING_REFRESH_EDGE_MARGIN: Dp = 16.dp
private const val FLOATING_REFRESH_DEFAULT_Y_RATIO: Float = 0.96f

/**
 * 参照 `lucaslus/LinDo` `FloatingRefreshButton` 实现的高透可拖拽悬浮圆形刷新球：
 * - 默认停靠右下角（自动避让底部导航胶囊或底栏），支持长按/拖动自由停靠左/右侧边缘；
 * - 极高透明度半磨砂表面 + 细腻描边，不遮挡底层正文与帖子标题；
 * - 刷新中呈现平滑旋转动画（尊重系统「减少动态效果」设置）。
 */
@Composable
fun HiFloatingRefreshButton(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    topInset: Dp = 64.dp,
    bottomInset: Dp = 16.dp,
    visible: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val darkTheme = HiTheme.state.darkTheme
    val reducedMotion = HiTheme.isReducedMotion
    val density = LocalDensity.current
    val latestOnRefresh by rememberUpdatedState(onRefresh)
    val latestRefreshing by rememberUpdatedState(isRefreshing)
    val refreshLabel = stringResource(R.string.common_action_refresh)

    var onRight by remember { mutableStateOf(true) }
    var yRatio by remember { mutableFloatStateOf(FLOATING_REFRESH_DEFAULT_Y_RATIO) }
    var isDragging by remember { mutableStateOf(false) }
    var dragX by remember { mutableFloatStateOf(0f) }
    var dragY by remember { mutableFloatStateOf(0f) }

    val visibilityAlpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = spring(stiffness = 400f),
        label = "FloatingRefreshAlpha",
    )
    if (visibilityAlpha <= 0.01f && !visible) return

    val spinAngle = if (isRefreshing && !reducedMotion) {
        val transition = rememberInfiniteTransition(label = "FloatingRefreshSpin")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 850, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "FloatingRefreshAngle",
        ).value
    } else {
        0f
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val containerW = constraints.maxWidth.toFloat()
        val containerH = constraints.maxHeight.toFloat()
        val sizePx = with(density) { FLOATING_REFRESH_SIZE.toPx() }
        val edgePx = with(density) { FLOATING_REFRESH_EDGE_MARGIN.toPx() }
        val topPx = with(density) { topInset.toPx() }
        val bottomPx = with(density) { bottomInset.toPx() }

        val minX = edgePx.coerceAtLeast(0f)
        val maxX = (containerW - edgePx - sizePx).coerceAtLeast(minX)
        val minY = topPx.coerceAtLeast(0f)
        val maxY = (containerH - bottomPx - sizePx).coerceAtLeast(minY)

        val snappedX = if (onRight) maxX else minX
        val snappedY = minY + yRatio.coerceIn(0.05f, 1f) * (maxY - minY)

        val animatedX by animateFloatAsState(
            targetValue = if (isDragging) dragX else snappedX,
            animationSpec = spring(dampingRatio = 0.82f, stiffness = 500f),
            label = "FloatingRefreshX",
        )
        val animatedY by animateFloatAsState(
            targetValue = if (isDragging) dragY else snappedY,
            animationSpec = spring(dampingRatio = 0.82f, stiffness = 500f),
            label = "FloatingRefreshY",
        )
        val posX = if (isDragging) dragX else animatedX
        val posY = if (isDragging) dragY else animatedY

        val surfaceBg = cs.surfaceContainerHigh.copy(alpha = if (darkTheme) 0.56f else 0.62f)
        val borderColor = cs.outlineVariant.copy(alpha = if (darkTheme) 0.45f else 0.65f)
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
                .pointerInput(containerW, containerH, topPx, bottomPx) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var currentX = if (onRight) maxX else minX
                        var currentY = minY + yRatio.coerceIn(0.05f, 1f) * (maxY - minY)
                        val dragStart = awaitTouchSlopOrCancellation(down.id) { change, over ->
                            change.consume()
                            isDragging = true
                            currentX = (currentX + over.x).coerceIn(minX, maxX)
                            currentY = (currentY + over.y).coerceIn(minY, maxY)
                            dragX = currentX
                            dragY = currentY
                        }
                        if (dragStart != null) {
                            drag(dragStart.id) { change ->
                                val delta = change.positionChange()
                                change.consume()
                                currentX = (currentX + delta.x).coerceIn(minX, maxX)
                                currentY = (currentY + delta.y).coerceIn(minY, maxY)
                                dragX = currentX
                                dragY = currentY
                            }
                            isDragging = false
                            val midX = minX + (maxX - minX) * 0.5f
                            onRight = currentX >= midX
                            val spanY = (maxY - minY).coerceAtLeast(1f)
                            yRatio = ((currentY - minY) / spanY).coerceIn(0.05f, 1f)
                        }
                    }
                }
                .clickable(
                    interactionSource = interaction,
                    indication = LocalIndication.current,
                    enabled = visible,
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
                    .graphicsLayer { rotationZ = spinAngle },
            )
        }
    }
}
