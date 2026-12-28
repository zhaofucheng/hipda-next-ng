package net.jejer.hipda.feature.threaddetail

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.jejer.hipda.data.settings.HapticAction
import net.jejer.hipda.R
import net.jejer.hipda.data.threaddetail.ThreadDetailFloorItem
import net.jejer.hipda.feature.common.ImageViewerLaunchArgs
import net.jejer.hipda.feature.common.AccountAvatarImage
import net.jejer.hipda.feature.common.readablePrimaryOn
import net.jejer.hipda.feature.forum.formatRelativePostTime
import net.jejer.hipda.feature.threaddetail.body.PostBodyRenderer
import net.jejer.hipda.feature.threaddetail.interact.floorHighlight
import net.jejer.hipda.ui.designsystem.feedback.rememberHiHaptics
import net.jejer.hipda.parser.common.DiscuzUrlHelper
import net.jejer.hipda.parser.threaddetail.PostFloor
import net.jejer.hipda.parser.threaddetail.ThreadPoll
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiNgClassicTokens
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.feedback.hiPressScale
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.sp

internal val PostMaxContentWidth = 680.dp

/**
 * 帖子单楼层卡片（最大宽 `680dp` 居中；闭合 `R-E2a R2-S2` 将作者区热区扩至「头像+作者名/时间」≥ 48dp 并合并完整用户名语义；
 * 接入跳楼高亮、长按菜单触感与 1 楼投票插槽）。
 */
@Composable
internal fun PostFloorCard(
    item: ThreadDetailFloorItem,
    isOp: Boolean,
    listState: LazyListState,
    onOpenImageViewer: (ImageViewerLaunchArgs) -> Unit,
    onAuthorClick: (uid: String, username: String) -> Unit,
    modifier: Modifier = Modifier,
    onLinkClick: ((String) -> Unit)? = null,
    onJumpToFloor: ((targetPid: String, targetTid: String?) -> Unit)? = null,
    onReplyClick: ((PostFloor) -> Unit)? = null,
    onLongPress: ((PostFloor) -> Unit)? = null,
    onWarningClick: ((PostFloor) -> Unit)? = null,
    highlightToken: Long? = null,
    onHighlightFinished: (Long) -> Unit = {},
    pollSlot: (@Composable (ThreadPoll) -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val themeState = HiTheme.state
    val isNgClassic = themeState.isNgClassic
    val eInkMode = themeState.eInkMode
    val showAvatars = themeState.showAvatars
    val floor = item.floor
    var temporarilyExpanded by remember(item.postId, item.isAuthorBlocked) { mutableStateOf(false) }
    var showExactTime by remember(item.postId) { mutableStateOf(false) }
    val showBlockedCollapsed = item.isAuthorBlocked && !temporarilyExpanded

    if (showBlockedCollapsed) {
        BlockedFloorCompactBanner(
            author = floor.author,
            floorNumber = floor.floor,
            onExpand = { temporarilyExpanded = true },
            modifier = modifier
                .widthIn(max = PostMaxContentWidth)
                .fillMaxWidth()
                .floorHighlight(highlightToken = highlightToken, onHighlightFinished = onHighlightFinished)
                .padding(horizontal = 16.dp, vertical = 6.dp),
        )
        return
    }

    val haptic by rememberUpdatedState(LocalHapticFeedback.current)
    val latestFloor by rememberUpdatedState(floor)
    val latestOnLongPress by rememberUpdatedState(onLongPress)
    val longClickModifier = if (onLongPress != null) {
        val longClickLabel = stringResource(R.string.thread_detail_floor_menu_action)
        Modifier
            .pointerInput(floor.postId) {
                detectTapGestures(
                    onLongPress = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        latestOnLongPress?.invoke(latestFloor)
                    },
                )
            }
            .semantics {
                onLongClick(label = longClickLabel) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    latestOnLongPress?.invoke(latestFloor)
                    true
                }
            }
    } else {
        Modifier
    }

    val opBadge = stringResource(R.string.thread_detail_badge_op)
    val authorAccessibilityLabel = if (isOp) "${floor.author}，$opBadge，${floor.timePost}" else "${floor.author}，${floor.timePost}"
    val hasProfile = DiscuzUrlHelper.isValidId(floor.uid)
    val authorClickModifier = if (hasProfile) {
        Modifier
            .clip(HiShapeTokens.Small)
            .semantics(mergeDescendants = true) { contentDescription = authorAccessibilityLabel }
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.thread_detail_open_profile)) {
                onAuthorClick(floor.uid.trim(), floor.author)
            }
    } else {
        Modifier.semantics(mergeDescendants = true) { contentDescription = authorAccessibilityLabel }
    }

    val yesterdayLabel = stringResource(R.string.forum_time_yesterday)
    val dayBeforeYesterdayLabel = stringResource(R.string.forum_time_day_before_yesterday)
    val shortTime = remember(floor.timePost, yesterdayLabel, dayBeforeYesterdayLabel) {
        formatRelativePostTime(floor.timePost, yesterdayLabel = yesterdayLabel, dayBeforeYesterdayLabel = dayBeforeYesterdayLabel)
    }

    Column(
        modifier = modifier
            .widthIn(max = PostMaxContentWidth)
            .fillMaxWidth()
            .floorHighlight(highlightToken = highlightToken, onHighlightFinished = onHighlightFinished)
            .then(longClickModifier)
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .then(authorClickModifier)
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (showAvatars) {
                    FloorAvatar(
                        author = floor.author,
                        avatarUrl = floor.avatarUrl,
                        eInkMode = eInkMode,
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = floor.author,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (isNgClassic) cs.readablePrimaryOn(cs.background) else cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (isOp) {
                            val badgeColor = if (eInkMode) HiEInkTokens.PaperWhite else cs.primary.copy(alpha = 0.12f)
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = badgeColor,
                                border = if (eInkMode) BorderStroke(0.75.dp, HiEInkTokens.InkBlack) else null,
                            ) {
                                Text(
                                    text = opBadge,
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp, lineHeight = 13.sp),
                                    color = cs.readablePrimaryOn(badgeColor),
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                )
                            }
                        }
                        if (item.isAuthorBlocked) {
                            Surface(
                                shape = HiShapeTokens.Small,
                                color = cs.errorContainer,
                                contentColor = cs.onErrorContainer,
                                border = if (eInkMode) BorderStroke(0.75.dp, HiEInkTokens.InkBlack) else null,
                                modifier = Modifier
                                    .clip(HiShapeTokens.Small)
                                    .clickable(role = Role.Button) { temporarilyExpanded = false },
                            ) {
                                Text(
                                    text = "${stringResource(R.string.common_blacklist_badge)} · ${stringResource(R.string.common_floor_blocked_collapse)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                    if (shortTime.isNotBlank()) {
                        val timeToggle = if (shortTime != floor.timePost) {
                            Modifier.clip(RoundedCornerShape(4.dp)).clickable(
                                onClickLabel = stringResource(if (showExactTime) R.string.thread_detail_time_short else R.string.thread_detail_time_exact),
                            ) { showExactTime = !showExactTime }
                        } else Modifier
                        Text(
                            text = if (showExactTime) floor.timePost else shortTime,
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = timeToggle,
                        )
                    }
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (onReplyClick != null) {
                    FloorQuickReplyButton(floor.floor) { onReplyClick(floor) }
                }
                if (floor.isWarned) {
                    WarnedFloorBadge(
                        floorNumber = floor.floor,
                        clickable = onWarningClick != null && hasProfile,
                        onClick = { onWarningClick?.invoke(floor) },
                    )
                } else {
                    val floorNumberStyle = MaterialTheme.typography.labelMedium.let { style ->
                        remember(style) { style.copy(fontFeatureSettings = "tnum") }
                    }
                    if (isNgClassic) {
                        Surface(shape = HiShapeTokens.Small, color = HiNgClassicTokens.FloorBadgeBackground) {
                            Text(
                                stringResource(R.string.common_floor_badge, floor.floor),
                                style = floorNumberStyle,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    } else {
                        Text(stringResource(R.string.common_floor_badge, floor.floor), style = floorNumberStyle, color = cs.onSurfaceVariant, maxLines = 1)
                    }
                }
            }
        }

        Spacer(Modifier.height(4.dp))

        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PostBodyRenderer(
                blocks = floor.blocks,
                floorPostId = floor.postId,
                listState = listState,
                onOpenImageViewer = onOpenImageViewer,
                onLinkClick = onLinkClick,
                onJumpToFloor = onJumpToFloor,
            )
            val poll = floor.poll
            if (floor.floor == 1 && poll != null && pollSlot != null) {
                pollSlot(poll)
            }
            floor.postStatus?.trim()?.takeIf { it.isNotEmpty() }?.let { status ->
                Text(status, style = MaterialTheme.typography.bodySmall, fontStyle = FontStyle.Italic, color = cs.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun BlockedFloorCompactBanner(
    author: String,
    floorNumber: Int,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    Surface(
        modifier = modifier
            .clip(HiShapeTokens.Small)
            .clickable(interaction, LocalIndication.current, role = Role.Button, onClick = onExpand),
        shape = HiShapeTokens.Small,
        color = cs.errorContainer.copy(alpha = 0.42f),
        contentColor = cs.onErrorContainer,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Warning,
                contentDescription = null,
                tint = cs.error,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = stringResource(R.string.common_floor_blocked_compact, author, floorNumber),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(R.string.common_floor_blocked_expand),
                style = MaterialTheme.typography.labelMedium,
                color = cs.primary,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun FloorQuickReplyButton(floorNumber: Int, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val haptics = rememberHiHaptics(HapticAction.READING)
    val interaction = remember { MutableInteractionSource() }
    val desc = stringResource(R.string.compose_reply_floor, floorNumber)
    Box(
        modifier = Modifier
            .size(width = 34.dp, height = 36.dp)
            .hiPressScale(interaction)
            .clip(HiShapeTokens.Full)
            .clickable(interaction, LocalIndication.current, role = Role.Button) {
                haptics.tap()
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = FloorReplyVectorIcon,
            contentDescription = desc,
            tint = cs.onSurfaceVariant.copy(alpha = 0.78f),
            modifier = Modifier.size(17.dp),
        )
    }
}

private val FloorReplyVectorIcon: ImageVector by lazy {
    ImageVector.Builder("PostFloor.Reply", 24.dp, 24.dp, 24f, 24f).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(9.5f, 5f)
            lineTo(4.5f, 9.5f)
            lineTo(9.5f, 14f)
            moveTo(4.5f, 9.5f)
            horizontalLineTo(14.5f)
            quadTo(19.5f, 9.5f, 19.5f, 14.5f)
            verticalLineTo(18.5f)
        }
    }.build()
}

@Composable
private fun WarnedFloorBadge(floorNumber: Int, clickable: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val description = stringResource(R.string.thread_detail_warning_badge_description, floorNumber)
    val clickMod = if (clickable) {
        Modifier.clickable(remember { MutableInteractionSource() }, LocalIndication.current, role = Role.Button, onClick = onClick)
    } else {
        Modifier
    }
    Box(
        modifier = Modifier.defaultMinSize(48.dp, 48.dp).clip(HiShapeTokens.Small)
            .semantics(mergeDescendants = true) { contentDescription = description }.then(clickMod),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Surface(shape = HiShapeTokens.Small, color = cs.errorContainer, contentColor = cs.onErrorContainer) {
            Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(Icons.Rounded.Warning, contentDescription = null, tint = cs.onErrorContainer, modifier = Modifier.size(14.dp))
                Text(stringResource(R.string.common_floor_badge, floorNumber), style = MaterialTheme.typography.labelMedium, color = cs.onErrorContainer, maxLines = 1)
            }
        }
    }
}

@Composable
private fun FloorAvatar(author: String, avatarUrl: String?, eInkMode: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    val size = 34.dp
    val initial = author.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
    Box(
        modifier = Modifier
            .size(size)
            .clip(HiShapeTokens.Full)
            .background(if (eInkMode) HiEInkTokens.PaperWhite else cs.surfaceContainerHigh)
            .then(if (eInkMode) Modifier.border(0.75.dp, HiEInkTokens.WireframeBorder, HiShapeTokens.Full) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initial,
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
            modifier = Modifier.clearAndSetSemantics {},
        )
        AccountAvatarImage(avatarUrl, size)
    }
}
