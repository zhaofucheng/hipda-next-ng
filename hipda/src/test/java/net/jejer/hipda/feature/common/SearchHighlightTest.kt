package net.jejer.hipda.feature.common

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.buildAnnotatedString
import net.jejer.hipda.ui.designsystem.HiColorPresets
import net.jejer.hipda.ui.designsystem.HiLightBackground
import net.jejer.hipda.ui.designsystem.glass.assertWcagContrastAtLeast
import net.jejer.hipda.ui.designsystem.hiColorSchemeFromSeed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchHighlightTest {

    @Test
    fun parseSearchHighlightKeywords_splitsDedupesFiltersAndSortsLongestFirst() {
        val keywords = parseSearchHighlightKeywords("  iPhone+电池  iphone ! 机械 键盘  ?  ")
        assertEquals(listOf("iPhone", "电池", "机械", "键盘"), keywords)
        assertTrue(parseSearchHighlightKeywords("   ").isEmpty())
        assertTrue(parseSearchHighlightKeywords(null).isEmpty())
    }

    @Test
    fun applySearchHighlight_preservesLinksAndHighlightsCaseInsensitively() {
        val style = SpanStyle(fontWeight = FontWeight.Bold, textDecoration = TextDecoration.Underline)
        val base = buildAnnotatedString {
            append("推荐 ")
            withLink(LinkAnnotation.Url("https://example.com")) {
                append("iPhone 16")
            }
            append(" 的 iphone 电池")
        }

        val highlighted = applySearchHighlight(base, listOf("iphone", "电池"), style)
        assertEquals(base.text, highlighted.text)
        assertEquals(1, highlighted.getLinkAnnotations(0, highlighted.length).size)
        val styledTexts = highlighted.spanStyles.filter { it.item == style }.map {
            highlighted.text.substring(it.start, it.end)
        }
        assertEquals(listOf("iPhone", "iphone", "电池"), styledTexts)
    }

    @Test
    fun applySearchHighlight_rejectsSharedLastCharacterButKeepsAdjacentMatches() {
        val highlighted = applySearchHighlight(
            AnnotatedString("abcde"),
            listOf("abc", "cd", "de", "e"),
            SpanStyle(fontWeight = FontWeight.Bold),
        )
        assertEquals(listOf(0 to 3, 3 to 5), highlighted.spanStyles.map { it.start to it.end })
    }

    @Test
    fun resolveSearchHighlightStyle_switchesForEInkMode() {
        val cs = lightColorScheme()
        val eInk = resolveSearchHighlightStyle(cs, eInkMode = true)
        assertEquals(TextDecoration.Underline, eInk.textDecoration)
        val normal = resolveSearchHighlightStyle(cs, eInkMode = false)
        assertEquals(cs.primary, normal.color)
        for (preset in HiColorPresets.ALL) {
            val classic = hiColorSchemeFromSeed(preset.color, darkTheme = false, lightBackground = HiLightBackground.NG_CLASSIC)
            val style = resolveSearchHighlightStyle(classic, eInkMode = false)
            assertWcagContrastAtLeast(4.5f, style.background.compositeOver(classic.surface), style.color, preset.id)
        }
    }
}
