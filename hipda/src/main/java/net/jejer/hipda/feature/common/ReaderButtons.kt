package net.jejer.hipda.feature.common

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.roundToInt
import net.jejer.hipda.R
import net.jejer.hipda.data.readlater.ReadLaterStore
import net.jejer.hipda.data.settings.DefaultThreadToolbarGapDp
import net.jejer.hipda.data.settings.ThreadToolbarGapRange
import net.jejer.hipda.feature.threaddetail.body.TextColorContrastAdjuster
import net.jejer.hipda.feature.threaddetail.chrome.ThreadBottomToolbar
import net.jejer.hipda.ui.designsystem.HiColorPresets
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.HiThemeState
import net.jejer.hipda.ui.designsystem.glass.hiGlassSource
import net.jejer.hipda.ui.designsystem.glass.rememberHiGlassState
import net.jejer.hipda.ui.designsystem.hiFloatingBorderColor

internal enum class ReadLaterIconColor(
    val id: String,
    @param:StringRes val labelRes: Int,
    val rawColor: Color?,
) {
    THEME(ReadLaterStore.DEFAULT_ICON_COLOR, R.string.later_color_theme, null),
    OCEAN("ocean", R.string.later_color_ocean, HiColorPresets.Blue.color),
    TEAL("teal", R.string.later_color_teal, HiColorPresets.Teal.color),
    AMBER("amber", R.string.later_color_amber, HiColorPresets.Amber.color),
    CORAL("coral", R.string.later_color_coral, HiColorPresets.DeepOrange.color),
    VIOLET("violet", R.string.later_color_violet, HiColorPresets.DeepPurple.color),
    NEUTRAL("neutral", R.string.later_color_neutral, null);

    companion object {
        fun fromId(id: String): ReadLaterIconColor = entries.firstOrNull { it.id == id } ?: THEME
    }
}

internal fun resolveReadLaterAccentColor(
    color: ReadLaterIconColor,
    cs: ColorScheme,
    themeState: HiThemeState,
    surfaceBase: Color,
): Color = when {
    themeState.eInkMode -> HiEInkTokens.InkBlack
    color == ReadLaterIconColor.THEME -> cs.primary
    color == ReadLaterIconColor.NEUTRAL -> cs.onSurface.copy(alpha = 0.84f)
    else -> TextColorContrastAdjuster.adjustForBackground(requireNotNull(color.rawColor), surfaceBase, minContrastRatio = 3.2f)
}

@Immutable
data class ReaderButtons(
    val scalePercent: Int = 100,
    val transparency: Int = 50,
    val toolbarGapDp: Int = DefaultThreadToolbarGapDp,
) {
    val toolbarGap get() = toolbarGapDp.coerceIn(ThreadToolbarGapRange).dp
    val scale get() = scalePercent.coerceIn(80, 120) / 100f
    fun opacity(active: Boolean) = 1f - transparency.coerceIn(0, 80) / 100f * if (active) 0.2f else 1f

    fun baseSurfaceColor(cs: ColorScheme, themeState: HiThemeState): Color = when {
        themeState.eInkMode -> HiEInkTokens.PaperWhite
        themeState.darkTheme -> cs.surfaceContainerHigh
        else -> cs.surfaceContainerLowest
    }

    fun surfaceColor(cs: ColorScheme, themeState: HiThemeState, active: Boolean): Color =
        if (themeState.eInkMode) HiEInkTokens.PaperWhite
        else baseSurfaceColor(cs, themeState).copy(alpha = opacity(active))

    fun borderColor(cs: ColorScheme, themeState: HiThemeState, active: Boolean): Color {
        val edge = hiFloatingBorderColor(cs, themeState)
        if (themeState.eInkMode) return edge
        val factor = 0.35f + 0.65f * opacity(active)
        return edge.copy(alpha = edge.alpha * factor)
    }

    fun shadowElevation(eInkMode: Boolean, active: Boolean): Dp =
        if (eInkMode) 0.dp else 4.dp * opacity(active)
}

/** 仅读取触点，不消费手势，翻页和长按拖拽仍由原按钮处理。 */
internal fun Modifier.followPress(onChange: (Boolean) -> Unit) = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        onChange(true)
        try {
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
            } while (event.changes.any { it.pressed })
        } finally {
            onChange(false)
        }
    }
}

/** 稍后待读紧凑圆形悬浮图标（预览与正式悬浮停靠共用同一套缩放、透明度、配色与墨水屏渲染逻辑）。 */
@Composable
internal fun ReadLaterFloatingPill(
    count: Int,
    buttons: ReaderButtons,
    modifier: Modifier = Modifier,
    dragging: Boolean = false,
    iconColorId: String = ReadLaterStore.DEFAULT_ICON_COLOR,
    onClick: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val themeState = HiTheme.state
    val eInkMode = themeState.eInkMode
    val scale = buttons.scale
    val outerSize = 42.dp * scale
    val circleSize = 38.dp * scale
    var pressed by remember { mutableStateOf(false) }
    val engaged = pressed || dragging
    val opacity = buttons.opacity(engaged)
    val baseSurface = buttons.baseSurfaceColor(cs, themeState)
    val selectedColor = ReadLaterIconColor.fromId(iconColorId)
    val accent = resolveReadLaterAccentColor(selectedColor, cs, themeState, baseSurface)
    val tintedSurface = if (!eInkMode && selectedColor != ReadLaterIconColor.NEUTRAL) {
        accent.copy(alpha = 0.08f * opacity).compositeOver(buttons.surfaceColor(cs, themeState, engaged))
    } else {
        buttons.surfaceColor(cs, themeState, engaged)
    }
    val borderColor = if (!eInkMode && selectedColor != ReadLaterIconColor.NEUTRAL) {
        accent.copy(alpha = 0.34f * opacity).compositeOver(buttons.borderColor(cs, themeState, engaged))
    } else {
        buttons.borderColor(cs, themeState, engaged)
    }
    val borderWidth = if (eInkMode) 1.dp else 0.75.dp
    val shadow = buttons.shadowElevation(eInkMode, engaged)
    val badgeBg = if (eInkMode) HiEInkTokens.InkBlack else accent.copy(alpha = maxOf(0.84f, opacity))
    val badgeFg = if (eInkMode) {
        HiEInkTokens.PaperWhite
    } else {
        val whiteRatio = TextColorContrastAdjuster.wcagContrastRatio(Color.White, accent)
        val blackRatio = TextColorContrastAdjuster.wcagContrastRatio(Color.Black, accent)
        if (whiteRatio >= blackRatio) Color.White else Color.Black
    }
    val label = stringResource(R.string.later_title)
    val badgeStyle = MaterialTheme.typography.labelSmall.let { style ->
        remember(style, scale) {
            style.copy(
                fontSize = (9.5f * scale).sp,
                lineHeight = (10f * scale).sp,
                fontWeight = FontWeight.Bold,
                fontFeatureSettings = "tnum",
            )
        }
    }
    Box(
        modifier = modifier
            .size(outerSize)
            .followPress { pressed = it }
            .then(
                if (onClick != null) {
                    Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, enabled = !dragging, role = Role.Button, onClick = onClick)
                } else Modifier,
            )
            .semantics(mergeDescendants = true) { contentDescription = "$label $count" },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(circleSize)
                .then(
                    if (shadow > 0.dp) {
                        Modifier.shadow(
                            elevation = shadow,
                            shape = CircleShape,
                            ambientColor = Color.Black.copy(alpha = 0.08f),
                            spotColor = Color.Black.copy(alpha = 0.12f),
                        )
                    } else Modifier,
                )
                .clip(CircleShape)
                .background(tintedSurface, CircleShape)
                .border(borderWidth, borderColor, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = HiTopBarIcons.ReadLaterFilled,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(17.dp * scale),
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .defaultMinSize(minWidth = 16.dp * scale)
                .height(15.dp * scale)
                .clip(CircleShape)
                .background(badgeBg, CircleShape)
                .padding(horizontal = 3.dp * scale),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = count.toString(),
                style = badgeStyle,
                color = badgeFg,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
internal fun ReaderButtonPanel(
    controller: ReadingTypographyController,
    compact: Boolean,
    modifier: Modifier = Modifier,
    short: Boolean = false,
) {
    var style by remember(controller.floatingStyle) { mutableStateOf(controller.floatingStyle) }
    val readLaterColorId by ReadLaterStore.iconColorId.collectAsStateWithLifecycle()
    val cs = MaterialTheme.colorScheme
    val eInkMode = HiTheme.state.eInkMode
    fun commit() = controller.onSetFloatingControls(style.scalePercent, style.transparency, style.toolbarGapDp)
    Column(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 10.dp),
    ) {
        if (!compact) Text(stringResource(R.string.reader_buttons), style = MaterialTheme.typography.titleMedium)
        val glass = rememberHiGlassState()
        BoxWithConstraints(
            Modifier.fillMaxWidth().height(if (short) 128.dp else 156.dp)
                .clip(HiShapeTokens.Medium)
                .border(
                    if (eInkMode) 1.dp else 0.75.dp,
                    if (eInkMode) HiEInkTokens.WireframeBorder else cs.outlineVariant,
                    HiShapeTokens.Medium,
                ),
        ) {
            // 使用示意行显示透明度，避免触控区域盖住可读文字。
            Column(
                Modifier.fillMaxSize().hiGlassSource(glass).background(cs.surface).padding(14.dp),
                verticalArrangement = Arrangement.SpaceEvenly,
            ) {
                repeat(if (short) 4 else 7) { index ->
                    Box(
                        Modifier.fillMaxWidth(if (index % 3 == 2) 0.65f else 1f)
                            .height(if (eInkMode) 1.dp else 5.dp)
                            .background(cs.onSurface.copy(alpha = if (eInkMode) 0.18f else 0.10f), CircleShape),
                    )
                }
            }
            // 仅预览区域等比缩放。给最大尺寸的翻屏组留足空间，切换开关时底栏不会变焦。
            val density = LocalDensity.current
            val zoom = minOf(1f, maxWidth / 336.dp, maxHeight / 156.dp)
            val previewDensity = remember(density, zoom) { Density(density.density * zoom, density.fontScale) }
            CompositionLocalProvider(LocalDensity provides previewDensity) {
                val pagingPreview = controller.floatingPagingEnabled == true
                ReadLaterFloatingPill(
                    count = 3, buttons = style, iconColorId = readLaterColorId,
                    modifier = Modifier.padding(start = 8.dp, top = 8.dp),
                )
                val dock = FloatingRefreshConfig(
                    enabled = controller.floatingRefreshEnabled != false,
                    pagingEnabled = pagingPreview,
                    xRatio = 1f,
                    yRatio = if (pagingPreview) 0.5f else 0.06f,
                )
                CompositionLocalProvider(LocalFloatingRefreshConfig provides dock) {
                    HiFloatingRefreshButton(false, {}, onPageUp = {}, onPageDown = {}, buttons = style, preview = true)
                }
                ThreadBottomToolbar(
                    3, 12, glass, false, false, {}, {}, {},
                    modifier = if (pagingPreview) Modifier.padding(end = 60.dp) else Modifier,
                    buttons = style, preview = true,
                )
            }
        }
        Column(
            modifier = Modifier.fillMaxWidth().readerControlGroup(compact),
            verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 10.dp),
        ) {
            ReaderStepSlider(
                stringResource(if (compact) R.string.reader_toolbar_gap_short else R.string.reader_toolbar_gap),
                style.toolbarGapDp, ThreadToolbarGapRange, accessibleLabel = stringResource(R.string.reader_toolbar_gap),
                step = 2, display = "${style.toolbarGapDp} dp", change = { style = style.copy(toolbarGapDp = it) }, commit = ::commit,
            )
            ReaderStepSlider(
                stringResource(R.string.reader_size), style.scalePercent, 80..120,
                change = { style = style.copy(scalePercent = it) }, commit = ::commit,
            )
            if (eInkMode) {
                Text(stringResource(R.string.reader_ink_hint), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            } else {
                ReaderStepSlider(
                    stringResource(R.string.reader_alpha), style.transparency, 0..80,
                    change = { style = style.copy(transparency = it) }, commit = ::commit,
                )
            }
        }
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        ) {
            controller.onToggleFloatingRefresh?.let {
                FloatingToggle(R.string.reader_toggle_floating_refresh, Icons.Rounded.Refresh, controller.floatingRefreshEnabled == true, it)
            }
            controller.onToggleFloatingPaging?.let {
                FloatingToggle(R.string.reader_toggle_floating_paging, Icons.Rounded.KeyboardArrowUp, controller.floatingPagingEnabled == true, it)
            }
            TextButton(onClick = {
                val defaults = if (eInkMode) ReaderButtons(transparency = style.transparency) else ReaderButtons()
                if (style != defaults) {
                    style = defaults
                    commit()
                }
            }) {
                Text(stringResource(R.string.reader_reset), color = cs.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun Modifier.readerControlGroup(compact: Boolean): Modifier {
    if (!compact || HiTheme.state.eInkMode) return this
    val cs = MaterialTheme.colorScheme
    return background(
        if (HiTheme.state.darkTheme) cs.surfaceContainer else cs.surfaceContainerLow,
        HiShapeTokens.Medium,
    ).padding(horizontal = 8.dp, vertical = 4.dp)
}

@Composable
private fun FloatingToggle(@StringRes label: Int, icon: ImageVector, selected: Boolean, onToggle: (Boolean) -> Unit) {
    FilterChip(
        selected = selected,
        onClick = { onToggle(!selected) },
        border = if (HiTheme.state.eInkMode) FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = HiEInkTokens.WireframeBorder,
            selectedBorderColor = HiEInkTokens.InkBlack,
            selectedBorderWidth = 1.5.dp,
        ) else FilterChipDefaults.filterChipBorder(enabled = true, selected = selected),
        leadingIcon = { Icon(if (selected) Icons.Rounded.Check else icon, null, Modifier.size(18.dp)) },
        label = { Text(stringResource(label)) },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderSlider(
    state: SliderState,
    label: String,
    display: String,
    modifier: Modifier,
    showTicks: Boolean = false,
    onPreview: (Float) -> Unit = {},
    commit: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    Slider(
        state = state,
        interactionSource = interaction,
        thumb = {
            Box(Modifier.height(48.dp), contentAlignment = Alignment.Center) {
                SliderDefaults.Thumb(interactionSource = interaction)
            }
        },
        onValueChange = {
            state.value = it
            onPreview(it)
        },
        onValueChangeFinished = commit,
        colors = SliderDefaults.colors(
            activeTickColor = if (showTicks) cs.onPrimary else Color.Transparent,
            inactiveTickColor = if (showTicks) cs.primary else Color.Transparent,
            inactiveTrackColor = if (HiTheme.state.eInkMode) HiEInkTokens.InactiveTrack else cs.surfaceContainerHighest,
        ),
        // Material 滑块的触控区向两侧延伸，保留与加减键之间的间隔。
        modifier = modifier.padding(horizontal = 12.dp)
            .semantics { contentDescription = label; stateDescription = display },
    )
}

@Composable
internal fun ReaderControlLabel(label: String, display: String, sample: (@Composable () -> Unit)? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
        sample?.invoke()
        Text(
            display,
            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderStepSlider(
    label: String,
    value: Int,
    range: IntRange,
    step: Int = 5,
    display: String = "$value%",
    sample: (@Composable () -> Unit)? = null,
    accessibleLabel: String = label,
    fontSize: Boolean = false,
    change: (Int) -> Unit,
    commit: () -> Unit,
) {
    val state = remember(range, step) {
        SliderState(value.toFloat(), (range.last - range.first) / step - 1, range.first.toFloat()..range.last.toFloat())
    }
    if (!state.isDragging && state.value != value.toFloat()) state.value = value.toFloat()
    val less = stringResource(R.string.reader_less, accessibleLabel)
    val more = stringResource(R.string.reader_more, accessibleLabel)
    ReaderControlLabel(label, display, sample)
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(
            { change((value - step).coerceIn(range)); commit() },
            Modifier.size(48.dp).semantics { contentDescription = less }, enabled = value > range.first,
        ) { Text(if (fontSize) "A−" else "−", style = MaterialTheme.typography.titleMedium) }
        ReaderSlider(
            state, accessibleLabel, display, Modifier.weight(1f),
            showTicks = (range.last - range.first) / step <= 4,
            onPreview = { change((range.first + ((it - range.first) / step).roundToInt() * step).coerceIn(range)) },
            commit = commit,
        )
        IconButton(
            { change((value + step).coerceIn(range)); commit() },
            Modifier.size(48.dp).semantics { contentDescription = more }, enabled = value < range.last,
        ) { Text(if (fontSize) "A+" else "＋", style = MaterialTheme.typography.titleMedium) }
    }
}
