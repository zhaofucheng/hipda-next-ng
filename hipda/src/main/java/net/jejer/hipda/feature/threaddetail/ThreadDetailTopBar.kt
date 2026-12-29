package net.jejer.hipda.feature.threaddetail

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.LocalContext
import net.jejer.hipda.ui.designsystem.copyPlainTextToClipboard
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import net.jejer.hipda.R
import net.jejer.hipda.data.settings.HapticAction
import net.jejer.hipda.data.settings.ThreadTopBarAction
import net.jejer.hipda.feature.common.DetailChromeSpec
import net.jejer.hipda.feature.common.HiTopBarIcons
import net.jejer.hipda.feature.common.rememberRefreshSpinAngleState
import net.jejer.hipda.feature.common.rememberThreadDetailTitleColor
import net.jejer.hipda.ui.designsystem.HiCappedFontScale
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiNgClassicTokens
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.hiTopSafeBar
import net.jejer.hipda.ui.designsystem.feedback.hiPressScale
import net.jejer.hipda.ui.designsystem.feedback.rememberHiHaptics
import net.jejer.hipda.ui.designsystem.glass.HiGlassState
import net.jejer.hipda.ui.designsystem.glass.HiGlassStyle
import net.jejer.hipda.ui.designsystem.glass.HiGlassSurface
import net.jejer.hipda.ui.designsystem.motion.HiMotion

/** 帖子详情透明顶栏固定高度（不含状态栏内边距），与 `FORUM_TOP_BAR_TITLE_ROW_HEIGHT` 严格对齐 48dp。 */
internal val ThreadDetailTopBarHeight: Dp = 48.dp

/** 帖子详情顶栏右上角「更多」菜单动作集合。 */
@Immutable
internal data class ThreadDetailTopBarMenu(
    val isAuthorOnly: Boolean,
    val showAuthorOnlyAction: Boolean = true,
    val isFavorited: Boolean,
    val isAttention: Boolean,
    val inReadLater: Boolean,
    val onToggleAuthorOnly: () -> Unit,
    val onToggleFavorite: () -> Unit,
    val onSaveAndExit: (() -> Unit)? = null,
    val onSearchThread: (() -> Unit)? = null,
    val onExportThread: (() -> Unit)? = null,
    val isRefreshing: Boolean = false,
    val onRefresh: () -> Unit,
    val onToggleAttention: () -> Unit,
    val onCopyLink: () -> Unit,
    val onOpenInBrowser: () -> Unit,
    val onShare: () -> Unit,
)

@Immutable
private data class ResolvedTopBarAction(
    val action: ThreadTopBarAction,
    val icon: ImageVector,
    val label: String,
    val active: Boolean = false,
    val enabled: Boolean = true,
    val rotationZState: State<Float>? = null,
    val onClick: () -> Unit,
)

/** 顶栏按钮与「…」菜单共享同一份动作解析源，避免图标/文案/激活态分叉。 */
@Composable
private fun resolveTopBarActions(
    menu: ThreadDetailTopBarMenu?,
    showTypographyButton: Boolean,
    onOpenTypography: (() -> Unit)?,
    refreshSpinAngleState: State<Float>?,
): Map<ThreadTopBarAction, ResolvedTopBarAction> {
    val result = LinkedHashMap<ThreadTopBarAction, ResolvedTopBarAction>()
    menu?.onSaveAndExit?.let { save ->
        result[ThreadTopBarAction.READ_LATER] = ResolvedTopBarAction(
            action = ThreadTopBarAction.READ_LATER,
            icon = if (menu.inReadLater) HiTopBarIcons.ReadLaterFilled else HiTopBarIcons.ReadLater,
            label = stringResource(if (menu.inReadLater) R.string.later_remove else R.string.thread_detail_more_read_later),
            active = menu.inReadLater,
            onClick = save,
        )
    }
    if (showTypographyButton && onOpenTypography != null) {
        result[ThreadTopBarAction.TYPOGRAPHY] = ResolvedTopBarAction(
            action = ThreadTopBarAction.TYPOGRAPHY,
            icon = HiTopBarIcons.TypographyAa,
            label = stringResource(R.string.thread_detail_more_typography),
            onClick = onOpenTypography,
        )
    }
    if (menu == null) return result
    result[ThreadTopBarAction.REFRESH] = ResolvedTopBarAction(
        action = ThreadTopBarAction.REFRESH,
        icon = Icons.Rounded.Refresh,
        label = stringResource(R.string.common_action_refresh),
        active = menu.isRefreshing,
        enabled = !menu.isRefreshing,
        rotationZState = refreshSpinAngleState,
        onClick = menu.onRefresh,
    )
    menu.onSearchThread?.let { onSearch ->
        result[ThreadTopBarAction.SEARCH_THREAD] = ResolvedTopBarAction(
            action = ThreadTopBarAction.SEARCH_THREAD,
            icon = Icons.Rounded.Search,
            label = stringResource(R.string.thread_find),
            onClick = onSearch,
        )
    }
    if (menu.showAuthorOnlyAction) {
        result[ThreadTopBarAction.AUTHOR_ONLY] = ResolvedTopBarAction(
            action = ThreadTopBarAction.AUTHOR_ONLY,
            icon = if (menu.isAuthorOnly) TopBarVectorIcons.AuthorOnlyFilled else TopBarVectorIcons.AuthorOnly,
            label = stringResource(if (menu.isAuthorOnly) R.string.thread_detail_action_view_all else R.string.thread_detail_action_author_only),
            active = menu.isAuthorOnly,
            onClick = menu.onToggleAuthorOnly,
        )
    }
    result[ThreadTopBarAction.FAVORITE] = ResolvedTopBarAction(
        action = ThreadTopBarAction.FAVORITE,
        icon = if (menu.isFavorited) Icons.Rounded.Star else TopBarVectorIcons.FavoriteOutline,
        label = stringResource(if (menu.isFavorited) R.string.thread_detail_toolbar_unfavorite else R.string.thread_detail_toolbar_favorite),
        active = menu.isFavorited,
        onClick = menu.onToggleFavorite,
    )
    menu.onExportThread?.let { onExport ->
        result[ThreadTopBarAction.EXPORT] = ResolvedTopBarAction(
            action = ThreadTopBarAction.EXPORT,
            icon = TopBarVectorIcons.Export,
            label = stringResource(R.string.thread_detail_more_export),
            onClick = onExport,
        )
    }
    result[ThreadTopBarAction.ATTENTION] = ResolvedTopBarAction(
        action = ThreadTopBarAction.ATTENTION,
        icon = if (menu.isAttention) TopBarVectorIcons.AttentionFilled else TopBarVectorIcons.Attention,
        label = stringResource(if (menu.isAttention) R.string.thread_detail_more_unattention else R.string.thread_detail_more_attention),
        active = menu.isAttention,
        onClick = menu.onToggleAttention,
    )
    result[ThreadTopBarAction.COPY_LINK] = ResolvedTopBarAction(
        action = ThreadTopBarAction.COPY_LINK,
        icon = TopBarVectorIcons.CopyLink,
        label = stringResource(R.string.thread_detail_more_copy_link),
        onClick = menu.onCopyLink,
    )
    result[ThreadTopBarAction.OPEN_IN_BROWSER] = ResolvedTopBarAction(
        action = ThreadTopBarAction.OPEN_IN_BROWSER,
        icon = TopBarVectorIcons.OpenInBrowser,
        label = stringResource(R.string.thread_detail_more_open_in_browser),
        onClick = menu.onOpenInBrowser,
    )
    result[ThreadTopBarAction.SHARE] = ResolvedTopBarAction(
        action = ThreadTopBarAction.SHARE,
        icon = Icons.Rounded.Share,
        label = stringResource(R.string.thread_detail_more_share),
        onClick = menu.onShare,
    )
    return result
}

private val PRIMARY_GROUP_END = ThreadTopBarAction.EXPORT

/**
 * 帖子详情透明极简顶栏（严格 1 个 `HiGlassStyle.TopBar` 玻璃区域，未滚动纯 `surface` 无底线，向下滚动以
 * `HiMotion.effectsDefault()` 渐进显露玻璃与 `0.5dp` 底线；单行标题 + 可自定义固定动作（最多 3 个）+「更多」菜单）。
 */
@Composable
internal fun ThreadDetailTopBar(
    title: String,
    chromeSpec: DetailChromeSpec,
    isScrolledState: State<Boolean>,
    glassState: HiGlassState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onScrollToTop: (() -> Unit)? = null,
    titleVisible: () -> Boolean = { true },
    onOpenTypography: (() -> Unit)? = null,
    moreMenu: ThreadDetailTopBarMenu? = null,
    pinnedActions: List<ThreadTopBarAction> = ThreadTopBarAction.DEFAULT_PINNED,
    onTogglePinAction: ((ThreadTopBarAction) -> Boolean)? = null,
    collapseOffsetPxProvider: () -> Float = { 0f },
    onMoreMenuExpandedChange: ((Boolean) -> Unit)? = null,
    titleColor: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    val themeState = HiTheme.state
    val isNgClassic = themeState.isNgClassic
    val latestCollapseOffsetPx by rememberUpdatedState(collapseOffsetPxProvider)
    val density = LocalDensity.current
    val maxCollapsePx = with(density) { ThreadDetailTopBarHeight.toPx() }.coerceAtLeast(1f)
    // 墨水屏的白底分隔线和标题常显，切换模式时不沿用滚动中的渐变进度。
    val fixedAlpha = if (themeState.eInkMode) rememberUpdatedState(1f) else null
    val glassRevealState = fixedAlpha ?: animateFloatAsState(
        if (isScrolledState.value) 1f else 0f, HiMotion.effectsDefault(), label = "DetailTopBarGlass",
    )
    // 墨水屏保留常显的视觉标题，无障碍标题仍与正文交接，避免重复朗读。
    val showTitle = titleVisible()
    val titleAlphaState = fixedAlpha ?: animateFloatAsState(
        if (showTitle) 1f else 0f, HiMotion.effectsDefault(), label = "DetailTopBarTitle",
    )
    val surfaceColor = if (isNgClassic) HiNgClassicTokens.TopBarBackground else cs.surface
    val dividerColor = if (isNgClassic) HiNgClassicTokens.TopBarDivider else cs.outlineVariant
    val showTypographyButton = chromeSpec.showTypographyAction && onOpenTypography != null
    val refreshSpinAngleState = moreMenu?.let { rememberRefreshSpinAngleState(it.isRefreshing) }
    val resolvedMap = resolveTopBarActions(moreMenu, showTypographyButton, onOpenTypography, refreshSpinAngleState)
    val visiblePinned = remember(pinnedActions, resolvedMap) {
        pinnedActions.distinct().take(ThreadTopBarAction.MAX_PINNED_COUNT).mapNotNull { resolvedMap[it] }
    }
    val visiblePinnedSet = remember(visiblePinned) { visiblePinned.mapTo(LinkedHashSet()) { it.action } }
    val hasTrailingActions = chromeSpec.fullScreenState != null || visiblePinned.isNotEmpty() || moreMenu != null
    var moreMenuExpanded by remember { mutableStateOf(false) }
    LaunchedEffect(moreMenuExpanded, onMoreMenuExpandedChange) {
        onMoreMenuExpandedChange?.invoke(moreMenuExpanded)
    }

    val hasHiddenActiveState = moreMenu != null && (
        (moreMenu.isFavorited && ThreadTopBarAction.FAVORITE !in visiblePinnedSet) ||
            (moreMenu.isAuthorOnly && ThreadTopBarAction.AUTHOR_ONLY !in visiblePinnedSet) ||
            (moreMenu.inReadLater && ThreadTopBarAction.READ_LATER !in visiblePinnedSet) ||
            (moreMenu.isAttention && ThreadTopBarAction.ATTENTION !in visiblePinnedSet)
        )

    HiGlassSurface(
        state = glassState,
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                translationY = -collapseOffsetPxProvider().coerceIn(0f, maxCollapsePx)
            },
        shape = RectangleShape,
        floating = false,
        style = HiGlassStyle.TopBar,
        contentAlignment = Alignment.TopStart,
    ) {
        HiCappedFontScale {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .drawBehind {
                        val reveal = glassRevealState.value.coerceIn(0f, 1f)
                        if (reveal < 0.999f) drawRect(surfaceColor.copy(alpha = 1f - reveal))
                        val dividerAlpha = if (isNgClassic) 1f else dividerColor.alpha * reveal
                        if (dividerAlpha > 0.001f) (if (isNgClassic) 1.dp else 0.5.dp).toPx().let { h ->
                            drawRect(dividerColor.copy(alpha = dividerAlpha), Offset(0f, size.height - h), Size(size.width, h))
                        }
                    }
                    .windowInsetsPadding(WindowInsets.hiTopSafeBar),
            ) {
                val tightButtons = maxWidth < 360.dp && visiblePinned.size >= ThreadTopBarAction.MAX_PINNED_COUNT
                val actionButtonWidth = if (tightButtons) 42.dp else 48.dp
                var overflow by remember(title) { mutableStateOf(false) }
                var fullTitle by remember(title) { mutableStateOf(false) }
                val canRead = (showTitle || themeState.eInkMode) && overflow
                val canScroll = onScrollToTop != null && isScrolledState.value
                val context = LocalContext.current
                val copy = stringResource(R.string.later_copy_title)
                if (fullTitle) AlertDialog(
                    onDismissRequest = { fullTitle = false }, text = { Text(title) },
                    confirmButton = {
                        TextButton({ copyPlainTextToClipboard(context, copy, title); fullTitle = false }) { Text(copy) }
                    },
                )
                val isCollapsed by remember(maxCollapsePx) {
                    derivedStateOf { latestCollapseOffsetPx() >= maxCollapsePx - 0.5f }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(ThreadDetailTopBarHeight)
                        .clipToBounds()
                        .graphicsLayer {
                            alpha = (1f - (collapseOffsetPxProvider() / maxCollapsePx).coerceIn(0f, 1f) * 1.4f).coerceIn(0f, 1f)
                        }
                        .then(if (isCollapsed) Modifier.clearAndSetSemantics { hideFromAccessibility() } else Modifier)
                        .padding(
                            start = if (chromeSpec.showBack) 4.dp else 16.dp,
                            end = if (hasTrailingActions) 4.dp else 16.dp,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (chromeSpec.showBack) {
                        TopBarActionButton(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.common_action_back), false, onBack, enabled = !isCollapsed)
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .combinedClickable(
                                enabled = !isCollapsed && (canRead || canScroll),
                                onClickLabel = when {
                                    canScroll -> stringResource(R.string.later_scroll_top)
                                    canRead -> stringResource(R.string.later_full_title)
                                    else -> null
                                },
                                onClick = {
                                    when {
                                        canScroll -> onScrollToTop?.invoke()
                                        canRead -> fullTitle = true
                                    }
                                },
                                onLongClickLabel = if (canRead) stringResource(R.string.later_full_title) else null,
                                onLongClick = if (canRead) ({ fullTitle = true }) else null,
                            )
                            .padding(start = if (chromeSpec.showBack) 4.dp else 0.dp, end = if (hasTrailingActions) 4.dp else 0.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(
                            title,
                            style = MaterialTheme.typography.titleMedium,
                            onTextLayout = { overflow = it.hasVisualOverflow },
                            color = rememberThreadDetailTitleColor(titleColor, surfaceColor),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .graphicsLayer { alpha = titleAlphaState.value.coerceIn(0f, 1f) }
                                .then(if (showTitle) Modifier.semantics { heading() } else Modifier.clearAndSetSemantics {}),
                        )
                    }
                    chromeSpec.fullScreenState?.let { fs ->
                        TopBarActionButton(
                            icon = if (fs.isFullScreen) TopBarVectorIcons.ShowList else TopBarVectorIcons.HideList,
                            contentDescription = stringResource(if (fs.isFullScreen) R.string.shell_detail_show_list else R.string.shell_detail_fullscreen),
                            active = fs.isFullScreen,
                            onClick = fs.onToggle,
                            enabled = !isCollapsed,
                            buttonWidth = actionButtonWidth,
                        )
                    }
                    visiblePinned.forEach { item ->
                        TopBarActionButton(
                            icon = item.icon,
                            contentDescription = item.label,
                            active = item.active,
                            iconRotationZState = item.rotationZState,
                            onClick = item.onClick,
                            enabled = !isCollapsed && item.enabled,
                            buttonWidth = actionButtonWidth,
                        )
                    }
                    if (moreMenu != null) {
                        Box {
                            TopBarActionButton(
                                icon = Icons.Rounded.MoreVert,
                                contentDescription = stringResource(R.string.thread_detail_toolbar_more),
                                active = false,
                                showStatusDot = hasHiddenActiveState,
                                onClick = { moreMenuExpanded = true },
                                enabled = !isCollapsed,
                                buttonWidth = actionButtonWidth,
                            )
                            ThreadTopBarMoreDropdownMenu(
                                expanded = moreMenuExpanded,
                                actions = resolvedMap.values.toList(),
                                pinnedActions = pinnedActions,
                                onTogglePinAction = onTogglePinAction,
                                onDismiss = { moreMenuExpanded = false },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TopBarActionButton(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean,
    onClick: () -> Unit,
    showStatusDot: Boolean = false,
    iconRotationZState: State<Float>? = null,
    enabled: Boolean = true,
    buttonWidth: Dp = 48.dp,
) {
    val cs = MaterialTheme.colorScheme
    val haptics = rememberHiHaptics(HapticAction.READING)
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .width(buttonWidth)
            .height(48.dp)
            .hiPressScale(interaction)
            .clip(HiShapeTokens.Full)
            .clickable(interaction, LocalIndication.current, enabled = enabled, role = Role.Button) {
                haptics.tap()
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = contentDescription,
            tint = if (active) cs.primary else cs.onSurface,
            modifier = Modifier
                .size(22.dp)
                .then(if (iconRotationZState != null) Modifier.graphicsLayer { rotationZ = iconRotationZState.value } else Modifier),
        )
        if (showStatusDot) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 11.dp, end = 10.dp)
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(cs.primary),
            )
        }
    }
}

@Composable
private fun ThreadTopBarMoreDropdownMenu(
    expanded: Boolean,
    actions: List<ResolvedTopBarAction>,
    pinnedActions: List<ThreadTopBarAction>,
    onTogglePinAction: ((ThreadTopBarAction) -> Boolean)?,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val eInkMode = HiTheme.state.eInkMode
    val haptics = rememberHiHaptics(HapticAction.CONTROLS)
    var showLimitWarning by remember { mutableStateOf(false) }
    LaunchedEffect(expanded, pinnedActions.size) {
        if (!expanded || pinnedActions.size < ThreadTopBarAction.MAX_PINNED_COUNT) {
            showLimitWarning = false
        }
    }
    val pinnedSet = remember(pinnedActions) { pinnedActions.toSet() }
    val primaryEndIndex = actions.indexOfLast { it.action.ordinal <= PRIMARY_GROUP_END.ordinal }
    val pinAddCd = stringResource(R.string.thread_detail_top_bar_pin_add)
    val pinRemoveCd = stringResource(R.string.thread_detail_top_bar_pin_remove)

    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = Modifier
            .widthIn(min = 244.dp)
            .background(if (eInkMode) HiEInkTokens.PaperWhite else cs.surfaceContainerHigh),
    ) {
        if (onTogglePinAction != null) {
            Text(
                text = if (showLimitWarning) {
                    stringResource(R.string.thread_detail_top_bar_pin_limit, ThreadTopBarAction.MAX_PINNED_COUNT)
                } else {
                    stringResource(R.string.thread_detail_top_bar_pin_hint, pinnedActions.size.coerceAtMost(ThreadTopBarAction.MAX_PINNED_COUNT), ThreadTopBarAction.MAX_PINNED_COUNT)
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (showLimitWarning && !eInkMode) cs.error else cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            )
            HorizontalDivider(thickness = 0.5.dp, color = if (eInkMode) HiEInkTokens.WireframeBorder else cs.outlineVariant.copy(alpha = 0.7f))
        }
        actions.forEachIndexed { index, item ->
            val isPinned = item.action in pinnedSet
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .padding(start = 4.dp, end = if (onTogglePinAction != null) 6.dp else 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(HiShapeTokens.Small)
                        .clickable(enabled = item.enabled, role = Role.Button) {
                            onDismiss()
                            item.onClick()
                        }
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = item.icon,
                        contentDescription = null,
                        tint = when {
                            item.active -> if (eInkMode) HiEInkTokens.InkBlack else cs.primary
                            eInkMode -> HiEInkTokens.InkBlack
                            else -> cs.onSurfaceVariant
                        },
                        modifier = Modifier
                            .size(20.dp)
                            .then(if (item.rotationZState != null) Modifier.graphicsLayer { rotationZ = item.rotationZState.value } else Modifier),
                    )
                    Text(
                        text = item.label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (item.active && !eInkMode) cs.primary else cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (onTogglePinAction != null) {
                    val pinContainer = when {
                        isPinned && eInkMode -> HiEInkTokens.PaperWhite
                        isPinned -> cs.primaryContainer.copy(alpha = 0.55f)
                        else -> Color.Transparent
                    }
                    val pinBorder = if (isPinned && eInkMode) BorderStroke(1.dp, HiEInkTokens.WireframeBorder) else null
                    val pinTint = when {
                        isPinned && eInkMode -> HiEInkTokens.InkBlack
                        isPinned -> cs.primary
                        else -> cs.onSurfaceVariant.copy(alpha = 0.72f)
                    }
                    Surface(
                        shape = CircleShape,
                        color = pinContainer,
                        border = pinBorder,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button, onClickLabel = if (isPinned) pinRemoveCd else pinAddCd) {
                                val ok = onTogglePinAction(item.action)
                                if (ok) {
                                    showLimitWarning = false
                                    haptics.tap()
                                } else {
                                    showLimitWarning = true
                                    haptics.confirm()
                                }
                            },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isPinned) TopBarVectorIcons.PinFilled else TopBarVectorIcons.PinOutline,
                                contentDescription = if (isPinned) pinRemoveCd else pinAddCd,
                                tint = pinTint,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
            if (index == primaryEndIndex && index < actions.lastIndex) {
                HorizontalDivider(thickness = 0.5.dp, color = if (eInkMode) HiEInkTokens.WireframeBorder else cs.outlineVariant.copy(alpha = 0.7f))
            }
        }
    }
}

private object TopBarVectorIcons {
    private val strokeBrush = SolidColor(Color.Black)
    private fun stroked(name: String, draw: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder("ThreadDetail.$name", 24.dp, 24.dp, 24f, 24f).apply {
            path(stroke = strokeBrush, strokeLineWidth = 1.9f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round, pathBuilder = draw)
        }.build()

    val HideList: ImageVector = stroked("HideList") {
        moveTo(5.5f, 4.5f); horizontalLineTo(18.5f); quadTo(20.5f, 4.5f, 20.5f, 6.5f)
        verticalLineTo(17.5f); quadTo(20.5f, 19.5f, 18.5f, 19.5f)
        horizontalLineTo(5.5f); quadTo(3.5f, 19.5f, 3.5f, 17.5f)
        verticalLineTo(6.5f); quadTo(3.5f, 4.5f, 5.5f, 4.5f); close()
        moveTo(9.5f, 4.5f); verticalLineTo(19.5f)
        moveTo(15.5f, 9.5f); lineTo(13f, 12f); lineTo(15.5f, 14.5f)
    }

    val ShowList: ImageVector = ImageVector.Builder("ThreadDetail.ShowList", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = strokeBrush) {
            moveTo(5.5f, 4.5f); horizontalLineTo(9.5f); verticalLineTo(19.5f)
            horizontalLineTo(5.5f); quadTo(3.5f, 19.5f, 3.5f, 17.5f)
            verticalLineTo(6.5f); quadTo(3.5f, 4.5f, 5.5f, 4.5f); close()
        }
        path(stroke = strokeBrush, strokeLineWidth = 1.9f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(5.5f, 4.5f); horizontalLineTo(18.5f); quadTo(20.5f, 4.5f, 20.5f, 6.5f)
            verticalLineTo(17.5f); quadTo(20.5f, 19.5f, 18.5f, 19.5f)
            horizontalLineTo(5.5f); quadTo(3.5f, 19.5f, 3.5f, 17.5f)
            verticalLineTo(6.5f); quadTo(3.5f, 4.5f, 5.5f, 4.5f); close()
            moveTo(13.5f, 9.5f); lineTo(16f, 12f); lineTo(13.5f, 14.5f)
        }
    }.build()

    val AuthorOnly: ImageVector = stroked("AuthorOnly") {
        moveTo(12f, 4.5f); curveTo(9.5f, 4.5f, 8f, 6.3f, 8f, 8.5f)
        curveTo(8f, 10.7f, 9.5f, 12.5f, 12f, 12.5f)
        curveTo(14.5f, 12.5f, 16f, 10.7f, 16f, 8.5f)
        curveTo(16f, 6.3f, 14.5f, 4.5f, 12f, 4.5f); close()
        moveTo(5f, 19.5f); curveTo(5f, 15.8f, 8.1f, 14f, 12f, 14f)
        curveTo(15.9f, 14f, 19f, 15.8f, 19f, 19.5f)
    }

    val AuthorOnlyFilled: ImageVector = ImageVector.Builder("ThreadDetail.AuthorOnlyFilled", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = strokeBrush) {
            moveTo(12f, 4f); curveTo(9.5f, 4f, 7.6f, 5.9f, 7.6f, 8.4f)
            curveTo(7.6f, 10.9f, 9.5f, 12.8f, 12f, 12.8f)
            curveTo(14.5f, 12.8f, 16.4f, 10.9f, 16.4f, 8.4f)
            curveTo(16.4f, 5.9f, 14.5f, 4f, 12f, 4f); close()
            moveTo(4.5f, 19.8f); curveTo(4.5f, 15.7f, 7.9f, 13.8f, 12f, 13.8f)
            curveTo(16.1f, 13.8f, 19.5f, 15.7f, 19.5f, 19.8f); close()
        }
    }.build()

    val FavoriteOutline: ImageVector = stroked("FavoriteOutline") {
        moveTo(12f, 3.8f); lineTo(14.6f, 9.1f); lineTo(20.4f, 9.9f)
        lineTo(16.2f, 14f); lineTo(17.2f, 19.8f); lineTo(12f, 17f)
        lineTo(6.8f, 19.8f); lineTo(7.8f, 14f); lineTo(3.6f, 9.9f)
        lineTo(9.4f, 9.1f); close()
    }

    val Export: ImageVector = stroked("Export") {
        moveTo(12f, 4f); verticalLineTo(14.5f)
        moveTo(8f, 10.5f); lineTo(12f, 14.5f); lineTo(16f, 10.5f)
        moveTo(5f, 16.5f); verticalLineTo(19f); quadTo(5f, 20f, 6f, 20f)
        horizontalLineTo(18f); quadTo(19f, 20f, 19f, 19f); verticalLineTo(16.5f)
    }

    val Attention: ImageVector = stroked("Attention") {
        moveTo(12f, 19.2f); curveTo(12f, 19.2f, 4.5f, 14.5f, 4.5f, 9.1f)
        curveTo(4.5f, 6.5f, 6.5f, 4.8f, 8.8f, 4.8f)
        curveTo(10.3f, 4.8f, 11.4f, 5.6f, 12f, 6.6f)
        curveTo(12.6f, 5.6f, 13.7f, 4.8f, 15.2f, 4.8f)
        curveTo(17.5f, 4.8f, 19.5f, 6.5f, 19.5f, 9.1f)
        curveTo(19.5f, 14.5f, 12f, 19.2f, 12f, 19.2f); close()
    }

    val AttentionFilled: ImageVector = ImageVector.Builder("ThreadDetail.AttentionFilled", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = strokeBrush) {
            moveTo(12f, 19.5f); curveTo(12f, 19.5f, 4.2f, 14.6f, 4.2f, 9.1f)
            curveTo(4.2f, 6.4f, 6.3f, 4.5f, 8.8f, 4.5f)
            curveTo(10.4f, 4.5f, 11.4f, 5.4f, 12f, 6.4f)
            curveTo(12.6f, 5.4f, 13.6f, 4.5f, 15.2f, 4.5f)
            curveTo(17.7f, 4.5f, 19.8f, 6.4f, 19.8f, 9.1f)
            curveTo(19.8f, 14.6f, 12f, 19.5f, 12f, 19.5f); close()
        }
    }.build()

    val CopyLink: ImageVector = stroked("CopyLink") {
        moveTo(10f, 7.5f); horizontalLineTo(7.2f); curveTo(2.8f, 7.5f, 2.8f, 16.5f, 7.2f, 16.5f); horizontalLineTo(10f)
        moveTo(14f, 7.5f); horizontalLineTo(16.8f); curveTo(21.2f, 7.5f, 21.2f, 16.5f, 16.8f, 16.5f); horizontalLineTo(14f)
        moveTo(8.5f, 12f); horizontalLineTo(15.5f)
    }

    val OpenInBrowser: ImageVector = stroked("OpenInBrowser") {
        moveTo(14f, 4.5f); horizontalLineTo(19.5f); verticalLineTo(10f)
        moveTo(19.5f, 4.5f); lineTo(11f, 13f)
        moveTo(11f, 6f); horizontalLineTo(6.5f); quadTo(4.5f, 6f, 4.5f, 8f)
        verticalLineTo(17.5f); quadTo(4.5f, 19.5f, 6.5f, 19.5f)
        horizontalLineTo(16f); quadTo(18f, 19.5f, 18f, 17.5f); verticalLineTo(13f)
    }

    val PinOutline: ImageVector = stroked("PinOutline") {
        moveTo(9f, 4.5f); horizontalLineTo(15f)
        moveTo(10f, 4.5f); lineTo(9.2f, 10.5f); lineTo(6.5f, 13.5f); horizontalLineTo(17.5f)
        lineTo(14.8f, 10.5f); lineTo(14f, 4.5f)
        moveTo(12f, 13.5f); verticalLineTo(20f)
    }

    val PinFilled: ImageVector = ImageVector.Builder("ThreadDetail.PinFilled", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = strokeBrush) {
            moveTo(9f, 4f); horizontalLineTo(15f); lineTo(15.3f, 5.8f); lineTo(14.5f, 6.1f)
            lineTo(15f, 10.4f); lineTo(18f, 13.4f); verticalLineTo(14.6f); horizontalLineTo(6f)
            verticalLineTo(13.4f); lineTo(9f, 10.4f); lineTo(9.5f, 6.1f); lineTo(8.7f, 5.8f); close()
        }
        path(stroke = strokeBrush, strokeLineWidth = 2.0f, strokeLineCap = StrokeCap.Round) {
            moveTo(12f, 14.5f); verticalLineTo(20.2f)
        }
    }.build()
}
