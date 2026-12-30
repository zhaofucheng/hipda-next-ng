package net.jejer.hipda.ui.shell

import net.jejer.hipda.feature.common.accentBacking
import net.jejer.hipda.ui.designsystem.hiAccent
import net.jejer.hipda.ui.designsystem.contrastingContent
import androidx.compose.foundation.indication
import net.jejer.hipda.ui.designsystem.topbar.hiTopBarStyle
import net.jejer.hipda.feature.common.identityAccentOn
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import net.jejer.hipda.data.settings.HapticAction
import net.jejer.hipda.ui.designsystem.hiHorizontalSafeInsets
import net.jejer.hipda.ui.designsystem.hiTopSafeBar
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.jejer.hipda.R
import net.jejer.hipda.ui.designsystem.feedback.ForumResponseIndicator
import net.jejer.hipda.data.settings.ForumSwitchStyle
import net.jejer.hipda.data.settings.HapticFeedbackLevel
import net.jejer.hipda.data.settings.ScreenOrientationMode
import net.jejer.hipda.feature.common.AccountAvatarImage
import net.jejer.hipda.feature.common.HiTopBarIcons
import net.jejer.hipda.ui.designsystem.HiCappedFontScale
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.hiFloatingBorderColor
import net.jejer.hipda.ui.designsystem.hiListDividerColor
import net.jejer.hipda.ui.designsystem.hiListDividerThickness
import net.jejer.hipda.ui.designsystem.feedback.HiCountBadge
import net.jejer.hipda.ui.designsystem.feedback.hiPressScale
import net.jejer.hipda.ui.designsystem.feedback.rememberHiHaptics
import net.jejer.hipda.ui.designsystem.glass.HiGlassState
import net.jejer.hipda.ui.designsystem.glass.HiGlassStyle
import net.jejer.hipda.ui.designsystem.glass.HiGlassSurface
import net.jejer.hipda.ui.designsystem.motion.HiAnimatedContent
import net.jejer.hipda.ui.designsystem.motion.HiMotion
import net.jejer.hipda.ui.designsystem.motion.hiExpandVertically
import net.jejer.hipda.ui.designsystem.motion.hiFadeIn
import net.jejer.hipda.ui.designsystem.motion.hiFadeOut
import net.jejer.hipda.ui.designsystem.motion.hiShrinkVertically
import net.jejer.hipda.ui.designsystem.topbar.hiTopBarDivider

private val SidebarFixedBarHeight: Dp = 48.dp
private val SidebarBottomFixedBarHeight: Dp = 48.dp
private val SidebarSlotSize: Dp = 48.dp
private val SidebarPillSize: Dp = 44.dp
internal val SidebarNavigationIconSize: Dp = 22.dp
private val SidebarDividerSectionHeight: Dp = 9.dp
private val SidebarAccountAvatarSize: Dp = 28.dp
private const val SidebarAccountAvatarFontRatio: Float = 0.55f
private val SidebarModalShape = RoundedCornerShape(topEnd = 20.dp, bottomEnd = 20.dp)
internal const val SidebarModalScrimAlpha: Float = 0.20f
private const val SidebarModalDismissDragFraction: Float = 0.35f
private const val SidebarModalDismissVelocityPxPerSec: Float = -600f

private val SidebarCollapseVectorIcon: ImageVector by lazy {
    ImageVector.Builder("HiSidebar.Collapse", 24.dp, 24.dp, 24f, 24f).apply {
        path(stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(5.5f, 4f); horizontalLineTo(18.5f); arcTo(2.5f, 2.5f, 0f, false, true, 21f, 6.5f)
            verticalLineTo(17.5f); arcTo(2.5f, 2.5f, 0f, false, true, 18.5f, 20f); horizontalLineTo(5.5f)
            arcTo(2.5f, 2.5f, 0f, false, true, 3f, 17.5f); verticalLineTo(6.5f); arcTo(2.5f, 2.5f, 0f, false, true, 5.5f, 4f); close()
            moveTo(9.5f, 4f); verticalLineTo(20f); moveTo(16.5f, 9.5f); lineTo(14f, 12f); lineTo(16.5f, 14.5f)
        }
    }.build()
}

/** 侧边栏顶栏日/月快捷切换深浅色主题回调，由 `NextAppRoot` 注入；为空时不展示（保持单测零侵入）。 */
val LocalSidebarThemeToggle = staticCompositionLocalOf<(() -> Unit)?> { null }

/** 侧边栏顶栏调色盘快捷弹窗回调，由 `NextAppRoot` 注入；为空时不展示（保持单测零侵入）。 */
val LocalSidebarPaletteOpener = staticCompositionLocalOf<(() -> Unit)?> { null }
val LocalSidebarNetworkOpener = staticCompositionLocalOf<(() -> Unit)?> { null }

/** 侧边栏顶栏屏幕方向快捷循环切换控制器（当前模式 + 点击切换下一模式回调），由 `NextAppRoot` 注入。 */
val LocalSidebarOrientationControl = compositionLocalOf<Pair<ScreenOrientationMode, () -> Unit>?> { null }

/** 侧边栏紧凑快捷开关组状态与回调（点击原地生效且不关闭侧栏），由 `NextAppRoot` 注入。 */
@Immutable
data class SidebarQuickTogglesState(
    val expanded: Boolean,
    val onExpandedChange: (Boolean) -> Unit,
    val floatingRefreshEnabled: Boolean,
    val floatingPagingEnabled: Boolean,
    val volumeKeyPagingEnabled: Boolean,
    val hapticFeedbackLevel: HapticFeedbackLevel,
    val landscapeCompactThreePane: Boolean,
    val forumSwitchStyle: ForumSwitchStyle = ForumSwitchStyle.SIDEBAR,
    val onToggleFloatingRefresh: () -> Unit,
    val onToggleFloatingPaging: () -> Unit,
    val onToggleVolumeKeyPaging: () -> Unit,
    val onEInkModeChange: (Boolean) -> Unit,
    val onCycleHapticFeedback: () -> Unit,
    val onToggleLandscapeThreePane: () -> Unit,
    val showLandscapeToggle: Boolean = true,
    val onForumSwitchStyleChange: (ForumSwitchStyle) -> Unit = {},
)

val LocalSidebarQuickToggles = compositionLocalOf<SidebarQuickTogglesState?> { null }

private val SidebarOrientationVectorIcon: ImageVector by lazy {
    ImageVector.Builder("HiSidebar.Orientation", 24.dp, 24.dp, 24f, 24f).apply {
        path(stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(7f, 4.5f); horizontalLineTo(17f); arcTo(2f, 2f, 0f, false, true, 19f, 6.5f)
            verticalLineTo(17.5f); arcTo(2f, 2f, 0f, false, true, 17f, 19.5f); horizontalLineTo(7f)
            arcTo(2f, 2f, 0f, false, true, 5f, 17.5f); verticalLineTo(6.5f); arcTo(2f, 2f, 0f, false, true, 7f, 4.5f); close()
            moveTo(10f, 16.5f); horizontalLineTo(14f)
        }
    }.build()
}

private val SidebarPaletteVectorIcon: ImageVector by lazy {
    ImageVector.Builder("HiSidebar.Palette", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(12f, 3f)
            curveTo(7.03f, 3f, 3f, 7.03f, 3f, 12f)
            curveTo(3f, 16.97f, 7.03f, 21f, 12f, 21f)
            curveTo(12.83f, 21f, 13.5f, 20.33f, 13.5f, 19.5f)
            curveTo(13.5f, 19.11f, 13.35f, 18.76f, 13.11f, 18.49f)
            curveTo(12.88f, 18.23f, 12.73f, 17.88f, 12.73f, 17.5f)
            curveTo(12.73f, 16.67f, 13.4f, 16f, 14.23f, 16f)
            horizontalLineTo(16f)
            curveTo(18.76f, 16f, 21f, 13.76f, 21f, 11f)
            curveTo(21f, 6.58f, 16.97f, 3f, 12f, 3f); close()
            moveTo(6.5f, 12f); arcTo(1.5f, 1.5f, 0f, true, true, 6.5f, 9f); arcTo(1.5f, 1.5f, 0f, true, true, 6.5f, 12f); close()
            moveTo(9.5f, 8f); arcTo(1.5f, 1.5f, 0f, true, true, 9.5f, 5f); arcTo(1.5f, 1.5f, 0f, true, true, 9.5f, 8f); close()
            moveTo(14.5f, 8f); arcTo(1.5f, 1.5f, 0f, true, true, 14.5f, 5f); arcTo(1.5f, 1.5f, 0f, true, true, 14.5f, 8f); close()
            moveTo(17.5f, 12f); arcTo(1.5f, 1.5f, 0f, true, true, 17.5f, 9f); arcTo(1.5f, 1.5f, 0f, true, true, 17.5f, 12f); close()
        }
    }.build()
}

private val SidebarSunVectorIcon: ImageVector by lazy {
    ImageVector.Builder("HiSidebar.Sun", 24.dp, 24.dp, 24f, 24f).apply {
        path(stroke = SolidColor(Color.Black), strokeLineWidth = 1.9f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(12f, 8f); arcTo(4f, 4f, 0f, true, true, 11.99f, 8f); close()
            moveTo(12f, 2.5f); verticalLineTo(4.7f)
            moveTo(12f, 19.3f); verticalLineTo(21.5f)
            moveTo(4.7f, 12f); horizontalLineTo(2.5f)
            moveTo(21.5f, 12f); horizontalLineTo(19.3f)
            moveTo(5.64f, 5.64f); lineTo(7.19f, 7.19f)
            moveTo(16.81f, 16.81f); lineTo(18.36f, 18.36f)
            moveTo(18.36f, 5.64f); lineTo(16.81f, 7.19f)
            moveTo(7.19f, 16.81f); lineTo(5.64f, 18.36f)
        }
    }.build()
}

private val SidebarMoonVectorIcon: ImageVector by lazy {
    ImageVector.Builder("HiSidebar.Moon", 24.dp, 24.dp, 24f, 24f).apply {
        path(stroke = SolidColor(Color.Black), strokeLineWidth = 1.9f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(20.2f, 14.4f)
            arcTo(8.2f, 8.2f, 0f, true, true, 9.6f, 3.8f)
            arcTo(6.6f, 6.6f, 0f, false, false, 20.2f, 14.4f)
            close()
        }
    }.build()
}

/** 左侧栏账号展示信息。 */
@Immutable
data class HiSidebarAccount(
    val username: String? = null,
    val avatarUrl: String? = null,
) {
    val isLoggedIn: Boolean
        get() = !username.isNullOrBlank()
}

/**
 * 左侧栏展示状态（供 [HiAdaptiveShell] 与业务页 `E1`/`E3`/`E8–E12` 接入）。
 *
 * - [isCollapsedPref] 为 `null` 时由外壳按横竖屏内部记住收起偏好；非 `null` 时受外部设置驱动。
 */
@Immutable
data class HiSidebarState(
    val selectedEntry: ShellSidebarEntry = ShellSidebarEntry.TodayNew,
    val followedForumIds: List<Int> = ForumMetadataRegistry.DefaultFollowedForumIds,
    val forumNames: Map<Int, String> = emptyMap(),
    val unreadSmsCount: Int = 0,
    val unreadNotifyCount: Int = 0,
    val account: HiSidebarAccount = HiSidebarAccount(),
    val isCollapsedPref: Boolean? = null,
    val isFullScreen: Boolean = false,
) {
    /** 合并短消息与提醒未读总数（供窄屏/铰链底部胶囊“消息”角标同步展示）。 */
    val totalUnreadCount: Int
        get() = (unreadSmsCount.coerceAtLeast(0).toLong() + unreadNotifyCount.coerceAtLeast(0))
            .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
}

private enum class SidebarTopItem(val key: String, val label: Int? = null) {
    Quick("quick_toggles"),
    Common("common_header"),
    New("today_new", R.string.shell_sidebar_new_short),
    Hot("hot_day", R.string.shell_sidebar_hot_day),
    History("history", R.string.shell_sidebar_history_short),
    Messages("messages", R.string.shell_nav_messages),
    Mine("mine_group", R.string.shell_sidebar_mine),
    Divider("forums_divider"),
    Forums("forums_header"),
}

private fun ShellSidebarEntry.commonItem(): SidebarTopItem? = when (this) {
    ShellSidebarEntry.TodayNew -> SidebarTopItem.New
    ShellSidebarEntry.HotDay -> SidebarTopItem.Hot
    ShellSidebarEntry.History -> SidebarTopItem.History
    ShellSidebarEntry.Sms, ShellSidebarEntry.Notify -> SidebarTopItem.Messages
    ShellSidebarEntry.FavoritesAndAttention, ShellSidebarEntry.MyThreads, ShellSidebarEntry.MyReplies -> SidebarTopItem.Mine
    else -> null
}

/** 宽窄栏渲染和锚点还原共用相同的行序。 */
private fun sidebarTopItems(wide: Boolean, commonExpanded: Boolean, hasQuick: Boolean) =
    SidebarTopItem.entries.filter { row ->
        when (row) {
            SidebarTopItem.Quick -> wide && hasQuick
            SidebarTopItem.Common, SidebarTopItem.Forums -> wide
            SidebarTopItem.Divider -> true
            else -> !wide || commonExpanded
        }
    }

@Composable
private fun rememberSidebarForums(state: HiSidebarState) =
    remember(state.followedForumIds, state.forumNames) {
        ForumMetadataRegistry.resolveAll(state.followedForumIds, state.forumNames)
    }

/**
 * ≥ 600dp 常驻左侧栏（取代旧版 80dp 毛玻璃导航轨）。
 *
 * 纯色 `surfaceContainerLow` 主体与未滚动顶部固定区，右侧 `0.5dp outlineVariant` 细分隔线，无毛玻璃；
 * 仅使用 Compose / Material 3 标准容器（`Column`/`Row`/`LazyColumn`/`Surface`），无自定义 `Layout`。
 */
@Composable
fun HiNavigationSidebar(
    state: HiSidebarState,
    expanded: Boolean,
    mineGroupExpanded: Boolean,
    onToggleSidebar: () -> Unit,
    onToggleMineGroup: () -> Unit,
    onCollapsedMineClick: () -> Unit,
    onSelectEntry: (ShellSidebarEntry) -> Unit,
    onAccountClick: () -> Unit = {},
    onManageForumsClick: () -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    commonGroupExpanded: MutableState<Boolean> = rememberSaveable { mutableStateOf(true) },
) {
    val cs = MaterialTheme.colorScheme
    val sidebarPaneTitle = stringResource(R.string.shell_pane_sidebar_title)
    // 展开态与收起态各自持有独立 LazyListState，防止 AnimatedContent 过渡帧双 LazyColumn 共用同一 state；
    // R-C4d S2：仅在 expanded 实际翻转时同步滚动位，跳过首次挂载避免重置已恢复或外部传入的偏移。
    val initialExpanded = rememberSaveable { expanded }
    val alternateListState = rememberLazyListState()
    val expandedListState = if (initialExpanded) listState else alternateListState
    val collapsedListState = if (initialExpanded) alternateListState else listState
    var previousExpanded by rememberSaveable { mutableStateOf(expanded) }
    val hasQuickToggles = LocalSidebarQuickToggles.current != null
    val forums = rememberSidebarForums(state)
    LaunchedEffect(expanded) {
        if (expanded == previousExpanded) return@LaunchedEffect
        previousExpanded = expanded
        val from = if (expanded) collapsedListState else expandedListState
        val to = if (expanded) expandedListState else collapsedListState
        fun keys(wide: Boolean) = buildList {
            sidebarTopItems(wide, commonGroupExpanded.value, hasQuickToggles).forEach { add(it.key) }
            forums.forEach { add("forum_${it.fid}") }
            if (!wide) add("collapsed_manage_forums") else if (forums.isEmpty()) add("forums_empty")
        }
        val firstIndex = from.firstVisibleItemIndex
        val firstKey = from.layoutInfo.visibleItemsInfo.firstOrNull { it.index == firstIndex }?.key as? String
            ?: keys(!expanded).getOrNull(firstIndex)
            ?: SidebarTopItem.Quick.key
        val target = keys(expanded)
        // 版块区标题仅在宽栏存在。标题或分隔线露在顶部时，以紧随其后的版块保留原位置。
        if (firstKey == SidebarTopItem.Forums.key || firstKey == SidebarTopItem.Divider.key) {
            val forum = from.layoutInfo.visibleItemsInfo.firstOrNull { (it.key as? String)?.startsWith("forum_") == true }
            if (forum != null) {
                val index = target.indexOf(forum.key as String)
                if (index >= 0) {
                    to.scrollToItem(index, -forum.offset)
                    return@LaunchedEffect
                }
            }
        }
        val anchor = when {
            expanded && firstIndex == 0 && from.firstVisibleItemScrollOffset == 0 ->
                if (mineGroupExpanded && commonGroupExpanded.value) SidebarTopItem.Common.key else target.first()
            firstKey in target -> firstKey
            firstKey == SidebarTopItem.Common.key -> (state.selectedEntry.commonItem() ?: SidebarTopItem.New).key
            firstKey == SidebarTopItem.Forums.key || firstKey == "forums_empty" -> SidebarTopItem.Divider.key
            firstKey == "collapsed_manage_forums" -> SidebarTopItem.Forums.key
            expanded && !commonGroupExpanded.value -> SidebarTopItem.Common.key
            else -> target.first()
        }
        val keepOffset = anchor == firstKey && (expanded || firstKey != SidebarTopItem.Mine.key)
        to.scrollToItem(target.indexOf(anchor).coerceAtLeast(0), if (keepOffset) from.firstVisibleItemScrollOffset else 0)
    }
    HiCappedFontScale {
        Row(
            modifier = modifier
                .testTag(HiShellTestTags.NavigationSidebar)
                .fillMaxHeight()
                .background(cs.surfaceContainerLow)
                .clipToBounds()
                .semantics {
                    isTraversalGroup = true
                    paneTitle = sidebarPaneTitle
                },
        ) {
            HiAnimatedContent(
                targetState = expanded,
                modifier = Modifier.weight(1f).fillMaxHeight(),
                transitionSpec = {
                    (
                        hiFadeIn(animationSpec = HiMotion.effectsDefault()) togetherWith
                            hiFadeOut(animationSpec = HiMotion.exit(HiMotion.effectsDefault()))
                        ).using(null)
                },
                label = "HiNavigationSidebarContent",
            ) { isExpanded ->
                SidebarColumnBody(
                    state = state,
                    forums = forums,
                    expanded = isExpanded,
                    commonGroupExpanded = commonGroupExpanded,
                    mineGroupExpanded = mineGroupExpanded,
                    listState = if (isExpanded) expandedListState else collapsedListState,
                    onToggleSidebar = onToggleSidebar,
                    onToggleMineGroup = onToggleMineGroup,
                    onCollapsedMineClick = onCollapsedMineClick,
                    onSelectEntry = onSelectEntry,
                    onAccountClick = onAccountClick,
                    onManageForumsClick = onManageForumsClick,
                )
            }
            Box(Modifier.width(0.5.dp).fillMaxHeight().background(cs.outlineVariant.copy(alpha = 0.6f)))
        }
    }
}

/**
 * 240dp 模态浮层侧栏。
 *
 * 支持按钮、根页面屏幕内部右滑跟手拉出；展开后支持内区左滑/点罩/返回/`Escape` 关闭。
 */
@Composable
internal fun HiNavigationSidebarModalOverlay(
    visible: Boolean,
    state: HiSidebarState,
    mineGroupExpanded: Boolean,
    onDismiss: () -> Unit,
    onToggleMineGroup: () -> Unit,
    onSelectEntry: (ShellSidebarEntry) -> Unit,
    onAccountClick: () -> Unit = {},
    onManageForumsClick: () -> Unit,
    modifier: Modifier = Modifier,
    controller: SidebarModalDragController = rememberSidebarModalDragController(initialOpen = visible),
    glassState: HiGlassState? = null,
    commonGroupExpanded: MutableState<Boolean> = rememberSaveable { mutableStateOf(true) },
) {
    // 仅在抽屉打开时挂载并以 visible 为 key 重新注册，确保每次展开均位于 OnBackPressedDispatcher LIFO 栈顶（浮层 > 宿主返回）
    if (visible) {
        key(visible) {
            BackHandler(enabled = true, onBack = onDismiss)
        }
    }

    val isMounted = visible || controller.isMounted
    val cs = MaterialTheme.colorScheme
    val eInkMode = HiTheme.state.eInkMode
    val sheetWidthPx = with(LocalDensity.current) { SHELL_SIDEBAR_MODAL_WIDTH_DP.dp.toPx() }
    val reducedMotion = HiTheme.isReducedMotion
    val drawerFocusRequester = remember { FocusRequester() }
    val sidebarPaneTitle = stringResource(R.string.shell_pane_sidebar_title)

    LaunchedEffect(visible) {
        controller.syncTargetOpen(visible, reducedMotion)
        if (visible) {
            runCatching { drawerFocusRequester.requestFocus() }
        }
    }

    if (!isMounted) return

    val dragState = rememberDraggableState { delta -> controller.dragDismissBy(delta / sheetWidthPx) }
    val dismissModifier = Modifier.draggable(
        state = dragState,
        orientation = Orientation.Horizontal,
        enabled = visible,
        onDragStopped = { velocity ->
            val dismiss = controller.progress < 1f - SidebarModalDismissDragFraction || velocity < SidebarModalDismissVelocityPxPerSec
            if (controller.finishDismissDrag(dismiss, reducedMotion, velocity / sheetWidthPx)) onDismiss()
        },
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .onPreviewKeyEvent { event ->
                if (visible && event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                    onDismiss()
                    true
                } else {
                    false
                }
            },
    ) {
        Box(
            modifier = Modifier
                .testTag(HiShellTestTags.SidebarModalScrim)
                .fillMaxSize()
                .drawBehind {
                    val alpha = if (eInkMode) 0f else SidebarModalScrimAlpha * controller.progress
                    if (alpha > 0f) drawRect(cs.scrim.copy(alpha = alpha))
                }
                .then(dismissModifier)
                .then(
                    if (visible) {
                        Modifier.clickable(remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
                    } else {
                        Modifier
                    },
                ),
        )

        HiCappedFontScale {
            val themeState = HiTheme.state
            val darkTheme = themeState.darkTheme
            val drawerEdgeBorder = hiFloatingBorderColor(cs, themeState)
            val drawerModifier = Modifier
                .align(Alignment.CenterStart)
                .graphicsLayer { translationX = -(1f - controller.progress) * sheetWidthPx }
                .testTag(HiShellTestTags.SidebarModalDrawer)
                .width(SHELL_SIDEBAR_MODAL_WIDTH_DP.dp)
                .fillMaxHeight()
                .drawBehind {
                    drawLine(
                        color = drawerEdgeBorder,
                        start = androidx.compose.ui.geometry.Offset(size.width - 0.5.dp.toPx(), 0f),
                        end = androidx.compose.ui.geometry.Offset(size.width - 0.5.dp.toPx(), size.height),
                        strokeWidth = 0.75.dp.toPx(),
                    )
                }
                .focusRequester(drawerFocusRequester)
                .focusProperties { onExit = { cancelFocusChange() } }
                .focusGroup()
                .focusable()
                .then(dismissModifier)
                .semantics {
                    isTraversalGroup = true
                    paneTitle = sidebarPaneTitle
                }
            fun afterDismiss(action: (() -> Unit)?): (() -> Unit)? = action?.let {
                { onDismiss(); it() }
            }
            val modalPaletteOpener = afterDismiss(LocalSidebarPaletteOpener.current)
            val modalNetworkOpener = afterDismiss(LocalSidebarNetworkOpener.current)
            val drawerContent: @Composable () -> Unit = {
                CompositionLocalProvider(
                    LocalSidebarPaletteOpener provides modalPaletteOpener,
                    LocalSidebarNetworkOpener provides modalNetworkOpener,
                ) {
                    SidebarColumnBody(
                        state = state,
                        forums = rememberSidebarForums(state),
                        expanded = true,
                        commonGroupExpanded = commonGroupExpanded,
                        mineGroupExpanded = mineGroupExpanded,
                        listState = rememberLazyListState(),
                        onToggleSidebar = onDismiss,
                        onToggleMineGroup = onToggleMineGroup,
                        onCollapsedMineClick = {},
                        onSelectEntry = { entry ->
                            onDismiss()
                            onSelectEntry(entry)
                        },
                        onAccountClick = {
                            onDismiss()
                            onAccountClick()
                        },
                        onManageForumsClick = {
                            onDismiss()
                            onManageForumsClick()
                        },
                        translucentChrome = true,
                        modifier = Modifier.windowInsetsPadding(WindowInsets.hiHorizontalSafeInsets.only(WindowInsetsSides.Start)),
                    )
                }
            }
            if (glassState != null) {
                HiGlassSurface(
                    state = glassState,
                    style = HiGlassStyle.Sheet,
                    shape = SidebarModalShape,
                    floating = true,
                    modifier = drawerModifier,
                ) {
                    drawerContent()
                }
            } else {
                val eInkMode = HiTheme.state.eInkMode
                val drawerFallbackBg = when {
                    eInkMode -> HiEInkTokens.PaperWhite
                    darkTheme -> cs.surfaceContainerLow.copy(alpha = 0.92f)
                    else -> cs.surfaceContainerLowest.copy(alpha = 0.94f)
                }
                Surface(
                    modifier = drawerModifier,
                    shape = SidebarModalShape,
                    color = drawerFallbackBg,
                    border = if (eInkMode) BorderStroke(1.25.dp, HiEInkTokens.WireframeBorder) else null,
                    shadowElevation = if (eInkMode) 0.dp else 6.dp,
                ) {
                    drawerContent()
                }
            }
        }
    }
}

@Composable
private fun SidebarColumnBody(
    state: HiSidebarState,
    forums: List<ForumMetadata>,
    expanded: Boolean,
    commonGroupExpanded: MutableState<Boolean>,
    mineGroupExpanded: Boolean,
    listState: LazyListState,
    onToggleSidebar: () -> Unit,
    onToggleMineGroup: () -> Unit,
    onCollapsedMineClick: () -> Unit,
    onSelectEntry: (ShellSidebarEntry) -> Unit,
    onAccountClick: () -> Unit,
    onManageForumsClick: () -> Unit,
    modifier: Modifier = Modifier,
    translucentChrome: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val isScrolled by remember(listState) {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0 }
    }
    val bar = hiTopBarStyle()
    val topBarBg = if (translucentChrome) {
        val target = if (isScrolled) bar.background.copy(alpha = 0.45f) else Color.Transparent
        if (HiTheme.isReducedMotion) target else animateColorAsState(target, HiMotion.effectsDefault(), label = "SidebarTopBarBg").value
    } else bar.background
    val forumHaptics = rememberHiHaptics(HapticAction.SWITCH_FORUM)
    fun selectForum(target: ShellSidebarEntry) {
        if (target != state.selectedEntry) forumHaptics.tap()
        onSelectEntry(target)
    }
    val collapsedDisplays = remember(forums) { resolveCollapsedForumDisplays(forums) }

    Column(modifier = modifier.fillMaxSize()) {
        // 顶部固定区与中、右栏顶栏对齐，模态抽屉保留透底。
        Box(
            modifier = Modifier
                .testTag(HiShellTestTags.SidebarTopBar)
                .fillMaxWidth()
                .background(topBarBg)
                .then(if (!translucentChrome || isScrolled) Modifier.hiTopBarDivider(bar) else Modifier)
                .windowInsetsPadding(WindowInsets.hiTopSafeBar),
        ) {
            if (expanded) {
                SidebarExpandedTopBar(state.account, onAccountClick, onToggleSidebar)
            } else {
                SidebarCollapsedSlot(
                    tag = HiShellTestTags.SidebarToggleButton,
                    tooltip = stringResource(R.string.shell_sidebar_expand),
                    selected = false,
                    isTab = false,
                    onClick = onToggleSidebar,
                    slotHeight = SidebarFixedBarHeight,
                ) {
                    Icon(Icons.Rounded.Menu, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.size(22.dp))
                }
            }
        }

        if (expanded && (LocalSidebarPaletteOpener.current != null || LocalSidebarThemeToggle.current != null || LocalSidebarOrientationControl.current != null)) {
            SidebarThemeQuickRow()
        }

        val quickToggles = if (expanded) LocalSidebarQuickToggles.current else null
        val commonExpanded = !expanded || commonGroupExpanded.value
        val topItems = remember(expanded, commonExpanded, quickToggles != null) {
            sidebarTopItems(expanded, commonExpanded, quickToggles != null)
        }
        LazyColumn(
            state = listState,
            modifier = Modifier
                .testTag(HiShellTestTags.SidebarList)
                .weight(1f)
                .fillMaxWidth(),
        ) {
            items(topItems, key = { it.key }) { row ->
                when (row) {
                    SidebarTopItem.Quick -> quickToggles?.let { SidebarQuickTogglesSection(it) }
                    SidebarTopItem.Common -> {
                        val activeLabel = state.selectedEntry.commonItem()?.label
                        SidebarSectionHeader(
                            label = stringResource(R.string.shell_sidebar_common_title),
                            expanded = commonExpanded,
                            onToggle = { commonGroupExpanded.value = !commonGroupExpanded.value },
                            current = if (!commonExpanded && activeLabel != null) stringResource(activeLabel) else null,
                            unread = if (commonExpanded) 0 else state.totalUnreadCount,
                            modifier = Modifier.padding(horizontal = 12.dp),
                        )
                    }
                    SidebarTopItem.New -> {
                        SidebarNavigationRow(
                            label = stringResource(R.string.shell_sidebar_new_short),
                            description = stringResource(R.string.shell_sidebar_new_description),
                            selectedIcon = Icons.Rounded.Home,
                            unselectedIcon = Icons.Outlined.Home,
                            selected = state.selectedEntry == ShellSidebarEntry.TodayNew,
                            expanded = expanded,
                            unreadCount = 0,
                            tag = HiShellTestTags.sidebarEntry(ShellSidebarEntry.TodayNew),
                            onClick = { selectForum(ShellSidebarEntry.TodayNew) },
                        )
                    }
                    SidebarTopItem.Hot -> {
                        val selected = state.selectedEntry == ShellSidebarEntry.HotDay
                        SidebarNavigationRow(
                            label = stringResource(R.string.shell_sidebar_hot_day),
                            description = stringResource(R.string.shell_sidebar_hot_day_description),
                            selectedIcon = SidebarHotDayVectorIcon,
                            unselectedIcon = SidebarHotDayVectorIcon,
                            selected = selected,
                            expanded = expanded,
                            unreadCount = 0,
                            tag = HiShellTestTags.sidebarEntry(ShellSidebarEntry.HotDay),
                            onClick = { selectForum(ShellSidebarEntry.HotDay) },
                            iconColor = sidebarHotDayTint(selected),
                        )
                    }
                    SidebarTopItem.History -> {
                        SidebarNavigationRow(
                            label = stringResource(R.string.shell_sidebar_history_short),
                            description = stringResource(R.string.shell_sidebar_history),
                            selectedIcon = SidebarHistoryVectorIcon,
                            unselectedIcon = SidebarHistoryVectorIcon,
                            selected = state.selectedEntry == ShellSidebarEntry.History,
                            expanded = expanded,
                            unreadCount = 0,
                            tag = HiShellTestTags.sidebarEntry(ShellSidebarEntry.History),
                            onClick = { onSelectEntry(ShellSidebarEntry.History) },
                        )
                    }
                    SidebarTopItem.Messages -> {
                        SidebarNavigationRow(
                            label = stringResource(R.string.shell_nav_messages),
                            selectedIcon = Icons.Rounded.Notifications,
                            unselectedIcon = Icons.Outlined.Notifications,
                            selected = state.selectedEntry == ShellSidebarEntry.Notify || state.selectedEntry == ShellSidebarEntry.Sms,
                            expanded = expanded,
                            unreadCount = state.totalUnreadCount,
                            tag = HiShellTestTags.sidebarEntry(ShellSidebarEntry.Notify),
                            onClick = { onSelectEntry(resolveDefaultMessageEntry(state.unreadNotifyCount, state.unreadSmsCount)) },
                        )
                    }
                    SidebarTopItem.Mine -> {
                        SidebarMineGroupItem(
                            selectedEntry = state.selectedEntry,
                            expanded = expanded,
                            mineGroupExpanded = mineGroupExpanded,
                            onToggleMineGroup = onToggleMineGroup,
                            onCollapsedMineClick = onCollapsedMineClick,
                            onSelectEntry = onSelectEntry,
                        )
                    }
                    SidebarTopItem.Divider -> {
                        val themeState = HiTheme.state
                        Box(Modifier.fillMaxWidth().height(SidebarDividerSectionHeight), Alignment.Center) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = if (expanded) 12.dp else 10.dp),
                                thickness = hiListDividerThickness(themeState),
                                color = hiListDividerColor(cs, themeState),
                            )
                        }
                    }
                    SidebarTopItem.Forums -> SidebarForumsHeader(onManageForumsClick)
                }
            }

            if (expanded) {
                if (forums.isEmpty()) {
                    item(key = "forums_empty") { SidebarEmptyForumsGuide(onManageForumsClick) }
                } else {
                    items(items = forums, key = { "forum_${it.fid}" }) { forum ->
                        SidebarExpandedForumRow(
                            forum = forum,
                            selected = state.selectedEntry == ShellSidebarEntry.Forum(forum.fid),
                            onClick = { selectForum(ShellSidebarEntry.Forum(forum.fid)) },
                        )
                    }
                }
            } else {
                items(items = forums, key = { "forum_${it.fid}" }) { forum ->
                    SidebarCollapsedForumItem(
                        forum = forum,
                        display = collapsedDisplays.getValue(forum.fid),
                        selected = state.selectedEntry == ShellSidebarEntry.Forum(forum.fid),
                        onClick = { selectForum(ShellSidebarEntry.Forum(forum.fid)) },
                    )
                }
                item(key = "collapsed_manage_forums") {
                    SidebarCollapsedSlot(
                        tag = HiShellTestTags.SidebarManageForumsButton,
                        tooltip = stringResource(R.string.shell_sidebar_manage_forums),
                        selected = false,
                        isTab = false,
                        onClick = onManageForumsClick,
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.size(22.dp))
                    }
                }
            }
        }

        // 底部固定区（48dp，展开/收起态统一固定“设置”+ 清晰顶线）
        val footerThemeState = HiTheme.state
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)),
        ) {
            HorizontalDivider(thickness = hiListDividerThickness(footerThemeState), color = hiListDividerColor(cs, footerThemeState))
            Box(Modifier.fillMaxWidth().heightIn(min = SidebarBottomFixedBarHeight), contentAlignment = Alignment.Center) {
                SidebarNavigationRow(
                    label = stringResource(R.string.shell_sidebar_settings),
                    selectedIcon = Icons.Rounded.Settings,
                    unselectedIcon = Icons.Outlined.Settings,
                    selected = state.selectedEntry == ShellSidebarEntry.Settings,
                    expanded = expanded,
                    unreadCount = 0,
                    tag = HiShellTestTags.sidebarEntry(ShellSidebarEntry.Settings),
                    onClick = { onSelectEntry(ShellSidebarEntry.Settings) },
                )
            }
        }
    }
}

@Composable
private fun SidebarExpandedTopBar(
    account: HiSidebarAccount,
    onAccountClick: () -> Unit,
    onCollapseClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val accountInteraction = remember { MutableInteractionSource() }
    val collapseInteraction = remember { MutableInteractionSource() }
    val username = account.username?.trim()?.takeIf { it.isNotEmpty() }
    val displayName = username ?: stringResource(R.string.shell_sidebar_login)
    val initial = username?.take(1)?.uppercase()
    val initialFontSize = with(density) { (SidebarAccountAvatarSize * SidebarAccountAvatarFontRatio).toSp() }
    val initialStyle = MaterialTheme.typography.labelMedium.copy(fontSize = initialFontSize, lineHeight = initialFontSize)
    val accountActionLabel = stringResource(R.string.shell_sidebar_account)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = SidebarFixedBarHeight)
            .padding(start = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .height(SidebarFixedBarHeight)
                .hiPressScale(accountInteraction)
                .testTag(HiShellTestTags.SidebarAccountRow)
                .clip(HiShapeTokens.Full)
                .clickable(
                    interactionSource = accountInteraction,
                    indication = LocalIndication.current,
                    role = Role.Button,
                    onClickLabel = accountActionLabel,
                    onClick = onAccountClick,
                )
                .padding(start = 9.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Box(
                Modifier
                    .size(SidebarAccountAvatarSize)
                    .clip(HiShapeTokens.Full)
                    .background(if (username != null) cs.primaryContainer else cs.surfaceContainerHigh)
                    .clearAndSetSemantics {},
                contentAlignment = Alignment.Center,
            ) {
                if (!initial.isNullOrEmpty()) {
                    Text(initial, style = initialStyle, color = cs.onPrimaryContainer, maxLines = 1, softWrap = false)
                } else {
                    Icon(Icons.Rounded.Person, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.size(14.dp))
                }
                AccountAvatarImage(if (username != null) account.avatarUrl else null, SidebarAccountAvatarSize)
            }
            Text(
                text = displayName,
                style = MaterialTheme.typography.titleMedium,
                color = cs.onSurface,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).offset(y = 1.dp),
            )
        }
        Box(
            modifier = Modifier
                .size(SidebarSlotSize)
                .hiPressScale(collapseInteraction)
                .testTag(HiShellTestTags.SidebarToggleButton)
                .clip(HiShapeTokens.Full)
                .clickable(collapseInteraction, LocalIndication.current, role = Role.Button, onClick = onCollapseClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = SidebarCollapseVectorIcon,
                contentDescription = stringResource(R.string.shell_sidebar_collapse),
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun SidebarThemeQuickRow() {
    val cs = MaterialTheme.colorScheme
    val haptics = rememberHiHaptics()
    val paletteOpener = LocalSidebarPaletteOpener.current
    val themeToggle = LocalSidebarThemeToggle.current
    val orientationControl = LocalSidebarOrientationControl.current
    val quickToggles = LocalSidebarQuickToggles.current
    val isDarkTheme = HiTheme.state.darkTheme
    val eInkMode = HiTheme.state.eInkMode
    val isPhysicalLandscape = LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val isLandscapeContext = orientationControl?.first == ScreenOrientationMode.LANDSCAPE || isPhysicalLandscape

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
                .padding(start = 10.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (paletteOpener != null) {
                val paletteInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .hiPressScale(paletteInteraction)
                        .clip(HiShapeTokens.Full)
                        .clickable(paletteInteraction, LocalIndication.current, role = Role.Button) {
                            haptics.tap()
                            paletteOpener()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = SidebarPaletteVectorIcon,
                        contentDescription = stringResource(R.string.shell_sidebar_theme_palette),
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            if (themeToggle != null && !eInkMode) {
                val themeInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .hiPressScale(themeInteraction)
                        .clip(HiShapeTokens.Full)
                        .clickable(themeInteraction, LocalIndication.current, role = Role.Button) {
                            haptics.tap()
                            themeToggle()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (isDarkTheme) SidebarSunVectorIcon else SidebarMoonVectorIcon,
                        contentDescription = stringResource(
                            if (isDarkTheme) R.string.shell_sidebar_switch_to_light else R.string.shell_sidebar_switch_to_dark,
                        ),
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            if (orientationControl != null && !isLandscapeContext) {
                SidebarOrientationChip(
                    mode = orientationControl.first,
                    onCycle = orientationControl.second,
                    eInkMode = eInkMode,
                    haptics = haptics,
                )
            }
            Spacer(Modifier.weight(1f))
        }

        if (isLandscapeContext && (orientationControl != null || quickToggles != null)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (orientationControl != null) {
                    SidebarOrientationChip(
                        mode = orientationControl.first,
                        onCycle = orientationControl.second,
                        eInkMode = eInkMode,
                        haptics = haptics,
                        modifier = Modifier.weight(1f),
                        showPrefix = quickToggles?.showLandscapeToggle != true,
                    )
                }
                if (quickToggles?.showLandscapeToggle == true) {
                    val threePaneInteraction = remember { MutableInteractionSource() }
                    val threePaneActive = quickToggles.landscapeCompactThreePane
                    val threePaneLabel = stringResource(R.string.shell_sidebar_toggle_landscape_three_pane)
                    Row(
                        modifier = Modifier
                            .weight(1.4f)
                            .height(36.dp)
                            .hiPressScale(threePaneInteraction)
                            .clip(HiShapeTokens.Small)
                            .background(
                                when {
                                    eInkMode -> HiEInkTokens.PaperWhite
                                    threePaneActive -> cs.primaryContainer.copy(alpha = 0.78f)
                                    else -> cs.surfaceContainerHighest.copy(alpha = 0.55f)
                                },
                            )
                            .then(
                                if (eInkMode) {
                                    Modifier.border(
                                        width = if (threePaneActive) 1.25.dp else 0.75.dp,
                                        color = if (threePaneActive) HiEInkTokens.InkBlack else HiEInkTokens.SubtleDivider,
                                        shape = HiShapeTokens.Small,
                                    )
                                } else Modifier,
                            )
                            .toggleable(
                                value = threePaneActive,
                                interactionSource = threePaneInteraction,
                                indication = LocalIndication.current,
                                role = Role.Switch,
                            ) {
                                haptics.tap()
                                quickToggles.onToggleLandscapeThreePane()
                            }
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                    ) {
                        Icon(
                            imageVector = HiTopBarIcons.ThreePane,
                            contentDescription = null,
                            tint = if (threePaneActive) cs.primary else cs.onSurfaceVariant,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = threePaneLabel,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = if (threePaneActive) FontWeight.SemiBold else FontWeight.Normal,
                            ),
                            color = if (threePaneActive) cs.primary else cs.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SidebarOrientationChip(
    mode: ScreenOrientationMode,
    onCycle: () -> Unit,
    eInkMode: Boolean,
    haptics: net.jejer.hipda.ui.designsystem.feedback.HiHaptics,
    modifier: Modifier = Modifier,
    showPrefix: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val orientInteraction = remember { MutableInteractionSource() }
    val modeShortLabel = stringResource(
        when (mode) {
            ScreenOrientationMode.AUTO -> R.string.shell_sidebar_orientation_auto
            ScreenOrientationMode.PORTRAIT -> R.string.shell_sidebar_orientation_portrait
            ScreenOrientationMode.LANDSCAPE -> R.string.shell_sidebar_orientation_landscape
        },
    )
    val modeChipLabel = if (showPrefix) stringResource(R.string.shell_sidebar_orientation_chip, modeShortLabel) else modeShortLabel
    val cd = stringResource(R.string.shell_sidebar_orientation_cd, modeShortLabel)
    val activeLock = mode != ScreenOrientationMode.AUTO
    Row(
        modifier = modifier
            .height(36.dp)
            .hiPressScale(orientInteraction)
            .clip(HiShapeTokens.Small)
            .background(
                when {
                    eInkMode -> HiEInkTokens.PaperWhite
                    activeLock -> cs.primaryContainer.copy(alpha = 0.65f)
                    else -> cs.surfaceContainerHighest.copy(alpha = 0.55f)
                },
            )
            .then(
                if (eInkMode) {
                    Modifier.border(
                        width = if (activeLock) 1.25.dp else 0.75.dp,
                        color = if (activeLock) HiEInkTokens.InkBlack else HiEInkTokens.SubtleDivider,
                        shape = HiShapeTokens.Small,
                    )
                } else Modifier,
            )
            .clickable(orientInteraction, LocalIndication.current, role = Role.Button) {
                haptics.tap()
                onCycle()
            }
            .semantics { contentDescription = cd }
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
    ) {
        Icon(
            imageVector = SidebarOrientationVectorIcon,
            contentDescription = null,
            tint = if (activeLock) cs.primary else cs.onSurfaceVariant,
            modifier = Modifier
                .size(14.dp)
                .graphicsLayer {
                    rotationZ = if (mode == ScreenOrientationMode.LANDSCAPE) 90f else 0f
                },
        )
        Text(
            text = modeChipLabel,
            style = MaterialTheme.typography.labelSmall,
            color = if (activeLock) cs.primary else cs.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun sidebarGroupStatus(expanded: Boolean) =
    stringResource(if (expanded) R.string.shell_sidebar_group_expanded else R.string.shell_sidebar_group_collapsed)

@Composable
private fun SidebarGroupChevron(expanded: Boolean, tint: Color, size: Dp) {
    val target = if (expanded) 180f else 0f
    val rotation = if (HiTheme.state.eInkMode || HiTheme.isReducedMotion) target else {
        animateFloatAsState(target, HiMotion.spatialFast(), label = "SidebarSectionChevron").value
    }
    Icon(
        Icons.Rounded.KeyboardArrowDown,
        contentDescription = null,
        tint = tint,
        modifier = Modifier.size(size).graphicsLayer { rotationZ = rotation },
    )
}

@Composable
private fun SidebarSectionHeader(
    label: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    current: String? = null,
    unread: Int = 0,
) {
    val cs = MaterialTheme.colorScheme
    val ink = HiTheme.state.eInkMode
    val status = sidebarGroupStatus(expanded)
    val unreadDescription = if (unread > 0) stringResource(R.string.shell_sidebar_unread_cd, label, unread) else null
    val active = current != null
    val color = when {
        ink -> HiEInkTokens.InkBlack
        active -> cs.onSecondaryContainer
        else -> cs.onSurfaceVariant
    }
    val shape = HiShapeTokens.Small
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 30.dp)
            .clip(shape)
            .then(when {
                active && ink -> Modifier.border(1.25.dp, HiEInkTokens.InkBlack, shape)
                active -> Modifier.background(cs.secondaryContainer)
                else -> Modifier
            })
            .semantics(mergeDescendants = true) {
                stateDescription = status
                if (active) selected = true
                if (unreadDescription != null) contentDescription = unreadDescription
            }
            .clickable(role = Role.Button, onClick = onToggle)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val style = MaterialTheme.typography.labelMedium
        Text(label, style = style, color = color, maxLines = 1)
        if (current != null) {
            BoxWithConstraints(Modifier.weight(1f)) {
                val textWidth = with(LocalDensity.current) { (style.fontSize.value * current.length).sp.toDp() }
                if (maxWidth >= textWidth + 12.dp) {
                    Text(current, Modifier.padding(start = 8.dp), style = style, color = color, maxLines = 1)
                }
            }
        } else {
            Spacer(Modifier.weight(1f))
        }
        if (unread > 0) {
            SidebarUnreadBadge(unread, compact = false, modifier = Modifier.padding(end = 4.dp).clearAndSetSemantics {})
        }
        SidebarGroupChevron(expanded, color, 16.dp)
    }
}

@Composable
private fun SidebarQuickTogglesSection(state: SidebarQuickTogglesState) {
    val expanded = state.expanded
    val cs = MaterialTheme.colorScheme
    val reducedMotion = HiTheme.isReducedMotion
    val hapticChipText = stringResource(
        when (state.hapticFeedbackLevel) {
            HapticFeedbackLevel.OFF -> R.string.shell_sidebar_haptics_off
            HapticFeedbackLevel.LIGHT -> R.string.shell_sidebar_haptics_light
            HapticFeedbackLevel.STANDARD -> R.string.shell_sidebar_haptics_standard
        },
    )
    var showSwitchToTabsDialog by remember(state.forumSwitchStyle) { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp),
    ) {
        SidebarSectionHeader(
            label = stringResource(R.string.shell_sidebar_quick_toggles_title),
            expanded = expanded,
            onToggle = { state.onExpandedChange(!expanded) },
        )
        AnimatedVisibility(
            visible = expanded,
            enter = if (reducedMotion) EnterTransition.None else hiExpandVertically(HiMotion.spatialFast(), expandFrom = Alignment.Top) +
                hiFadeIn(HiMotion.effectsFast()),
            exit = if (reducedMotion) ExitTransition.None else hiShrinkVertically(HiMotion.exit(HiMotion.spatialFast()), shrinkTowards = Alignment.Top) +
                hiFadeOut(HiMotion.exit(HiMotion.effectsFast())),
            label = "SidebarQuickTogglesGrid",
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SidebarQuickToggleChip(
                        label = stringResource(R.string.shell_sidebar_toggle_floating_refresh),
                        checked = state.floatingRefreshEnabled,
                        onClick = state.onToggleFloatingRefresh,
                        modifier = Modifier.weight(1f),
                    )
                    SidebarQuickToggleChip(
                        label = stringResource(R.string.shell_sidebar_toggle_floating_paging),
                        checked = state.floatingPagingEnabled,
                        onClick = state.onToggleFloatingPaging,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SidebarQuickToggleChip(
                        label = stringResource(R.string.shell_sidebar_toggle_volume_paging),
                        checked = state.volumeKeyPagingEnabled,
                        onClick = state.onToggleVolumeKeyPaging,
                        modifier = Modifier.weight(1f),
                    )
                    val eInkMode = HiTheme.state.eInkMode
                    val eInkTitle = stringResource(R.string.settings_eink_mode_title)
                    SidebarQuickToggleChip(
                        label = stringResource(R.string.shell_sidebar_toggle_eink),
                        checked = eInkMode,
                        onClick = { state.onEInkModeChange(!eInkMode) },
                        modifier = Modifier.weight(1f).semantics { contentDescription = eInkTitle },
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SidebarQuickToggleChip(
                        label = hapticChipText,
                        checked = state.hapticFeedbackLevel != HapticFeedbackLevel.OFF,
                        onClick = state.onCycleHapticFeedback,
                        cycleButton = true,
                        modifier = Modifier.weight(1f),
                    )
                    val isSidebarMode = state.forumSwitchStyle == ForumSwitchStyle.SIDEBAR
                    SidebarQuickToggleChip(
                        label = stringResource(
                            if (isSidebarMode) R.string.shell_sidebar_toggle_nav_sidebar
                            else R.string.shell_sidebar_toggle_nav_tabs,
                        ),
                        checked = isSidebarMode,
                        onClick = {
                            if (isSidebarMode) {
                                showSwitchToTabsDialog = true
                            } else {
                                state.onForumSwitchStyleChange(ForumSwitchStyle.SIDEBAR)
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }

    if (showSwitchToTabsDialog) {
        val haptics = rememberHiHaptics()
        AlertDialog(
            onDismissRequest = { showSwitchToTabsDialog = false },
            title = { Text(stringResource(R.string.shell_switch_to_tabs_dialog_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.shell_switch_to_tabs_dialog_message))
                    Spacer(Modifier.height(16.dp))
                    Text(stringResource(R.string.shell_switch_to_tabs_dialog_return, stringResource(R.string.settings_forum_switch_sidebar)))
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(
                            R.string.shell_switch_to_tabs_dialog_path,
                            stringResource(R.string.shell_nav_mine),
                            stringResource(R.string.shell_sidebar_settings),
                            stringResource(R.string.settings_group_page_layout),
                            stringResource(R.string.settings_forum_switch_title),
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        color = cs.onSurface,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showSwitchToTabsDialog = false }) {
                    Text(stringResource(R.string.settings_action_cancel), color = cs.onSurfaceVariant)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showSwitchToTabsDialog = false
                        haptics.tap()
                        state.onForumSwitchStyleChange(ForumSwitchStyle.TABS)
                    },
                ) {
                    Text(stringResource(R.string.shell_switch_to_tabs_dialog_confirm))
                }
            },
        )
    }
}

@Composable
private fun SidebarQuickToggleChip(
    label: String,
    checked: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    cycleButton: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val haptics = rememberHiHaptics()
    val eInkMode = HiTheme.state.eInkMode
    val interaction = remember { MutableInteractionSource() }
    val bgColor = when {
        eInkMode -> HiEInkTokens.PaperWhite
        checked -> cs.primaryContainer.copy(alpha = 0.78f)
        else -> cs.surfaceContainerHighest.copy(alpha = 0.50f)
    }
    val fgColor = when {
        eInkMode -> if (checked) HiEInkTokens.InkBlack else HiEInkTokens.InkSecondary
        checked -> cs.onPrimaryContainer
        else -> cs.onSurfaceVariant
    }
    val border = when {
        eInkMode -> BorderStroke(if (checked) 1.25.dp else 0.75.dp, if (checked) HiEInkTokens.InkBlack else HiEInkTokens.SubtleDivider)
        checked -> BorderStroke(0.75.dp, cs.primary.copy(alpha = 0.32f))
        else -> BorderStroke(0.5.dp, cs.outlineVariant.copy(alpha = 0.45f))
    }
    val action = if (cycleButton) {
        Modifier.clickable(interaction, LocalIndication.current, role = Role.Button, onClick = onClick)
    } else {
        Modifier.toggleable(
            value = checked,
            interactionSource = interaction,
            indication = LocalIndication.current,
            role = Role.Switch,
        ) {
            haptics.tap()
            onClick()
        }
    }
    Surface(
        shape = HiShapeTokens.Small,
        color = bgColor,
        contentColor = fgColor,
        border = border,
        modifier = modifier
            .height(34.dp)
            .hiPressScale(interaction)
            .clip(HiShapeTokens.Small)
            .then(action),
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally),
        ) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(HiShapeTokens.Full)
                    .background(if (checked) cs.primary else fgColor.copy(alpha = 0.30f)),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal,
                ),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun sidebarIconTint(selected: Boolean): Color {
    val colors = MaterialTheme.colorScheme
    return if (selected) colors.identityAccentOn(colors.secondaryContainer, icon = true) else colors.onSurfaceVariant
}

@Composable
internal fun sidebarHotDayTint(selected: Boolean): Color {
    val colors = MaterialTheme.colorScheme
    val foreground = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant
    if (HiTheme.state.eInkMode) return HiEInkTokens.InkBlack
    val gray = foreground.red * 0.2126f + foreground.green * 0.7152f + foreground.blue * 0.0722f
    return Color(gray, gray, gray)
}

@Composable
private fun SidebarNavigationRow(
    label: String,
    selectedIcon: ImageVector,
    unselectedIcon: ImageVector,
    selected: Boolean,
    expanded: Boolean,
    unreadCount: Int,
    tag: String,
    onClick: () -> Unit,
    indented: Boolean = false,
    description: String = label,
    iconColor: Color = sidebarIconTint(selected),
) {
    val cs = MaterialTheme.colorScheme
    val accessibleDesc = if (unreadCount > 0) stringResource(R.string.shell_sidebar_unread_cd, label, unreadCount) else description
    val textColor = if (selected) cs.identityAccentOn(cs.secondaryContainer) else cs.onSurface

    if (expanded) {
        SidebarExpandedPillRow(
            tag = tag,
            selected = selected,
            isTab = true,
            startPadding = if (indented) 24.dp else 12.dp,
            semanticsExtra = { if (accessibleDesc != label) contentDescription = accessibleDesc },
            onClick = onClick,
        ) {
            Icon(if (selected) selectedIcon else unselectedIcon, null, tint = iconColor, modifier = Modifier.size(SidebarNavigationIconSize).accentBacking(selected, cs.secondaryContainer))
            Text(
                text = label,
                style = if (indented) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.titleMedium,
                color = textColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (unreadCount > 0) {
                SidebarUnreadBadge(unreadCount, compact = false, modifier = Modifier.clearAndSetSemantics {})
            }
        }
    } else {
        SidebarCollapsedSlot(tag = tag, tooltip = accessibleDesc, selected = selected, isTab = true, onClick = onClick) {
            Icon(if (selected) selectedIcon else unselectedIcon, null, tint = iconColor, modifier = Modifier.size(SidebarNavigationIconSize).accentBacking(selected, cs.secondaryContainer))
            if (unreadCount > 0) {
                SidebarUnreadBadge(
                    count = unreadCount,
                    compact = true,
                    modifier = Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 2.dp).clearAndSetSemantics {},
                )
            }
        }
    }
}

@Composable
private fun SidebarMineGroupItem(
    selectedEntry: ShellSidebarEntry,
    expanded: Boolean,
    mineGroupExpanded: Boolean,
    onToggleMineGroup: () -> Unit,
    onCollapsedMineClick: () -> Unit,
    onSelectEntry: (ShellSidebarEntry) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val mineLabel = stringResource(R.string.shell_sidebar_mine)
    val childSelected = selectedEntry.commonItem() == SidebarTopItem.Mine

    if (!expanded) {
        SidebarCollapsedSlot(
            tag = HiShellTestTags.SidebarMineGroup,
            tooltip = mineLabel,
            selected = childSelected,
            isTab = true,
            onClick = onCollapsedMineClick,
        ) {
            Icon(
                imageVector = if (childSelected) Icons.Rounded.Person else Icons.Outlined.Person,
                contentDescription = null,
                tint = sidebarIconTint(childSelected),
                modifier = Modifier.size(22.dp).accentBacking(childSelected, cs.secondaryContainer),
            )
        }
        return
    }

    val headerSelected = childSelected && !mineGroupExpanded
    val reducedMotion = HiTheme.isReducedMotion
    val toggleStateDesc = sidebarGroupStatus(mineGroupExpanded)

    Column(modifier = Modifier.fillMaxWidth()) {
        SidebarExpandedPillRow(
            tag = HiShellTestTags.SidebarMineGroup,
            selected = headerSelected,
            isTab = false,
            semanticsExtra = { stateDescription = toggleStateDesc },
            onClick = onToggleMineGroup,
        ) {
            Icon(
                imageVector = if (headerSelected) Icons.Rounded.Person else Icons.Outlined.Person,
                contentDescription = null,
                tint = sidebarIconTint(headerSelected),
                modifier = Modifier.size(22.dp).accentBacking(headerSelected, cs.secondaryContainer),
            )
            Text(
                text = mineLabel,
                style = MaterialTheme.typography.titleMedium,
                color = if (headerSelected) cs.identityAccentOn(cs.secondaryContainer) else cs.onSurface,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            SidebarGroupChevron(mineGroupExpanded, sidebarIconTint(headerSelected), 18.dp)
        }

        AnimatedVisibility(
            visible = mineGroupExpanded,
            enter = if (reducedMotion) EnterTransition.None else hiExpandVertically(HiMotion.spatialDefault(), expandFrom = Alignment.Top) +
                hiFadeIn(HiMotion.effectsDefault()),
            exit = if (reducedMotion) ExitTransition.None else hiShrinkVertically(HiMotion.exit(HiMotion.spatialDefault()), shrinkTowards = Alignment.Top) +
                hiFadeOut(HiMotion.exit(HiMotion.effectsDefault())),
            label = "SidebarMineGroupChildren",
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                val children = listOf(
                    Triple(ShellSidebarEntry.FavoritesAndAttention, R.string.shell_sidebar_favorites_and_attention, Icons.Rounded.Favorite to Icons.Outlined.FavoriteBorder),
                    Triple(ShellSidebarEntry.MyThreads, R.string.shell_sidebar_my_threads, Icons.AutoMirrored.Rounded.List to Icons.AutoMirrored.Rounded.List),
                    Triple(ShellSidebarEntry.MyReplies, R.string.shell_sidebar_my_replies, Icons.AutoMirrored.Rounded.Send to Icons.AutoMirrored.Rounded.Send),
                )
                children.forEach { (entry, labelRes, icons) ->
                    SidebarNavigationRow(
                        label = stringResource(labelRes),
                        selectedIcon = icons.first,
                        unselectedIcon = icons.second,
                        selected = selectedEntry == entry,
                        expanded = true,
                        unreadCount = 0,
                        tag = HiShellTestTags.sidebarEntry(entry),
                        onClick = { onSelectEntry(entry) },
                        indented = true,
                    )
                }
            }
        }
    }
}

@Composable
private fun SidebarForumsHeader(onManageForumsClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = SidebarSlotSize)
            .padding(start = 20.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = stringResource(R.string.shell_sidebar_forums_title),
            style = MaterialTheme.typography.labelLarge,
            color = cs.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        LocalSidebarNetworkOpener.current?.let { open ->
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                ForumResponseIndicator(onClick = open)
            }
        }
        Box(
            modifier = Modifier
                .size(SidebarSlotSize)
                .hiPressScale(interaction)
                .testTag(HiShellTestTags.SidebarManageForumsButton)
                .clip(HiShapeTokens.Full)
                .clickable(interaction, LocalIndication.current, role = Role.Button, onClick = onManageForumsClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = stringResource(R.string.shell_sidebar_manage_forums),
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun SidebarEmptyForumsGuide(onManageForumsClick: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = stringResource(R.string.shell_sidebar_empty_forums),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = onManageForumsClick, shape = HiShapeTokens.Small) {
            Text(text = stringResource(R.string.shell_sidebar_manage_forums))
        }
    }
}

@Composable
private fun SidebarExpandedForumRow(
    forum: ForumMetadata,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val iconColor = sidebarIconTint(selected)
    SidebarExpandedPillRow(
        tag = HiShellTestTags.sidebarEntry(ShellSidebarEntry.Forum(forum.fid)),
        selected = selected,
        isTab = true,
        onClick = onClick,
    ) {
        val icon = forum.icon
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = iconColor, modifier = Modifier.size(22.dp).accentBacking(selected, cs.secondaryContainer))
        } else {
            SidebarForumBadge(forum.badgeMonogram, selected, 22.dp)
        }
        Text(
            text = forum.fullName,
            style = MaterialTheme.typography.titleMedium,
            color = if (selected) cs.identityAccentOn(cs.secondaryContainer) else cs.onSurface,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun SidebarCollapsedForumItem(
    forum: ForumMetadata,
    display: CollapsedForumDisplay,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val contentTint = sidebarIconTint(selected)
    SidebarCollapsedSlot(
        tag = HiShellTestTags.sidebarEntry(ShellSidebarEntry.Forum(forum.fid)),
        tooltip = forum.fullName,
        selected = selected,
        isTab = true,
        onClick = onClick,
    ) {
        when (display) {
            is CollapsedForumDisplay.IconOnly -> Icon(
                imageVector = display.icon,
                contentDescription = null,
                tint = contentTint,
                modifier = Modifier.size(22.dp).accentBacking(selected, MaterialTheme.colorScheme.secondaryContainer),
            )

            is CollapsedForumDisplay.MonogramBadge -> SidebarForumBadge(display.badgeText, selected, 28.dp)
        }
    }
}

@Composable
private fun SidebarForumBadge(text: String, selected: Boolean, size: Dp) {
    val cs = MaterialTheme.colorScheme
    Box(
        modifier = Modifier.size(size).clip(HiShapeTokens.Small)
            .background(if (selected) cs.hiAccent() else cs.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            lineHeight = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) cs.hiAccent().contrastingContent() else cs.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

@Composable
private fun SidebarExpandedPillRow(
    tag: String,
    selected: Boolean,
    isTab: Boolean,
    onClick: () -> Unit,
    startPadding: Dp = 12.dp,
    semanticsExtra: (androidx.compose.ui.semantics.SemanticsPropertyReceiver.() -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val clickModifier = if (isTab) {
        Modifier.selectable(
            selected = selected,
            interactionSource = interaction,
            indication = LocalIndication.current,
            role = Role.Tab,
            onClick = onClick,
        )
    } else {
        Modifier.clickable(
            interactionSource = interaction,
            indication = LocalIndication.current,
            role = Role.Button,
            onClick = onClick,
        )
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = SidebarSlotSize)
            .padding(horizontal = 8.dp, vertical = 2.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        val eInkMode = HiTheme.state.eInkMode
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = SidebarPillSize)
                .hiPressScale(interaction)
                .testTag(tag)
                .clip(HiShapeTokens.Medium)
                .background(if (selected && !eInkMode) cs.secondaryContainer else Color.Transparent)
                .then(
                    if (selected && eInkMode) Modifier.border(1.25.dp, HiEInkTokens.InkBlack, HiShapeTokens.Medium)
                    else Modifier,
                )
                .then(
                    if (semanticsExtra != null) Modifier.semantics(mergeDescendants = true, semanticsExtra) else Modifier,
                )
                .then(clickModifier)
                .padding(start = startPadding, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SidebarCollapsedSlot(
    tag: String,
    tooltip: String,
    selected: Boolean,
    isTab: Boolean,
    onClick: () -> Unit,
    slotHeight: Dp = SidebarSlotSize,
    content: @Composable BoxScope.() -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val clickModifier = if (isTab) {
        Modifier.selectable(
            selected = selected,
            interactionSource = interaction,
            indication = null,
            role = Role.Tab,
            onClick = onClick,
        )
    } else {
        Modifier.clickable(
            interactionSource = interaction,
            indication = null,
            role = Role.Button,
            onClick = onClick,
        )
    }
    Box(
        modifier = Modifier.fillMaxWidth().heightIn(min = slotHeight),
        contentAlignment = Alignment.Center,
    ) {
        TooltipBox(
            positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.End),
            tooltip = { PlainTooltip { Text(tooltip) } },
            state = rememberTooltipState(),
        ) {
            Box(
                modifier = Modifier
                    .size(SidebarSlotSize)
                    .hiPressScale(interaction)
                    .testTag(tag)
                    .semantics(mergeDescendants = true) { contentDescription = tooltip }
                    .then(clickModifier),
                contentAlignment = Alignment.Center,
            ) {
                val eInkMode = HiTheme.state.eInkMode
                Box(
                    modifier = Modifier
                        .size(SidebarPillSize)
                        .clip(HiShapeTokens.Medium)
                        .indication(interaction, LocalIndication.current)
                        .background(if (selected && !eInkMode) cs.secondaryContainer else Color.Transparent)
                        .then(
                            if (selected && eInkMode) Modifier.border(1.25.dp, HiEInkTokens.InkBlack, HiShapeTokens.Medium)
                            else Modifier,
                        ),
                    contentAlignment = Alignment.Center,
                    content = content,
                )
            }
        }
    }
}

/** 浏览历史时钟矢量图标（对齐 Material Icons History 24×24；模块仅依赖 material-icons-core）。 */
internal val SidebarHistoryVectorIcon: ImageVector by lazy {
    ImageVector.Builder("HiSidebar.History", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(13f, 3f); curveTo(8.03f, 3f, 4f, 7.03f, 4f, 12f); horizontalLineTo(1f)
            lineTo(4.89f, 15.89f); lineTo(4.96f, 16.03f); lineTo(9f, 12f); horizontalLineTo(6f)
            curveTo(6f, 8.13f, 9.13f, 5f, 13f, 5f); reflectiveCurveTo(20f, 8.13f, 20f, 12f)
            reflectiveCurveTo(16.87f, 19f, 13f, 19f); curveTo(11.07f, 19f, 9.32f, 18.21f, 8.06f, 16.94f)
            lineTo(6.64f, 18.36f); curveTo(8.27f, 19.99f, 10.51f, 21f, 13f, 21f)
            curveTo(17.97f, 21f, 22f, 16.97f, 22f, 12f); reflectiveCurveTo(17.97f, 3f, 13f, 3f); close()
            moveTo(12f, 8f); verticalLineTo(13f); lineTo(16.28f, 15.54f); lineTo(17f, 14.33f)
            lineTo(13.5f, 12.25f); verticalLineTo(8f); horizontalLineTo(12f); close()
        }
    }.build()
}

internal val SidebarHotDayVectorIcon: ImageVector by lazy {
    ImageVector.Builder("HiSidebar.HotDay", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.Black), pathFillType = androidx.compose.ui.graphics.PathFillType.EvenOdd) {
            moveTo(10f, 1.5f)
            curveTo(11f, 7f, 4f, 8.5f, 4f, 14f)
            curveTo(4f, 18.5f, 7.5f, 22f, 12f, 22f)
            curveTo(16.5f, 22f, 20f, 18.5f, 20f, 14f)
            curveTo(20f, 11.5f, 18.8f, 9f, 17f, 7f)
            curveTo(17f, 9f, 16.2f, 10f, 15.4f, 10.6f)
            curveTo(15.8f, 6.6f, 13.4f, 3.5f, 10f, 1.5f)
            close()
            moveTo(12.3f, 11.2f)
            curveTo(11.8f, 13.3f, 8.7f, 14.4f, 8.7f, 16.9f)
            curveTo(8.7f, 21f, 15.3f, 21f, 15.3f, 16.9f)
            curveTo(15.3f, 14.8f, 14f, 12.7f, 12.3f, 11.2f)
            close()
        }
    }.build()
}

@Composable
internal fun SidebarUnreadBadge(
    count: Int,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    HiCountBadge(count = count, modifier = modifier, compact = compact)
}
