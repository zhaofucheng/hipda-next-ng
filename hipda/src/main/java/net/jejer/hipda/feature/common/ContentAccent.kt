package net.jejer.hipda.feature.common

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import net.jejer.hipda.feature.threaddetail.body.TextColorContrastAdjuster
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.HiThemeSeed
import net.jejer.hipda.ui.designsystem.contrastingContent
import net.jejer.hipda.ui.designsystem.glass.GlassDegradationReason
import net.jejer.hipda.ui.designsystem.glass.LocalGlassEnvironmentState
import net.jejer.hipda.ui.designsystem.hiAccent

@Composable
private fun highContrastText() =
    LocalGlassEnvironmentState.current?.reasons?.contains(GlassDegradationReason.HIGH_CONTRAST_TEXT) == true

/** NG 手选色是最终强调色。系统高对比度、动态取色及其他主题沿用背景校准。 */
@Composable
internal fun ColorScheme.contentAccentOn(background: Color, backdrop: Color = surface): Color {
    val theme = HiTheme.state
    if (theme.isNgClassic && theme.seed is HiThemeSeed.ColorSeed && !highContrastText()) return primary
    return textAccentOn(background, backdrop)
}

/** 作者与选中项沿用手选色。只有前景字需要针对深色底或近同色底校准。 */
@Composable
internal fun ColorScheme.identityAccentOn(background: Color, icon: Boolean = false): Color {
    val theme = HiTheme.state
    val raw = hiAccent(theme)
    if (theme.eInkMode) return raw
    val highContrast = highContrastText()
    if (icon && !highContrast) return raw
    val calibrate = highContrast || theme.darkTheme || theme.seed !is HiThemeSeed.ColorSeed
    return remember(raw, background, calibrate) {
        if (calibrate || TextColorContrastAdjuster.wcagContrastRatio(raw, background) < 1.5f) {
            TextColorContrastAdjuster.adjustForBackground(raw, background)
        } else raw
    }
}

/** 深色图标与选中底相近时只衬托图标，不改变图形或整行的原色。 */
@Composable
internal fun Modifier.accentBacking(active: Boolean, background: Color): Modifier {
    if (!active || !HiTheme.state.darkTheme || highContrastText()) return this
    val accent = MaterialTheme.colorScheme.hiAccent()
    val needsBacking = remember(accent, background) {
        TextColorContrastAdjuster.wcagContrastRatio(accent, background) < 2f
    }
    if (!needsBacking) return this
    val backing = accent.contrastingContent().copy(alpha = 0.68f)
    return drawBehind { drawCircle(backing) }
}

internal fun authorMetadata(author: String?, color: Color, before: String? = null, after: String? = null) =
    buildAnnotatedString {
        if (!before.isNullOrBlank()) append(before)
        if (!author.isNullOrBlank()) {
            if (length > 0) append(" · ")
            withStyle(SpanStyle(color = color, fontWeight = FontWeight.Medium)) { append(author) }
        }
        if (!after.isNullOrBlank()) {
            if (length > 0) append(" · ")
            append(after)
        }
    }

/** 小字号操作在实际底色上校准，保留色板与关系图标的原色。 */
@Composable
internal fun ColorScheme.textAccentOn(background: Color, backdrop: Color = surface): Color {
    return remember(primary, background, backdrop) {
        TextColorContrastAdjuster.adjustForBackground(primary, background.compositeOver(backdrop))
    }
}

/** 速览、正文和顶栏共享标题颜色。仅论坛指定的 CSS 色单独校准，不改写应用强调色。 */
@Composable
internal fun rememberThreadDetailTitleColor(rawColor: String?, background: Color, fallback: Color? = null): Color {
    val cs = MaterialTheme.colorScheme
    if (HiTheme.state.eInkMode) return cs.onSurface
    val custom = remember(rawColor) { TextColorContrastAdjuster.parseCssColor(rawColor) }
        ?: return fallback ?: cs.contentAccentOn(background)
    return remember(custom, background) { TextColorContrastAdjuster.adjustForBackground(custom, background) }
}
