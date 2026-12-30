package net.jejer.hipda.feature.forum

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import net.jejer.hipda.R
import net.jejer.hipda.data.settings.HapticAction
import net.jejer.hipda.data.settings.ThreadListTime
import net.jejer.hipda.data.threaddetail.ThreadPreviewDigest
import net.jejer.hipda.data.threadlist.ThreadListItem
import net.jejer.hipda.feature.common.AccountAvatarImage
import net.jejer.hipda.feature.common.RemarkBadge
import net.jejer.hipda.feature.common.identityAccentOn
import net.jejer.hipda.feature.common.textAccentOn
import net.jejer.hipda.feature.threaddetail.body.TextColorContrastAdjuster
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiNgClassicTokens
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.HiThreadListLayout
import net.jejer.hipda.ui.designsystem.HiThreadListOrder
import net.jejer.hipda.ui.designsystem.feedback.hiListItemPressIndication
import net.jejer.hipda.ui.designsystem.feedback.rememberHiHaptics
import net.jejer.hipda.ui.shell.ForumVectorIcons

/** 窄中栏紧凑副行排版阈值（< 300dp 仅显示回复数，消息列表同步沿用）。 */
val FORUM_COMPACT_ROW_WIDTH_THRESHOLD: Dp = 300.dp

/** 头像布局自动退回标准行内 18dp 头像的宽度阈值（< 240dp 退回）。 */
val THREAD_ROW_AVATAR_LAYOUT_MIN_WIDTH: Dp = 240.dp

/** 极窄宽度隐藏全部头像、收窄内边距至 12dp 并精简底行的阈值（< 220dp 触发）。 */
val THREAD_ROW_ULTRA_COMPACT_WIDTH_THRESHOLD: Dp = 220.dp

/** 深色与 OLED 纯黑下已读标题弱化系数（明显拉开已读/未读色差）。 */
const val THREAD_TITLE_READ_DARK_ALPHA: Float = 0.52f
private const val THREAD_TITLE_READ_LIGHT_ALPHA: Float = 0.62f

internal const val THREAD_ROW_SELECTED_ALPHA: Float = 0.36f
private const val THREAD_ROW_SELECTED_TINT_ALPHA: Float = 0.14f
private const val STICKY_PIN_INLINE_ID: String = "sticky_pin"
internal val THREAD_ROW_AVATAR_SIZE: Dp = 18.dp
internal val ThreadRowPadding = 12.dp
internal val ThreadAvatarColumnGap = 12.dp
internal val THREAD_ROW_LARGE_AVATAR_SIZE: Dp = 36.dp
private val ReplyIconSize = 13.dp
private val ReplyIconGap = 2.dp
private val PictureIconSize = 14.dp
private val PrefetchedIconSize = 11.dp
internal const val THREAD_AVATAR_PLACEHOLDER_LIGHT_ALPHA: Float = 0.16f
internal const val THREAD_AVATAR_PLACEHOLDER_DARK_ALPHA: Float = 0.22f
private const val THREAD_AVATAR_INITIAL_FONT_RATIO: Float = 0.55f
private const val THREAD_LARGE_AVATAR_INITIAL_FONT_RATIO: Float = 0.45f

private val StickyPinVectorIcon: ImageVector by lazy {
    ImageVector.Builder("ThreadList.StickyPin", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(14.5f, 3.5f); lineTo(20.5f, 9.5f); lineTo(19f, 11f); lineTo(18f, 10f)
            lineTo(14.5f, 13.5f); lineTo(16.5f, 15.5f); lineTo(15f, 17f); lineTo(11.8f, 13.8f)
            lineTo(4.5f, 19.5f); lineTo(10.2f, 12.2f); lineTo(7f, 9f); lineTo(8.5f, 7.5f)
            lineTo(10.5f, 9.5f); lineTo(14f, 6f); lineTo(13f, 5f); close()
        }
    }.build()
}

private val ThreadPicVectorIcon: ImageVector by lazy {
    ImageVector.Builder("ThreadList.WithPic", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(19f, 5f); verticalLineTo(19f); horizontalLineTo(5f); verticalLineTo(5f); horizontalLineTo(19f); close()
            moveTo(19f, 3f); horizontalLineTo(5f)
            curveTo(3.9f, 3f, 3f, 3.9f, 3f, 5f); verticalLineTo(19f)
            curveTo(3f, 20.1f, 3.9f, 21f, 5f, 21f); horizontalLineTo(19f)
            curveTo(20.1f, 21f, 21f, 20.1f, 21f, 19f); verticalLineTo(5f)
            curveTo(21f, 3.9f, 20.1f, 3f, 19f, 3f); close()
            moveTo(14.14f, 11.86f); lineTo(11.14f, 15.73f); lineTo(9f, 13.14f)
            lineTo(6f, 17f); horizontalLineTo(18f); lineTo(14.14f, 11.86f); close()
        }
    }.build()
}

private val PrefetchedBoltVectorIcon: ImageVector by lazy {
    ImageVector.Builder("ThreadList.PrefetchedBolt", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(13.5f, 2.5f); lineTo(5.5f, 13.5f); horizontalLineTo(11.5f)
            lineTo(10.5f, 21.5f); lineTo(18.5f, 10.5f); horizontalLineTo(12.5f); close()
        }
    }.build()
}

fun resolveThreadTitleColor(
    colorScheme: ColorScheme,
    isVisited: Boolean,
    darkTheme: Boolean,
    rowBackground: Color = colorScheme.background,
): Color {
    if (!isVisited) return colorScheme.onSurface
    val alpha = if (darkTheme) THREAD_TITLE_READ_DARK_ALPHA else THREAD_TITLE_READ_LIGHT_ALPHA
    val softened = colorScheme.onSurfaceVariant.copy(alpha = alpha).compositeOver(rowBackground)
    return TextColorContrastAdjuster.adjustForBackground(softened, rowBackground)
}

/**
 * 解析帖子标题最终前景色（支持版主 CSS 高亮色）：
 * [rowBackground] 必须是已合成的不透明底色；无效或空 [rawTitleColor] 直接回退 [resolveThreadTitleColor]。
 */
fun resolveHighlightedThreadTitleColor(
    colorScheme: ColorScheme,
    rawTitleColor: String?,
    rowBackground: Color,
    isVisited: Boolean,
    darkTheme: Boolean,
): Color {
    require(rowBackground.alpha >= 0.999f) { "rowBackground must be an already-composited opaque color" }
    val parsed = TextColorContrastAdjuster.parseCssColor(rawTitleColor)
        ?: return resolveThreadTitleColor(colorScheme, isVisited, darkTheme, rowBackground)
    val unread = TextColorContrastAdjuster.adjustForBackground(
        foreground = parsed,
        background = rowBackground,
        minContrastRatio = TextColorContrastAdjuster.MIN_CONTRAST_RATIO,
    )
    return if (isVisited) {
        TextColorContrastAdjuster.softenForVisited(
            unreadForeground = unread,
            background = rowBackground,
            minContrastRatio = TextColorContrastAdjuster.MIN_CONTRAST_RATIO,
        )
    } else {
        unread
    }
}

fun resolveThreadTitleFontWeight(isVisited: Boolean, isTitleBold: Boolean): FontWeight = when {
    isTitleBold && !isVisited -> FontWeight.Bold
    isTitleBold -> FontWeight.SemiBold
    !isVisited -> FontWeight.Medium
    else -> FontWeight.Normal
}

@Composable
internal fun rememberThreadTitleStyle(isVisited: Boolean, isTitleBold: Boolean): TextStyle {
    val base = if (isVisited) HiTheme.typography.threadTitleRead else HiTheme.typography.threadTitle
    val weight = resolveThreadTitleFontWeight(isVisited, isTitleBold)
    return remember(base, weight) {
        if ((base.fontWeight ?: FontWeight.Normal) >= weight) base else base.copy(fontWeight = weight)
    }
}

private fun inkThreadColor(visited: Boolean, bold: Boolean): Color =
    if (visited) HiEInkTokens.visitedText(bold) else HiEInkTokens.InkBlack

fun resolveThreadRowBackground(colorScheme: ColorScheme, selected: Boolean): Color =
    if (selected) colorScheme.secondaryContainer.copy(alpha = THREAD_ROW_SELECTED_ALPHA) else colorScheme.surface

/**
 * 帖子列表选中行不透明底色（U26）：
 * 以 `primary @ α`（浅色、深色与纯黑均为 0.14）合成于 `surfaceContainer`，不依赖 `secondaryContainer`。
 */
fun resolveThreadRowSelectedBackground(colorScheme: ColorScheme): Color =
    colorScheme.primary.copy(alpha = THREAD_ROW_SELECTED_TINT_ALPHA)
        .compositeOver(colorScheme.surfaceContainer)

/** 辅助文字在合成后的行底校准，避免斑马或选中底降低灰字对比度。 */
internal fun resolveThreadRowSecondaryColor(colorScheme: ColorScheme, rowBackground: Color): Color =
    TextColorContrastAdjuster.adjustForBackground(colorScheme.onSurfaceVariant, rowBackground)

fun resolveThreadRowZebraBackground(
    colorScheme: ColorScheme,
    index: Int,
    pureBlack: Boolean,
    zebraEnabled: Boolean = true,
): Color = if (zebraEnabled && !pureBlack && (index and 1) == 1) colorScheme.surfaceContainer else colorScheme.background

fun resolveThreadRowDividerStartIndent(
    layout: HiThreadListLayout,
    availableWidth: Dp,
    allowAvatarLayout: Boolean,
    order: HiThreadListOrder = HiThreadListOrder.TITLE_TOP,
    horizontalPadding: Dp = ThreadRowPadding,
): Dp = if (
    order == HiThreadListOrder.TITLE_TOP && allowAvatarLayout &&
    layout == HiThreadListLayout.AVATAR && availableWidth >= THREAD_ROW_AVATAR_LAYOUT_MIN_WIDTH
) horizontalPadding + THREAD_ROW_LARGE_AVATAR_SIZE + ThreadAvatarColumnGap else horizontalPadding

internal fun resolveLargeAvatarTopOffset(titleFirstLineHeight: Dp): Dp =
    ((titleFirstLineHeight - THREAD_ROW_LARGE_AVATAR_SIZE) * 0.5f).coerceIn(2.dp, 8.dp)

/** 进帖只在确认点击时轻触一次。长按由 combinedClickable 处理，滚动取消和自动跳转都不触发点按。 */
@Composable
internal fun Modifier.threadRowClickable(
    onClick: () -> Unit,
    enabled: Boolean = true,
    onLongClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
): Modifier {
    val haptics = rememberHiHaptics(HapticAction.OPEN_THREAD)
    return combinedClickable(
        interactionSource = null,
        indication = hiListItemPressIndication(),
        enabled = enabled,
        onClickLabel = stringResource(R.string.forum_action_open_thread),
        onClick = {
            haptics.tap()
            onClick()
        },
        onLongClickLabel = if (onLongClick != null) onLongClickLabel else null,
        onLongClick = onLongClick,
    )
}

/** 论坛帖子列表项：支持标准/头像布局、斑马格开关、窄宽度退让与通栏方角选中底色。 */
@Composable
fun ThreadListRow(
    item: ThreadListItem,
    rowIndex: Int,
    selected: Boolean,
    compactLayout: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabelRes: Int = R.string.common_action_open_last_page,
    isPrefetched: Boolean = false,
    referenceDate: LocalDate? = null,
    availableWidth: Dp = Dp.Unspecified,
    previewDigest: ThreadPreviewDigest? = null,
    firstPostTime: String? = previewDigest?.firstPostTime,
    timeMode: ThreadListTime = ThreadListTime.LAST_REPLY,
    todayLabel: String? = null,
    newThreadPulse: FloatState? = null,
    onNewReplies: (() -> Unit)? = null,
) {
    val timeText = remember(item.summary, timeMode, firstPostTime, referenceDate, todayLabel) {
        AnnotatedString(item.summary.listTime(timeMode, firstPostTime, referenceDate, todayLabel))
    }
    if (availableWidth != Dp.Unspecified) {
        ThreadListRowContent(item, rowIndex, selected, compactLayout, availableWidth, onClick, modifier, onLongClick, onLongClickLabelRes, isPrefetched, timeText, previewDigest, newThreadPulse, onNewReplies)
    } else {
        BoxWithConstraints(modifier.fillMaxWidth()) {
            ThreadListRowContent(item, rowIndex, selected, compactLayout, maxWidth, onClick, Modifier, onLongClick, onLongClickLabelRes, isPrefetched, timeText, previewDigest, newThreadPulse, onNewReplies)
        }
    }
}

@Composable
private fun ThreadListRowContent(
    item: ThreadListItem,
    rowIndex: Int,
    selected: Boolean,
    compactLayout: Boolean,
    availableWidth: Dp,
    onClick: () -> Unit,
    modifier: Modifier,
    onLongClick: (() -> Unit)?,
    onLongClickLabelRes: Int,
    isPrefetched: Boolean,
    timeText: AnnotatedString,
    previewDigest: ThreadPreviewDigest?,
    newThreadPulse: FloatState?,
    onNewReplies: (() -> Unit)?,
) {
    val cs = MaterialTheme.colorScheme
    val themeState = HiTheme.state
    val darkTheme = themeState.darkTheme
    val eInkMode = themeState.eInkMode
    val showAvatars = themeState.showAvatars
    val isUltraNarrow = availableWidth < THREAD_ROW_ULTRA_COMPACT_WIDTH_THRESHOLD
    val useAvatarLayout = showAvatars && themeState.threadListLayout == HiThreadListLayout.AVATAR && availableWidth >= THREAD_ROW_AVATAR_LAYOUT_MIN_WIDTH
    val isAuthorTop = themeState.threadListOrder == HiThreadListOrder.AUTHOR_TOP
    val largeAvatarColumn = useAvatarLayout && !isAuthorTop
    val inlineAvatarSize = when {
        !showAvatars || isUltraNarrow || largeAvatarColumn -> 0.dp
        !isAuthorTop -> THREAD_ROW_AVATAR_SIZE
        useAvatarLayout -> 28.dp
        else -> 20.dp
    }
    val horizontalPadding = ThreadRowPadding
    val longClickLabel = if (onLongClick != null) stringResource(onLongClickLabelRes) else null
    val stickyLabel = stringResource(R.string.forum_badge_sticky)
    val summary = item.summary
    val rowBg = if (selected) {
        if (eInkMode) HiEInkTokens.PaperWhite else resolveThreadRowSelectedBackground(cs)
    } else {
        resolveThreadRowZebraBackground(cs, rowIndex, pureBlack = themeState.pureBlack || eInkMode, zebraEnabled = themeState.threadListZebra)
    }
    val isNgClassic = themeState.isNgClassic
    val isBlockedAuthor = item.isAuthorBlocked
    val baseTitleColor = remember(cs, summary.titleColor, rowBg, item.isVisited, darkTheme, isNgClassic, eInkMode, themeState.eInkBoldText) {
        when {
            eInkMode -> inkThreadColor(item.isVisited, themeState.eInkBoldText)
            summary.titleColor.isNullOrBlank() && isNgClassic && item.isVisited ->
                TextColorContrastAdjuster.adjustForBackground(HiNgClassicTokens.TextVisited, rowBg)
            else -> resolveHighlightedThreadTitleColor(cs, summary.titleColor, rowBg, item.isVisited, darkTheme)
        }
    }
    val titleColor = if (isBlockedAuthor) baseTitleColor.copy(alpha = 0.56f) else baseTitleColor
    val blockedContentAlpha = if (isBlockedAuthor) 0.58f else 1f
    val titleStyle = rememberThreadTitleStyle(item.isVisited, summary.isTitleBold)
    val secondary = remember(cs.onSurfaceVariant, rowBg) { resolveThreadRowSecondaryColor(cs, rowBg) }
    val inlineContent = remember(summary.isSticky, stickyLabel, secondary, cs.primary, isNgClassic) {
        if (!summary.isSticky) emptyMap()
        else mapOf(
            STICKY_PIN_INLINE_ID to InlineTextContent(Placeholder(14.sp, 14.sp, PlaceholderVerticalAlign.TextCenter)) {
                Icon(StickyPinVectorIcon, contentDescription = stickyLabel, tint = if (isNgClassic) cs.primary else secondary, modifier = Modifier.fillMaxSize())
            },
        )
    }
    val trimmedAuthor = remember(summary.author) { summary.author.trim() }
    // 只用起始侧留白，不参与标题测量，已读时也不会引起行高或断行变化。
    val newMarker = if (newThreadPulse != null && !item.isVisited && !summary.isSticky) {
        val label = stringResource(R.string.forum_badge_new_thread)
        val color = if (eInkMode) HiEInkTokens.InkBlack else cs.primary
        Modifier.semantics { stateDescription = label }.drawBehind {
            val inset = horizontalPadding.toPx() / 2
            val x = if (layoutDirection == LayoutDirection.Ltr) inset else size.width - inset
            // 只在绘制圆点时读取共享进度，动画帧不触发行重组或重新测量。
            val amount = newThreadPulse.floatValue
            drawCircle(color, radius = (3f + amount).dp.toPx(), center = Offset(x, size.height / 2), alpha = 1f - 0.4f * amount)
        }
    } else Modifier
    val selectedEInkBar = if (selected && eInkMode) {
        Modifier.drawBehind {
            drawRect(HiEInkTokens.InkBlack, size = androidx.compose.ui.geometry.Size(3.dp.toPx(), size.height))
        }
    } else {
        Modifier
    }
    val rowModifier = modifier
        .fillMaxWidth()
        .background(rowBg)
        .then(selectedEInkBar)
        .then(newMarker)
        .then(if (selected) Modifier.semantics { this.selected = true } else Modifier)
        .threadRowClickable(onClick, onLongClickLabel = longClickLabel, onLongClick = onLongClick)
        .padding(horizontal = horizontalPadding, vertical = if (eInkMode) 8.dp else 10.dp)

    val contentWidth = availableWidth - horizontalPadding * 2 -
        (if (largeAvatarColumn) THREAD_ROW_LARGE_AVATAR_SIZE + ThreadAvatarColumnGap else 0.dp)
    val titleAndPreview: @Composable () -> Unit = {
        net.jejer.hipda.feature.common.ThreadTitle(
            tid = item.tid,
            title = remember(summary.title) { AnnotatedString(summary.title) },
            pin = inlineContent,
            rowBackground = rowBg,
            style = titleStyle,
            color = titleColor,
            maxLines = 2,
            modifier = if (isAuthorTop) Modifier.fillMaxWidth() else Modifier,
        )
        if (previewDigest != null && !isBlockedAuthor) ThreadListDigestPreview(previewDigest, secondary)
    }
    val textContent: @Composable ColumnScope.() -> Unit = {
        if (!isAuthorTop) titleAndPreview()
        ThreadRowMetadata(
            item = item,
            author = trimmedAuthor,
            rowBg = rowBg,
            secondary = secondary,
            contentWidth = contentWidth,
            avatarSize = inlineAvatarSize,
            compactLayout = compactLayout,
            isUltraNarrow = isUltraNarrow,
            isPrefetched = isPrefetched,
            timeText = timeText,
            contentAlpha = blockedContentAlpha,
            onNewReplies = onNewReplies,
        )
        if (isAuthorTop) titleAndPreview()
    }
    if (largeAvatarColumn) {
        Row(
            modifier = rowModifier,
            horizontalArrangement = Arrangement.spacedBy(ThreadAvatarColumnGap),
            verticalAlignment = Alignment.Top,
        ) {
            Box(Modifier.padding(top = resolveLargeAvatarTopOffset(with(LocalDensity.current) { titleStyle.lineHeight.toDp() })).alpha(blockedContentAlpha)) {
                ThreadAuthorAvatar(summary.avatarUrl, trimmedAuthor, THREAD_ROW_LARGE_AVATAR_SIZE, rowBg)
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                content = textContent,
            )
        }
    } else {
        Column(
            modifier = rowModifier,
            verticalArrangement = Arrangement.spacedBy(if (isAuthorTop) 8.dp else 6.dp),
            content = textContent,
        )
    }
}

@Composable
private fun ThreadRowMetadata(
    item: ThreadListItem,
    author: String,
    rowBg: Color,
    secondary: Color,
    contentWidth: Dp,
    avatarSize: Dp,
    compactLayout: Boolean,
    isUltraNarrow: Boolean,
    isPrefetched: Boolean,
    timeText: AnnotatedString,
    contentAlpha: Float,
    onNewReplies: (() -> Unit)?,
) {
    val cs = MaterialTheme.colorScheme
    val theme = HiTheme.state
    val eInkMode = theme.eInkMode
    val isAuthorTop = theme.threadListOrder == HiThreadListOrder.AUTHOR_TOP
    val summary = item.summary
    val authorStyle = if (isAuthorTop) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall
    val bodySmall = MaterialTheme.typography.bodySmall
    val numericStyle = remember(bodySmall) { bodySmall.copy(fontFeatureSettings = "tnum") }
    val authorGap = if (isAuthorTop) 8.dp else 6.dp
    val metaGap = if (isAuthorTop) 6.dp else 8.dp
    val showAvatar = avatarSize > 0.dp && author.isNotEmpty()
    val pollLabel = stringResource(R.string.forum_badge_poll)
    val authorMetaText = remember(summary.isPoll, summary.typeName, author, pollLabel, isUltraNarrow) {
        if (isUltraNarrow) {
            author
        } else {
            buildList(3) {
                if (author.isNotEmpty()) add(author)
                if (summary.isPoll) add(pollLabel)
                summary.typeName?.trim()?.takeIf { it.isNotEmpty() && (!summary.isPoll || it != pollLabel) }?.let(::add)
            }.joinToString(" · ")
        }
    }
    val accentAuthor = !item.isVisited
    val accentColor = if (item.newReplies > 0) cs.textAccentOn(rowBg) else Color.Unspecified
    val authorColor = when {
        eInkMode -> inkThreadColor(item.isVisited, theme.eInkBoldText)
        !accentAuthor -> secondary
        else -> cs.identityAccentOn(rowBg)
    }
    val authorText = remember(authorMetaText, author, authorColor, accentAuthor, theme.eInkBoldText) {
        buildAnnotatedString {
            append(authorMetaText)
            if (author.isNotEmpty()) {
                val weight = if (accentAuthor && !theme.eInkBoldText) FontWeight.Medium else null
                addStyle(SpanStyle(color = authorColor, fontWeight = weight), 0, author.length)
            }
        }
    }
    val delta = item.newReplies
    val countAction = if (delta > 0 && onNewReplies != null) {
        val haptics = rememberHiHaptics(HapticAction.OPEN_THREAD)
        Modifier.clip(HiShapeTokens.Small).clickable(onClickLabel = stringResource(R.string.reading_new_count, delta)) {
            haptics.tap()
            onNewReplies()
        }
    } else Modifier
    val replies = remember(summary.replyCountText, delta, accentColor, eInkMode) {
        buildAnnotatedString {
            append(summary.replyCountText.trim())
            if (delta > 0) {
                withStyle(SpanStyle(
                    color = accentColor,
                    fontWeight = if (eInkMode) FontWeight.Bold else FontWeight.SemiBold,
                )) { append(" +$delta") }
            }
        }
    }
    val fullCount = remember(replies, summary.viewCountText, compactLayout, isUltraNarrow) {
        val views = summary.viewCountText.trim()
        when {
            compactLayout || isUltraNarrow || views.isEmpty() -> replies
            replies.isEmpty() -> AnnotatedString(views)
            else -> replies + AnnotatedString("/$views")
        }
    }

    // 先扣除左侧固定项和最小可读作者宽度，再按当前字体实测数字。空间不足依次收起装饰、查看数，时间可独占下一行。
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer(cacheSize = 4)
    fun textWidth(text: AnnotatedString, style: TextStyle = numericStyle): Dp = with(density) {
        if (text.isEmpty()) 0.dp else measurer.measure(text, style, maxLines = 1).size.width.toDp()
    }
    val authorMin = if (authorMetaText.isEmpty()) 0.dp else with(density) {
        (authorStyle.fontSize.toDp() * 4).coerceAtLeast(48.dp)
    }
    val badgeWidth = if (item.isAuthorBlocked) {
        val label = AnnotatedString(stringResource(R.string.common_blacklist_badge))
        val style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold)
        textWidth(label, style) + 12.dp + authorGap
    } else 0.dp
    val leftWidth = authorMin + badgeWidth + (if (showAvatar) avatarSize + authorGap else 0.dp)
    // 行内控件各自按像素取整，为间距和两段数字的舍入预留余量。
    val rightWidth = (contentWidth - leftWidth - 8.dp).coerceAtLeast(0.dp)
    val timeGap = if (fullCount.isNotEmpty() && timeText.isNotEmpty()) metaGap else 0.dp
    val timeWidth = textWidth(timeText) + timeGap
    val fullCountWidth = textWidth(fullCount)
    val numericWidth = (rightWidth - 2.dp).coerceAtLeast(0.dp)
    val spareWidth = numericWidth - fullCountWidth - timeWidth
    val foldViews = spareWidth < 0.dp && replies.isNotEmpty() && fullCount != replies
    val count = if (foldViews) replies else fullCount
    val countWidth = if (foldViews) textWidth(replies) else fullCountWidth
    val countBelow = countWidth > numericWidth
    val timeBelow = timeText.isNotEmpty() && countWidth + timeWidth > numericWidth
    val bubbleWidth = if (replies.isNotEmpty()) ReplyIconSize + ReplyIconGap else 0.dp
    val showBubble = !isUltraNarrow && !(isAuthorTop && compactLayout) && replies.isNotEmpty() && spareWidth >= bubbleWidth
    val extraWidth = (if (isPrefetched) PrefetchedIconSize + metaGap else 0.dp) +
        (if (summary.withPic) PictureIconSize + metaGap else 0.dp)
    val showExtras = !isUltraNarrow && !compactLayout && spareWidth >= bubbleWidth + extraWidth
    val iconTint = if (eInkMode) HiEInkTokens.InkSecondary else secondary

    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(authorGap), verticalAlignment = Alignment.CenterVertically) {
                if (showAvatar) {
                    Box(Modifier.alpha(contentAlpha)) { ThreadAuthorAvatar(summary.avatarUrl, author, avatarSize, rowBg) }
                }
                if (item.isAuthorBlocked) ThreadBlacklistBadge()
                if (authorText.isNotEmpty()) {
                    Text(authorText, style = authorStyle, color = secondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).alpha(contentAlpha))
                }
                if (contentWidth >= 280.dp) RemarkBadge(summary.authorId, author)
            }
            Row(
                modifier = Modifier.widthIn(max = rightWidth).alpha(contentAlpha),
                horizontalArrangement = Arrangement.spacedBy(metaGap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showExtras && isPrefetched) {
                    Icon(
                        PrefetchedBoltVectorIcon, contentDescription = stringResource(R.string.forum_badge_prefetched_cd),
                        modifier = Modifier.size(PrefetchedIconSize),
                        tint = when {
                            eInkMode -> HiEInkTokens.InkSecondary
                            theme.isNgClassic -> cs.primary
                            else -> cs.primary.copy(alpha = 0.65f)
                        },
                    )
                }
                if (showExtras && summary.withPic) {
                    Icon(ThreadPicVectorIcon, contentDescription = null, modifier = Modifier.size(PictureIconSize), tint = iconTint)
                }
                if (count.isNotEmpty() && !countBelow) {
                    Row(horizontalArrangement = Arrangement.spacedBy(ReplyIconGap), verticalAlignment = Alignment.CenterVertically) {
                        if (showBubble) {
                            Icon(ForumVectorIcons.ChatBubble, contentDescription = null, modifier = Modifier.size(ReplyIconSize), tint = iconTint)
                        }
                        Text(count, style = numericStyle, color = secondary, maxLines = 1, modifier = countAction)
                    }
                }
                if (timeText.isNotEmpty() && !timeBelow) Text(timeText, style = numericStyle, color = secondary, maxLines = 1)
            }
        }
        if (countBelow) Text(count, style = numericStyle, color = secondary, modifier = countAction.alpha(contentAlpha))
        if (timeBelow) Text(timeText, style = numericStyle, color = secondary, modifier = Modifier.alpha(contentAlpha))
    }
}

/** 帖子列表黑名单用户醒目警示徽标（仅在黑名单「明显标注」模式下展示）。 */
@Composable
internal fun ThreadBlacklistBadge() {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = HiShapeTokens.Small,
        color = cs.errorContainer,
        contentColor = cs.onErrorContainer,
        border = if (HiTheme.state.eInkMode) BorderStroke(1.dp, HiEInkTokens.WireframeBorder) else null,
    ) {
        Text(
            text = stringResource(R.string.common_blacklist_badge),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
        )
    }
}

/** 帖子列表首字母占位头像不透明底色：`primary @ α over rowBackground`（浅 0.16、深与纯黑 0.22）。 */
internal fun resolveThreadAvatarPlaceholderBackground(
    colorScheme: ColorScheme,
    rowBackground: Color,
    darkTheme: Boolean,
): Color = colorScheme.primary
    .copy(alpha = if (darkTheme) THREAD_AVATAR_PLACEHOLDER_DARK_ALPHA else THREAD_AVATAR_PLACEHOLDER_LIGHT_ALPHA)
    .compositeOver(rowBackground)

/** 帖子列表首字母占位头像前景色（保证相对占位底色对比度 ≥ 4.5:1）。 */
internal fun resolveThreadAvatarPlaceholderForeground(colorScheme: ColorScheme): Color =
    colorScheme.onPrimaryContainer

@Composable
internal fun ThreadAuthorAvatar(
    avatarUrl: String?,
    author: String,
    size: Dp,
    rowBackground: Color = MaterialTheme.colorScheme.background,
) {
    val cs = MaterialTheme.colorScheme
    val placeholderBg = resolveThreadAvatarPlaceholderBackground(cs, rowBackground, HiTheme.state.darkTheme)
    val placeholderFg = resolveThreadAvatarPlaceholderForeground(cs)
    val initial = remember(author) { author.trim().firstOrNull()?.uppercase() ?: "?" }
    val density = LocalDensity.current
    val initialRatio = if (size >= THREAD_ROW_LARGE_AVATAR_SIZE) THREAD_LARGE_AVATAR_INITIAL_FONT_RATIO else THREAD_AVATAR_INITIAL_FONT_RATIO
    val initialFontSize = with(density) { (size * initialRatio).toSp() }
    val initialStyle = MaterialTheme.typography.labelMedium.copy(fontSize = initialFontSize, lineHeight = initialFontSize)

    Box(
        Modifier.size(size).clip(HiShapeTokens.Full).background(placeholderBg).clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Text(initial, style = initialStyle, color = placeholderFg, maxLines = 1, softWrap = false)
        AccountAvatarImage(avatarUrl, size)
    }
}

@Composable
private fun ThreadListDigestPreview(digest: ThreadPreviewDigest, secondary: Color) {
    val eInkMode = HiTheme.state.eInkMode
    val previewImages = rememberPreviewImages(digest.thumbImages)
    if (digest.snippet.isBlank() && previewImages.isEmpty()) return

    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (digest.snippet.isNotBlank()) {
            Text(
                text = digest.snippet,
                style = MaterialTheme.typography.bodySmall,
                color = if (eInkMode) HiEInkTokens.InkSecondary else secondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (previewImages.isNotEmpty()) {
            val gap = 6.dp
            val stripWidth = 56.dp * previewImages.size + gap * (previewImages.size - 1)
            Row(
                modifier = Modifier.widthIn(max = stripWidth).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(gap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                previewImages.forEach { img ->
                    key(img.thumbUrl) {
                        ThreadPreviewThumb(
                            image = img,
                            modifier = Modifier.weight(1f).aspectRatio(1f),
                        )
                    }
                }
            }
        }
    }
}
