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

internal val PageLayoutGroupIcon: ImageVector by lazy {
    ImageVector.Builder("Settings.PageLayout", 24.dp, 24.dp, 24f, 24f).apply {
        path(
            stroke = SolidColor(androidx.compose.ui.graphics.Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(4f, 5f); lineTo(20f, 5f); lineTo(20f, 19f); lineTo(4f, 19f); close()
            moveTo(8.5f, 5f); lineTo(8.5f, 19f)
            moveTo(13.5f, 5f); lineTo(13.5f, 19f)
        }
    }.build()
}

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
                    Text(
                        text = stringResource(R.string.layout_effective_label, resolvedLayoutLabel(resolved.layoutMode)),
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
                Text(
                    text = formFactorAdvice(currentFormFactor),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
                when {
                    autoSwitchedLandscapeForThreePane && settings.shellLayoutMode == ShellLayoutMode.THREE_PANE -> {
                        Text(
                            text = stringResource(R.string.layout_three_auto_landscape_tip),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (eInkMode) HiEInkTokens.InkBlack else cs.primary,
                        )
                    }
                    isNarrowManualSidebar -> {
                        Text(
                            text = stringResource(R.string.layout_narrow_sidebar_tip),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (eInkMode) HiEInkTokens.InkBlack else cs.primary,
                        )
                    }
                    isLayoutFallback(settings.shellLayoutMode, resolved, effectiveSnapshot.hingeBoundsDp != null) -> {
                        Text(
                            text = fallbackNotice(settings.shellLayoutMode, effectiveSnapshot.hingeBoundsDp != null),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (eInkMode) HiEInkTokens.InkBlack else cs.primary,
                        )
                    }
                    settings.screenOrientation != ScreenOrientationMode.AUTO -> {
                        val lockedOrient = stringResource(
                            if (settings.screenOrientation == ScreenOrientationMode.LANDSCAPE) {
                                R.string.layout_orient_landscape
                            } else {
                                R.string.layout_orient_portrait
                            },
                        )
                        Text(
                            text = stringResource(R.string.layout_orientation_locked_tip, lockedOrient),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                }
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
                    onClick = { applyLayoutMode(mode) },
                )
            }
        }
        Text(
            text = stringResource(R.string.layout_hint),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )

        // 3. 屏幕方向与横屏配合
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
        Text(
            text = stringResource(R.string.layout_forum_switch_tip),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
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
                        showBottomPill = !resolved.isSidebar,
                        showDrawerIcon = false,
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
                        showBottomPill = !resolved.isSidebar && forumSwitchStyle == ForumSwitchStyle.TABS,
                        showDrawerIcon = !resolved.isSidebar && forumSwitchStyle == ForumSwitchStyle.SIDEBAR,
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
    showBottomPill: Boolean,
    showDrawerIcon: Boolean,
    limit720: Boolean,
    modifier: Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val eInkMode = HiTheme.state.eInkMode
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
                    Box(Modifier.size(6.dp).background(if (eInkMode) HiEInkTokens.InkBlack else cs.primary, HiShapeTokens.Small))
                }
                Text(
                    stringResource(if (limit720) R.string.layout_pane_limit_720 else R.string.layout_pane_list),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp, lineHeight = 10.sp),
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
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
        if (showBottomPill) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 3.dp)
                    .fillMaxWidth(0.56f)
                    .height(6.dp)
                    .background(if (eInkMode) HiEInkTokens.InkBlack else cs.primary.copy(alpha = 0.55f), CircleShape),
            )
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
                )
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
