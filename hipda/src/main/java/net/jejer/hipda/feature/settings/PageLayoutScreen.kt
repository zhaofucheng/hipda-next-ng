package net.jejer.hipda.feature.settings

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import net.jejer.hipda.R
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.ForumSwitchStyle
import net.jejer.hipda.data.settings.ScreenOrientationMode
import net.jejer.hipda.data.settings.ShellLayoutMode
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.feedback.rememberHiHaptics
import net.jejer.hipda.ui.designsystem.hiHorizontalSafeInsets
import net.jejer.hipda.ui.designsystem.motion.HiMotion
import net.jejer.hipda.ui.shell.*

internal enum class DeviceFormFactor {
    PHONE_PORTRAIT,
    COMPACT_LANDSCAPE,
    HINGE_FOLDED,
    MEDIUM_FOLDABLE,
    WIDE_TABLET,
}

@Immutable
internal data class DeviceWindowSnapshot(
    val widthDp: Float,
    val heightDp: Float,
    val hingeBoundsDp: ShellHingeBoundsDp? = null,
)

internal fun classifyDeviceFormFactor(window: DeviceWindowSnapshot): DeviceFormFactor = when {
    window.hingeBoundsDp != null -> DeviceFormFactor.HINGE_FOLDED
    window.heightDp < SHELL_COMPACT_HEIGHT_BREAKPOINT_DP && window.widthDp > window.heightDp -> DeviceFormFactor.COMPACT_LANDSCAPE
    window.widthDp < SHELL_SIDEBAR_COLLAPSED_WIDTH_BREAKPOINT_DP -> DeviceFormFactor.PHONE_PORTRAIT
    window.widthDp < SHELL_SIDEBAR_EXPANDED_WIDTH_BREAKPOINT_DP -> DeviceFormFactor.MEDIUM_FOLDABLE
    else -> DeviceFormFactor.WIDE_TABLET
}

internal fun recommendedLayoutModes(formFactor: DeviceFormFactor, widthDp: Float): Set<ShellLayoutMode> = when (formFactor) {
    DeviceFormFactor.PHONE_PORTRAIT -> setOf(ShellLayoutMode.AUTO, ShellLayoutMode.SINGLE)
    DeviceFormFactor.COMPACT_LANDSCAPE -> if (widthDp >= SHELL_THREE_PANE_WIDTH_BREAKPOINT_DP) {
        setOf(ShellLayoutMode.AUTO, ShellLayoutMode.THREE_PANE)
    } else {
        setOf(ShellLayoutMode.AUTO, ShellLayoutMode.SINGLE)
    }
    DeviceFormFactor.HINGE_FOLDED -> setOf(ShellLayoutMode.AUTO)
    DeviceFormFactor.MEDIUM_FOLDABLE -> if (widthDp >= SHELL_THREE_PANE_WIDTH_BREAKPOINT_DP) {
        setOf(ShellLayoutMode.AUTO, ShellLayoutMode.THREE_PANE)
    } else {
        setOf(ShellLayoutMode.AUTO, ShellLayoutMode.SIDEBAR_SINGLE)
    }
    DeviceFormFactor.WIDE_TABLET -> setOf(ShellLayoutMode.AUTO, ShellLayoutMode.THREE_PANE)
}

internal fun orientedSnapshotFor(
    snapshot: DeviceWindowSnapshot,
    orientation: ScreenOrientationMode,
): DeviceWindowSnapshot {
    if (snapshot.hingeBoundsDp != null) return snapshot
    return when {
        orientation == ScreenOrientationMode.LANDSCAPE && snapshot.widthDp < snapshot.heightDp ->
            snapshot.copy(widthDp = snapshot.heightDp, heightDp = snapshot.widthDp)
        orientation == ScreenOrientationMode.PORTRAIT && snapshot.widthDp > snapshot.heightDp ->
            snapshot.copy(widthDp = snapshot.heightDp, heightDp = snapshot.widthDp)
        else -> snapshot
    }
}

internal fun isLayoutFallback(
    selected: ShellLayoutMode,
    resolved: ShellPaneLayout,
    hingePresent: Boolean,
): Boolean = when {
    hingePresent && selected != ShellLayoutMode.AUTO -> true
    selected == ShellLayoutMode.THREE_PANE && !resolved.isThreePane -> true
    selected == ShellLayoutMode.SIDEBAR_SINGLE && resolved.layoutMode != ShellPaneLayoutMode.SidebarSinglePane -> true
    else -> false
}

internal val PageLayoutGroupIcon: ImageVector get() = net.jejer.hipda.feature.common.HiTopBarIcons.ThreePane

internal fun LazyListScope.pageLayoutItems(
    settings: AppSettings,
    vm: SettingsViewModel,
    autoSwitchedLandscapeForThreePane: Boolean,
) {
    item("page_layout_content") {
        PageLayoutSettingsContent(
            settings = settings,
            vm = vm,
            autoSwitchedLandscapeForThreePane = autoSwitchedLandscapeForThreePane,
        )
    }
}

@Composable
private fun rememberCurrentWindowSnapshot(): DeviceWindowSnapshot {
    val windowDpSize = LocalWindowInfo.current.containerDpSize
    val windowPosture = currentWindowAdaptiveInfoV2().windowPosture
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val verticalSeparatingHinge = windowPosture.hingeList.firstOrNull { it.isVertical && it.isSeparating }
    val hingeBoundsDp = verticalSeparatingHinge?.bounds?.let { bounds ->
        with(density) {
            ShellHingeBoundsDp(left = bounds.left.toDp().value, right = bounds.right.toDp().value)
        }
    }
    val horizontalSafeInsetDp = if (hingeBoundsDp == null) {
        val insets = WindowInsets.hiHorizontalSafeInsets
        with(density) { (insets.getLeft(this, layoutDirection) + insets.getRight(this, layoutDirection)).toDp().value }
    } else {
        0f
    }
    return DeviceWindowSnapshot(
        widthDp = (windowDpSize.width.value - horizontalSafeInsetDp).coerceAtLeast(0f),
        heightDp = windowDpSize.height.value,
        hingeBoundsDp = hingeBoundsDp,
    )
}

@Composable
private fun PageLayoutSettingsContent(
    settings: AppSettings,
    vm: SettingsViewModel,
    autoSwitchedLandscapeForThreePane: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    val eInkMode = HiTheme.state.eInkMode
    val currentSnapshot = rememberCurrentWindowSnapshot()
    val effectiveSnapshot = orientedSnapshotFor(currentSnapshot, settings.screenOrientation)
    val effectiveIsLandscape = effectiveSnapshot.widthDp >= effectiveSnapshot.heightDp
    val collapsedPref = if (effectiveIsLandscape) settings.sidebarCollapsedLandscape else settings.sidebarCollapsedPortrait
    val resolved = calculateShellPaneLayout(
        widthDp = effectiveSnapshot.widthDp,
        heightDp = effectiveSnapshot.heightDp,
        hingeBoundsDp = effectiveSnapshot.hingeBoundsDp,
        leftCollapsedPref = collapsedPref,
        hasDetailContent = true,
        preferLandscapeCompactThreePane = settings.landscapeCompactThreePane,
        layoutPreference = settings.shellLayoutMode,
    )
    val currentFormFactor = classifyDeviceFormFactor(currentSnapshot)
    val recommended = recommendedLayoutModes(currentFormFactor, currentSnapshot.widthDp)

    val canRotateToThreePane = currentSnapshot.hingeBoundsDp == null &&
        currentSnapshot.widthDp < SHELL_THREE_PANE_WIDTH_BREAKPOINT_DP &&
        currentSnapshot.heightDp >= SHELL_THREE_PANE_WIDTH_BREAKPOINT_DP
    val isNarrowManualSidebar = currentSnapshot.hingeBoundsDp == null &&
        settings.shellLayoutMode == ShellLayoutMode.SIDEBAR_SINGLE &&
        effectiveSnapshot.widthDp < SHELL_SIDEBAR_COLLAPSED_WIDTH_BREAKPOINT_DP &&
        resolved.layoutMode == ShellPaneLayoutMode.SidebarSinglePane

    fun applyLayoutMode(mode: ShellLayoutMode) {
        vm.applyShellLayoutMode(mode, canRotateToThreePane)
    }

    Column(Modifier.fillMaxWidth()) {
        // 1. 当前设备与实时生效效果
        SettingsSectionHeader(stringResource(R.string.layout_current_section), showTopDivider = false)
        Surface(
            shape = HiShapeTokens.Medium,
            color = if (eInkMode) HiEInkTokens.PaperWhite else cs.surfaceContainerLow,
            border = if (eInkMode) BorderStroke(1.dp, HiEInkTokens.WireframeBorder) else BorderStroke(0.5.dp, cs.outlineVariant.copy(alpha = 0.6f)),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = formFactorLabel(currentFormFactor),
                    style = MaterialTheme.typography.titleMedium,
                    color = cs.onSurface,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val orientText = stringResource(if (effectiveIsLandscape) R.string.layout_orient_landscape else R.string.layout_orient_portrait)
                    Text(
                        text = stringResource(
                            R.string.layout_window_size,
                            effectiveSnapshot.widthDp.roundToInt(),
                            effectiveSnapshot.heightDp.roundToInt(),
                            orientText,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    val baseEffectiveLabel = resolvedLayoutLabel(resolved.layoutMode)
                    val effectiveBadgeText = if (!resolved.isSidebar) {
                        val switchLabel = stringResource(
                            if (settings.forumSwitchStyle == ForumSwitchStyle.SIDEBAR) R.string.settings_forum_switch_sidebar
                            else R.string.settings_forum_switch_tabs,
                        )
                        stringResource(R.string.layout_effective_with_switch, baseEffectiveLabel, switchLabel)
                    } else {
                        stringResource(R.string.layout_effective_label, baseEffectiveLabel)
                    }
                    Text(
                        text = effectiveBadgeText,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (eInkMode) HiEInkTokens.InkBlack else cs.onPrimaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clip(HiShapeTokens.Full)
                            .background(if (eInkMode) HiEInkTokens.PaperWhite else cs.primaryContainer)
                            .then(if (eInkMode) Modifier.border(1.dp, HiEInkTokens.WireframeBorder, HiShapeTokens.Full) else Modifier)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
                LayoutPreviewStage(
                    snapshot = effectiveSnapshot,
                    resolved = resolved,
                    forumSwitchStyle = settings.forumSwitchStyle,
                )
                val cardTipText = when {
                    autoSwitchedLandscapeForThreePane && settings.shellLayoutMode == ShellLayoutMode.THREE_PANE ->
                        stringResource(R.string.layout_three_auto_landscape_tip) to true
                    isNarrowManualSidebar ->
                        stringResource(R.string.layout_narrow_sidebar_tip) to true
                    isLayoutFallback(settings.shellLayoutMode, resolved, effectiveSnapshot.hingeBoundsDp != null) ->
                        fallbackNotice(settings.shellLayoutMode, effectiveSnapshot.hingeBoundsDp != null) to true
                    settings.screenOrientation != ScreenOrientationMode.AUTO -> {
                        val lockedOrient = stringResource(
                            if (settings.screenOrientation == ScreenOrientationMode.LANDSCAPE) {
                                R.string.layout_orient_landscape
                            } else {
                                R.string.layout_orient_portrait
                            },
                        )
                        stringResource(R.string.layout_orientation_locked_tip, lockedOrient) to false
                    }
                    else -> formFactorAdvice(currentFormFactor) to false
                }
                Text(
                    text = cardTipText.first,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (cardTipText.second && !eInkMode) cs.primary else cs.onSurfaceVariant,
                )
            }
        }

        // 2. 选择页面布局（点选即生效，返回直接体验）
        SettingsSectionHeader(stringResource(R.string.layout_choose_section), showTopDivider = true)
        Text(
            text = stringResource(R.string.layout_apply_hint),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ShellLayoutMode.entries.forEach { mode ->
                val selected = settings.shellLayoutMode == mode
                LayoutModeCard(
                    mode = mode,
                    selected = selected,
                    recommended = mode in recommended,
                    forumSwitchStyle = settings.forumSwitchStyle,
                    autoIsSingle = !resolved.isSidebar,
                    onClick = { applyLayoutMode(mode) },
                )
            }
        }

        // 3. 版块切换（自「阅读与交互」迁入，图文双卡直观对比）
        ForumSwitchStyleSection(
            selectedStyle = settings.forumSwitchStyle,
            resolved = resolved,
            onSelect = vm::setForumSwitchStyle,
        )

        // 4. 屏幕方向与横屏配合
        SettingsSectionHeader(stringResource(R.string.layout_orientation_section), showTopDivider = true)
        SegmentedSettingBlock(
            stringResource(R.string.settings_screen_orientation_title),
            listOf(
                ScreenOrientationMode.AUTO to stringResource(R.string.shell_sidebar_orientation_auto),
                ScreenOrientationMode.PORTRAIT to stringResource(R.string.shell_sidebar_orientation_portrait),
                ScreenOrientationMode.LANDSCAPE to stringResource(R.string.shell_sidebar_orientation_landscape),
            ),
            settings.screenOrientation,
            onSelect = vm::setScreenOrientation,
            summary = stringResource(R.string.layout_orientation_apply_tip),
        )
        HiExpandableSection(settings.shellLayoutMode == ShellLayoutMode.AUTO) {
            SwitchSettingRow(
                stringResource(R.string.settings_landscape_three_pane_title),
                stringResource(R.string.settings_landscape_three_pane_summary),
                settings.landscapeCompactThreePane,
                vm::setLandscapeCompactThreePane,
            )
        }
    }
}

@Composable
private fun ForumSwitchStyleSection(
    selectedStyle: ForumSwitchStyle,
    resolved: ShellPaneLayout,
    onSelect: (ForumSwitchStyle) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val eInkMode = HiTheme.state.eInkMode
    val haptics = rememberHiHaptics()
    val inactive = resolved.isSidebar
    val options = remember {
        listOf(
            ForumSwitchStyle.SIDEBAR to R.string.settings_forum_switch_sidebar,
            ForumSwitchStyle.TABS to R.string.settings_forum_switch_tabs,
        )
    }
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            color = cs.outlineVariant.copy(alpha = 0.55f),
            thickness = 0.5.dp,
        )
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.settings_forum_switch_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = cs.onSurface,
                )
                if (inactive) {
                    Text(
                        text = stringResource(R.string.layout_switch_only_single_badge),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (eInkMode) HiEInkTokens.InkBlack else cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clip(HiShapeTokens.Full)
                            .background(if (eInkMode) HiEInkTokens.PaperWhite else cs.surfaceContainerHigh)
                            .then(if (eInkMode) Modifier.border(1.dp, HiEInkTokens.WireframeBorder, HiShapeTokens.Full) else Modifier)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                options.forEach { (style, labelRes) ->
                    val isSelected = selectedStyle == style
                    val accent = when {
                        isSelected && eInkMode -> HiEInkTokens.InkBlack
                        isSelected && inactive -> cs.onSurfaceVariant
                        isSelected -> cs.primary
                        else -> cs.onSurfaceVariant
                    }
                    val container = when {
                        eInkMode -> HiEInkTokens.PaperWhite
                        isSelected && inactive -> cs.surfaceContainerHigh
                        isSelected -> cs.primaryContainer.copy(alpha = 0.45f)
                        else -> cs.surface
                    }
                    val borderColor = when {
                        isSelected -> accent
                        eInkMode -> HiEInkTokens.WireframeBorder
                        else -> cs.outlineVariant
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 76.dp)
                            .clip(HiShapeTokens.Medium)
                            .background(container)
                            .border(if (isSelected) 1.5.dp else 1.dp, borderColor, HiShapeTokens.Medium)
                            .selectable(selected = isSelected, role = Role.RadioButton) {
                                if (!isSelected) haptics.tap()
                                onSelect(style)
                            }
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
                    ) {
                        ForumSwitchMiniPreview(
                            style = style,
                            accent = accent,
                            selected = isSelected,
                            modifier = if (inactive) Modifier.alpha(0.75f) else Modifier,
                        )
                        Text(
                            text = stringResource(labelRes),
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            ),
                            color = if (isSelected) (if (eInkMode) HiEInkTokens.InkBlack else cs.onSurface) else cs.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Clip,
                        )
                    }
                }
            }
            val summaryRes = when {
                inactive -> R.string.layout_switch_inactive_summary
                selectedStyle == ForumSwitchStyle.SIDEBAR && resolved.layoutMode == ShellPaneLayoutMode.HingeTwoPane ->
                    R.string.layout_switch_sidebar_hinge_summary
                selectedStyle == ForumSwitchStyle.SIDEBAR -> R.string.layout_switch_sidebar_active_summary
                else -> R.string.layout_switch_tabs_active_summary
            }
            SettingSummary(stringResource(summaryRes))
        }
    }
}

@Composable
private fun ForumSwitchMiniPreview(
    style: ForumSwitchStyle,
    accent: androidx.compose.ui.graphics.Color,
    selected: Boolean,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val eInkMode = HiTheme.state.eInkMode
    val frameBorder = if (selected) accent else if (eInkMode) HiEInkTokens.WireframeBorder else cs.outlineVariant
    val mutedLine = cs.onSurface.copy(alpha = 0.22f)
    Box(
        modifier = modifier
            .size(width = 52.dp, height = 34.dp)
            .clip(HiShapeTokens.Small)
            .background(if (eInkMode) HiEInkTokens.PaperWhite else cs.surfaceContainerLowest)
            .border(1.dp, frameBorder, HiShapeTokens.Small),
    ) {
        if (style == ForumSwitchStyle.SIDEBAR) {
            // 左侧滑出抽屉示意 + 右侧列表（无底部导航栏）
            Row(Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .width(16.dp)
                        .fillMaxHeight()
                        .background(if (eInkMode) HiEInkTokens.PaperWhite else accent.copy(alpha = 0.16f))
                        .padding(horizontal = 3.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    repeat(3) { i ->
                        Box(
                            Modifier
                                .fillMaxWidth(if (i == 0) 1f else 0.78f)
                                .height(2.5.dp)
                                .background(if (i == 0) accent else mutedLine, HiShapeTokens.Full),
                        )
                    }
                }
                Box(Modifier.width(1.dp).fillMaxHeight().background(if (eInkMode) HiEInkTokens.InkBlack else accent.copy(alpha = 0.45f)))
                Column(
                    modifier = Modifier.weight(1f).fillMaxHeight().padding(horizontal = 4.dp, vertical = 5.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    repeat(3) { i ->
                        Box(Modifier.fillMaxWidth(if (i == 2) 0.65f else 0.92f).height(3.dp).background(mutedLine, HiShapeTokens.Full))
                    }
                }
            }
        } else {
            // 顶部横向标签条 + 列表 + 底部居中悬浮导航胶囊
            Column(
                modifier = Modifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.width(12.dp).height(3.dp).background(accent, HiShapeTokens.Full))
                    Box(Modifier.width(10.dp).height(2.5.dp).background(mutedLine, HiShapeTokens.Full))
                    Box(Modifier.width(10.dp).height(2.5.dp).background(mutedLine, HiShapeTokens.Full))
                }
                Box(Modifier.fillMaxWidth(0.9f).height(2.5.dp).background(mutedLine, HiShapeTokens.Full))
                Box(Modifier.fillMaxWidth(0.7f).height(2.5.dp).background(mutedLine, HiShapeTokens.Full))
            }
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 3.dp)
                    .size(width = 24.dp, height = 4.dp)
                    .background(accent.copy(alpha = if (eInkMode) 1f else 0.72f), CircleShape),
            )
        }
    }
}

@Composable
private fun LayoutPreviewStage(
    snapshot: DeviceWindowSnapshot,
    resolved: ShellPaneLayout,
    forumSwitchStyle: ForumSwitchStyle,
) {
    val cs = MaterialTheme.colorScheme
    val eInkMode = HiTheme.state.eInkMode
    val isReducedMotion = HiTheme.isReducedMotion || eInkMode
    val aspect = (snapshot.widthDp.coerceAtLeast(240f) / snapshot.heightDp.coerceAtLeast(240f)).coerceIn(0.45f, 2.25f)
    val maxFrameW = 248.dp
    val maxFrameH = 128.dp
    val targetW: Dp
    val targetH: Dp
    if (aspect >= maxFrameW.value / maxFrameH.value) {
        targetW = maxFrameW
        targetH = (maxFrameW.value / aspect).dp.coerceAtLeast(78.dp)
    } else {
        targetH = maxFrameH
        targetW = (maxFrameH.value * aspect).dp.coerceAtLeast(74.dp)
    }
    val frameW = if (isReducedMotion) targetW else animateDpAsState(targetW, HiMotion.spatialDefault(), label = "LayoutPreviewW").value
    val frameH = if (isReducedMotion) targetH else animateDpAsState(targetH, HiMotion.spatialDefault(), label = "LayoutPreviewH").value

    val showForumTabs = !resolved.isSidebar && forumSwitchStyle == ForumSwitchStyle.TABS
    val showDrawerIcon = !resolved.isSidebar && forumSwitchStyle == ForumSwitchStyle.SIDEBAR
    val showDrawerOverlay = !resolved.isSidebar && forumSwitchStyle == ForumSwitchStyle.SIDEBAR
    val showBottomPill = (!resolved.isSidebar && !resolved.hasDetailPane && forumSwitchStyle == ForumSwitchStyle.TABS) ||
        resolved.layoutMode == ShellPaneLayoutMode.HingeTwoPane

    Box(
        modifier = Modifier
            .height(maxFrameH)
            .fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(width = frameW, height = frameH)
                .clip(HiShapeTokens.Medium)
                .background(if (eInkMode) HiEInkTokens.PaperWhite else cs.surface)
                .border(1.5.dp, if (eInkMode) HiEInkTokens.InkBlack else cs.outline, HiShapeTokens.Medium)
                .padding(4.dp),
        ) {
            Row(
                Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                val totalW = resolved.windowWidthDp.coerceAtLeast(1).toFloat()
                if (resolved.sidebarWidthDp > 0) {
                    val sidebarWeight = (resolved.sidebarWidthDp / totalW).coerceAtLeast(0.10f)
                    PreviewSidebarPane(
                        expanded = resolved.isSidebarExpanded,
                        modifier = Modifier.weight(sidebarWeight).fillMaxHeight(),
                    )
                }
                if (resolved.hasDetailPane) {
                    val listWeight = (resolved.middlePaneWidthDp / totalW).coerceAtLeast(0.24f)
                    val detailWeight = (resolved.rightPaneWidthDp / totalW).coerceAtLeast(0.32f)
                    PreviewListPane(
                        showForumTabs = showForumTabs,
                        showDrawerIcon = showDrawerIcon,
                        showDrawerOverlay = showDrawerOverlay,
                        showBottomPill = showBottomPill,
                        limit720 = false,
                        modifier = Modifier.weight(listWeight).fillMaxHeight(),
                    )
                    if (resolved.hingeBoundsDp != null) {
                        Box(
                            Modifier
                                .width(4.dp)
                                .fillMaxHeight()
                                .background(if (eInkMode) HiEInkTokens.InkBlack else cs.outlineVariant, HiShapeTokens.Full),
                        )
                    } else {
                        Box(
                            Modifier
                                .width(2.dp)
                                .fillMaxHeight()
                                .background(if (eInkMode) HiEInkTokens.InkBlack else cs.outlineVariant.copy(alpha = 0.7f)),
                        )
                    }
                    PreviewDetailPane(
                        modifier = Modifier.weight(detailWeight).fillMaxHeight(),
                    )
                } else {
                    val showLimit720 = resolved.contentWidthDp > 720
                    PreviewListPane(
                        showForumTabs = showForumTabs,
                        showDrawerIcon = showDrawerIcon,
                        showDrawerOverlay = showDrawerOverlay,
                        showBottomPill = showBottomPill,
                        limit720 = showLimit720,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
            }
        }
    }
}

@Composable
private fun PreviewSidebarPane(expanded: Boolean, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val eInkMode = HiTheme.state.eInkMode
    Column(
        modifier = modifier
            .clip(HiShapeTokens.Small)
            .background(if (eInkMode) HiEInkTokens.PaperWhite else cs.surfaceContainer)
            .border(0.75.dp, if (eInkMode) HiEInkTokens.WireframeBorder else cs.outlineVariant.copy(alpha = 0.6f), HiShapeTokens.Small)
            .padding(3.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalAlignment = if (expanded) Alignment.Start else Alignment.CenterHorizontally,
    ) {
        if (expanded) {
            Text(
                stringResource(R.string.layout_pane_nav),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp, lineHeight = 10.sp),
                color = cs.onSurfaceVariant,
                maxLines = 1,
            )
            repeat(4) { i ->
                Box(
                    Modifier
                        .fillMaxWidth(if (i == 0) 0.9f else 0.72f)
                        .height(5.dp)
                        .background(if (i == 0 && !eInkMode) cs.primary else cs.onSurfaceVariant.copy(alpha = 0.35f), HiShapeTokens.Full),
                )
            }
        } else {
            repeat(4) { i ->
                Box(
                    Modifier
                        .size(6.dp)
                        .background(if (i == 0 && !eInkMode) cs.primary else cs.onSurfaceVariant.copy(alpha = 0.4f), CircleShape),
                )
            }
        }
    }
}

@Composable
private fun PreviewListPane(
    showForumTabs: Boolean,
    showDrawerIcon: Boolean,
    showDrawerOverlay: Boolean,
    showBottomPill: Boolean,
    limit720: Boolean,
    modifier: Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val eInkMode = HiTheme.state.eInkMode
    val accent = if (eInkMode) HiEInkTokens.InkBlack else cs.primary
    Box(
        modifier = modifier
            .clip(HiShapeTokens.Small)
            .background(if (eInkMode) HiEInkTokens.PaperWhite else cs.surfaceContainerLowest)
            .border(0.75.dp, if (eInkMode) HiEInkTokens.WireframeBorder else cs.outlineVariant.copy(alpha = 0.6f), HiShapeTokens.Small),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = if (limit720) 18.dp else 4.dp, vertical = 4.dp)
                .then(
                    if (limit720) {
                        Modifier
                            .background(if (eInkMode) HiEInkTokens.PaperWhite else cs.surfaceContainerLow.copy(alpha = 0.45f), HiShapeTokens.Small)
                            .border(0.5.dp, if (eInkMode) HiEInkTokens.WireframeBorder else cs.primary.copy(alpha = 0.35f), HiShapeTokens.Small)
                            .padding(3.dp)
                    } else Modifier,
                ),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                if (showDrawerIcon) {
                    Column(verticalArrangement = Arrangement.spacedBy(1.5.dp)) {
                        repeat(3) {
                            Box(Modifier.size(width = 7.dp, height = 1.2.dp).background(accent, HiShapeTokens.Full))
                        }
                    }
                }
                Text(
                    stringResource(if (limit720) R.string.layout_pane_limit_720 else R.string.layout_pane_list),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp, lineHeight = 10.sp),
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (showForumTabs) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 1.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    repeat(3) { i ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Box(
                                Modifier
                                    .size(width = if (i == 0) 14.dp else 11.dp, height = 3.dp)
                                    .background(if (i == 0) accent else cs.onSurfaceVariant.copy(alpha = 0.28f), HiShapeTokens.Full),
                            )
                            if (i == 0) {
                                Box(Modifier.size(width = 12.dp, height = 1.5.dp).background(accent, HiShapeTokens.Full))
                            }
                        }
                    }
                }
            }
            repeat(3) { i ->
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(if (i == 0) 12.dp else 10.dp)
                        .background(
                            color = when {
                                eInkMode && i == 0 -> HiEInkTokens.InkBlack.copy(alpha = 0.12f)
                                i == 0 -> cs.primaryContainer.copy(alpha = 0.7f)
                                else -> cs.onSurface.copy(alpha = 0.08f)
                            },
                            shape = HiShapeTokens.Small,
                        ),
                )
            }
        }
        if (showDrawerOverlay) {
            Row(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxWidth(0.34f)
                    .fillMaxHeight(),
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(if (eInkMode) HiEInkTokens.PaperWhite else cs.surfaceContainerHigh.copy(alpha = 0.92f))
                        .padding(horizontal = 3.dp, vertical = 5.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    repeat(4) { i ->
                        Box(
                            Modifier
                                .fillMaxWidth(if (i == 0) 0.92f else 0.72f)
                                .height(3.5.dp)
                                .background(
                                    if (i == 0) accent else cs.onSurfaceVariant.copy(alpha = 0.35f),
                                    HiShapeTokens.Full,
                                ),
                        )
                    }
                }
                Box(
                    Modifier
                        .width(1.dp)
                        .fillMaxHeight()
                        .background(if (eInkMode) HiEInkTokens.WireframeBorder else accent.copy(alpha = 0.45f)),
                )
            }
        }
        if (showBottomPill) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 3.dp)
                    .fillMaxWidth(0.62f)
                    .height(8.dp)
                    .clip(CircleShape)
                    .background(if (eInkMode) HiEInkTokens.PaperWhite else cs.surfaceContainerHigh.copy(alpha = 0.95f))
                    .border(0.75.dp, if (eInkMode) HiEInkTokens.InkBlack else accent.copy(alpha = 0.45f), CircleShape),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(4) { i ->
                    Box(
                        Modifier
                            .size(if (i == 0) 3.dp else 2.5.dp)
                            .background(if (i == 0) accent else cs.onSurfaceVariant.copy(alpha = 0.4f), CircleShape),
                    )
                }
            }
        }
    }
}

@Composable
private fun PreviewDetailPane(modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val eInkMode = HiTheme.state.eInkMode
    Box(
        modifier = modifier
            .clip(HiShapeTokens.Small)
            .background(if (eInkMode) HiEInkTokens.PaperWhite else cs.surface)
            .border(0.75.dp, if (eInkMode) HiEInkTokens.WireframeBorder else cs.outlineVariant.copy(alpha = 0.6f), HiShapeTokens.Small)
            .padding(4.dp),
    ) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                stringResource(R.string.layout_pane_detail),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp, lineHeight = 10.sp),
                color = cs.onSurfaceVariant,
                maxLines = 1,
            )
            Box(Modifier.fillMaxWidth(0.75f).height(5.dp).background(cs.onSurface.copy(alpha = 0.35f), HiShapeTokens.Full))
            repeat(3) { i ->
                Box(Modifier.fillMaxWidth(if (i == 2) 0.55f else 0.94f).height(3.dp).background(cs.onSurface.copy(alpha = 0.16f), HiShapeTokens.Full))
            }
        }
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(0.45f)
                .height(5.dp)
                .background(if (eInkMode) HiEInkTokens.InkBlack else cs.primary.copy(alpha = 0.45f), CircleShape),
        )
    }
}

@Composable
private fun LayoutModeCard(
    mode: ShellLayoutMode,
    selected: Boolean,
    recommended: Boolean,
    forumSwitchStyle: ForumSwitchStyle,
    autoIsSingle: Boolean,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val eInkMode = HiTheme.state.eInkMode
    val accent = if (selected) {
        if (eInkMode) HiEInkTokens.InkBlack else cs.primary
    } else {
        cs.onSurfaceVariant
    }
    val container = when {
        eInkMode -> HiEInkTokens.PaperWhite
        selected -> cs.primaryContainer.copy(alpha = 0.45f)
        else -> cs.surface
    }
    val borderColor = if (selected) accent else if (eInkMode) HiEInkTokens.WireframeBorder else cs.outlineVariant
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 64.dp)
            .clip(HiShapeTokens.Medium)
            .background(container)
            .border(if (selected) 1.5.dp else 1.dp, borderColor, HiShapeTokens.Medium)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val showSwitchIndicator = mode == ShellLayoutMode.SINGLE || (mode == ShellLayoutMode.AUTO && autoIsSingle)
        Row(Modifier.width(44.dp).height(26.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            val weights = when (mode) {
                ShellLayoutMode.AUTO -> listOf(1f, 2f)
                ShellLayoutMode.SINGLE -> listOf(1f)
                ShellLayoutMode.SIDEBAR_SINGLE -> listOf(0.8f, 2.4f)
                ShellLayoutMode.THREE_PANE -> listOf(0.7f, 1.1f, 1.6f)
            }
            weights.forEachIndexed { index, weight ->
                Box(
                    Modifier
                        .weight(weight)
                        .height(if (mode == ShellLayoutMode.AUTO && index == 0) 20.dp else 26.dp)
                        .align(Alignment.Bottom)
                        .border(1.dp, accent, HiShapeTokens.Small),
                ) {
                    val markMain = showSwitchIndicator && (mode == ShellLayoutMode.SINGLE || index == 1)
                    if (markMain) {
                        if (forumSwitchStyle == ForumSwitchStyle.SIDEBAR) {
                            Box(
                                Modifier
                                    .align(Alignment.CenterStart)
                                    .padding(start = 2.dp, top = 3.dp, bottom = 3.dp)
                                    .width(3.dp)
                                    .fillMaxHeight()
                                    .background(accent.copy(alpha = 0.7f), HiShapeTokens.Full),
                            )
                        } else {
                            Box(
                                Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(top = 3.dp, start = 3.dp, end = 3.dp)
                                    .fillMaxWidth()
                                    .height(2.dp)
                                    .background(accent.copy(alpha = 0.7f), HiShapeTokens.Full),
                            )
                            Box(
                                Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(bottom = 2.dp)
                                    .fillMaxWidth(0.55f)
                                    .height(2.dp)
                                    .background(accent.copy(alpha = 0.7f), CircleShape),
                            )
                        }
                    }
                }
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = layoutModeTitle(mode),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                    color = cs.onSurface,
                )
                if (recommended) {
                    Text(
                        text = stringResource(R.string.layout_badge_recommended),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (eInkMode) HiEInkTokens.InkBlack else cs.onPrimaryContainer,
                        modifier = Modifier
                            .clip(HiShapeTokens.Full)
                            .background(if (eInkMode) HiEInkTokens.PaperWhite else cs.primaryContainer)
                            .then(if (eInkMode) Modifier.border(1.dp, HiEInkTokens.WireframeBorder, HiShapeTokens.Full) else Modifier)
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
            }
            Text(
                text = layoutModeDescription(mode),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }
        RadioButton(selected = selected, onClick = null)
    }
}

@Composable
private fun formFactorLabel(factor: DeviceFormFactor): String = stringResource(
    when (factor) {
        DeviceFormFactor.PHONE_PORTRAIT -> R.string.layout_form_phone_portrait
        DeviceFormFactor.COMPACT_LANDSCAPE -> R.string.layout_form_compact_landscape
        DeviceFormFactor.HINGE_FOLDED -> R.string.layout_form_hinge_folded
        DeviceFormFactor.MEDIUM_FOLDABLE -> R.string.layout_form_medium_foldable
        DeviceFormFactor.WIDE_TABLET -> R.string.layout_form_wide_tablet
    },
)

@Composable
private fun formFactorAdvice(factor: DeviceFormFactor): String = stringResource(
    when (factor) {
        DeviceFormFactor.PHONE_PORTRAIT -> R.string.layout_advice_phone_portrait
        DeviceFormFactor.COMPACT_LANDSCAPE -> R.string.layout_advice_compact_landscape
        DeviceFormFactor.HINGE_FOLDED -> R.string.layout_advice_hinge_folded
        DeviceFormFactor.MEDIUM_FOLDABLE -> R.string.layout_advice_medium_foldable
        DeviceFormFactor.WIDE_TABLET -> R.string.layout_advice_wide_tablet
    },
)

@Composable
private fun resolvedLayoutLabel(mode: ShellPaneLayoutMode): String = stringResource(
    when (mode) {
        ShellPaneLayoutMode.SinglePane -> R.string.layout_effective_single
        ShellPaneLayoutMode.CompactSinglePane -> R.string.layout_effective_compact_single
        ShellPaneLayoutMode.SidebarSinglePane -> R.string.layout_effective_sidebar_single
        ShellPaneLayoutMode.CompactThreePane -> R.string.layout_effective_compact_three
        ShellPaneLayoutMode.ExpandedThreePane -> R.string.layout_effective_expanded_three
        ShellPaneLayoutMode.HingeTwoPane -> R.string.layout_effective_hinge_two
        ShellPaneLayoutMode.HingeFallbackSinglePane -> R.string.layout_effective_hinge_single
    },
)

@Composable
private fun fallbackNotice(selected: ShellLayoutMode, hingePresent: Boolean): String = stringResource(
    when {
        hingePresent -> R.string.layout_fallback_hinge
        selected == ShellLayoutMode.THREE_PANE -> R.string.layout_fallback_narrow_three
        else -> R.string.layout_narrow_sidebar_tip
    },
)

@Composable
private fun layoutModeTitle(mode: ShellLayoutMode): String = stringResource(
    when (mode) {
        ShellLayoutMode.AUTO -> R.string.layout_auto
        ShellLayoutMode.SINGLE -> R.string.layout_single
        ShellLayoutMode.SIDEBAR_SINGLE -> R.string.layout_sidebar
        ShellLayoutMode.THREE_PANE -> R.string.layout_three
    },
)

@Composable
private fun layoutModeDescription(mode: ShellLayoutMode): String = stringResource(
    when (mode) {
        ShellLayoutMode.AUTO -> R.string.layout_desc_auto
        ShellLayoutMode.SINGLE -> R.string.layout_desc_single
        ShellLayoutMode.SIDEBAR_SINGLE -> R.string.layout_desc_sidebar
        ShellLayoutMode.THREE_PANE -> R.string.layout_desc_three
    },
)
