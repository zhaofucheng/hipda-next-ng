package net.jejer.hipda.feature.common

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.roundToInt
import net.jejer.hipda.R
import net.jejer.hipda.data.readlater.ReadLaterStore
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
data class ReaderButtons(val scalePercent: Int = 100, val transparency: Int = 50) {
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
                    Modifier.clickable(enabled = !dragging, role = Role.Button, onClick = onClick)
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
    fun commit() = controller.onSetFloatingControls(style.scalePercent, style.transparency)
    Column(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 10.dp),
    ) {
        if (!compact) Text(stringResource(R.string.reader_buttons), style = MaterialTheme.typography.titleMedium)
        val glass = rememberHiGlassState()
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .clip(HiShapeTokens.Medium)
                .border(
                    width = if (eInkMode) 1.dp else 0.75.dp,
                    color = if (eInkMode) HiEInkTokens.WireframeBorder else cs.outlineVariant.copy(alpha = 0.75f),
                    shape = HiShapeTokens.Medium,
                ),
        ) {
            val previewHeight = if (short && maxWidth >= 350.dp) 196.dp else 228.dp
            Box(Modifier.fillMaxWidth().height(previewHeight)) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .hiGlassSource(glass)
                        .background(cs.surface)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            Modifier
                                .size(8.dp)
                                .background(if (eInkMode) HiEInkTokens.InkBlack else cs.primary, CircleShape),
                        )
                        Text(
                            text = "1楼 · 山海之间 · 刚刚",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    // 高对比度真实正文穿过待读与翻屏胶囊下方，让透明度变化在浅色和纯黑主题下都一眼可见。
                    Text(
                        text = stringResource(R.string.reader_preview_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurface,
                        maxLines = if (short) 2 else 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    // 底部高对比双色样张条置于底部工具栏后方，0% 实色、50% 磨砂、80% 高透一目了然。
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .clip(HiShapeTokens.Small)
                            .then(
                                if (eInkMode) {
                                    Modifier
                                        .background(HiEInkTokens.PaperWhite)
                                        .border(1.dp, HiEInkTokens.WireframeBorder, HiShapeTokens.Small)
                                } else {
                                    Modifier.background(
                                        Brush.linearGradient(
                                            listOf(cs.primaryContainer, cs.tertiaryContainer),
                                        ),
                                    )
                                },
                            ),
                    ) {
                        if (!eInkMode) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .align(Alignment.TopCenter)
                                    .background(cs.primary.copy(alpha = 0.32f)),
                            )
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = stringResource(R.string.reader_example),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = if (eInkMode) HiEInkTokens.InkBlack else cs.onPrimaryContainer,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "回复 · 引用 · 翻页透明效果对比",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (eInkMode) HiEInkTokens.InkBlack else cs.onPrimaryContainer.copy(alpha = 0.9f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                ReadLaterFloatingPill(
                    count = 3,
                    buttons = style,
                    iconColorId = readLaterColorId,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 10.dp, bottom = 22.dp),
                )
                CompositionLocalProvider(LocalFloatingRefreshConfig provides FloatingRefreshConfig(enabled = true, pagingEnabled = true, xRatio = 1f, yRatio = 0.06f)) {
                    HiFloatingRefreshButton(false, {}, onPageUp = {}, onPageDown = {}, buttons = style, preview = true)
                }
                ThreadBottomToolbar(3, 12, glass, false, false, {}, {}, {}, buttons = style, preview = true)
            }
        }
        if (controller.onToggleFloatingRefresh != null || controller.onToggleFloatingPaging != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                controller.onToggleFloatingRefresh?.let { onToggle ->
                    val enabled = controller.floatingRefreshEnabled == true
                    val chipBorder = if (eInkMode) {
                        FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = enabled,
                            borderColor = HiEInkTokens.WireframeBorder,
                            selectedBorderColor = HiEInkTokens.InkBlack,
                            selectedBorderWidth = 1.5.dp,
                        )
                    } else FilterChipDefaults.filterChipBorder(enabled = true, selected = enabled)
                    FilterChip(
                        selected = enabled,
                        onClick = { onToggle(!enabled) },
                        border = chipBorder,
                        leadingIcon = {
                            Icon(
                                imageVector = if (enabled) Icons.Rounded.Check else Icons.Rounded.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        label = { Text(stringResource(R.string.reader_toggle_floating_refresh), maxLines = 1) },
                    )
                }
                controller.onToggleFloatingPaging?.let { onToggle ->
                    val enabled = controller.floatingPagingEnabled == true
                    val chipBorder = if (eInkMode) {
                        FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = enabled,
                            borderColor = HiEInkTokens.WireframeBorder,
                            selectedBorderColor = HiEInkTokens.InkBlack,
                            selectedBorderWidth = 1.5.dp,
                        )
                    } else FilterChipDefaults.filterChipBorder(enabled = true, selected = enabled)
                    FilterChip(
                        selected = enabled,
                        onClick = { onToggle(!enabled) },
                        border = chipBorder,
                        leadingIcon = {
                            Icon(
                                imageVector = if (enabled) Icons.Rounded.Check else Icons.Rounded.KeyboardArrowUp,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        label = { Text(stringResource(R.string.reader_toggle_floating_paging), maxLines = 1) },
                    )
                }
            }
        }
        PercentControl(
            stringResource(R.string.reader_size), style.scalePercent, 80..120,
            change = { style = style.copy(scalePercent = it) }, commit = ::commit,
        )
        PercentControl(
            stringResource(R.string.reader_alpha), style.transparency, 0..80, !eInkMode,
            change = { style = style.copy(transparency = it) }, commit = ::commit,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.reader_clear), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            Text(stringResource(R.string.reader_transparent), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(if (eInkMode) R.string.reader_ink_hint else R.string.reader_button_hint),
                Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
            )
            TextButton(onClick = { style = ReaderButtons(); commit() }) {
                Text(stringResource(if (compact) R.string.typography_reset_defaults else R.string.reader_reset))
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(HiShapeTokens.Medium)
                .background(if (eInkMode) HiEInkTokens.PaperWhite else cs.surfaceContainerLow)
                .then(
                    if (eInkMode) Modifier.border(1.dp, HiEInkTokens.WireframeBorder, HiShapeTokens.Medium)
                    else Modifier,
                )
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "• ${stringResource(R.string.reader_tips_page_arrows)}",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
            Text(
                text = "• ${stringResource(R.string.reader_tips_floating_dock)}",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PercentControl(label: String, value: Int, range: IntRange, enabled: Boolean = true, change: (Int) -> Unit, commit: () -> Unit) {
    val state = remember(range) { SliderState(value.toFloat(), (range.last - range.first) / 5 - 1, range.first.toFloat()..range.last.toFloat()) }
    if (!state.isDragging && state.value != value.toFloat()) state.value = value.toFloat()
    val less = stringResource(R.string.reader_less, label)
    val more = stringResource(R.string.reader_more, label)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text("$value%", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton({ change(value - 5); commit() }, Modifier.semantics { contentDescription = less }, enabled && value > range.first) { Text("−") }
        val eInkMode = HiTheme.state.eInkMode
        Slider(
            state = state, enabled = enabled,
            onValueChange = { state.value = it; change(((it / 5).roundToInt() * 5).coerceIn(range)) },
            onValueChangeFinished = commit,
            colors = if (eInkMode) SliderDefaults.colors(inactiveTrackColor = HiEInkTokens.SubtleDivider) else SliderDefaults.colors(),
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp).heightIn(min = 48.dp)
                .semantics { contentDescription = label; stateDescription = "$value%" },
        )
        IconButton({ change(value + 5); commit() }, Modifier.semantics { contentDescription = more }, enabled && value < range.last) { Text("＋") }
    }
}
