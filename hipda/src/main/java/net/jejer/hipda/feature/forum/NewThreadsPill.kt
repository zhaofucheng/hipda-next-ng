package net.jejer.hipda.feature.forum

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import net.jejer.hipda.R
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.hiFloatingBorderColor
import net.jejer.hipda.ui.designsystem.feedback.hiPressScale
import net.jejer.hipda.ui.designsystem.motion.*

/** 顶部新帖提示悬浮胶囊（`有 {N} 条新帖`，纯色不占玻璃预算，48dp 触控区 + 按压状态层与微缩放，点击滚顶并清除）。 */
@Composable
fun NewThreadsPill(
    count: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onDismissCount: (() -> Unit)? = null,
    statusMessage: String? = null,
    statusToken: Long = 0L,
    onDismissStatus: (() -> Unit)? = null,
) {
    val showNewCount = count > 0
    val showStatus = !showNewCount && !statusMessage.isNullOrBlank()
    val visible = showNewCount || showStatus

    LaunchedEffect(count, statusToken, showNewCount) {
        if (showNewCount && onDismissCount != null) {
            delay(3_500L)
            onDismissCount()
        }
    }
    LaunchedEffect(statusToken, showStatus) {
        if (showStatus && onDismissStatus != null) {
            delay(1_800L)
            onDismissStatus()
        }
    }

    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = hiFadeIn(HiMotion.effectsDefault()) + hiSlideInVertically(HiMotion.spatialDefault()) { -it },
        exit = hiFadeOut(HiMotion.exit(HiMotion.effectsDefault())) + hiSlideOutVertically(HiMotion.exit(HiMotion.spatialDefault())) { -it },
        label = "ForumNewThreadsPill",
    ) {
        val cs = MaterialTheme.colorScheme
        val themeState = HiTheme.state
        val darkTheme = themeState.darkTheme
        val inkBorder = if (themeState.eInkMode) BorderStroke(1.dp, HiEInkTokens.WireframeBorder) else null
        if (showNewCount) {
            val interaction = remember { MutableInteractionSource() }
            Surface(
                onClick = onClick,
                shape = HiShapeTokens.Full,
                color = if (themeState.eInkMode) HiEInkTokens.PaperWhite else cs.primary,
                contentColor = if (themeState.eInkMode) HiEInkTokens.InkBlack else cs.onPrimary,
                border = inkBorder,
                interactionSource = interaction,
                modifier = Modifier.hiPressScale(interaction),
            ) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                    Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.forum_new_threads_pill, count), style = MaterialTheme.typography.labelLarge, maxLines = 1)
                }
            }
        } else if (!statusMessage.isNullOrBlank()) {
            val pillBg = when {
                themeState.eInkMode -> HiEInkTokens.PaperWhite
                darkTheme -> cs.surfaceContainerHigh.copy(alpha = if (themeState.pureBlack) 0.92f else 0.86f)
                else -> cs.surfaceContainerLowest.copy(alpha = 0.90f)
            }
            val pillBorder = inkBorder ?: BorderStroke(0.75.dp, hiFloatingBorderColor(cs, themeState))
            Surface(
                shape = HiShapeTokens.Full,
                color = pillBg,
                contentColor = cs.onSurfaceVariant,
                border = pillBorder,
                shadowElevation = if (themeState.eInkMode) 0.dp else 2.dp,
            ) {
                Text(
                    text = statusMessage,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                )
            }
        }
    }
}
