package net.jejer.hipda.feature.forum

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.SemanticsModifierNode
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import net.jejer.hipda.R
import net.jejer.hipda.data.search.NewPostHours
import net.jejer.hipda.data.threadlist.HotPeriod
import net.jejer.hipda.feature.common.ForumListSource
import net.jejer.hipda.feature.common.HiTopBarIcons
import net.jejer.hipda.feature.common.RootSidebarMenuButton
import net.jejer.hipda.feature.common.effectiveAutoHideTopBarOnScroll
import net.jejer.hipda.feature.common.rememberRefreshSpinAngleState
import net.jejer.hipda.ui.designsystem.HiCappedFontScale
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.feedback.hiPressScale
import net.jejer.hipda.ui.designsystem.feedback.rememberHiHaptics
import net.jejer.hipda.ui.designsystem.glass.HiGlassState
import net.jejer.hipda.ui.designsystem.glass.HiGlassStyle
import net.jejer.hipda.ui.designsystem.glass.HiGlassSurface
import net.jejer.hipda.ui.designsystem.hiTopSafeBar
import net.jejer.hipda.ui.designsystem.motion.HiMotion
import net.jejer.hipda.ui.designsystem.motion.rememberHiMotionCoroutineScope
import net.jejer.hipda.ui.designsystem.topbar.hiTopBarStyle
import net.jejer.hipda.ui.designsystem.topbar.hiTopBarTapToScrollTop

internal val FORUM_TOP_BAR_TITLE_ROW_HEIGHT: Dp = 48.dp
private val FORUM_TOP_BAR_ACTION_SIZE: Dp = 48.dp
private val FORUM_TOP_BAR_MIN_TITLE_WIDTH: Dp = 48.dp
private const val TopBarSnapEpsilonPx: Float = 0.5f

@Immutable
internal data class BuyAndSellCategoryOption(val typeId: String, val labelRes: Int)

internal val BUY_AND_SELL_CATEGORIES: List<BuyAndSellCategoryOption> = listOf(
    BuyAndSellCategoryOption("", R.string.forum_bs_type_all),
    BuyAndSellCategoryOption("1", R.string.forum_bs_type_phone),
    BuyAndSellCategoryOption("2", R.string.forum_bs_type_pda),
    BuyAndSellCategoryOption("3", R.string.forum_bs_type_laptop),
    BuyAndSellCategoryOption("4", R.string.forum_bs_type_wireless),
    BuyAndSellCategoryOption("5", R.string.forum_bs_type_camera),
    BuyAndSellCategoryOption("6", R.string.forum_bs_type_mp3),
    BuyAndSellCategoryOption("7", R.string.forum_bs_type_accessories),
    BuyAndSellCategoryOption("8", R.string.forum_bs_type_other),
)

/** 论坛顶栏上行折叠与吸顶标签行联动状态（基于标准 `Animatable`，仅影响视觉偏移，不改 `LazyColumn` 固定 `contentPadding(top)`，闭合 B4-E1 ②）。 */
@Stable
class ForumTopBarScrollState internal constructor(
    private val scope: CoroutineScope,
    private val isReducedMotion: () -> Boolean,
    val maxCollapseOffsetPx: Float,
) {
    private val offsetAnim = Animatable(0f).apply { updateBounds(0f, maxCollapseOffsetPx) }
    var isCollapsePaused: Boolean = false
    val collapseOffsetPx: Float get() = offsetAnim.value
    val collapseFraction: Float get() = if (maxCollapseOffsetPx > 0f) (collapseOffsetPx / maxCollapseOffsetPx).coerceIn(0f, 1f) else 0f

    val nestedScrollConnection: NestedScrollConnection = object : NestedScrollConnection {
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (maxCollapseOffsetPx <= 0f || isCollapsePaused) return Offset.Zero
            val scrollUp = if (consumed.y > 0f || available.y > 0f) consumed.y.coerceAtLeast(0f) + available.y.coerceAtLeast(0f) else 0f
            val deltaY = if (scrollUp > 0f) scrollUp else consumed.y
            if (deltaY != 0f) {
                snapOffsetTo((collapseOffsetPx - deltaY).coerceIn(0f, maxCollapseOffsetPx))
            }
            return Offset.Zero
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            if (maxCollapseOffsetPx > 0f && !isCollapsePaused) animateOffsetTo(if (collapseOffsetPx > maxCollapseOffsetPx * 0.5f) maxCollapseOffsetPx else 0f)
            return Velocity.Zero
        }
    }

    fun expand() { if (maxCollapseOffsetPx > 0f || collapseOffsetPx != 0f) animateOffsetTo(0f) }

    internal suspend fun resetOffset() = offsetAnim.snapTo(0f)

    private fun snapOffsetTo(target: Float) { scope.launch(start = CoroutineStart.UNDISPATCHED) { offsetAnim.snapTo(target) } }

    private fun animateOffsetTo(target: Float) {
        val clamped = target.coerceIn(0f, maxCollapseOffsetPx)
        if (isReducedMotion() || abs(collapseOffsetPx - clamped) < TopBarSnapEpsilonPx) { snapOffsetTo(clamped); return }
        scope.launch { offsetAnim.animateTo(clamped, HiMotion.spatialDefault(visibilityThreshold = TopBarSnapEpsilonPx)) }
    }
}

@Composable
fun rememberForumTopBarScrollState(collapsible: Boolean): ForumTopBarScrollState {
    val scope = rememberHiMotionCoroutineScope()
    val reducedMotion by rememberUpdatedState(HiTheme.isReducedMotion)
    val canCollapse = effectiveAutoHideTopBarOnScroll(collapsible)
    val maxPx = with(LocalDensity.current) { if (canCollapse) FORUM_TOP_BAR_TITLE_ROW_HEIGHT.toPx() else 0f }
    return remember(scope, maxPx) { ForumTopBarScrollState(scope, { reducedMotion }, maxPx) }
}

/** 外部状态可能来自另一层主题。固定时首帧就使用零偏移，清掉旧吸附以便退出时复用。 */
@Composable
internal fun ForumTopBarScrollState.forCurrentMode(): ForumTopBarScrollState {
    if (maxCollapseOffsetPx == 0f || effectiveAutoHideTopBarOnScroll()) return this
    LaunchedEffect(this) { resetOffset() }
    return rememberForumTopBarScrollState(collapsible = false)
}

@Composable
internal fun forumTopBarExpandedHeight(showForumTabs: Boolean): Dp {
    val density = LocalDensity.current
    val statusBar = with(density) { WindowInsets.hiTopSafeBar.getTop(density).toDp() }
    return statusBar + FORUM_TOP_BAR_TITLE_ROW_HEIGHT + if (showForumTabs) FORUM_TAB_ROW_HEIGHT else 0.dp
}

/** 可折叠的论坛顶栏，玻璃层与采样源保持同级，关闭玻璃时直接使用统一顶栏底色。 */
@Composable
fun ForumTopBar(
    title: String,
    source: ForumListSource,
    followedForums: List<Int>,
    sortByPostTime: Boolean,
    showForumTabs: Boolean,
    glassState: HiGlassState?,
    isScrolled: () -> Boolean,
    scrollState: ForumTopBarScrollState,
    onSelectSource: (ForumListSource) -> Unit,
    onNewThreadClick: () -> Unit,
    onSelectSortByPostTime: (Boolean) -> Unit,
    onManageForumsClick: () -> Unit,
    onOpenSidebar: (() -> Unit)?,
    modifier: Modifier = Modifier,
    selectedTypeId: String? = null,
    onSelectTypeId: (String?) -> Unit = {},
    onScrollToTop: (() -> Unit)? = null,
    sidebarUnreadCount: Int = 0,
    isRefreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    onSearchClick: (() -> Unit)? = null,
    previewExpanded: Boolean = false,
    onTogglePreviewExpanded: (() -> Unit)? = null,
    periodHours: Int = 24,
    onSelectPeriod: (Int) -> Unit = {},
) {
    val barState = scrollState.forCurrentMode()
    val showCategoryFilter = source == ForumListSource.Forum(BUY_AND_SELL_FID)
    val latestIsScrolled by rememberUpdatedState(isScrolled)
    val canScrollToTop by remember(barState) {
        derivedStateOf { latestIsScrolled() || barState.collapseOffsetPx > 0f }
    }
    val bar = hiTopBarStyle()
    val dividerThicknessPx = with(LocalDensity.current) { bar.thickness.toPx() }
    val topBarHeightRef = remember { floatArrayOf(0f) }
    Box(modifier = modifier.fillMaxWidth().onSizeChanged { topBarHeightRef[0] = it.height.toFloat() }.clipToBounds()) {
        ForumTopBarBackground(glassState, isScrolled, bar.background, Modifier.matchParentSize().graphicsLayer { translationY = -barState.collapseOffsetPx })
        Column(Modifier.fillMaxWidth()) {
            Spacer(Modifier.windowInsetsTopHeight(WindowInsets.hiTopSafeBar))
            Box(Modifier.fillMaxWidth().clipToBounds()) {
                Box(Modifier.fillMaxWidth().graphicsLayer { translationY = -barState.collapseOffsetPx }) {
                    Column(Modifier.fillMaxWidth()) {
                        ForumTopBarUpperRow(
                            title = title,
                            showCategoryFilter = showCategoryFilter,
                            selectedTypeId = if (showCategoryFilter) selectedTypeId else null,
                            source = source,
                            periodHours = periodHours,
                            onSelectPeriod = onSelectPeriod,
                            sortByPostTime = sortByPostTime,
                            scrollState = barState,
                            canScrollToTop = canScrollToTop,
                            onOpenSidebar = onOpenSidebar,
                            sidebarUnreadCount = sidebarUnreadCount,
                            onSelectTypeId = onSelectTypeId,
                            onNewThreadClick = onNewThreadClick,
                            onSelectSortByPostTime = onSelectSortByPostTime,
                            onScrollToTop = onScrollToTop,
                            isRefreshing = isRefreshing,
                            onRefresh = onRefresh,
                            onSearchClick = onSearchClick,
                            previewExpanded = previewExpanded,
                            onTogglePreviewExpanded = onTogglePreviewExpanded,
                        )
                        if (showForumTabs) BalancedForumTabRow(source, followedForums, onSelectSource, onManageForumsClick)
                    }
                }
            }
        }
        HorizontalDivider(
            modifier = Modifier.align(Alignment.BottomCenter).graphicsLayer {
                translationY = -barState.collapseOffsetPx.coerceAtMost((topBarHeightRef[0] - dividerThicknessPx).coerceAtLeast(0f))
            },
            color = bar.divider,
            thickness = bar.thickness,
        )
    }
}

@Composable
private fun ForumTopBarBackground(glassState: HiGlassState?, isScrolled: () -> Boolean, restSurfaceColor: Color, modifier: Modifier) {
    if (glassState != null && !HiTheme.state.eInkMode) {
        val scrolled = isScrolled()
        val glassAlpha = animateFloatAsState(if (scrolled) 1f else 0f, HiMotion.effectsDefault(), label = "ForumTopBarGlassAlpha")
        Box(modifier) {
            HiGlassSurface(
                state = glassState, style = HiGlassStyle.TopBar, shape = RectangleShape, floating = false,
                surfaceColor = restSurfaceColor, modifier = Modifier.matchParentSize().graphicsLayer { alpha = glassAlpha.value },
            ) {}
            Box(Modifier.matchParentSize().drawBehind {
                val solidAlpha = (1f - glassAlpha.value).coerceIn(0f, 1f)
                if (solidAlpha > 0.001f) drawRect(restSurfaceColor.copy(alpha = solidAlpha))
            })
        }
    } else {
        Box(modifier.background(restSurfaceColor))
    }
}

/** 只让无障碍节点观察折叠边界，避免整排按钮随滚动重组。 */
private data class UpperRowSemantics(val collapsed: State<Boolean>) : ModifierNodeElement<UpperRowSemantics.Node>() {
    override fun create() = Node(collapsed)
    override fun update(node: Node) { node.collapsed = collapsed }
    override fun InspectorInfo.inspectableProperties() { name = "upperRowSemantics" }

    class Node(var collapsed: State<Boolean>) : Modifier.Node(), SemanticsModifierNode {
        override val shouldClearDescendantSemantics: Boolean get() = collapsed.value
        override fun SemanticsPropertyReceiver.applySemantics() {
            if (collapsed.value) hideFromAccessibility()
        }
    }
}

@Composable
private fun ForumTopBarUpperRow(
    title: String,
    showCategoryFilter: Boolean,
    selectedTypeId: String?,
    source: ForumListSource,
    periodHours: Int,
    onSelectPeriod: (Int) -> Unit,
    sortByPostTime: Boolean,
    scrollState: ForumTopBarScrollState,
    canScrollToTop: Boolean,
    onOpenSidebar: (() -> Unit)?,
    sidebarUnreadCount: Int,
    onSelectTypeId: (String?) -> Unit,
    onNewThreadClick: () -> Unit,
    onSelectSortByPostTime: (Boolean) -> Unit,
    onScrollToTop: (() -> Unit)?,
    isRefreshing: Boolean,
    onRefresh: (() -> Unit)?,
    onSearchClick: (() -> Unit)?,
    previewExpanded: Boolean,
    onTogglePreviewExpanded: (() -> Unit)?,
) {
    val cs = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current
    var upperRowHasFocus by remember { mutableStateOf(false) }
    val showSortMenu = source is ForumListSource.Forum
    val orientation = LocalConfiguration.current.orientation
    var menuExpanded by remember(source, orientation) { mutableStateOf(false) }
    var categoryMenuExpanded by remember(source, orientation) { mutableStateOf(false) }
    val normalizedSelectedTypeId = selectedTypeId?.trim().orEmpty()
    val activeCategory = remember(normalizedSelectedTypeId) {
        BUY_AND_SELL_CATEGORIES.firstOrNull { it.typeId == normalizedSelectedTypeId } ?: BUY_AND_SELL_CATEGORIES.first()
    }
    val activeCategoryLabel = stringResource(activeCategory.labelRes)
    val isFiltered = activeCategory.typeId.isNotEmpty()
    val filterTypeLabel = stringResource(R.string.forum_action_filter_type)
    val categoryMenuItemLabel = if (isFiltered) "$filterTypeLabel · $activeCategoryLabel" else filterTypeLabel
    val refreshLabel = stringResource(R.string.common_action_refresh)
    val haptics = rememberHiHaptics()
    val searchLabel = stringResource(R.string.shell_sidebar_search)
    val digestLabel = stringResource(if (previewExpanded) R.string.forum_digest_collapse_cd else R.string.forum_digest_expand_cd)
    val collapsed = remember(scrollState) { derivedStateOf { scrollState.collapseFraction >= 0.99f } }
    SideEffect { scrollState.isCollapsePaused = menuExpanded || categoryMenuExpanded }
    LaunchedEffect(showCategoryFilter) { if (!showCategoryFilter) categoryMenuExpanded = false }
    LaunchedEffect(scrollState, source, orientation) {
        snapshotFlow { collapsed.value }.collect { hidden ->
            if (hidden) {
                menuExpanded = false
                categoryMenuExpanded = false
                if (upperRowHasFocus) focusManager.clearFocus()
            }
        }
    }
    val refreshSpinAngleState = rememberRefreshSpinAngleState(isRefreshing && onRefresh != null)

    HiCappedFontScale {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val hasLeadingButton = onOpenSidebar != null
            val startPadding = if (hasLeadingButton) 4.dp else ThreadRowPadding
            val fontScale = LocalDensity.current.fontScale
            val minTitle = if (showSortMenu) FORUM_TOP_BAR_MIN_TITLE_WIDTH else 48.dp * fontScale + 20.dp
            val leadingWidth = if (hasLeadingButton) FORUM_TOP_BAR_ACTION_SIZE else 0.dp
            val collapseDigest = !showSortMenu && onTogglePreviewExpanded != null &&
                maxWidth < startPadding + leadingWidth + FORUM_TOP_BAR_ACTION_SIZE * 2 + minTitle + 4.dp
            val hasDigestAction = onTogglePreviewExpanded != null && !collapseDigest
            val hasRefreshAction = onRefresh != null
            val hasSearchAction = onSearchClick != null
            val fixedButtons = (if (hasLeadingButton) 1 else 0) +
                (if (hasDigestAction) 1 else 0) +
                1 + // 发新帖按钮
                (if (showSortMenu) 1 else 0)
            // 先保证标题、时段与发帖按钮有空间，其余操作收进当前菜单。
            val available = maxWidth - FORUM_TOP_BAR_ACTION_SIZE * fixedButtons - startPadding - 4.dp
            val maxOptionalSlots = ((available - minTitle) / FORUM_TOP_BAR_ACTION_SIZE).toInt().coerceAtLeast(0)
            val collapseCategoryIntoMore = showCategoryFilter &&
                maxOptionalSlots < (if (hasSearchAction) 1 else 0) + (if (hasRefreshAction) 1 else 0) + 1
            val collapseRefreshIntoMore = hasRefreshAction &&
                maxOptionalSlots < (if (hasSearchAction) 1 else 0) + 1
            val collapseSearchIntoMore = hasSearchAction && maxOptionalSlots < 1
            val overflowActions: @Composable () -> Unit = {
                if (collapseSearchIntoMore) DropdownMenuItem(
                    text = { Text(searchLabel) },
                    onClick = { menuExpanded = false; onSearchClick.invoke() },
                )
                if (collapseRefreshIntoMore) DropdownMenuItem(
                    text = { Text(refreshLabel) }, enabled = !isRefreshing,
                    onClick = { menuExpanded = false; onRefresh.invoke() },
                )
                if (collapseDigest) DropdownMenuItem(
                    text = { Text(digestLabel) },
                    onClick = { menuExpanded = false; onTogglePreviewExpanded.invoke() },
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().height(FORUM_TOP_BAR_TITLE_ROW_HEIGHT)
                    .onFocusChanged { upperRowHasFocus = it.hasFocus }
                    .focusProperties { val hidden = collapsed.value; canFocus = !hidden; onEnter = { if (hidden) cancelFocusChange() } }
                    .focusGroup()
                    .then(UpperRowSemantics(collapsed))
                    .graphicsLayer { alpha = (1f - scrollState.collapseFraction).coerceIn(0f, 1f) }
                    .padding(start = startPadding, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onOpenSidebar != null) {
                    RootSidebarMenuButton(onClick = onOpenSidebar, unreadCount = sidebarUnreadCount)
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .then(if (onScrollToTop != null) Modifier.hiTopBarTapToScrollTop(onScrollToTop, enabled = canScrollToTop) else Modifier),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (showSortMenu) {
                        Text(title, style = MaterialTheme.typography.titleLarge, color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    } else {
                        val hasOverflow = collapseSearchIntoMore || collapseRefreshIntoMore || collapseDigest
                        ForumPeriodSelector(
                            hot = source == ForumListSource.HotDay,
                            hours = periodHours,
                            expanded = menuExpanded,
                            onExpandedChange = { menuExpanded = it },
                            onSelect = onSelectPeriod,
                        ) {
                            if (hasOverflow) HorizontalDivider()
                            overflowActions()
                        }
                    }
                }
                if (hasDigestAction) {
                    val digestInteraction = remember { MutableInteractionSource() }
                    IconButton(
                        onClick = {
                            haptics.tap()
                            onTogglePreviewExpanded.invoke()
                        },
                        interactionSource = digestInteraction,
                        modifier = Modifier.defaultMinSize(FORUM_TOP_BAR_ACTION_SIZE, FORUM_TOP_BAR_ACTION_SIZE).hiPressScale(digestInteraction),
                    ) {
                        Icon(
                            imageVector = if (previewExpanded) HiTopBarIcons.DigestCollapse else HiTopBarIcons.DigestExpand,
                            contentDescription = digestLabel,
                            tint = if (previewExpanded) cs.primary else cs.onSurface,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                if (showCategoryFilter && !collapseCategoryIntoMore) {
                    Box {
                        val filterInteraction = remember { MutableInteractionSource() }
                        IconButton(
                            onClick = { categoryMenuExpanded = true },
                            interactionSource = filterInteraction,
                            modifier = Modifier.defaultMinSize(FORUM_TOP_BAR_ACTION_SIZE, FORUM_TOP_BAR_ACTION_SIZE).hiPressScale(filterInteraction).semantics { stateDescription = activeCategoryLabel },
                        ) {
                            FilterIndicator(isFiltered) {
                                Icon(HiTopBarIcons.FilterList, contentDescription = filterTypeLabel, tint = if (isFiltered) cs.primary else cs.onSurface, modifier = Modifier.size(22.dp))
                            }
                        }
                        BuyAndSellCategoryDropdownMenu(categoryMenuExpanded, activeCategory.typeId, { categoryMenuExpanded = false }, onSelectTypeId)
                    }
                }
                if (hasSearchAction && !collapseSearchIntoMore) {
                    val searchInteraction = remember { MutableInteractionSource() }
                    IconButton(
                        onClick = onSearchClick,
                        interactionSource = searchInteraction,
                        modifier = Modifier.defaultMinSize(FORUM_TOP_BAR_ACTION_SIZE, FORUM_TOP_BAR_ACTION_SIZE).hiPressScale(searchInteraction),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = searchLabel,
                            tint = cs.onSurface,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                if (hasRefreshAction && !collapseRefreshIntoMore) {
                    val refreshInteraction = remember { MutableInteractionSource() }
                    IconButton(
                        onClick = { haptics.tap(); onRefresh.invoke() },
                        enabled = !isRefreshing,
                        interactionSource = refreshInteraction,
                        modifier = Modifier.defaultMinSize(FORUM_TOP_BAR_ACTION_SIZE, FORUM_TOP_BAR_ACTION_SIZE).hiPressScale(refreshInteraction),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = refreshLabel,
                            tint = if (isRefreshing) cs.primary else cs.onSurface,
                            modifier = Modifier.size(22.dp).graphicsLayer { rotationZ = refreshSpinAngleState.value },
                        )
                    }
                }
                val newThreadInteraction = remember { MutableInteractionSource() }
                IconButton(onClick = onNewThreadClick, interactionSource = newThreadInteraction, modifier = Modifier.defaultMinSize(FORUM_TOP_BAR_ACTION_SIZE, FORUM_TOP_BAR_ACTION_SIZE).hiPressScale(newThreadInteraction)) {
                    Icon(Icons.Rounded.Edit, contentDescription = stringResource(R.string.forum_action_new_thread), tint = cs.onSurface, modifier = Modifier.size(22.dp))
                }
                if (showSortMenu) {
                    Box {
                        val moreInteraction = remember { MutableInteractionSource() }
                        IconButton(
                            onClick = { menuExpanded = true },
                            interactionSource = moreInteraction,
                            modifier = Modifier
                                .defaultMinSize(FORUM_TOP_BAR_ACTION_SIZE, FORUM_TOP_BAR_ACTION_SIZE)
                                .hiPressScale(moreInteraction)
                                .then(if (collapseCategoryIntoMore && isFiltered) Modifier.semantics { stateDescription = activeCategoryLabel } else Modifier),
                        ) {
                            FilterIndicator(collapseCategoryIntoMore && isFiltered) {
                                Icon(Icons.Rounded.MoreVert, contentDescription = stringResource(R.string.forum_action_more), tint = cs.onSurface, modifier = Modifier.size(22.dp))
                            }
                        }
                        DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }, modifier = Modifier.background(cs.surfaceContainerHigh)) {
                            if (collapseCategoryIntoMore) {
                                DropdownMenuItem(
                                    text = { Text(categoryMenuItemLabel) },
                                    trailingIcon = if (isFiltered) ({ Icon(Icons.Rounded.Check, null, Modifier.size(18.dp)) }) else null,
                                    onClick = { menuExpanded = false; categoryMenuExpanded = true },
                                )
                            }
                            overflowActions()
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.forum_sort_by_reply)) },
                                trailingIcon = if (!sortByPostTime) ({ Icon(Icons.Rounded.Check, null, tint = cs.primary, modifier = Modifier.size(18.dp)) }) else null,
                                onClick = { menuExpanded = false; if (sortByPostTime) onSelectSortByPostTime(false) },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.forum_sort_by_post)) },
                                trailingIcon = if (sortByPostTime) ({ Icon(Icons.Rounded.Check, null, tint = cs.primary, modifier = Modifier.size(18.dp)) }) else null,
                                onClick = { menuExpanded = false; if (!sortByPostTime) onSelectSortByPostTime(true) },
                            )
                        }
                        if (collapseCategoryIntoMore) {
                            BuyAndSellCategoryDropdownMenu(categoryMenuExpanded, activeCategory.typeId, { categoryMenuExpanded = false }, onSelectTypeId)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ForumPeriodSelector(
    hot: Boolean,
    hours: Int,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onSelect: (Int) -> Unit,
    overflow: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val options = remember(hot) { if (hot) HotPeriod.entries.map { it.hours } else NewPostHours }
    val label = periodLabel(hot, hours)
    val sourceLabel = stringResource(if (hot) R.string.shell_sidebar_hot_day else R.string.shell_sidebar_new_short)
    val description = stringResource(R.string.forum_period_description, sourceLabel, label)
    val haptics = rememberHiHaptics()
    Box {
        Row(
            Modifier.fillMaxHeight()
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.forum_select_period)) { onExpandedChange(true) }
                .semantics { contentDescription = description }
                .padding(end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                label,
                style = MaterialTheme.typography.titleSmall,
                color = cs.onSurface,
                maxLines = 1,
            )
            Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(16.dp), tint = cs.onSurfaceVariant)
        }
        DropdownMenu(
            expanded = expanded, onDismissRequest = { onExpandedChange(false) },
            modifier = Modifier.background(cs.surfaceContainerHigh),
        ) {
            options.forEach { option ->
                val active = option == hours
                DropdownMenuItem(
                    text = { Text(periodLabel(hot, option)) },
                    modifier = Modifier.semantics { selected = active },
                    trailingIcon = if (active) ({ Icon(Icons.Rounded.Check, null, modifier = Modifier.size(18.dp)) }) else null,
                    onClick = {
                        onExpandedChange(false)
                        if (!active) {
                            haptics.tap()
                            onSelect(option)
                        }
                    },
                )
            }
            overflow()
        }
    }
}

@Composable
private fun periodLabel(hot: Boolean, hours: Int): String {
    if (!hot) return stringResource(R.string.forum_period_hours, hours)
    return stringResource(when (hours) {
        HotPeriod.TWO_DAYS.hours -> R.string.forum_period_two_days
        HotPeriod.WEEK.hours -> R.string.forum_period_week
        else -> R.string.forum_period_day
    })
}

@Composable
private fun FilterIndicator(active: Boolean, icon: @Composable () -> Unit) {
    Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
        icon()
        if (active) {
            Icon(Icons.Rounded.Check, null, Modifier.align(Alignment.BottomEnd).size(14.dp),
                tint = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun BuyAndSellCategoryDropdownMenu(
    expanded: Boolean,
    activeTypeId: String,
    onDismissRequest: () -> Unit,
    onSelectTypeId: (String?) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    DropdownMenu(expanded = expanded, onDismissRequest = onDismissRequest, modifier = Modifier.background(cs.surfaceContainerHigh)) {
        BUY_AND_SELL_CATEGORIES.forEach { category ->
            val isSelected = category.typeId == activeTypeId
            DropdownMenuItem(
                text = { Text(stringResource(category.labelRes)) },
                trailingIcon = if (isSelected) ({ Icon(Icons.Rounded.Check, null, tint = cs.primary, modifier = Modifier.size(18.dp)) }) else null,
                onClick = { onDismissRequest(); onSelectTypeId(category.typeId.ifEmpty { null }) },
            )
        }
    }
}
