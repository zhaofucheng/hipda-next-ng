package net.jejer.hipda.feature.threaddetail

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import net.jejer.hipda.data.settings.HapticAction
import net.jejer.hipda.R
import net.jejer.hipda.feature.common.DetailChromeSpec
import net.jejer.hipda.feature.common.HiTopBarIcons
import net.jejer.hipda.feature.common.rememberRefreshSpinAngleState
import net.jejer.hipda.feature.common.rememberThreadDetailTitleColor
import net.jejer.hipda.ui.designsystem.HiCappedFontScale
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
    val onToggleLater: (() -> Unit)? = null,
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

/**
 * 帖子详情透明极简顶栏（严格 1 个 `HiGlassStyle.TopBar` 玻璃区域，未滚动纯 `surface` 无底线，向下滚动以
 * `HiMotion.effectsDefault()` 渐进显露玻璃与 `0.5dp` 底线；单行标题 + `48dp` 无底纯图标窗口级动作，零嵌套玻璃；
 * 右上角收纳「更多」菜单，三栏额外保留「全屏阅读 / 显示列表」）。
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
    val hasTrailingActions = chromeSpec.fullScreenState != null || showTypographyButton || moreMenu != null
    var moreMenuExpanded by remember { mutableStateOf(false) }
    LaunchedEffect(moreMenuExpanded, onMoreMenuExpandedChange) {
        onMoreMenuExpandedChange?.invoke(moreMenuExpanded)
    }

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
                val compact = maxWidth < (if (chromeSpec.fullScreenState != null) 410.dp else 360.dp)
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
                                onClickLabel = if (canRead) stringResource(R.string.later_full_title) else null,
                                onClick = { if (canRead) fullTitle = true },
                                onLongClickLabel = if (canScroll) stringResource(R.string.later_scroll_top) else null,
                                onLongClick = if (canScroll) onScrollToTop else null,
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
                        )
                    }
                    moreMenu?.onSaveAndExit?.let { save ->
                        TopBarActionButton(
                            if (moreMenu.inReadLater) HiTopBarIcons.ReadLaterFilled else HiTopBarIcons.ReadLater,
                            stringResource(R.string.later_exit), moreMenu.inReadLater, save, enabled = !isCollapsed,
                        )
                    }
                    if (showTypographyButton) {
                        TopBarActionButton(
                            icon = HiTopBarIcons.TypographyAa,
                            contentDescription = stringResource(R.string.thread_detail_more_typography),
                            active = false,
                            onClick = onOpenTypography,
                            enabled = !isCollapsed,
                        )
                    }
                    if (moreMenu != null) {
                        val refreshSpinAngleState = rememberRefreshSpinAngleState(moreMenu.isRefreshing)
                        if (!compact) TopBarActionButton(
                            icon = Icons.Rounded.Refresh,
                            contentDescription = stringResource(R.string.common_action_refresh),
                            active = moreMenu.isRefreshing,
                            iconRotationZState = refreshSpinAngleState,
                            onClick = moreMenu.onRefresh,
                            enabled = !isCollapsed && !moreMenu.isRefreshing,
                        )
                        Box {
                            TopBarActionButton(
                                icon = Icons.Rounded.MoreVert,
                                contentDescription = stringResource(R.string.thread_detail_toolbar_more),
                                active = false,
                                showStatusDot = moreMenu.isFavorited || moreMenu.inReadLater || moreMenu.isAuthorOnly,
                                onClick = { moreMenuExpanded = true },
                                enabled = !isCollapsed,
                            )
                            ThreadTopBarMoreDropdownMenu(
                                expanded = moreMenuExpanded,
                                menu = moreMenu,
                                showRefresh = compact,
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
) {
    val cs = MaterialTheme.colorScheme
    val haptics = rememberHiHaptics(HapticAction.READING)
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(48.dp)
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
    showRefresh: Boolean,
    expanded: Boolean,
    menu: ThreadDetailTopBarMenu,
    onDismiss: () -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        if (showRefresh) ThreadTopBarMoreMenuItem(stringResource(R.string.common_action_refresh)) { onDismiss(); menu.onRefresh() }
        menu.onSearchThread?.let {
            ThreadTopBarMoreMenuItem(stringResource(R.string.thread_find)) { onDismiss(); it() }
        }
        if (menu.showAuthorOnlyAction) {
            ThreadTopBarMoreMenuItem(
                stringResource(if (menu.isAuthorOnly) R.string.thread_detail_action_view_all else R.string.thread_detail_action_author_only),
            ) {
                onDismiss()
                menu.onToggleAuthorOnly()
            }
        }
        ThreadTopBarMoreMenuItem(
            stringResource(if (menu.isFavorited) R.string.thread_detail_toolbar_unfavorite else R.string.thread_detail_toolbar_favorite),
        ) {
            onDismiss()
            menu.onToggleFavorite()
        }
        if (menu.onToggleLater != null) {
            ThreadTopBarMoreMenuItem(
                stringResource(if (menu.inReadLater) R.string.later_remove else R.string.later_add),
            ) {
                onDismiss()
                menu.onToggleLater.invoke()
            }
        }
        if (menu.onExportThread != null) {
            ThreadTopBarMoreMenuItem(stringResource(R.string.thread_detail_more_export)) {
                onDismiss()
                menu.onExportThread.invoke()
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
        ThreadTopBarMoreMenuItem(stringResource(if (menu.isAttention) R.string.thread_detail_more_unattention else R.string.thread_detail_more_attention)) { onDismiss(); menu.onToggleAttention() }
        ThreadTopBarMoreMenuItem(stringResource(R.string.thread_detail_more_copy_link)) { onDismiss(); menu.onCopyLink() }
        ThreadTopBarMoreMenuItem(stringResource(R.string.thread_detail_more_open_in_browser)) { onDismiss(); menu.onOpenInBrowser() }
        ThreadTopBarMoreMenuItem(stringResource(R.string.thread_detail_more_share)) { onDismiss(); menu.onShare() }
    }
}

@Composable
private fun ThreadTopBarMoreMenuItem(label: String, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(label, maxLines = 1) }, onClick = onClick, modifier = Modifier.heightIn(min = 48.dp))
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
}
