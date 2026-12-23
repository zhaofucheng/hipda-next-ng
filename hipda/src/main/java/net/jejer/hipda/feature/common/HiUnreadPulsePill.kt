package net.jejer.hipda.feature.common

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import net.jejer.hipda.R
import net.jejer.hipda.ui.designsystem.HiCappedFontScale
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.hiFloatingBorderColor
import net.jejer.hipda.ui.designsystem.feedback.hiListItemPressIndication
import net.jejer.hipda.ui.designsystem.feedback.hiPressScale
import net.jejer.hipda.ui.designsystem.motion.HiMotion
import net.jejer.hipda.ui.designsystem.motion.hiFadeIn
import net.jejer.hipda.ui.designsystem.motion.hiFadeOut
import net.jejer.hipda.ui.designsystem.motion.hiScaleIn
import net.jejer.hipda.ui.designsystem.motion.hiScaleOut

/**
 * 主界面底部居中高透呼吸提醒胶囊：
 * - 仅在已登录且存在未读短消息或提醒时浮现，未读归零自动淡出；
 * - 图标呈现 1.6s 柔和呼吸脉动（尊重系统「减少动态效果」时保持静止高亮）；
 * - 轻点原地展开未读速览面板，长按快捷将提醒标为已读。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HiUnreadPulsePill(
    smsUnreadCount: Int,
    notifyUnreadCount: Int,
    visible: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val totalUnread = smsUnreadCount.coerceAtLeast(0) + notifyUnreadCount.coerceAtLeast(0)
    val shouldShow = visible && totalUnread > 0

    AnimatedVisibility(
        visible = shouldShow,
        enter = hiScaleIn(HiMotion.spatialFast()) + hiFadeIn(HiMotion.effectsFast()),
        exit = hiScaleOut(HiMotion.exit(HiMotion.spatialFast())) + hiFadeOut(HiMotion.exit(HiMotion.effectsFast())),
        modifier = modifier,
    ) {
        val cs = MaterialTheme.colorScheme
        val themeState = HiTheme.state
        val reducedMotion = HiTheme.isReducedMotion
        val haptic = LocalHapticFeedback.current
        val interaction = remember { MutableInteractionSource() }

        val pulseAlphaState: State<Float>? = if (!reducedMotion) {
            val transition = rememberInfiniteTransition(label = "UnreadPillPulse")
            transition.animateFloat(
                initialValue = 0.50f,
                targetValue = 1f,
                animationSpec = HiMotion.skeletonRepeatable(),
                label = "UnreadPillPulseAlpha",
            )
        } else {
            null
        }

        val label = when {
            smsUnreadCount > 0 && notifyUnreadCount <= 0 ->
                stringResource(R.string.messages_unread_pill_sms_only, smsUnreadCount)
            notifyUnreadCount > 0 && smsUnreadCount <= 0 ->
                stringResource(R.string.messages_unread_pill_notify_only, notifyUnreadCount)
            else ->
                stringResource(R.string.messages_unread_pill_label, totalUnread)
        }
        val icon = if (smsUnreadCount > 0) Icons.Rounded.Email else Icons.Rounded.Notifications
        val surfaceBg = cs.surfaceContainerHigh.copy(
            alpha = when {
                themeState.pureBlack -> 0.92f
                themeState.darkTheme -> 0.84f
                else -> 0.88f
            },
        )
        val borderColor = hiFloatingBorderColor(cs, themeState)

        HiCappedFontScale {
            val canQuickMarkAll = notifyUnreadCount > 0
            Row(
                modifier = Modifier
                    .heightIn(min = 42.dp)
                    .hiPressScale(interaction)
                    .clip(HiShapeTokens.Full)
                    .background(surfaceBg, HiShapeTokens.Full)
                    .border(0.75.dp, borderColor, HiShapeTokens.Full)
                    .combinedClickable(
                        interactionSource = interaction,
                        indication = hiListItemPressIndication(),
                        role = Role.Button,
                        onClick = onClick,
                        onLongClickLabel = if (canQuickMarkAll) stringResource(R.string.messages_action_mark_all_read) else null,
                        onLongClick = if (canQuickMarkAll) ({
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onLongClick()
                        }) else null,
                    )
                    .padding(horizontal = 16.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier
                            .size(18.dp)
                            .graphicsLayer {
                                val a = pulseAlphaState?.value ?: 1f
                                val s = if (pulseAlphaState != null) 0.94f + (a - 0.50f) / 0.50f * 0.10f else 1f
                                alpha = a
                                scaleX = s
                                scaleY = s
                            },
                    )
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = cs.onSurface,
                    maxLines = 1,
                    softWrap = false,
                )
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .graphicsLayer { alpha = pulseAlphaState?.value ?: 1f }
                        .clip(CircleShape)
                        .background(cs.error),
                )
            }
        }
    }
}
