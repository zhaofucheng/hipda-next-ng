package net.jejer.hipda.feature.app

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import net.jejer.hipda.R
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.DarkBackground
import net.jejer.hipda.data.settings.LightBackground
import net.jejer.hipda.data.settings.ThemeMode
import net.jejer.hipda.feature.common.identityAccentOn
import net.jejer.hipda.feature.common.toHiBackground
import net.jejer.hipda.feature.settings.SwitchSettingRow
import net.jejer.hipda.feature.settings.ThemeModeSelectorBlock
import net.jejer.hipda.feature.settings.ThemeSeedSelectorBlock
import net.jejer.hipda.feature.settings.darkBackgroundOptions
import net.jejer.hipda.feature.settings.lightBackgroundOptions
import net.jejer.hipda.ui.designsystem.HiCappedFontScale
import net.jejer.hipda.ui.designsystem.HiDarkBackground
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiLightBackground
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.HiThemeSeed
import net.jejer.hipda.ui.designsystem.contrastingContent
import net.jejer.hipda.ui.designsystem.feedback.hiListItemPressIndication
import net.jejer.hipda.ui.designsystem.feedback.hiPressScale
import net.jejer.hipda.ui.designsystem.feedback.rememberHiHaptics
import net.jejer.hipda.ui.designsystem.hiAccent
import net.jejer.hipda.ui.designsystem.hiFloatingSurface
import net.jejer.hipda.ui.designsystem.rememberHiPaletteBase
import net.jejer.hipda.ui.designsystem.withBackgroundStyle

/** 快捷调色盘与设置共用主题和选色控件，只预览当前明暗模式的背景。 */
@Composable
internal fun SidebarThemePaletteDialog(
    settings: AppSettings,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onSelectDarkBackground: (DarkBackground) -> Unit,
    onSelectLightBackground: (LightBackground) -> Unit,
    onSelectThemeSeed: (String) -> Unit,
    onToggleNavBarTinted: (Boolean) -> Unit,
    onToggleEInkMode: ((Boolean) -> Unit)? = null,
    onDismiss: () -> Unit,
    isDynamicColorSupported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
) {
    val cs = MaterialTheme.colorScheme
    val eInkMode = HiTheme.state.eInkMode

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = HiShapeTokens.Large,
            color = cs.hiFloatingSurface(),
            border = when {
                eInkMode -> BorderStroke(1.dp, HiEInkTokens.WireframeBorder)
                HiTheme.state.darkTheme -> BorderStroke(1.dp, cs.outlineVariant)
                else -> null
            },
            shadowElevation = if (eInkMode) 0.dp else 8.dp,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 20.dp).widthIn(max = 400.dp).fillMaxWidth(),
        ) {
            Column(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    if (eInkMode) {
                        Text(
                            stringResource(R.string.settings_eink_color_override_notice),
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurface,
                            modifier = Modifier.padding(16.dp),
                        )
                    } else {
                        ThemeModeSelectorBlock(settings.themeMode, onSelectThemeMode)
                        PaletteBackgrounds(settings, onSelectDarkBackground, onSelectLightBackground)
                        ThemeSeedSelectorBlock(settings.themeSeed, isDynamicColorSupported, onSelectThemeSeed, compact = true)
                        HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), color = cs.outlineVariant)
                        SwitchSettingRow(stringResource(R.string.settings_nav_bar_tinted_title), null, settings.navBarTinted, onToggleNavBarTinted)
                    }
                }
                HorizontalDivider(color = cs.outlineVariant)
                Row(
                    Modifier.fillMaxWidth().padding(end = 16.dp, top = 4.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onToggleEInkMode != null) {
                        Box(Modifier.weight(1f)) {
                            SwitchSettingRow(stringResource(R.string.settings_eink_mode_title), null, settings.eInkModeEnabled, onToggleEInkMode)
                        }
                    }
                    val accent = cs.hiAccent()
                    Button(
                        onClick = onDismiss,
                        colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = accent.contrastingContent()),
                        shape = HiShapeTokens.Small,
                        modifier = Modifier.defaultMinSize(minWidth = 72.dp, minHeight = 44.dp),
                    ) {
                        Text(stringResource(R.string.settings_palette_dialog_done))
                    }
                }
            }
        }
    }
}

@Composable
private fun PaletteBackgrounds(
    settings: AppSettings,
    onSelectDark: (DarkBackground) -> Unit,
    onSelectLight: (LightBackground) -> Unit,
) {
    val theme = HiTheme.state
    val base = rememberHiPaletteBase(theme.seed, theme.darkTheme)
    val seed = (theme.seed as? HiThemeSeed.ColorSeed)?.color
    if (theme.darkTheme) {
        BackgroundSelector(
            title = stringResource(R.string.settings_dark_background_title),
            options = remember(base, seed) {
                darkBackgroundOptions.map { (bg, label) ->
                    Triple(bg, label, base.withBackgroundStyle(true, HiLightBackground.STANDARD, bg.toHiBackground(), seed))
                }
            },
            current = settings.darkBackground,
            onSelect = onSelectDark,
        )
    } else {
        BackgroundSelector(
            title = stringResource(R.string.settings_light_background_title),
            options = remember(base, seed) {
                lightBackgroundOptions.map { (bg, label) ->
                    Triple(bg, label, base.withBackgroundStyle(false, bg.toHiBackground(), HiDarkBackground.DARK, seed))
                }
            },
            current = settings.lightBackground,
            onSelect = onSelectLight,
        )
    }
}

@Composable
private fun <T> BackgroundSelector(
    title: String,
    options: List<Triple<T, Int, ColorScheme>>,
    current: T,
    onSelect: (T) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val haptics = rememberHiHaptics()
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = cs.onSurface)
        HiCappedFontScale {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val minWidth = with(LocalDensity.current) { 48.sp.toDp().coerceAtLeast(48.dp) }
                val capacity = ((maxWidth + 6.dp) / (minWidth + 6.dp)).toInt().coerceIn(1, options.size)
                // 放不下时平均分配每行，避免最后一行单独一项。
                val rows = (options.size + capacity - 1) / capacity
                val columns = (options.size + rows - 1) / rows
                val width = with(LocalDensity.current) {
                    ((maxWidth.roundToPx() - 6.dp.roundToPx() * (columns - 1)) / columns).toDp()
                }
                FlowRow(
                    Modifier.fillMaxWidth().selectableGroup(),
                    maxItemsInEachRow = columns,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    options.forEach { (bg, labelRes, swatch) ->
                        val selected = current == bg
                        val label = stringResource(labelRes)
                        val interaction = remember { MutableInteractionSource() }
                        Column(
                            modifier = Modifier.width(width).clip(HiShapeTokens.Small)
                                .selectable(selected, interaction, hiListItemPressIndication(), role = Role.RadioButton) {
                                    if (!selected) {
                                        haptics.tap()
                                        onSelect(bg)
                                    }
                                }
                                .hiPressScale(interaction)
                                .semantics { contentDescription = label },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            BackgroundPreview(swatch, selected)
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selected) cs.onSurface else cs.onSurfaceVariant,
                                maxLines = 2,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BackgroundPreview(scheme: ColorScheme, selected: Boolean) {
    val cs = MaterialTheme.colorScheme
    val authorColor = scheme.identityAccentOn(scheme.background)
    Box(
        Modifier.fillMaxWidth().height(50.dp).clip(HiShapeTokens.Small)
            .background(scheme.background)
            .drawBehind {
                val gap = 6.dp.toPx()
                val w = size.width - gap * 2f
                val radius = CornerRadius(2.dp.toPx())
                drawRect(scheme.surfaceContainer, size = Size(size.width, 15.dp.toPx()))
                drawRoundRect(scheme.onSurface, Offset(gap, 7.dp.toPx()), Size(w * 0.42f, 2.dp.toPx()), radius)
                drawRoundRect(authorColor, Offset(gap, 20.dp.toPx()), Size(w * 0.48f, 3.dp.toPx()), radius)
                drawRoundRect(scheme.onSurfaceVariant, Offset(gap, 27.dp.toPx()), Size(w, 2.dp.toPx()), radius)
                drawRoundRect(scheme.outline, Offset(gap, 32.dp.toPx()), Size(w * 0.68f, 2.dp.toPx()), radius)
                drawRoundRect(scheme.secondaryContainer, Offset(gap, 38.dp.toPx()), Size(w, 7.dp.toPx()), radius)
            }
            .border(if (selected) 2.dp else 1.dp, if (selected) cs.onSurface else cs.outlineVariant, HiShapeTokens.Small),
    ) {
        if (selected) {
            Icon(
                Icons.Rounded.Check, null, tint = scheme.surfaceContainer.contrastingContent(),
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 4.dp).size(14.dp),
            )
        }
    }
}
