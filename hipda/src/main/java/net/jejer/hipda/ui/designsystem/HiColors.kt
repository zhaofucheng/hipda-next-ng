package net.jejer.hipda.ui.designsystem

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** 主题明暗模式，默认跟随系统。 */
enum class HiThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
}

/** 深色模式背景深度三档：柔和深灰 / 经典暗黑 / OLED 纯黑。 */
enum class HiDarkBackground {
    GRAY,
    DARK,
    PURE_BLACK,
}

/** 浅色模式护眼背景档位，仅重映射浅色中性表面色阶；`NG_CLASSIC` 为经典 HiPDA·NG 白蓝高层次风格。 */
enum class HiLightBackground {
    NG_CLASSIC,
    STANDARD,
    PURE_WHITE,
    WARM_PAPER,
    PALE_GREEN,
}

/** HiPDA·NG 经典白视觉令牌（精确对照 `GreenSkinMonster/hipda` `res/values/colors.xml`）。 */
object HiNgClassicTokens {
    val WindowBackground = Color(0xFFFFFFFF)
    val TopBarBackground = Color(0xFFF5F5F5)
    val TextPrimary = Color(0xFF111111)
    val TextVisited = Color(0xFF929292)
    val TextSecondary = Color(0xFF6E6E6E)
    val BrandBlue = Color(0xFF33B6EA)
    val ListDivider = Color(0x38C0C0C0)
    val TopBarDivider = Color(0xFFE0E0E0)
    val QuoteBackground = Color(0xFFF6F7F9)
    val FloorBadgeBackground = Color(0x2AC0C0C0)
}

/** 墨水屏（E-Ink）高对比纯黑白线框令牌：零浅灰色块防 16 阶灰阶抖动残影，细实线分隔。 */
object HiEInkTokens {
    val PaperWhite = Color(0xFFFFFFFF)
    val InkBlack = Color(0xFF000000)
    val InkVisited = Color(0xFF666666)
    val InkSecondary = Color(0xFF444444)
    val InkStrongSecondary = Color(0xFF222222)
    fun visitedText(bold: Boolean): Color = if (bold) InkSecondary else InkVisited
    val WireframeBorder = Color(0xFF1A1A1A)
    val ReadingDivider = Color(0xFF666666)
    val SubtleDivider = Color(0xFF333333)
    val InactiveTrack = Color(0xFF888888)
}

/** 墨水屏下为无边框容器按钮提供清晰细黑框，普通主题返回 `null`。 */
fun hiTonalButtonBorder(eInkMode: Boolean): BorderStroke? =
    if (eInkMode) BorderStroke(1.dp, HiEInkTokens.WireframeBorder) else null

/** 墨水屏（E-Ink）专用纯黑白高对比 [ColorScheme]：所有容器表面均为纯白，靠清晰黑框区分层级。 */
fun hiEInkColorScheme(boldInk: Boolean = true): ColorScheme = lightColorScheme(
    primary = HiEInkTokens.InkBlack,
    onPrimary = HiEInkTokens.PaperWhite,
    primaryContainer = HiEInkTokens.PaperWhite,
    onPrimaryContainer = HiEInkTokens.InkBlack,
    inversePrimary = HiEInkTokens.PaperWhite,
    secondary = HiEInkTokens.InkBlack,
    onSecondary = HiEInkTokens.PaperWhite,
    secondaryContainer = HiEInkTokens.PaperWhite,
    onSecondaryContainer = HiEInkTokens.InkBlack,
    tertiary = HiEInkTokens.InkBlack,
    onTertiary = HiEInkTokens.PaperWhite,
    tertiaryContainer = HiEInkTokens.PaperWhite,
    onTertiaryContainer = HiEInkTokens.InkBlack,
    background = HiEInkTokens.PaperWhite,
    onBackground = HiEInkTokens.InkBlack,
    surface = HiEInkTokens.PaperWhite,
    onSurface = HiEInkTokens.InkBlack,
    surfaceVariant = HiEInkTokens.PaperWhite,
    onSurfaceVariant = if (boldInk) HiEInkTokens.InkStrongSecondary else HiEInkTokens.InkSecondary,
    surfaceTint = HiEInkTokens.PaperWhite,
    inverseSurface = HiEInkTokens.InkBlack,
    inverseOnSurface = HiEInkTokens.PaperWhite,
    error = HiEInkTokens.InkBlack,
    onError = HiEInkTokens.PaperWhite,
    errorContainer = HiEInkTokens.PaperWhite,
    onErrorContainer = HiEInkTokens.InkBlack,
    outline = HiEInkTokens.InkBlack,
    outlineVariant = HiEInkTokens.SubtleDivider,
    scrim = Color.Black,
    surfaceBright = HiEInkTokens.PaperWhite,
    surfaceDim = HiEInkTokens.PaperWhite,
    surfaceContainerLowest = HiEInkTokens.PaperWhite,
    surfaceContainerLow = HiEInkTokens.PaperWhite,
    surfaceContainer = HiEInkTokens.PaperWhite,
    surfaceContainerHigh = HiEInkTokens.PaperWhite,
    surfaceContainerHighest = HiEInkTokens.PaperWhite,
)

/** 统一列表/楼层/侧栏分割线颜色：墨水屏实线、浅色 NG 经典灰线、深色与 OLED 纯黑提亮避免隐形。 */
fun hiListDividerColor(colorScheme: ColorScheme, themeState: HiThemeState): Color = when {
    themeState.eInkMode -> HiEInkTokens.SubtleDivider
    themeState.isNgClassic -> HiNgClassicTokens.ListDivider
    themeState.pureBlack -> colorScheme.outlineVariant.copy(alpha = 0.78f)
    themeState.darkTheme -> colorScheme.outlineVariant.copy(alpha = 0.70f)
    else -> colorScheme.outlineVariant.copy(alpha = 0.50f)
}

/** 统一列表/楼层分割线线宽：墨水屏与 NG 经典 1dp、深色/纯黑 0.75dp、标准浅色 0.5dp。 */
fun hiListDividerThickness(themeState: HiThemeState): Dp = when {
    themeState.eInkMode || themeState.isNgClassic -> 1.dp
    themeState.darkTheme -> 0.75.dp
    else -> 0.5.dp
}

/** 悬浮按钮/胶囊描边色：墨水屏纯黑线框，纯黑与深色提亮描边避免轮廓融入暗底。 */
fun hiFloatingBorderColor(colorScheme: ColorScheme, themeState: HiThemeState): Color = when {
    themeState.eInkMode -> HiEInkTokens.WireframeBorder
    themeState.pureBlack -> colorScheme.outlineVariant.copy(alpha = 0.80f)
    themeState.darkTheme -> colorScheme.outlineVariant.copy(alpha = 0.65f)
    else -> colorScheme.outlineVariant.copy(alpha = 0.58f)
}

/** 手选色只用于显式强调；容器与辅助文字继续使用各风格的 Material 色阶。 */
internal fun ColorScheme.hiAccent(theme: HiThemeState): Color =
    if (theme.eInkMode) HiEInkTokens.InkBlack else (theme.seed as? HiThemeSeed.ColorSeed)?.color ?: primary

@Composable
@ReadOnlyComposable
internal fun ColorScheme.hiAccent(): Color = hiAccent(HiTheme.state)

@Composable
@ReadOnlyComposable
internal fun ColorScheme.hiFloatingSurface(): Color =
    if (HiTheme.state.darkTheme) surfaceContainerHigh else surface

fun resolveSystemBarTintColor(colorScheme: ColorScheme, themeState: HiThemeState): Color? =
    if (themeState.eInkMode || !themeState.navBarTinted) null else colorScheme.hiAccent(themeState)

/** 主题配色种子：默认 HiPDA 蓝，Android 12+ 可选跟随壁纸。 */
@Immutable
sealed interface HiThemeSeed {
    /** 跟随系统壁纸取色；Android 11 及以下或取色不可用时回退至 HiPDA 品牌色。 */
    data object Wallpaper : HiThemeSeed

    /** 指定单个种子色，按统一 Material 3 色阶规则生成整套配色。 */
    @Immutable
    data class ColorSeed(
        val id: String,
        val color: Color,
    ) : HiThemeSeed
}

/** Android 11 及以下仍可保留壁纸偏好，显示时按默认预设处理。 */
internal fun HiThemeSeed.effectiveSeed(dynamicColorSupported: Boolean): HiThemeSeed =
    if (this == HiThemeSeed.Wallpaper && !dynamicColorSupported) HiColorPresets.Brand.toSeed() else this

internal fun Color.hasWhiteTextContrast(): Boolean = 1.05f / (luminance() + 0.05f) >= 4.5f

internal fun Color.contrastingContent(): Color = if (hasWhiteTextContrast()) Color.White else Color.Black

/** 预设主题色条目，记录旧版主题色出处。 */
@Immutable
data class HiColorPreset(
    val id: String,
    val label: String,
    val color: Color,
    val legacySource: String,
) {
    fun toSeed(): HiThemeSeed.ColorSeed = HiThemeSeed.ColorSeed(id = id, color = color)
}

/**
 * 品牌色与预设主题色常量表。
 *
 * 出处核对：
 * - 品牌色 `#33B6EA` 来自旧版 `res/values/colors.xml`（`@color/hipda`、`@color/colorAccent`），
 *   并在 `styles.xml`（`ThemeLight`）与 `values-night/styles.xml`（`ThemeDark`）中作为默认强调色。
 * - 旧版默认浅色主题：`styles.xml`（`ThemeLight` 默认 `@color/md_grey_700`；`ThemeLight.White`
 *   默认 `@color/md_grey_100`，`HiSettingsHelper.LIGHT_THEMES` 首项 `"white"` 使用 `@color/md_grey_200`）。
 * - 旧版深色/纯黑主题：`values-night/styles.xml`（`ThemeDark` `@color/theme_dark` `#2A2A2A`、
 *   `ThemeBlack` `@color/theme_black` `#1A1A1A` + `window_background` `#000000`），对应新版的 `pureBlack` 开关。
 * - 旧版全部彩色与中性预设：`styles.xml`（`ThemeLight.*`）与 `HiSettingsHelper.LIGHT_THEMES`。
 */
object HiColorPresets {
    val Brand = HiColorPreset(
        id = "hipda",
        label = "HiPDA 蓝",
        color = HiNgClassicTokens.BrandBlue,
        legacySource = "res/values/colors.xml:@color/hipda (@color/colorAccent)",
    )

    val Red = HiColorPreset("red", "赤红", Color(0xFFD32F2F), "res/values/styles.xml:ThemeLight.Red (@color/md_red_700)")
    val Pink = HiColorPreset("pink", "玫红", Color(0xFFC2185B), "res/values/styles.xml:ThemeLight.Pink (@color/md_pink_700)")
    val Purple = HiColorPreset("purple", "紫罗兰", Color(0xFF7B1FA2), "res/values/styles.xml:ThemeLight.Purple (@color/md_purple_700)")
    val DeepPurple = HiColorPreset("deep_purple", "深紫", Color(0xFF512DA8), "res/values/styles.xml:ThemeLight.DeepPurple (@color/md_deep_purple_700)")
    val Indigo = HiColorPreset("indigo", "靛蓝", Color(0xFF303F9F), "res/values/styles.xml:ThemeLight.Indigo (@color/md_indigo_700)")
    val Blue = HiColorPreset("blue", "海蓝", Color(0xFF1976D2), "res/values/styles.xml:ThemeLight.Blue (@color/md_blue_700)")
    val LightBlue = HiColorPreset("light_blue", "天蓝", Color(0xFF0288D1), "res/values/styles.xml:ThemeLight.LightBlue (@color/md_light_blue_700)")
    val Cyan = HiColorPreset("cyan", "青色", Color(0xFF0097A7), "res/values/styles.xml:ThemeLight.Cyan (@color/md_cyan_700)")
    val Teal = HiColorPreset("teal", "蓝绿", Color(0xFF00796B), "res/values/styles.xml:ThemeLight.Teal (@color/md_teal_700)")
    val Green = HiColorPreset("green", "森绿", Color(0xFF388E3C), "res/values/styles.xml:ThemeLight.Green (@color/md_green_700)")
    val LightGreen = HiColorPreset("light_green", "浅绿", Color(0xFF689F38), "res/values/styles.xml:ThemeLight.LightGreen (@color/md_light_green_700)")
    val Lime = HiColorPreset("lime", "青柠", Color(0xFFAFB42B), "res/values/styles.xml:ThemeLight.Lime (@color/md_lime_700)")
    val Yellow = HiColorPreset("yellow", "明黄", Color(0xFFFBC02D), "res/values/styles.xml:ThemeLight.Yellow (@color/md_yellow_700)")
    val Amber = HiColorPreset("amber", "琥珀", Color(0xFFFFA000), "res/values/styles.xml:ThemeLight.Amber (@color/md_amber_700)")
    val Orange = HiColorPreset("orange", "橙色", Color(0xFFF57C00), "res/values/styles.xml:ThemeLight.Orange (@color/md_orange_700)")
    val DeepOrange = HiColorPreset("deep_orange", "深橙", Color(0xFFE64A19), "res/values/styles.xml:ThemeLight.DeepOrange (@color/md_deep_orange_700)")
    val Brown = HiColorPreset("brown", "棕褐", Color(0xFF5D4037), "res/values/styles.xml:ThemeLight.Brown (@color/md_brown_700)")
    val Grey = HiColorPreset("grey", "石墨灰", Color(0xFF616161), "res/values/styles.xml:ThemeLight / ThemeLight.Grey (@color/md_grey_700)")
    val BlueGrey = HiColorPreset("blue_grey", "蓝灰", Color(0xFF455A64), "res/values/styles.xml:ThemeLight.BlueGrey (@color/md_blue_grey_700)")

    val ALL: List<HiColorPreset> = listOf(
        Brand,
        Red, Pink, Purple, DeepPurple, Indigo,
        Blue, LightBlue, Cyan, Teal, Green,
        LightGreen, Lime, Yellow, Amber, Orange,
        DeepOrange, Brown, Grey, BlueGrey,
    )

    fun findById(id: String): HiColorPreset? = ALL.firstOrNull { it.id == id }
}

// Material 3 canonical error palette tokens (independent of seed hue).
private val ErrorLight = Color(0xFFBA1A1A)
private val OnErrorLight = Color(0xFFFFFFFF)
private val ErrorContainerLight = Color(0xFFFFDAD6)
private val OnErrorContainerLight = Color(0xFF410002)
private val ErrorDark = Color(0xFFFFB4AB)
private val OnErrorDark = Color(0xFF690005)
private val ErrorContainerDark = Color(0xFF93000A)
private val OnErrorContainerDark = Color(0xFFFFDAD6)

private const val ACHROMATIC_SEED_CHROMA_THRESHOLD = 0.015f
private const val ACHROMATIC_OUTPUT_CHROMA_THRESHOLD = 0.001f

private const val PRIMARY_CHROMA_MIN = 0.055f
private const val PRIMARY_CHROMA_MAX_LIGHT = 0.090f
private const val PRIMARY_CHROMA_MAX_DARK = 0.072f
private const val PRIMARY_CONTAINER_CHROMA_MIN = 0.024f
private const val PRIMARY_CONTAINER_CHROMA_MAX_LIGHT = 0.034f
private const val PRIMARY_CONTAINER_CHROMA_MAX_DARK = 0.030f
private const val SECONDARY_CHROMA_MIN = 0.014f
private const val SECONDARY_CHROMA_MAX_LIGHT = 0.020f
private const val SECONDARY_CHROMA_MAX_DARK = 0.016f
private const val TERTIARY_CHROMA_MIN = 0.045f
private const val TERTIARY_CHROMA_MAX = 0.072f
private const val NEUTRAL_CHROMA_MAX = 0.005f
private const val NEUTRAL_VARIANT_CHROMA_MAX = 0.011f

private const val EYE_CARE_PRIMARY_RATIO = 0.15f
private const val EYE_CARE_PRIMARY_MAX_DEGREES = 15f
private const val EYE_CARE_PRIMARY_CHROMA_SCALE = 0.92f
private const val EYE_CARE_PRIMARY_CONTAINER_CHROMA_SCALE = 0.80f
private const val EYE_CARE_SECONDARY_RATIO = 0.20f
private const val EYE_CARE_SECONDARY_MAX_DEGREES = 18f
private const val EYE_CARE_SECONDARY_CHROMA_SCALE = 0.72f
private const val EYE_CARE_SECONDARY_CHROMA_MAX = 0.014f

/**
 * 从单个种子色按克制色调点（Subdued TonalSpot）规则生成整套浅色或深色 [ColorScheme]。
 * 基于 OKLCH 感知均匀色空间与 CIE L* 明度阶梯映射，不依赖旧版 material-components。
 */
fun hiColorSchemeFromSeed(
    seedColor: Color,
    darkTheme: Boolean,
    pureBlack: Boolean = false,
    lightBackground: HiLightBackground = HiLightBackground.STANDARD,
    darkBackground: HiDarkBackground = if (pureBlack) HiDarkBackground.PURE_BLACK else HiDarkBackground.DARK,
): ColorScheme = hiBaseColorScheme(seedColor, darkTheme)
    .withBackgroundStyle(darkTheme, lightBackground, darkBackground, seedColor)

internal fun hiBaseColorScheme(seedColor: Color, darkTheme: Boolean): ColorScheme {
    val (_, seedChroma, seedHue) = seedColor.toOklch()
    val isAchromatic = seedChroma < ACHROMATIC_SEED_CHROMA_THRESHOLD
    val basePrimaryChroma = if (isAchromatic) 0f else (seedChroma * 0.90f).coerceIn(PRIMARY_CHROMA_MIN, PRIMARY_CHROMA_MAX_LIGHT)
    val primaryChroma = if (darkTheme) basePrimaryChroma.coerceAtMost(PRIMARY_CHROMA_MAX_DARK) else basePrimaryChroma
    val primaryContainerChroma = if (isAchromatic) {
        0f
    } else {
        val lightPc = (basePrimaryChroma * 0.40f).coerceIn(PRIMARY_CONTAINER_CHROMA_MIN, PRIMARY_CONTAINER_CHROMA_MAX_LIGHT)
        if (darkTheme) lightPc.coerceAtMost(PRIMARY_CONTAINER_CHROMA_MAX_DARK) else lightPc
    }
    val secondaryChroma = if (isAchromatic) {
        0f
    } else {
        val lightSec = (basePrimaryChroma * 0.23f).coerceIn(SECONDARY_CHROMA_MIN, SECONDARY_CHROMA_MAX_LIGHT)
        if (darkTheme) lightSec.coerceAtMost(SECONDARY_CHROMA_MAX_DARK) else lightSec
    }
    val tertiaryHue = (seedHue + 60f) % 360f
    val tertiaryChroma = if (isAchromatic) 0f else (basePrimaryChroma * 0.78f).coerceIn(TERTIARY_CHROMA_MIN, TERTIARY_CHROMA_MAX)
    val neutralChroma = if (isAchromatic) 0f else (basePrimaryChroma * 0.06f).coerceAtMost(NEUTRAL_CHROMA_MAX)
    val neutralVariantChroma = if (isAchromatic) 0f else (basePrimaryChroma * 0.14f).coerceAtMost(NEUTRAL_VARIANT_CHROMA_MAX)

    fun p(tone: Float) = oklchTone(tone, primaryChroma, seedHue)
    fun pc(tone: Float) = oklchTone(tone, primaryContainerChroma, seedHue)
    fun s(tone: Float) = oklchTone(tone, secondaryChroma, seedHue)
    fun t(tone: Float) = oklchTone(tone, tertiaryChroma, tertiaryHue)
    fun tc(tone: Float) = oklchTone(tone, primaryContainerChroma, tertiaryHue)
    fun n(tone: Float) = oklchTone(tone, neutralChroma, seedHue)
    fun nv(tone: Float) = oklchTone(tone, neutralVariantChroma, seedHue)

    return if (!darkTheme) {
        lightColorScheme(
            primary = p(40f),
            onPrimary = Color.White,
            primaryContainer = pc(90f),
            onPrimaryContainer = p(10f),
            inversePrimary = oklchTone(80f, primaryChroma.coerceAtMost(PRIMARY_CHROMA_MAX_DARK), seedHue),
            secondary = s(40f),
            onSecondary = Color.White,
            secondaryContainer = s(89f),
            onSecondaryContainer = s(10f),
            tertiary = t(40f),
            onTertiary = Color.White,
            tertiaryContainer = tc(90f),
            onTertiaryContainer = t(10f),
            background = n(98f),
            onBackground = n(10f),
            surface = n(98f),
            onSurface = n(10f),
            surfaceVariant = nv(90f),
            onSurfaceVariant = nv(30f),
            surfaceTint = p(40f),
            inverseSurface = n(20f),
            inverseOnSurface = n(95f),
            error = ErrorLight,
            onError = OnErrorLight,
            errorContainer = ErrorContainerLight,
            onErrorContainer = OnErrorContainerLight,
            outline = nv(50f),
            outlineVariant = nv(80f),
            scrim = Color.Black,
            surfaceBright = n(98f),
            surfaceDim = n(87f),
            surfaceContainerLowest = Color.White,
            surfaceContainerLow = n(96f),
            surfaceContainer = n(94f),
            surfaceContainerHigh = n(92f),
            surfaceContainerHighest = n(90f),
        )
    } else {
        darkColorScheme(
            primary = p(80f),
            onPrimary = p(20f),
            primaryContainer = pc(28f),
            onPrimaryContainer = pc(90f),
            inversePrimary = oklchTone(40f, basePrimaryChroma, seedHue),
            secondary = s(80f),
            onSecondary = s(20f),
            secondaryContainer = s(25f),
            onSecondaryContainer = s(90f),
            tertiary = t(80f),
            onTertiary = t(20f),
            tertiaryContainer = tc(28f),
            onTertiaryContainer = tc(90f),
            background = n(6f),
            onBackground = n(90f),
            surface = n(6f),
            onSurface = n(90f),
            surfaceVariant = nv(30f),
            onSurfaceVariant = nv(80f),
            surfaceTint = p(80f),
            inverseSurface = n(90f),
            inverseOnSurface = n(20f),
            error = ErrorDark,
            onError = OnErrorDark,
            errorContainer = ErrorContainerDark,
            onErrorContainer = OnErrorContainerDark,
            outline = nv(61f),
            outlineVariant = nv(30f),
            scrim = Color.Black,
            surfaceBright = n(24f),
            surfaceDim = n(6f),
            surfaceContainerLowest = n(4f),
            surfaceContainerLow = n(10f),
            surfaceContainer = n(12f),
            surfaceContainerHigh = n(17f),
            surfaceContainerHighest = n(22f),
        )
    }
}

/** 使用未套风格的色阶，避免预览时二次调色。壁纸保留系统提供的强调色。 */
internal fun ColorScheme.withBackgroundStyle(
    darkTheme: Boolean,
    light: HiLightBackground,
    dark: HiDarkBackground,
    seedColor: Color?,
): ColorScheme {
    if (darkTheme) return when (dark) {
        HiDarkBackground.PURE_BLACK -> toPureBlack()
        HiDarkBackground.GRAY -> toDarkGray()
        HiDarkBackground.DARK -> this
    }
    val mapped = toLightBackground(light)
    if (light != HiLightBackground.NG_CLASSIC || seedColor == null) return mapped
    val accent = seedColor.copy(alpha = 1f)
    val selection = accent.copy(alpha = 0.14f).compositeOver(mapped.surface)
    val label = primary.atOklchTone(20f)
    return mapped.copy(
        primary = accent,
        onPrimary = accent.contrastingContent(),
        primaryContainer = selection,
        onPrimaryContainer = label,
        secondaryContainer = selection,
        onSecondaryContainer = label,
        surfaceTint = accent,
    )
}

/**
 * 对系统动态壁纸取色（Android 12+）施加与预设路径相同的彩度上限（不改色相与 CIE L* 明度）。
 */
internal fun ColorScheme.toSubduedDynamic(darkTheme: Boolean): ColorScheme {
    val primaryMax = if (darkTheme) PRIMARY_CHROMA_MAX_DARK else PRIMARY_CHROMA_MAX_LIGHT
    val primaryContainerMax = if (darkTheme) PRIMARY_CONTAINER_CHROMA_MAX_DARK else PRIMARY_CONTAINER_CHROMA_MAX_LIGHT
    val secondaryContainerMax = if (darkTheme) SECONDARY_CHROMA_MAX_DARK else SECONDARY_CHROMA_MAX_LIGHT
    val cappedPrimary = primary.capOklchChroma(primaryMax)
    return copy(
        primary = cappedPrimary,
        surfaceTint = if (surfaceTint == primary) cappedPrimary else surfaceTint,
        primaryContainer = primaryContainer.capOklchChroma(primaryContainerMax),
        secondaryContainer = secondaryContainer.capOklchChroma(secondaryContainerMax),
    )
}

/**
 * 将 [hueDegrees] 沿最短弧方向朝 [targetHueDegrees] 旋转 `diff * ratio` 并钳制在 `[-maxDegrees, maxDegrees]`。
 */
internal fun harmonizeHueDegrees(
    hueDegrees: Float,
    targetHueDegrees: Float,
    ratio: Float,
    maxDegrees: Float,
): Float {
    val diff = ((targetHueDegrees - hueDegrees) % 360f + 540f) % 360f - 180f
    val rotation = (diff * ratio).coerceIn(-maxDegrees, maxDegrees)
    return ((hueDegrees + rotation) % 360f + 360f) % 360f
}

/** 将任意深色 [ColorScheme]（含动态壁纸取色）映射为柔和炭灰（NG 经典深灰，夜间久读更温和）。 */
fun ColorScheme.toDarkGray(): ColorScheme = copy(
    background = Color(0xFF222428),
    onBackground = Color(0xFFE6E8EC),
    surface = Color(0xFF222428),
    onSurface = Color(0xFFE6E8EC),
    onSurfaceVariant = Color(0xFFADB3BE),
    surfaceDim = Color(0xFF1D1F23),
    surfaceBright = Color(0xFF34373D),
    surfaceContainerLowest = Color(0xFF1B1D20),
    surfaceContainerLow = Color(0xFF272A2F),
    surfaceContainer = Color(0xFF2C2F35),
    surfaceContainerHigh = Color(0xFF33373E),
    surfaceContainerHighest = Color(0xFF3B4048),
    surfaceVariant = Color(0xFF353940),
    outline = Color(0xFF6B7280),
    outlineVariant = Color(0xFF4B505A),
    scrim = Color.Black,
)

/** 将任意深色 [ColorScheme]（含动态壁纸取色）映射为 OLED 纯黑表面层次。 */
fun ColorScheme.toPureBlack(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = surfaceContainerLow.atOklchTone(4f),
    surfaceContainer = surfaceContainer.atOklchTone(8f),
    surfaceContainerHigh = surfaceContainerHigh.atOklchTone(12f),
    surfaceContainerHighest = surfaceContainerHighest.atOklchTone(16f),
    surfaceBright = surfaceBright.atOklchTone(18f),
    surfaceVariant = surfaceVariant.atOklchTone(18f),
    outlineVariant = outlineVariant.atOklchTone(28f),
    scrim = Color.Black,
)

/**
 * 将任意浅色 [ColorScheme]（含动态壁纸取色）映射为指定护眼背景档位：
 * - `STANDARD` / `PURE_WHITE` 不做强调色色相调和；
 * - `WARM_PAPER` / `PALE_GREEN` 重映射中性表面与中性前景色相，并将强调色限幅向纸面色相旋转、收敛彩度。
 */
fun ColorScheme.toLightBackground(background: HiLightBackground): ColorScheme = when (background) {
    HiLightBackground.NG_CLASSIC -> copy(
        background = HiNgClassicTokens.WindowBackground,
        onBackground = HiNgClassicTokens.TextPrimary,
        surface = HiNgClassicTokens.WindowBackground,
        onSurface = HiNgClassicTokens.TextPrimary,
        onSurfaceVariant = HiNgClassicTokens.TextSecondary,
        surfaceBright = HiNgClassicTokens.WindowBackground,
        surfaceDim = Color(0xFFEAEAEA),
        surfaceContainerLowest = HiNgClassicTokens.WindowBackground,
        surfaceContainerLow = Color(0xFFFAFAFA),
        surfaceContainer = HiNgClassicTokens.TopBarBackground,
        surfaceContainerHigh = Color(0xFFEEEEEE),
        surfaceContainerHighest = Color(0xFFE5E5E5),
        surfaceVariant = Color(0xFFEEEEEE),
        outline = Color(0xFF999999),
        outlineVariant = Color(0xFFD8D8D8),
    )
    HiLightBackground.STANDARD -> this
    HiLightBackground.PURE_WHITE -> {
        val highest = oklchTone(90f, 0f, 0f)
        copy(
            background = Color.White,
            surface = Color.White,
            surfaceBright = Color.White,
            surfaceDim = oklchTone(87f, 0f, 0f),
            surfaceContainerLowest = Color.White,
            surfaceContainerLow = oklchTone(96f, 0f, 0f),
            surfaceContainer = oklchTone(94f, 0f, 0f),
            surfaceContainerHigh = oklchTone(92f, 0f, 0f),
            surfaceContainerHighest = highest,
            surfaceVariant = highest,
            outlineVariant = oklchTone(80f, 0f, 0f),
        )
    }
    HiLightBackground.WARM_PAPER -> remapTintedLightSurfaces(
        hueDegrees = 85f,
        neutralChroma = 0.018f,
        variantChroma = 0.022f,
    )
    HiLightBackground.PALE_GREEN -> remapTintedLightSurfaces(
        hueDegrees = 145f,
        neutralChroma = 0.018f,
        variantChroma = 0.022f,
    )
}

private fun ColorScheme.remapTintedLightSurfaces(
    hueDegrees: Float,
    neutralChroma: Float,
    variantChroma: Float,
): ColorScheme {
    val base = oklchTone(95f, neutralChroma, hueDegrees)
    val dim = oklchTone(87f, neutralChroma, hueDegrees)
    val onPaperInk = oklchTone(10f, 0.010f, hueDegrees)
    fun Color.harmPrimary(scale: Float, cap: Float, tone: Float? = null) =
        harmonizeToward(hueDegrees, EYE_CARE_PRIMARY_RATIO, EYE_CARE_PRIMARY_MAX_DEGREES, scale, cap, tone)
    fun Color.harmSecondary(tone: Float? = null) = harmonizeToward(
        hueDegrees,
        EYE_CARE_SECONDARY_RATIO,
        EYE_CARE_SECONDARY_MAX_DEGREES,
        EYE_CARE_SECONDARY_CHROMA_SCALE,
        EYE_CARE_SECONDARY_CHROMA_MAX,
        tone,
    )

    val pCap = PRIMARY_CHROMA_MAX_LIGHT * EYE_CARE_PRIMARY_CHROMA_SCALE
    val pcCap = PRIMARY_CONTAINER_CHROMA_MAX_LIGHT * EYE_CARE_PRIMARY_CONTAINER_CHROMA_SCALE
    val tertiaryCap = TERTIARY_CHROMA_MAX * EYE_CARE_PRIMARY_CHROMA_SCALE
    val harmonizedPrimary = primary.harmPrimary(EYE_CARE_PRIMARY_CHROMA_SCALE, pCap)
    return copy(
        primary = harmonizedPrimary,
        surfaceTint = if (surfaceTint == primary) harmonizedPrimary else surfaceTint.harmPrimary(EYE_CARE_PRIMARY_CHROMA_SCALE, pCap),
        primaryContainer = primaryContainer.harmPrimary(EYE_CARE_PRIMARY_CONTAINER_CHROMA_SCALE, pcCap, tone = 89f),
        onPrimaryContainer = onPrimaryContainer.harmPrimary(EYE_CARE_PRIMARY_CHROMA_SCALE, pCap),
        inversePrimary = inversePrimary.harmPrimary(EYE_CARE_PRIMARY_CHROMA_SCALE, PRIMARY_CHROMA_MAX_DARK * EYE_CARE_PRIMARY_CHROMA_SCALE),
        secondary = secondary.harmSecondary(),
        secondaryContainer = secondaryContainer.harmSecondary(tone = 87f),
        onSecondaryContainer = onSecondaryContainer.harmSecondary(),
        tertiary = tertiary.harmPrimary(EYE_CARE_PRIMARY_CHROMA_SCALE, tertiaryCap),
        tertiaryContainer = tertiaryContainer.harmPrimary(EYE_CARE_PRIMARY_CONTAINER_CHROMA_SCALE, pcCap, tone = 89f),
        onTertiaryContainer = onTertiaryContainer.harmPrimary(EYE_CARE_PRIMARY_CHROMA_SCALE, tertiaryCap),
        background = base,
        onBackground = onPaperInk,
        surface = base,
        onSurface = onPaperInk,
        surfaceBright = base,
        surfaceDim = dim,
        surfaceContainerLowest = oklchTone(97f, neutralChroma, hueDegrees),
        surfaceContainerLow = oklchTone(93f, neutralChroma, hueDegrees),
        surfaceContainer = oklchTone(91f, neutralChroma, hueDegrees),
        surfaceContainerHigh = oklchTone(89f, neutralChroma, hueDegrees),
        surfaceContainerHighest = dim,
        surfaceVariant = oklchTone(88f, variantChroma, hueDegrees),
        onSurfaceVariant = oklchTone(30f, 0.020f, hueDegrees),
        outline = oklchTone(50f, 0.020f, hueDegrees),
        outlineVariant = oklchTone(79f, variantChroma, hueDegrees),
    )
}

private fun Color.harmonizeToward(
    paperHue: Float,
    ratio: Float,
    maxDegrees: Float,
    chromaScale: Float,
    maxChroma: Float,
    targetTone: Float? = null,
): Color {
    val (_, chroma, hue) = toOklch()
    val tone = targetTone ?: cieLightness()
    if (chroma < ACHROMATIC_OUTPUT_CHROMA_THRESHOLD) {
        return if (targetTone != null) oklchTone(tone, 0f, 0f) else this
    }
    val newHue = harmonizeHueDegrees(hue, paperHue, ratio, maxDegrees)
    val newChroma = (chroma * chromaScale).coerceAtMost(maxChroma)
    return oklchTone(tone = tone, targetChroma = newChroma, hueDegrees = newHue)
}

private fun Color.capOklchChroma(maxChroma: Float): Color {
    val (_, chroma, hue) = toOklch()
    if (chroma <= maxChroma) return this
    return oklchTone(tone = cieLightness(), targetChroma = maxChroma, hueDegrees = hue)
}

private fun Color.cieLightness(): Float {
    val y = OklchColorMath.linearRelativeLuminance(
        OklchColorMath.srgbToLinear(red),
        OklchColorMath.srgbToLinear(green),
        OklchColorMath.srgbToLinear(blue),
    )
    return if (y <= 0.008856f) y * 903.2963f else 116f * cbrt(y.toDouble()).toFloat() - 16f
}

private fun Color.toOklch(): OklchColorMath.Oklch = with(OklchColorMath) { toOklch() }

private fun Color.atOklchTone(tone: Float): Color {
    val (_, c, h) = toOklch()
    return oklchTone(tone = tone, targetChroma = c, hueDegrees = h)
}

private fun oklchTone(tone: Float, targetChroma: Float, hueDegrees: Float): Color {
    if (tone <= 0f) return Color.Black
    if (tone >= 100f) return Color.White
    val targetLuminance = if (tone <= 8f) tone / 903.2963f else ((tone + 16f) / 116f).pow(3)
    if (targetChroma <= 0f) {
        val g = OklchColorMath.linearToSrgb(targetLuminance)
        return Color(g, g, g, 1f)
    }

    val rad = Math.toRadians(hueDegrees.toDouble())
    val cosH = cos(rad).toFloat()
    val sinH = sin(rad).toFloat()

    // OKLab 的 L 与相对亮度 Y 在高彩度下存在轻微偏移；按目标 Y 对 okL 做二分微调，
    // 确保所有色相在 sRGB 色域裁剪后的输出亮度精确匹配目标 CIE L*。
    var lowL = 0f
    var highL = 1f
    repeat(20) {
        val midL = (lowL + highL) * 0.5f
        val chroma = OklchColorMath.clampChromaToSrgb(midL, targetChroma, cosH, sinH, iterations = 16)
        val (r, g, b) = OklchColorMath.oklabToLinearRgb(midL, chroma * cosH, chroma * sinH)
        val luminance = OklchColorMath.linearRelativeLuminance(r, g, b)
        if (luminance < targetLuminance) lowL = midL else highL = midL
    }

    val calibratedL = (lowL + highL) * 0.5f
    val finalChroma = OklchColorMath.clampChromaToSrgb(calibratedL, targetChroma, cosH, sinH, iterations = 16)
    val (r, g, b) = OklchColorMath.oklabToLinearRgb(calibratedL, finalChroma * cosH, finalChroma * sinH)
    return Color(OklchColorMath.linearToSrgb(r), OklchColorMath.linearToSrgb(g), OklchColorMath.linearToSrgb(b), 1f)
}
