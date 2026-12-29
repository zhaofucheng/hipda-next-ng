package net.jejer.hipda.feature.threaddetail.body

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 帖子正文渲染期动态文字颜色对比度校准（tech-plan §5 `T6`、B4-E2a ②）。
 *
 * 原本已满足 WCAG 2.1 `≥ 4.5:1` 的颜色零失真原样返回；不可读颜色在 OKLCH 空间保持色相并二分校准明度与 sRGB 合法色度。
 */
object TextColorContrastAdjuster {

    const val MIN_CONTRAST_RATIO: Float = 4.5f
    private const val SEARCH_SAFETY_MARGIN: Float = 0.08f
    private const val ACHROMATIC_CHROMA_EPSILON: Float = 0.002f
    private const val VISITED_CHROMA_SCALE: Float = 0.65f
    private const val VISITED_MIN_CHROMA: Float = 0.028f
    private const val VISITED_LIGHTNESS_BLEND_CHROMATIC: Float = 0.14f
    private const val VISITED_LIGHTNESS_BLEND_ACHROMATIC: Float = 0.32f
    private val RGB_FUNC_REGEX = Regex("""^rgba?\(\s*(\d{1,3})\s*,\s*(\d{1,3})\s*,\s*(\d{1,3})(?:\s*,\s*[\d.]+)?\s*\)$""")

    fun wcagContrastRatio(first: Color, second: Color): Float {
        val l1 = first.luminance()
        val l2 = second.luminance()
        return (max(l1, l2) + 0.05f) / (min(l1, l2) + 0.05f)
    }

    /** 解析 Discuz `<font color="...">` 的十六进制、`rgb(...)` 与常用 CSS 颜色名；无效输入返回 `null`。 */
    fun parseCssColor(rawColor: String?): Color? {
        val norm = rawColor?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        NAMED_CSS_COLORS[norm]?.let { return Color(it) }
        if (norm.startsWith("#")) return parseHexColor(norm.substring(1))
        val m = RGB_FUNC_REGEX.matchEntire(norm) ?: return null
        val r = m.groupValues[1].toIntOrNull()?.coerceIn(0, 255) ?: return null
        val g = m.groupValues[2].toIntOrNull()?.coerceIn(0, 255) ?: return null
        val b = m.groupValues[3].toIntOrNull()?.coerceIn(0, 255) ?: return null
        return Color(r, g, b)
    }

    /** 解析 [rawColor] 并针对 [background] 校准为可读文字色；无法解析时回退 [fallback]。 */
    fun resolveCssTextColor(
        rawColor: String?,
        background: Color,
        fallback: Color,
        minContrastRatio: Float = MIN_CONTRAST_RATIO,
    ): Color = parseCssColor(rawColor)?.let { adjustForBackground(it, background, minContrastRatio) } ?: fallback

    /** 针对当前主题背景（浅色 / 深色 / OLED 纯黑）动态校准 [foreground]，保证 8-bit sRGB 输出满足 [minContrastRatio]。 */
    fun adjustForBackground(
        foreground: Color,
        background: Color,
        minContrastRatio: Float = MIN_CONTRAST_RATIO,
    ): Color {
        val fg = foreground.copy(alpha = 1f)
        val bg = background.copy(alpha = 1f)
        if (wcagContrastRatio(fg, bg) >= minContrastRatio) return fg

        val blackRatio = wcagContrastRatio(Color.Black, bg)
        val whiteRatio = wcagContrastRatio(Color.White, bg)
        val darken = when {
            blackRatio >= minContrastRatio && whiteRatio < minContrastRatio -> true
            whiteRatio >= minContrastRatio && blackRatio < minContrastRatio -> false
            else -> blackRatio >= whiteRatio
        }

        val targetRatio = minContrastRatio + SEARCH_SAFETY_MARGIN
        val (fgL, fgC, fgH) = fg.toOklch()
        val chroma = if (fgC < ACHROMATIC_CHROMA_EPSILON) 0f else fgC
        val rad = Math.toRadians(fgH.toDouble())
        val cosH = cos(rad).toFloat()
        val sinH = sin(rad).toFloat()

        var lowL = if (darken) 0f else fgL
        var highL = if (darken) fgL else 1f
        repeat(24) {
            val midL = (lowL + highL) * 0.5f
            val readable = wcagContrastRatio(colorAtOklch(midL, chroma, cosH, sinH), bg) >= targetRatio
            if (darken) {
                if (readable) lowL = midL else highL = midL
            } else {
                if (readable) highL = midL else lowL = midL
            }
        }
        val calibrated = colorAtOklch(if (darken) lowL else highL, chroma, cosH, sinH)
        return if (wcagContrastRatio(calibrated, bg) >= minContrastRatio) calibrated else if (darken) Color.Black else Color.White
    }

    /**
     * 基于未读已校正高亮色构造已读柔和变体：有彩色在 OKLCH 空间保色相降彩度并向 [background] 轻微收敛明度，
     * 无彩色向 [background] 收敛明度，最后统一经 [adjustForBackground] 保证 8-bit sRGB 输出严格满足 [minContrastRatio]。
     */
    fun softenForVisited(
        unreadForeground: Color,
        background: Color,
        minContrastRatio: Float = MIN_CONTRAST_RATIO,
    ): Color {
        val fg = unreadForeground.copy(alpha = 1f)
        val bg = background.copy(alpha = 1f)
        val (fgL, fgC, fgH) = fg.toOklch()
        val (bgL, _, _) = bg.toOklch()
        val isAchromatic = fgC < ACHROMATIC_CHROMA_EPSILON
        val blend = if (isAchromatic) VISITED_LIGHTNESS_BLEND_ACHROMATIC else VISITED_LIGHTNESS_BLEND_CHROMATIC
        val targetL = (fgL + (bgL - fgL) * blend).coerceIn(0f, 1f)
        val targetC = if (isAchromatic) 0f else (fgC * VISITED_CHROMA_SCALE).coerceAtLeast(min(fgC * 0.85f, VISITED_MIN_CHROMA))
        val rad = Math.toRadians(fgH.toDouble())
        val softened = colorAtOklch(targetL, targetC, cos(rad).toFloat(), sin(rad).toFloat())
        return adjustForBackground(softened, bg, minContrastRatio)
    }

    private fun parseHexColor(hex: String): Color? = when (hex.length) {
        3 -> {
            val r = hex[0].digitToIntOrNull(16) ?: return null
            val g = hex[1].digitToIntOrNull(16) ?: return null
            val b = hex[2].digitToIntOrNull(16) ?: return null
            Color(r * 17, g * 17, b * 17)
        }
        4 -> {
            val r = hex[0].digitToIntOrNull(16) ?: return null
            val g = hex[1].digitToIntOrNull(16) ?: return null
            val b = hex[2].digitToIntOrNull(16) ?: return null
            if (hex[3].digitToIntOrNull(16) == null) return null
            Color(r * 17, g * 17, b * 17)
        }
        6 -> hex.toLongOrNull(16)?.let { Color(0xFF000000L or it) }
        8 -> hex.toLongOrNull(16)?.let { Color(0xFF000000L or ((it ushr 8) and 0x00FFFFFFL)) }
        else -> null
    }

    private fun Color.toOklch(): Triple<Float, Float, Float> =
        with(net.jejer.hipda.ui.designsystem.OklchColorMath) { toOklch().let { Triple(it.l, it.c, it.h) } }

    private fun colorAtOklch(okL: Float, targetChroma: Float, cosH: Float, sinH: Float): Color {
        if (okL <= 0f) return Color.Black
        if (okL >= 1f) return Color.White
        if (targetChroma <= 0f) {
            val ch = quantizeSrgb(net.jejer.hipda.ui.designsystem.OklchColorMath.linearToSrgb(okL * okL * okL))
            return Color(ch, ch, ch, 1f)
        }
        val math = net.jejer.hipda.ui.designsystem.OklchColorMath
        val c = math.clampChromaToSrgb(okL, targetChroma, cosH, sinH, iterations = 14)
        val (r, g, b) = math.oklabToLinearRgb(okL, c * cosH, c * sinH)
        return Color(quantizeSrgb(math.linearToSrgb(r)), quantizeSrgb(math.linearToSrgb(g)), quantizeSrgb(math.linearToSrgb(b)), 1f)
    }

    private fun quantizeSrgb(c: Float): Float = (c.coerceIn(0f, 1f) * 255f).roundToInt() / 255f

    private val NAMED_CSS_COLORS: Map<String, Long> = mapOf(
        "aqua" to 0xFF00FFFFL, "black" to 0xFF000000L, "blue" to 0xFF0000FFL, "brown" to 0xFFA52A2AL,
        "cyan" to 0xFF00FFFFL, "darkblue" to 0xFF00008BL, "darkgray" to 0xFFA9A9A9L, "darkgreen" to 0xFF006400L,
        "darkgrey" to 0xFFA9A9A9L, "darkorange" to 0xFFFF8C00L, "darkorchid" to 0xFF9932CCL, "darkred" to 0xFF8B0000L,
        "darkslateblue" to 0xFF483D8BL, "darkslategray" to 0xFF2F4F4FL, "deepskyblue" to 0xFF00BFFFL, "dimgray" to 0xFF696969L,
        "fuchsia" to 0xFFFF00FFL, "gold" to 0xFFFFD700L, "gray" to 0xFF808080L, "green" to 0xFF008000L,
        "grey" to 0xFF808080L, "indigo" to 0xFF4B0082L, "khaki" to 0xFFF0E68CL, "lemonchiffon" to 0xFFFFFACDL,
        "lightblue" to 0xFFADD8E6L, "lightgray" to 0xFFD3D3D3L, "lime" to 0xFF00FF00L, "magenta" to 0xFFFF00FFL,
        "maroon" to 0xFF800000L, "mediumturquoise" to 0xFF48D1CCL, "navy" to 0xFF000080L, "olive" to 0xFF808000L,
        "orange" to 0xFFFFA500L, "palegreen" to 0xFF98FB98L, "pink" to 0xFFFFC0CBL, "plum" to 0xFFDDA0DDL,
        "purple" to 0xFF800080L, "red" to 0xFFFF0000L, "royalblue" to 0xFF4169E1L, "sandybrown" to 0xFFF4A460L,
        "seagreen" to 0xFF2E8B57L, "sienna" to 0xFFA0522DL, "silver" to 0xFFC0C0C0L, "slategray" to 0xFF708090L,
        "teal" to 0xFF008080L, "wheat" to 0xFFF5DEB3L, "white" to 0xFFFFFFFFL, "yellow" to 0xFFFFFF00L,
        "yellowgreen" to 0xFF9ACD32L,
    )
}
