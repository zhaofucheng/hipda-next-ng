package net.jejer.hipda.feature.threaddetail

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.jejer.hipda.R
import net.jejer.hipda.data.settings.BlacklistDisplayMode
import net.jejer.hipda.data.settings.HapticAction
import net.jejer.hipda.data.threaddetail.ThreadDetailFloorItem
import net.jejer.hipda.feature.common.AccountAvatarImage
import net.jejer.hipda.feature.common.HiTopBarIcons
import net.jejer.hipda.feature.common.ImageViewerLaunchArgs
import net.jejer.hipda.feature.common.LocalRemarks
import net.jejer.hipda.feature.common.RemarkTagIcon
import net.jejer.hipda.feature.common.identityAccentOn
import net.jejer.hipda.feature.common.textAccentOn
import net.jejer.hipda.feature.forum.formatRelativePostTime
import net.jejer.hipda.feature.threaddetail.body.PostBodyRenderer
import net.jejer.hipda.feature.threaddetail.interact.floorHighlight
import net.jejer.hipda.parser.common.DiscuzUrlHelper
import net.jejer.hipda.parser.threaddetail.PostFloor
import net.jejer.hipda.parser.threaddetail.ThreadPoll
import net.jejer.hipda.ui.designsystem.HiCappedFontScale
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiNgClassicTokens
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.feedback.hiPressScale
import net.jejer.hipda.ui.designsystem.feedback.rememberHiHaptics

internal val PostMaxContentWidth = 680.dp
internal val PostHorizontalPadding = 12.dp

/** 单楼层卡片。正文长按和楼号点按复用同一菜单，头像、楼主标记和快捷回复各自响应点击。 */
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
    onOpenMenu: ((PostFloor) -> Unit)? = null,
    isAuthorOnly: Boolean = false,
    onToggleAuthorOnly: (() -> Unit)? = null,
    highlight: HighlightedFloor? = null,
    onHighlightFinished: (Long) -> Unit = {},
    pollSlot: (@Composable (ThreadPoll) -> Unit)? = null,
    blacklistDisplayMode: BlacklistDisplayMode = BlacklistDisplayMode.MARK,
    isNewReply: Boolean = false,
    reserveReplyBoundary: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val themeState = HiTheme.state
    val eInkMode = themeState.eInkMode
    val showAvatars = themeState.showAvatars
    val floor = item.floor
    var temporarilyExpanded by remember(item.postId, item.isAuthorBlocked, blacklistDisplayMode) {
        mutableStateOf(blacklistDisplayMode == BlacklistDisplayMode.MARK)
    }
    var showExactTime by remember(item.postId) { mutableStateOf(false) }
    var showOriginalAuthor by remember(item.postId) { mutableStateOf(false) }
    val remarks = LocalRemarks.current
    val remarkRecord = remarks?.items?.get(floor.uid.trim())

    val activeHighlight = highlight?.takeUnless { it.isNewReplyBoundary && item.isAuthorBlocked }
    val cardModifier = modifier
        .widthIn(max = PostMaxContentWidth)
        .fillMaxWidth()
        .floorHighlight(activeHighlight, reserveReplyBoundary, onHighlightFinished)
    if (item.isAuthorBlocked && !temporarilyExpanded) {
        BlockedFloorCompactBanner(
            author = floor.author,
            floorNumber = floor.floor,
            expanded = false,
            onToggle = { temporarilyExpanded = true },
            modifier = cardModifier.padding(horizontal = PostHorizontalPadding, vertical = 6.dp),
        )
        return
    }

    val longClickModifier = if (onOpenMenu != null) {
        val longClickLabel = stringResource(R.string.thread_detail_floor_menu_action)
        val haptic = LocalHapticFeedback.current
        val openOnLongPress by rememberUpdatedState {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            onOpenMenu(floor)
        }
        Modifier
            .pointerInput(floor.postId) { detectTapGestures(onLongPress = { openOnLongPress() }) }
            .semantics {
                onLongClick(label = longClickLabel) {
                    openOnLongPress()
                    true
                }
            }
    } else {
        Modifier
    }

    val authorAccessibilityLabel = "${floor.author}，${floor.timePost}"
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
        modifier = cardModifier
            .then(longClickModifier)
            .padding(start = PostHorizontalPadding, end = PostHorizontalPadding, top = 4.dp, bottom = if (eInkMode) 6.dp else 8.dp),
    ) {
        if (item.isAuthorBlocked) {
            BlockedFloorCompactBanner(
                author = floor.author,
                floorNumber = floor.floor,
                expanded = true,
                onToggle = { temporarilyExpanded = false },
            )
        }
        Box(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                // 先为操作留足热区，长用户名或备注在剩余宽度内省略。楼主标记与资料入口互为兄弟节点。
                Row(
                    Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (remarkRecord != null) {
                        val avatarClickModifier = if (hasProfile) {
                            Modifier
                                .clip(HiShapeTokens.Full)
                                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.thread_detail_open_profile)) {
                                    onAuthorClick(floor.uid.trim(), floor.author)
                                }
                        } else Modifier
                        val remarkToggleLabel = stringResource(R.string.remark_reveal_original_cd)
                        Row(
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (showAvatars) {
                                Box(modifier = avatarClickModifier) {
                                    FloorAvatar(floor.author, floor.avatarUrl, eInkMode)
                                }
                            }
                            Row(
                                Modifier.weight(1f, fill = false),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                val config = LocalViewConfiguration.current
                                val compactConfig = remember(config) {
                                    object : ViewConfiguration by config {
                                        override val minimumTouchTargetSize = DpSize.Zero
                                    }
                                }
                                CompositionLocalProvider(LocalViewConfiguration provides compactConfig) {
                                    Row(
                                        modifier = Modifier
                                            .weight(1f, fill = false)
                                            .clip(HiShapeTokens.Small)
                                            .clickable(role = Role.Button, onClickLabel = remarkToggleLabel) {
                                                showExactTime = false
                                                showOriginalAuthor = !showOriginalAuthor
                                            }
                                            .padding(vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        Icon(
                                            imageVector = RemarkTagIcon,
                                            contentDescription = null,
                                            tint = if (eInkMode) HiEInkTokens.InkBlack else cs.primary,
                                            modifier = Modifier.size(13.dp),
                                        )
                                        Text(
                                            text = remarkRecord.remark,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = cs.identityAccentOn(cs.background),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (shortTime.isNotBlank()) {
                                        val timeToggle = Modifier.clip(HiShapeTokens.Small).clickable(
                                            role = Role.Button, onClickLabel = stringResource(R.string.thread_detail_time_exact),
                                        ) {
                                            showOriginalAuthor = false
                                            showExactTime = true
                                        }
                                        Text(
                                            text = shortTime,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = cs.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = timeToggle.widthIn(max = 72.dp),
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                .then(authorClickModifier)
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (showAvatars) {
                                FloorAvatar(floor.author, floor.avatarUrl, eInkMode)
                            }
                            Row(Modifier.weight(1f, fill = false), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = floor.author,
                                    modifier = Modifier.weight(1f, fill = false),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = cs.identityAccentOn(cs.background),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (shortTime.isNotBlank()) {
                                    // 时间只响应自身区域，避免与相邻的作者入口争抢点击。
                                    val config = LocalViewConfiguration.current
                                    val timeConfig = remember(config) {
                                        object : ViewConfiguration by config {
                                            override val minimumTouchTargetSize = DpSize.Zero
                                        }
                                    }
                                    CompositionLocalProvider(LocalViewConfiguration provides timeConfig) {
                                        val timeToggle = Modifier.clip(HiShapeTokens.Small).clickable(
                                            role = Role.Button, onClickLabel = stringResource(R.string.thread_detail_time_exact),
                                        ) { showExactTime = true }
                                        Text(
                                            text = shortTime,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = cs.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = timeToggle.widthIn(max = 72.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (isOp) {
                        Spacer(Modifier.width(4.dp))
                        FloorOpBadge(isAuthorOnly, onToggleAuthorOnly)
                    }
                }
                if (onReplyClick != null) {
                    FloorQuickReplyButton(floor.floor) { onReplyClick(floor) }
                }
                if (isNewReply) {
                    Box(
                        modifier = Modifier
                            .padding(end = 4.dp)
                            .size(6.dp)
                            .background(if (eInkMode) HiEInkTokens.InkBlack else cs.primary, HiShapeTokens.Full),
                    )
                }
                FloorNumberBadge(floor, onOpenMenu)
            }

            if (showExactTime) {
                Surface(
                    modifier = Modifier.align(Alignment.CenterStart).clip(HiShapeTokens.Small)
                        .clickable(onClickLabel = stringResource(R.string.thread_detail_time_short)) { showExactTime = false },
                    color = cs.surfaceContainerHigh,
                ) {
                    Text(floor.timePost, Modifier.padding(horizontal = 12.dp, vertical = 10.dp), style = MaterialTheme.typography.bodySmall)
                }
                LaunchedEffect(floor.postId) {
                    kotlinx.coroutines.delay(4000)
                    showExactTime = false
                }
            }
            if (showOriginalAuthor && remarkRecord != null) {
                Surface(
                    modifier = Modifier.align(Alignment.CenterStart),
                    shape = HiShapeTokens.Small,
                    color = if (eInkMode) HiEInkTokens.PaperWhite else cs.surfaceContainerHigh,
                    border = if (eInkMode) BorderStroke(1.dp, HiEInkTokens.WireframeBorder) else BorderStroke(0.5.dp, cs.outlineVariant.copy(alpha = 0.6f)),
                    shadowElevation = if (eInkMode) 0.dp else 3.dp,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.remark_original_id, floor.author),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .clip(HiShapeTokens.Small)
                                .clickable { showOriginalAuthor = false },
                        )
                        if (hasProfile) {
                            Text(
                                text = stringResource(R.string.remark_action_profile),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (eInkMode) HiEInkTokens.InkBlack else cs.textAccentOn(cs.surfaceContainerHigh),
                                maxLines = 1,
                                modifier = Modifier
                                    .clip(HiShapeTokens.Small)
                                    .clickable(role = Role.Button) {
                                        showOriginalAuthor = false
                                        onAuthorClick(floor.uid.trim(), floor.author)
                                    }
                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                            )
                        }
                        Text(
                            text = stringResource(R.string.remark_action_edit),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (eInkMode) HiEInkTokens.InkBlack else cs.textAccentOn(cs.surfaceContainerHigh),
                            maxLines = 1,
                            modifier = Modifier
                                .clip(HiShapeTokens.Small)
                                .clickable(role = Role.Button) {
                                    showOriginalAuthor = false
                                    remarks.edit(floor.uid, floor.author)
                                }
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                        )
                    }
                }
                LaunchedEffect(floor.postId, showOriginalAuthor) {
                    kotlinx.coroutines.delay(4000)
                    showOriginalAuthor = false
                }
            }
        }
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
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    Surface(
        modifier = modifier
            .clip(HiShapeTokens.Small)
            .clickable(interaction, LocalIndication.current, role = Role.Button, onClick = onToggle)
            .heightIn(min = 48.dp),
        shape = HiShapeTokens.Small,
        color = if (HiTheme.state.eInkMode) HiEInkTokens.PaperWhite else cs.errorContainer.copy(alpha = 0.42f),
        contentColor = cs.onErrorContainer,
        border = if (HiTheme.state.eInkMode) BorderStroke(1.dp, HiEInkTokens.WireframeBorder) else null,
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
                text = stringResource(if (expanded) R.string.common_floor_blocked_collapse else R.string.common_floor_blocked_expand),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onErrorContainer,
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
            .size(48.dp)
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
            tint = if (HiTheme.state.eInkMode) HiEInkTokens.InkBlack else cs.onSurfaceVariant.copy(alpha = 0.78f),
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
private fun FloorOpBadge(isAuthorOnly: Boolean, onToggle: (() -> Unit)?) {
    val cs = MaterialTheme.colorScheme
    val eInkMode = HiTheme.state.eInkMode
    val background = when {
        isAuthorOnly -> cs.primary
        eInkMode -> HiEInkTokens.PaperWhite
        else -> cs.primary.copy(alpha = 0.12f)
    }
    val action = if (onToggle != null) {
        val haptics = rememberHiHaptics(HapticAction.READING)
        Modifier
            .clip(HiShapeTokens.Small)
            .semantics { selected = isAuthorOnly }
            .clickable(
                role = Role.Button,
                onClickLabel = stringResource(if (isAuthorOnly) R.string.thread_detail_action_view_all else R.string.thread_detail_action_author_only),
            ) {
                haptics.tap()
                onToggle()
            }
    } else Modifier
    Box(Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).then(action), contentAlignment = Alignment.Center) {
        Surface(
            shape = RoundedCornerShape(4.dp),
            color = background,
            border = if (eInkMode) BorderStroke(0.75.dp, HiEInkTokens.InkBlack) else null,
        ) {
            val tint = if (isAuthorOnly) cs.onPrimary else cs.textAccentOn(background, cs.background)
            Row(
                Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.thread_detail_badge_op),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp, lineHeight = 13.sp),
                    color = tint,
                    maxLines = 1,
                )
                if (onToggle != null) Icon(HiTopBarIcons.FilterList, null, Modifier.size(12.dp), tint)
            }
        }
    }
}

@Composable
private fun FloorNumberBadge(floor: PostFloor, onOpenMenu: ((PostFloor) -> Unit)?) {
    val cs = MaterialTheme.colorScheme
    val theme = HiTheme.state
    val description = if (floor.isWarned) stringResource(R.string.thread_detail_warning_badge_description, floor.floor) else null
    val action = if (onOpenMenu != null) {
        val haptics = rememberHiHaptics(HapticAction.READING)
        val label = stringResource(R.string.thread_detail_floor_menu_action)
        Modifier.combinedClickable(
            role = Role.Button,
            onClickLabel = label,
            onClick = {
                haptics.tap()
                onOpenMenu(floor)
            },
            onLongClickLabel = label,
            onLongClick = { onOpenMenu(floor) },
        )
    } else Modifier
    Box(
        modifier = Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(HiShapeTokens.Small)
            .semantics(mergeDescendants = true) { if (description != null) contentDescription = description }
            .then(action),
        contentAlignment = Alignment.CenterEnd,
    ) {
        val color = if (floor.isWarned) cs.onErrorContainer else cs.onSurfaceVariant
        val badge = when {
            floor.isWarned -> Modifier.background(cs.errorContainer, HiShapeTokens.Small)
                .then(if (theme.eInkMode) Modifier.border(1.dp, HiEInkTokens.InkBlack, HiShapeTokens.Small) else Modifier)
                .padding(horizontal = 8.dp, vertical = 4.dp)
            !theme.eInkMode -> Modifier.background(
                if (theme.isNgClassic) HiNgClassicTokens.FloorBadgeBackground else cs.surfaceContainer, HiShapeTokens.Small,
            )
                .padding(horizontal = 8.dp, vertical = 2.dp)
            else -> Modifier
        }
        HiCappedFontScale {
            Row(badge, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (floor.isWarned) {
                    Icon(Icons.Rounded.Warning, contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
                }
                Text(
                    text = stringResource(R.string.common_floor_badge, floor.floor),
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = color,
                    maxLines = 1,
                )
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
