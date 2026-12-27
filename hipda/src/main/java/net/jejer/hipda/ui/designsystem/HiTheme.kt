package net.jejer.hipda.ui.designsystem

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import net.jejer.hipda.ui.designsystem.glass.GlassDegradationReason
import net.jejer.hipda.ui.designsystem.glass.GlassEnvironmentState
import net.jejer.hipda.ui.designsystem.glass.HiGlassStyle
import net.jejer.hipda.ui.designsystem.glass.LocalGlassEnvironmentState
import net.jejer.hipda.ui.designsystem.glass.LocalHiGlassStyle
import net.jejer.hipda.ui.designsystem.motion.HiMotion
import net.jejer.hipda.ui.designsystem.motion.LocalHiMotionDurationScale
import net.jejer.hipda.ui.designsystem.motion.ProvideHiMotionDurationScale

private val ZeroMotionDurationScale = object : MotionDurationScale {
    override val scaleFactor: Float get() = 0f
}

private val EInkDegradedGlassState = GlassEnvironmentState(
    reasons = setOf(GlassDegradationReason.REDUCE_TRANSPARENCY),
    refractionSupported = false,
)

/** 圆角 4 档令牌：小 8dp、中 12dp、大 20dp、全圆角。 */
@Immutable
object HiShapeTokens {
    val Small: RoundedCornerShape = RoundedCornerShape(8.dp)
    val Medium: RoundedCornerShape = RoundedCornerShape(12.dp)
    val Large: RoundedCornerShape = RoundedCornerShape(20.dp)
    val Full: Shape = CircleShape
}

/** 映射到 Material 3 的形状表（extraLarge 保持 20dp，保证底部面板与对话框圆角统一为大 20dp）。 */
val HiShapes: Shapes = Shapes(
    extraSmall = HiShapeTokens.Small,
    small = HiShapeTokens.Small,
    medium = HiShapeTokens.Medium,
    large = HiShapeTokens.Large,
    extraLarge = HiShapeTokens.Large,
)

/** 帖子列表行布局模式。 */
enum class HiThreadListLayout {
    STANDARD,
    AVATAR,
}

/** 帖子列表标题与作者排布顺序（NG 经典作者在上 / 标题在上）。 */
enum class HiThreadListOrder {
    AUTHOR_TOP,
    TITLE_TOP,
}

/** 当前生效的主题解析状态，供组件与降级分支读取。 */
@Immutable
data class HiThemeState(
    val themeMode: HiThemeMode,
    val darkTheme: Boolean,
    val pureBlack: Boolean,
    val seed: HiThemeSeed,
    val lightBackground: HiLightBackground = HiLightBackground.NG_CLASSIC,
    val darkBackground: HiDarkBackground = if (pureBlack) HiDarkBackground.PURE_BLACK else HiDarkBackground.DARK,
    val navBarTinted: Boolean = false,
    val eInkMode: Boolean = false,
    val showAvatars: Boolean = true,
    val threadListLayout: HiThreadListLayout = HiThreadListLayout.STANDARD,
    val threadListOrder: HiThreadListOrder = HiThreadListOrder.TITLE_TOP,
    val threadListZebra: Boolean = false,
) {
    val isNgClassic: Boolean
        get() = !eInkMode && !darkTheme && lightBackground == HiLightBackground.NG_CLASSIC

    internal val ngClassicFill: Color?
        get() = if (isNgClassic && seed is HiThemeSeed.ColorSeed) seed.color.copy(alpha = 1f) else null
}

val LocalHiTypographyTokens = staticCompositionLocalOf { hiTypographyTokens() }

val LocalHiThemeState = staticCompositionLocalOf {
    HiThemeState(
        themeMode = HiThemeMode.SYSTEM,
        darkTheme = false,
        pureBlack = false,
        seed = HiColorPresets.Brand.toSeed(),
        lightBackground = HiLightBackground.NG_CLASSIC,
        threadListZebra = false,
    )
}

/** 便捷访问器，供后续设计系统组件和页面调用。 */
object HiTheme {
    val typography: HiTypographyTokens
        @Composable
        @ReadOnlyComposable
        get() = LocalHiTypographyTokens.current

    val state: HiThemeState
        @Composable
        @ReadOnlyComposable
        get() = LocalHiThemeState.current

    /** 实色控件成对使用，浅底小字仍使用 MaterialTheme.colorScheme.primary。 */
    val primaryFill: Color
        @Composable
        @ReadOnlyComposable
        get() = state.ngClassicFill ?: MaterialTheme.colorScheme.primary

    val onPrimaryFill: Color
        @Composable
        @ReadOnlyComposable
        get() = state.ngClassicFill?.contrastingContent() ?: MaterialTheme.colorScheme.onPrimary

    internal val switchColors: SwitchColors
        @Composable
        get() = SwitchDefaults.colors(checkedTrackColor = primaryFill, checkedThumbColor = onPrimaryFill)

    val shapes: HiShapeTokens = HiShapeTokens

    val glass: HiGlassStyle
        @Composable
        @ReadOnlyComposable
        get() = LocalHiGlassStyle.current

    val motionDurationScale: MotionDurationScale
        @Composable
        @ReadOnlyComposable
        get() = LocalHiMotionDurationScale.current

    val isReducedMotion: Boolean
        @Composable
        @ReadOnlyComposable
        get() = LocalHiMotionDurationScale.current.scaleFactor == 0f
}

/**
 * HiPDA Next 统一主题入口。
 *
 * - Android 12+ 且 [seed] 为 [HiThemeSeed.Wallpaper] 时，使用系统动态配色；否则按 [seed] 生成 M3 配色。
 * - [pureBlack] 仅在深色模式下生效，将 `background` 与 `surface` 设为纯黑 `#000000` 并压暗其余容器色。
 * - 根部读取并监听系统 `Settings.Global.ANIMATOR_DURATION_SCALE`，通过 [LocalHiMotionDurationScale] 暴露。
 * - 注意：[motionDurationScale] 仅覆盖 [LocalHiMotionDurationScale]（供主题消费方与 `rememberHiMotionCoroutineScope()` 读取），
 *   不会改写宿主 `Recomposer` 的 `effectCoroutineContext`；在 Compose UI 测试中验证内置过渡（`animate*AsState`、
 *   `AnimatedVisibility`、`hiAnimateContentSize`）的“减少动态效果”时，必须通过 `withAnimatorDurationScale` 注入 `effectContext`。
 */
@Composable
fun HiTheme(
    themeMode: HiThemeMode = HiThemeMode.SYSTEM,
    pureBlack: Boolean = false,
    seed: HiThemeSeed = HiColorPresets.Brand.toSeed(),
    fontSizeStep: HiFontSizeStep = HiFontSizeStep.DEFAULT,
    lineHeightPreset: HiLineHeightPreset = HiLineHeightPreset.DEFAULT,
    titleFontSizeSp: Int = fontSizeStep.baseSp.toInt(),
    bodyFontSizeSp: Int = fontSizeStep.baseSp.toInt(),
    lineHeightMultiplier: Float = lineHeightPreset.multiplier,
    glassStyle: HiGlassStyle = HiGlassStyle.Navigation,
    motionDurationScale: MotionDurationScale? = null,
    lightBackground: HiLightBackground = HiLightBackground.NG_CLASSIC,
    darkBackground: HiDarkBackground = if (pureBlack) HiDarkBackground.PURE_BLACK else HiDarkBackground.DARK,
    navBarTinted: Boolean = false,
    eInkMode: Boolean = false,
    showAvatars: Boolean = true,
    threadListLayout: HiThreadListLayout = HiThreadListLayout.STANDARD,
    threadListOrder: HiThreadListOrder = HiThreadListOrder.TITLE_TOP,
    threadListZebra: Boolean = false,
    fontFamily: FontFamily = FontFamily.Default,
    content: @Composable () -> Unit,
) {
    val darkTheme = if (eInkMode) {
        false
    } else {
        when (themeMode) {
            HiThemeMode.SYSTEM -> isSystemInDarkTheme()
            HiThemeMode.LIGHT -> false
            HiThemeMode.DARK -> true
        }
    }
    val effectivePureBlackFlag = !eInkMode && darkBackground == HiDarkBackground.PURE_BLACK
    val colorScheme: ColorScheme = if (eInkMode) {
        remember { hiEInkColorScheme() }
    } else if (seed is HiThemeSeed.Wallpaper && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val context = LocalContext.current
        val configuration = LocalConfiguration.current
        remember(darkTheme, darkBackground, lightBackground, context, configuration) {
            val base = (if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context))
                .toSubduedDynamic(darkTheme = darkTheme)
            when {
                darkTheme && darkBackground == HiDarkBackground.PURE_BLACK -> base.toPureBlack()
                darkTheme && darkBackground == HiDarkBackground.GRAY -> base.toDarkGray()
                !darkTheme && lightBackground != HiLightBackground.STANDARD -> base.toLightBackground(lightBackground)
                else -> base
            }
        }
    } else {
        remember(seed, darkTheme, darkBackground, lightBackground) {
            val resolvedSeed = when (seed) {
                HiThemeSeed.Wallpaper -> HiColorPresets.Brand.color
                is HiThemeSeed.ColorSeed -> seed.color
            }
            hiColorSchemeFromSeed(
                seedColor = resolvedSeed,
                darkTheme = darkTheme,
                pureBlack = effectivePureBlackFlag,
                lightBackground = lightBackground,
                darkBackground = darkBackground,
            )
        }
    }
    val typographyTokens = remember(fontSizeStep, lineHeightPreset, titleFontSizeSp, bodyFontSizeSp, lineHeightMultiplier, fontFamily) {
        hiTypographyTokens(
            fontSizeStep = fontSizeStep,
            lineHeightPreset = lineHeightPreset,
            fontFamily = fontFamily,
            titleFontSizeSp = titleFontSizeSp,
            bodyFontSizeSp = bodyFontSizeSp,
            lineHeightMultiplier = lineHeightMultiplier,
        )
    }
    val effectiveLightBackground = when {
        eInkMode -> HiLightBackground.PURE_WHITE
        darkTheme -> HiLightBackground.STANDARD
        else -> lightBackground
    }
    val themeState = remember(
        themeMode, darkTheme, darkBackground, seed, effectiveLightBackground,
        navBarTinted, eInkMode, showAvatars,
        threadListLayout, threadListOrder, threadListZebra,
    ) {
        val effectivePureBlack = darkTheme && effectivePureBlackFlag
        HiThemeState(
            themeMode = themeMode,
            darkTheme = darkTheme,
            pureBlack = effectivePureBlack,
            seed = seed.effectiveSeed(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S),
            lightBackground = effectiveLightBackground,
            darkBackground = darkBackground,
            navBarTinted = !eInkMode && navBarTinted,
            eInkMode = eInkMode,
            showAvatars = showAvatars,
            threadListLayout = threadListLayout,
            threadListOrder = threadListOrder,
            threadListZebra = !eInkMode && !effectivePureBlack && threadListZebra,
        )
    }

    val effectiveMotionScale = if (eInkMode) ZeroMotionDurationScale else motionDurationScale
    val inheritedGlassEnv = LocalGlassEnvironmentState.current
    val effectiveGlassEnv = if (eInkMode) EInkDegradedGlassState else inheritedGlassEnv
    ProvideHiMotionDurationScale(motionDurationScale = effectiveMotionScale) {
        CompositionLocalProvider(
            LocalHiTypographyTokens provides typographyTokens,
            LocalHiThemeState provides themeState,
            LocalHiGlassStyle provides glassStyle,
            LocalGlassEnvironmentState provides effectiveGlassEnv,
        ) {
            MaterialTheme(
                colorScheme = colorScheme,
                motionScheme = HiMotion.motionScheme,
                typography = typographyTokens.materialTypography,
                shapes = HiShapes,
                content = content,
            )
        }
    }
}
