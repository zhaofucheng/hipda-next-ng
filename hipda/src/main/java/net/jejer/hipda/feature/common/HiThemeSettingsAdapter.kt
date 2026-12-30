package net.jejer.hipda.feature.common

import androidx.compose.runtime.Immutable
import net.jejer.hipda.data.settings.*
import net.jejer.hipda.ui.designsystem.*

@Immutable
data class HiThemeConfig(
    val themeMode: HiThemeMode,
    val pureBlack: Boolean,
    val darkBackground: HiDarkBackground = if (pureBlack) HiDarkBackground.PURE_BLACK else HiDarkBackground.DARK,
    val seed: HiThemeSeed,
    val fontSizeStep: HiFontSizeStep,
    val lineHeightPreset: HiLineHeightPreset,
    val titleFontSizeSp: Int = AppSettings.DEFAULT_TITLE_FONT_SIZE_SP,
    val bodyFontSizeSp: Int = AppSettings.DEFAULT_BODY_FONT_SIZE_SP,
    val lineHeightMultiplier: Float = AppSettings.DEFAULT_LINE_HEIGHT_MULTIPLIER,
    val lightBackground: HiLightBackground = HiLightBackground.NG_CLASSIC,
    val navBarTinted: Boolean = false,
    val eInkMode: Boolean = false,
    val eInkBoldText: Boolean = true,
    val showAvatars: Boolean = true,
    val threadListLayout: HiThreadListLayout,
    val threadListOrder: HiThreadListOrder = HiThreadListOrder.AUTHOR_TOP,
    val threadListZebra: Boolean,
)

internal fun DarkBackground.toHiBackground(): HiDarkBackground = when (this) {
    DarkBackground.GRAY -> HiDarkBackground.GRAY
    DarkBackground.DARK -> HiDarkBackground.DARK
    DarkBackground.PURE_BLACK -> HiDarkBackground.PURE_BLACK
}

internal fun LightBackground.toHiBackground(): HiLightBackground = when (this) {
    LightBackground.NG_CLASSIC -> HiLightBackground.NG_CLASSIC
    LightBackground.STANDARD -> HiLightBackground.STANDARD
    LightBackground.PURE_WHITE -> HiLightBackground.PURE_WHITE
    LightBackground.WARM_PAPER -> HiLightBackground.WARM_PAPER
    LightBackground.PALE_GREEN -> HiLightBackground.PALE_GREEN
}

/** 无损适配层：将 [AppSettings] 映射到设计系统 `HiTheme` 参数。 */
object HiThemeSettingsAdapter {
    fun toThemeConfig(settings: AppSettings): HiThemeConfig {
        val darkBg = settings.darkBackground.toHiBackground()
        return HiThemeConfig(
            themeMode = when (settings.themeMode) {
                ThemeMode.SYSTEM -> HiThemeMode.SYSTEM
                ThemeMode.LIGHT -> HiThemeMode.LIGHT
                ThemeMode.DARK -> HiThemeMode.DARK
            },
            pureBlack = darkBg == HiDarkBackground.PURE_BLACK,
            darkBackground = darkBg,
            seed = resolveThemeSeed(settings.themeSeed),
            fontSizeStep = resolveFontSizeStep(settings.fontStep),
            lineHeightPreset = when (settings.lineSpacing) {
                LineSpacing.COMPACT -> HiLineHeightPreset.COMPACT
                LineSpacing.STANDARD -> HiLineHeightPreset.STANDARD
                LineSpacing.LOOSE -> HiLineHeightPreset.RELAXED
            },
            titleFontSizeSp = settings.titleFontSizeSp,
            bodyFontSizeSp = settings.bodyFontSizeSp,
            lineHeightMultiplier = settings.lineHeightMultiplier,
            lightBackground = settings.lightBackground.toHiBackground(),
            navBarTinted = settings.navBarTinted,
            eInkMode = settings.eInkModeEnabled,
            eInkBoldText = settings.eInkBoldText,
            showAvatars = settings.showAvatars,
            threadListLayout = when (settings.threadListLayout) {
                ThreadListLayout.STANDARD -> HiThreadListLayout.STANDARD
                ThreadListLayout.AVATAR -> HiThreadListLayout.AVATAR
            },
            threadListOrder = when (settings.threadListOrder) {
                ThreadListOrder.AUTHOR_TOP -> HiThreadListOrder.AUTHOR_TOP
                ThreadListOrder.TITLE_TOP -> HiThreadListOrder.TITLE_TOP
            },
            threadListZebra = settings.threadListZebra,
        )
    }

    fun resolveThemeSeed(themeSeed: String): HiThemeSeed {
        val trimmed = themeSeed.trim()
        if (trimmed.equals(AppSettings.THEME_SEED_WALLPAPER, ignoreCase = true)) return HiThemeSeed.Wallpaper
        return HiColorPresets.findById(trimmed)?.toSeed() ?: HiColorPresets.Brand.toSeed()
    }

    /** 仅在系统动态取色生效时没有选中的预设。 */
    internal fun selectedPresetId(themeSeed: String, isDynamicColorSupported: Boolean): String? {
        val seed = resolveThemeSeed(themeSeed).effectiveSeed(isDynamicColorSupported)
        return (seed as? HiThemeSeed.ColorSeed)?.id
    }

    /** `AppSettings.fontStep` 为 0..9（默认 2），映射至 `HiFontSizeStep.level` 1..10（默认 STEP_3）。 */
    fun resolveFontSizeStep(fontStep: Int): HiFontSizeStep =
        HiFontSizeStep.fromLevel(fontStep.coerceIn(AppSettings.MIN_FONT_STEP, AppSettings.MAX_FONT_STEP) + 1)
}
