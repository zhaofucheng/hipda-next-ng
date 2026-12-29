package net.jejer.hipda.feature.common

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import net.jejer.hipda.feature.threaddetail.body.TextColorContrastAdjuster
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.HiThemeSeed
import net.jejer.hipda.ui.designsystem.glass.GlassDegradationReason
import net.jejer.hipda.ui.designsystem.glass.LocalGlassEnvironmentState

/** NG 手选色是最终强调色。系统高对比度、动态取色及其他主题沿用背景校准。 */
@Composable
internal fun ColorScheme.contentAccentOn(background: Color, backdrop: Color = surface): Color {
    val theme = HiTheme.state
    if (theme.isNgClassic && theme.seed is HiThemeSeed.ColorSeed &&
        LocalGlassEnvironmentState.current?.reasons?.contains(GlassDegradationReason.HIGH_CONTRAST_TEXT) != true
    ) {
        val resolvedBg = background.compositeOver(backdrop)
        return remember(primary, resolvedBg) {
            if (TextColorContrastAdjuster.wcagContrastRatio(primary, resolvedBg) >= 3.0f) {
                primary
            } else {
                TextColorContrastAdjuster.adjustForBackground(primary, resolvedBg)
            }
        }
    }
    return remember(primary, background, backdrop) {
        TextColorContrastAdjuster.adjustForBackground(primary, background.compositeOver(backdrop))
    }
}

/** 速览、正文和顶栏共享标题颜色。仅论坛指定的 CSS 色单独校准，不改写应用强调色。 */
@Composable
internal fun rememberThreadDetailTitleColor(rawColor: String?, background: Color): Color {
    val cs = MaterialTheme.colorScheme
    if (HiTheme.state.eInkMode) return cs.onSurface
    val custom = remember(rawColor) { TextColorContrastAdjuster.parseCssColor(rawColor) }
        ?: return cs.contentAccentOn(background)
    return remember(custom, background) { TextColorContrastAdjuster.adjustForBackground(custom, background) }
}
