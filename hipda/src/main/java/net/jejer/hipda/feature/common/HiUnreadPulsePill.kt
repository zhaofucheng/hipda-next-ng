package net.jejer.hipda.feature.common

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.IconButton
import net.jejer.hipda.ui.designsystem.feedback.horizontalDismiss
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import net.jejer.hipda.R
import net.jejer.hipda.ui.designsystem.HiCappedFontScale
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.hiFloatingBorderColor
import net.jejer.hipda.ui.designsystem.feedback.hiListItemPressIndication
import net.jejer.hipda.ui.designsystem.feedback.hiPressScale
import net.jejer.hipda.ui.designsystem.feedback.rememberHiHaptics
import net.jejer.hipda.ui.designsystem.motion.HiMotion
import net.jejer.hipda.ui.designsystem.motion.hiFadeIn
import net.jejer.hipda.ui.designsystem.motion.hiFadeOut
import net.jejer.hipda.ui.designsystem.motion.hiScaleIn
import net.jejer.hipda.ui.designsystem.motion.hiScaleOut

/**
 * 主界面底部居中高透呼吸提醒胶囊：
 * - 仅在已登录且存在未读短消息或提醒时浮现，未读归零自动淡出；
 * - 每批只呼吸两次，切页或临时遮挡不重播，减弱动态效果及墨水屏保持静止；
 * - 点击展开速览，关闭和横划仅隐藏当前批次。
 */
@Composable
fun HiUnreadPulsePill(
    smsUnreadCount: Int,
    notifyUnreadCount: Int,
    visible: Boolean,
    onClick: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    batchId: Long? = null,
    onTouch: (Boolean) -> Unit = {},
) {
    val totalUnread = smsUnreadCount.coerceAtLeast(0).toLong() + notifyUnreadCount.coerceAtLeast(0)
    val shouldShow = visible && totalUnread > 0
    val reducedMotion = HiTheme.isReducedMotion || HiTheme.state.eInkMode
    val pulse = remember { Animatable(0f) }
    var lastPulse by rememberSaveable { mutableStateOf<Long?>(null) }
    val token = batchId ?: 0L
    LaunchedEffect(shouldShow, token, reducedMotion) {
        pulse.snapTo(0f)
        if (!shouldShow || lastPulse == token) return@LaunchedEffect
        lastPulse = token
        if (reducedMotion) return@LaunchedEffect
        repeat(2) {
            pulse.snapTo(0f)
            pulse.animateTo(1f, HiMotion.skeletonPeriod())
        }
    }
    // One full motion token per breath. Both endpoints have full opacity and normal scale.
    fun intensity(): Float = 4f * pulse.value * (1f - pulse.value)

    AnimatedVisibility(
        visible = shouldShow,
        enter = hiScaleIn(HiMotion.spatialFast()) + hiFadeIn(HiMotion.effectsFast()),
        exit = hiScaleOut(HiMotion.exit(HiMotion.spatialFast())) + hiFadeOut(HiMotion.exit(HiMotion.effectsFast())),
        modifier = modifier,
    ) {
        val cs = MaterialTheme.colorScheme
        val themeState = HiTheme.state
        val haptics = rememberHiHaptics()
        val interaction = remember { MutableInteractionSource() }

        val label = when {
            smsUnreadCount > 0 && notifyUnreadCount <= 0 ->
                stringResource(R.string.messages_unread_pill_sms_only, smsUnreadCount)
            notifyUnreadCount > 0 && smsUnreadCount <= 0 ->
                stringResource(R.string.messages_unread_pill_notify_only, notifyUnreadCount)
            else ->
                stringResource(R.string.messages_unread_pill_label, totalUnread)
        }
        val icon = if (smsUnreadCount > 0) Icons.Rounded.Email else Icons.Rounded.Notifications
        val eInkMode = themeState.eInkMode
        val surfaceBg = when {
            eInkMode -> HiEInkTokens.PaperWhite
            else -> cs.surfaceContainerHigh.copy(
                alpha = when {
                    themeState.pureBlack -> 0.92f
                    themeState.darkTheme -> 0.84f
                    else -> 0.88f
                },
            )
        }
        val borderColor = if (eInkMode) HiEInkTokens.WireframeBorder else hiFloatingBorderColor(cs, themeState)
        val iconTint = if (eInkMode) HiEInkTokens.InkBlack else cs.primary
        val dotColor = if (eInkMode) HiEInkTokens.InkBlack else cs.error

        HiCappedFontScale {
            Row(
                modifier = Modifier
                    .pointerInput(batchId) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        onTouch(true)
                        try {
                            do {
                                val event = awaitPointerEvent(PointerEventPass.Final)
                            } while (event.changes.any { it.pressed })
                        } finally {
                            onTouch(false)
                        }
                    }
                }
                .horizontalDismiss(batchId, onDismiss)
                .heightIn(min = 42.dp)
                    .hiPressScale(interaction)
                    .clip(HiShapeTokens.Full)
                    .background(surfaceBg, HiShapeTokens.Full)
                    .border(if (eInkMode) 1.dp else 0.75.dp, borderColor, HiShapeTokens.Full)
                        .clickable(
                        interactionSource = interaction,
                        indication = hiListItemPressIndication(),
                        role = Role.Button,
                        onClick = {
                            haptics.tap()
                            onClick()
                        },
                    )
                    .padding(start = 16.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier
                            .size(18.dp)
                            .graphicsLayer {
                                val amount = intensity()
                                alpha = 1f - 0.45f * amount
                                scaleX = 1f - 0.06f * amount
                                scaleY = scaleX
                            },
                    )
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = if (eInkMode) HiEInkTokens.InkBlack else cs.onSurface,
                    maxLines = 1,
                    softWrap = false,
                )
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .graphicsLayer { alpha = 1f - 0.45f * intensity() }
                        .clip(CircleShape)
                        .background(dotColor),
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, stringResource(R.string.feedback_action_close), Modifier.size(18.dp))
                }
            }
        }
    }
}
