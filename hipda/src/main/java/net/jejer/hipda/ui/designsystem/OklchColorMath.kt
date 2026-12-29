package net.jejer.hipda.ui.designsystem

import androidx.compose.ui.graphics.Color
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.hypot
import kotlin.math.pow

/** Shared OKLab / OKLCH color math used by theme palette generation and text contrast adjustment. */
internal object OklchColorMath {
    data class Oklch(val l: Float, val c: Float, val h: Float)

    fun Color.toOklch(): Oklch {
        val r = srgbToLinear(red)
        val g = srgbToLinear(green)
        val b = srgbToLinear(blue)
        val l = cbrt((0.4122214708f * r + 0.5363325363f * g + 0.0514459929f * b).toDouble()).toFloat()
        val m = cbrt((0.2119034982f * r + 0.6806995451f * g + 0.1073969566f * b).toDouble()).toFloat()
        val s = cbrt((0.0883024619f * r + 0.2817188376f * g + 0.6299787005f * b).toDouble()).toFloat()
        val okL = (0.2104542553f * l + 0.7936177850f * m - 0.0040720468f * s).coerceIn(0f, 1f)
        val okA = 1.9779984951f * l - 2.4285922050f * m + 0.4505937099f * s
        val okB = 0.0259040371f * l + 0.7827717662f * m - 0.8086757660f * s
        val chroma = hypot(okA, okB)
        val hue = ((Math.toDegrees(atan2(okB.toDouble(), okA.toDouble())).toFloat()) + 360f) % 360f
        return Oklch(okL, chroma, hue)
    }

    fun clampChromaToSrgb(
        okL: Float,
        targetChroma: Float,
        cosH: Float,
        sinH: Float,
        iterations: Int = 16,
    ): Float {
        if (isInSrgbGamut(okL, targetChroma * cosH, targetChroma * sinH)) return targetChroma
        var low = 0f
        var high = targetChroma
        repeat(iterations) {
            val mid = (low + high) * 0.5f
            if (isInSrgbGamut(okL, mid * cosH, mid * sinH)) low = mid else high = mid
        }
        return low
    }

    fun isInSrgbGamut(okL: Float, okA: Float, okB: Float): Boolean {
        val (r, g, b) = oklabToLinearRgb(okL, okA, okB)
        return r in 0f..1f && g in 0f..1f && b in 0f..1f
    }

    fun oklabToLinearRgb(okL: Float, okA: Float, okB: Float): Triple<Float, Float, Float> {
        val lCbrt = okL + 0.3963377774f * okA + 0.2158037573f * okB
        val mCbrt = okL - 0.1055613458f * okA - 0.0638541728f * okB
        val sCbrt = okL - 0.0894841775f * okA - 1.2914855480f * okB
        val l = lCbrt * lCbrt * lCbrt
        val m = mCbrt * mCbrt * mCbrt
        val s = sCbrt * sCbrt * sCbrt
        return Triple(
            +4.0767416621f * l - 3.3077115913f * m + 0.2309699292f * s,
            -1.2684380046f * l + 2.6097574011f * m - 0.3413193965f * s,
            -0.0041960863f * l - 0.7034186147f * m + 1.7076147010f * s,
        )
    }

    fun linearRelativeLuminance(r: Float, g: Float, b: Float): Float =
        0.2126f * r.coerceIn(0f, 1f) + 0.7152f * g.coerceIn(0f, 1f) + 0.0722f * b.coerceIn(0f, 1f)

    fun srgbToLinear(c: Float): Float =
        if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)

    fun linearToSrgb(c: Float): Float {
        val clamped = c.coerceIn(0f, 1f)
        return if (clamped <= 0.0031308f) clamped * 12.92f else 1.055f * clamped.pow(1f / 2.4f) - 0.055f
    }
}
