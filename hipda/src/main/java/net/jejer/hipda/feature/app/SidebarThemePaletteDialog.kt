package net.jejer.hipda.feature.app

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import net.jejer.hipda.R
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.DarkBackground
import net.jejer.hipda.data.settings.LightBackground
import net.jejer.hipda.data.settings.ThemeMode
import net.jejer.hipda.feature.common.HiThemeSettingsAdapter
import net.jejer.hipda.ui.designsystem.HiColorPresets
import net.jejer.hipda.ui.designsystem.HiLightBackground
import net.jejer.hipda.ui.designsystem.HiNgClassicTokens
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.contrastingContent
import net.jejer.hipda.ui.designsystem.feedback.hiListItemPressIndication
import net.jejer.hipda.ui.designsystem.feedback.hiPressScale
import net.jejer.hipda.ui.designsystem.hiColorSchemeFromSeed
import net.jejer.hipda.ui.designsystem.toLightBackground

/**
 * 侧边栏调色盘快捷弹窗（参考 NG 原版布局与交互，所有改动实时生效并持久化）：
 * - 顶部三态主题按钮：浅色主题 / 跟随系统 / 深色主题；
 * - 当前生效的背景档位：深色三档、浅色五档，墨水屏隐藏；
 * - 浅色主题色调：5 列色块网格（含 Android 12+ 跟随壁纸快捷开关）；
 * - 底部：导航栏着色开关（顶部状态栏与底部虚拟导航栏统一实色着色）+ 完成按钮。
 */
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
    val effectiveSeedId = HiThemeSettingsAdapter.selectedPresetId(settings.themeSeed, isDynamicColorSupported)
    val isWallpaperActive = effectiveSeedId == null

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = HiShapeTokens.Large,
            color = if (eInkMode) HiEInkTokens.PaperWhite else cs.surfaceContainerHigh,
            border = if (eInkMode) androidx.compose.foundation.BorderStroke(1.25.dp, HiEInkTokens.WireframeBorder) else null,
            tonalElevation = if (eInkMode) 0.dp else 6.dp,
            shadowElevation = if (eInkMode) 0.dp else 8.dp,
            modifier = Modifier
                .padding(horizontal = 20.dp, vertical = 24.dp)
                .widthIn(min = 280.dp, max = 400.dp)
                .fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // 1. 顶部三态主题按钮
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ThemeModeTile(
                        label = stringResource(R.string.settings_theme_light),
                        selected = settings.themeMode == ThemeMode.LIGHT,
                        containerColor = Color.White,
                        contentColor = Color(0xFF1F1F1F),
                        onClick = { onSelectThemeMode(ThemeMode.LIGHT) },
                        modifier = Modifier.weight(1f),
                    )
                    ThemeModeTile(
                        label = stringResource(R.string.settings_theme_system),
                        selected = settings.themeMode == ThemeMode.SYSTEM,
                        containerColor = cs.primary,
                        contentColor = cs.onPrimary,
                        onClick = { onSelectThemeMode(ThemeMode.SYSTEM) },
                        modifier = Modifier.weight(1f),
                    )
                    ThemeModeTile(
                        label = stringResource(R.string.settings_theme_dark),
                        selected = settings.themeMode == ThemeMode.DARK,
                        containerColor = Color(0xFF101215),
                        contentColor = Color.White,
                        onClick = { onSelectThemeMode(ThemeMode.DARK) },
                        modifier = Modifier.weight(1f),
                    )
                }

                // 墨水屏固定黑白纸面，普通模式只展示当前生效的背景档位（含跟随系统）。
                if (HiTheme.state.eInkMode) {
                    Surface(
                        shape = HiShapeTokens.Medium,
                        color = HiEInkTokens.PaperWhite,
                        border = BorderStroke(1.dp, HiEInkTokens.WireframeBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_eink_color_override_notice),
                            style = MaterialTheme.typography.bodySmall,
                            color = HiEInkTokens.InkBlack,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                    }
                } else {
                    if (HiTheme.state.darkTheme) {
                        BackgroundSelector(
                            title = stringResource(R.string.settings_dark_background_title),
                            options = remember {
                                listOf(
                                    Triple(DarkBackground.GRAY, R.string.settings_dark_background_gray, Color(0xFF282B30)),
                                    Triple(DarkBackground.DARK, R.string.settings_dark_background_dark, Color(0xFF141619)),
                                    Triple(DarkBackground.PURE_BLACK, R.string.settings_dark_background_pure_black, Color.Black),
                                )
                            },
                            current = settings.darkBackground,
                            onSelect = onSelectDarkBackground,
                        )
                    } else {
                        BackgroundSelector(
                            title = stringResource(R.string.settings_light_background_title),
                            options = remember(cs.primary) {
                                val base = hiColorSchemeFromSeed(cs.primary, darkTheme = false)
                                listOf(
                                    Triple(LightBackground.NG_CLASSIC, R.string.settings_light_background_ng_classic, HiNgClassicTokens.TopBarBackground),
                                    Triple(LightBackground.STANDARD, R.string.settings_light_background_standard, base.surface),
                                    Triple(LightBackground.PURE_WHITE, R.string.settings_light_background_pure_white, Color.White),
                                    Triple(LightBackground.WARM_PAPER, R.string.settings_light_background_warm_paper, base.toLightBackground(HiLightBackground.WARM_PAPER).surface),
                                    Triple(LightBackground.PALE_GREEN, R.string.settings_light_background_pale_green, base.toLightBackground(HiLightBackground.PALE_GREEN).surface),
                                )
                            },
                            current = settings.lightBackground,
                            onSelect = onSelectLightBackground,
                        )
                    }
                }

                // 3. 浅色/强调主题色板（5 列方圆角色块，参考 NG 原版）
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.settings_palette_dialog_light_themes),
                            style = MaterialTheme.typography.labelLarge,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        if (isDynamicColorSupported) {
                            FilterChip(
                                selected = isWallpaperActive,
                                onClick = {
                                    onSelectThemeSeed(if (isWallpaperActive) HiColorPresets.Brand.id else AppSettings.THEME_SEED_WALLPAPER)
                                },
                                border = if (eInkMode) FilterChipDefaults.filterChipBorder(
                                    enabled = true, selected = isWallpaperActive,
                                    borderColor = HiEInkTokens.WireframeBorder,
                                    selectedBorderColor = HiEInkTokens.InkBlack,
                                    selectedBorderWidth = 1.5.dp,
                                ) else FilterChipDefaults.filterChipBorder(enabled = true, selected = isWallpaperActive),
                                label = { Text(stringResource(R.string.settings_theme_color_wallpaper), style = MaterialTheme.typography.labelSmall) },
                            )
                        }
                    }
                    val rows = remember { HiColorPresets.ALL.chunked(5) }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .alpha(if (isWallpaperActive) 0.55f else 1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        rows.forEach { rowPresets ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                rowPresets.forEach { preset ->
                                    val isSelected = effectiveSeedId == preset.id
                                    val interaction = remember { MutableInteractionSource() }
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(36.dp)
                                            .clip(HiShapeTokens.Small)
                                            .background(preset.color)
                                            .border(
                                                width = if (isSelected) 2.dp else 0.5.dp,
                                                color = if (isSelected) cs.onSurface else cs.outlineVariant.copy(alpha = 0.45f),
                                                shape = HiShapeTokens.Small,
                                            )
                                            .clickable(interaction, hiListItemPressIndication()) {
                                                onSelectThemeSeed(preset.id)
                                            }
                                            .hiPressScale(interaction)
                                            .semantics {
                                                contentDescription = preset.label
                                                selected = isSelected
                                                role = Role.RadioButton
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (isSelected) {
                                            Icon(Icons.Rounded.Check, null, tint = preset.color.contrastingContent(), modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                                repeat(5 - rowPresets.size) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }

                // 4. 墨水屏模式快捷开关 + 底部导航栏着色开关 + 完成按钮
                if (onToggleEInkMode != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(HiShapeTokens.Small)
                            .clickable(role = Role.Switch) { onToggleEInkMode(!settings.eInkModeEnabled) }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.settings_eink_mode_title),
                                style = MaterialTheme.typography.bodyMedium,
                                color = cs.onSurface,
                            )
                        }
                        Switch(checked = settings.eInkModeEnabled, onCheckedChange = null)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(HiShapeTokens.Small)
                            .clickable(role = Role.Switch) { onToggleNavBarTinted(!settings.navBarTinted) }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_nav_bar_tinted_title),
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurface,
                        )
                        Switch(checked = settings.navBarTinted, onCheckedChange = null)
                    }
                    Button(
                        onClick = onDismiss,
                        shape = HiShapeTokens.Small,
                        modifier = Modifier.defaultMinSize(minWidth = 72.dp, minHeight = 40.dp),
                    ) {
                        Text(stringResource(R.string.settings_palette_dialog_done))
                    }
                }
            }
        }
    }
}

@Composable
private fun ThemeModeTile(
    label: String,
    selected: Boolean,
    containerColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val eInkMode = HiTheme.state.eInkMode
    val interaction = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        shape = HiShapeTokens.Small,
        color = containerColor,
        contentColor = contentColor,
        shadowElevation = if (eInkMode) 0.dp else if (selected) 3.dp else 1.dp,
        border = if (selected) {
            androidx.compose.foundation.BorderStroke(1.5.dp, cs.primary)
        } else {
            androidx.compose.foundation.BorderStroke(0.5.dp, cs.outlineVariant.copy(alpha = 0.6f))
        },
        interactionSource = interaction,
        modifier = modifier
            .height(42.dp)
            .hiPressScale(interaction)
            .semantics {
                this.selected = selected
                role = Role.RadioButton
            },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
        ) {
            if (selected) {
                Icon(Icons.Rounded.Check, null, modifier = Modifier.size(15.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                ),
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun <T> BackgroundSelector(
    title: String,
    options: List<Triple<T, Int, Color>>,
    current: T,
    onSelect: (T) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = cs.onSurfaceVariant,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            options.forEach { (bg, labelRes, swatchColor) ->
                val isSelected = current == bg
                val label = stringResource(labelRes)
                val interaction = remember { MutableInteractionSource() }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(HiShapeTokens.Small)
                        .clickable(interaction, hiListItemPressIndication(), role = Role.RadioButton) {
                            onSelect(bg)
                        }
                        .hiPressScale(interaction)
                        .semantics {
                            contentDescription = label
                            selected = isSelected
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(38.dp)
                            .clip(HiShapeTokens.Small)
                            .background(swatchColor)
                            .border(
                                width = if (isSelected) 2.dp else 0.75.dp,
                                color = if (isSelected) cs.primary else cs.outlineVariant,
                                shape = HiShapeTokens.Small,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isSelected) {
                            Icon(Icons.Rounded.Check, null, tint = swatchColor.contrastingContent(), modifier = Modifier.size(18.dp))
                        }
                    }
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isSelected) cs.primary else cs.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
