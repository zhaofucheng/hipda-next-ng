package net.jejer.hipda.feature.common

import android.app.Application
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.style.TextDecoration
import net.jejer.hipda.data.threaddetail.ThreadDetailFloorItem
import net.jejer.hipda.feature.threaddetail.PostFloorCard
import net.jejer.hipda.feature.threaddetail.body.TextColorContrastAdjuster
import net.jejer.hipda.parser.threaddetail.ContentBlock
import net.jejer.hipda.parser.threaddetail.InlineSpan
import net.jejer.hipda.parser.threaddetail.PostFloor
import net.jejer.hipda.ui.designsystem.HiColorPresets
import net.jejer.hipda.ui.designsystem.HiLightBackground
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.HiThemeMode
import net.jejer.hipda.ui.designsystem.glass.GlassDegradationReason
import net.jejer.hipda.ui.designsystem.glass.GlassEnvironmentState
import net.jejer.hipda.ui.designsystem.glass.ProvideGlassEnvironment
import net.jejer.hipda.ui.designsystem.glass.assertWcagContrastAtLeast
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class ContentAccentTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun searchAndLinksPreservePresetsAndRecalibrateForAccessibility() {
        var highContrast by mutableStateOf(false)
        var ink by mutableStateOf(false)
        var background by mutableStateOf(HiLightBackground.NG_CLASSIC)
        val styles = mutableMapOf<String, Triple<Color, Color, SpanStyle>>()
        compose.setContent {
            val reasons = if (highContrast) setOf(GlassDegradationReason.HIGH_CONTRAST_TEXT) else emptySet()
            ProvideGlassEnvironment(GlassEnvironmentState(reasons)) {
                for (preset in HiColorPresets.ALL) {
                    HiTheme(themeMode = HiThemeMode.LIGHT, seed = preset.toSeed(), lightBackground = background, eInkMode = ink) {
                        val cs = MaterialTheme.colorScheme
                        styles[preset.id] = Triple(cs.surface, cs.contentAccentOn(cs.surface), rememberSearchHighlightStyle(cs, ink))
                    }
                }
            }
        }
        compose.waitForIdle()
        for (preset in HiColorPresets.ALL) {
            val (_, link, highlight) = styles.getValue(preset.id)
            assertEquals(preset.id, preset.color, link)
            assertEquals(preset.id, preset.color, highlight.color)
        }
        fun checkContrast() {
            compose.waitForIdle()
            for ((id, colors) in styles) {
                val (surface, link, highlight) = colors
                assertWcagContrastAtLeast(4.5f, surface, link, "$id links")
                assertWcagContrastAtLeast(4.5f, highlight.background.compositeOver(surface), highlight.color, "$id search")
            }
        }
        highContrast = true
        checkContrast()
        highContrast = false
        background = HiLightBackground.WARM_PAPER
        checkContrast()
        ink = true
        compose.waitForIdle()
        for ((_, colors) in styles) {
            assertEquals(Color.Black, colors.second)
            assertEquals(TextDecoration.Underline, colors.third.textDecoration)
        }
    }

    @Test
    fun darkAuthorAdjustsOnActualBackgroundWithoutChangingIconsOrLightColor() {
        var dark by mutableStateOf(false)
        var preset by mutableStateOf(HiColorPresets.DeepPurple)
        var bg = Color.Unspecified
        var text = Color.Unspecified
        var icon = Color.Unspecified
        compose.setContent {
            HiTheme(themeMode = if (dark) HiThemeMode.DARK else HiThemeMode.LIGHT, seed = preset.toSeed()) {
                val cs = MaterialTheme.colorScheme
                bg = cs.surfaceContainer
                text = cs.identityAccentOn(bg)
                icon = cs.identityAccentOn(bg, icon = true)
            }
        }
        for (night in listOf(false, true, false)) {
            dark = night
            for (color in listOf(HiColorPresets.DeepPurple, HiColorPresets.Brand, HiColorPresets.Yellow)) {
                preset = color
                compose.waitForIdle()
                assertEquals(color.color, icon)
                assertEquals(if (night) TextColorContrastAdjuster.adjustForBackground(color.color, bg) else color.color, text)
            }
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun floorAuthorBadgeLinksQuoteJumpAndAttachmentPaintSelectedPixels() {
        val blocks = listOf(
            ContentBlock.Text(listOf(InlineSpan.Link("查看网页", "https://example.org/"))),
            ContentBlock.Text(listOf(InlineSpan.Email("hi@example.org"))),
            ContentBlock.Quote("引用作者", "", "引用内容", "12000", "23"),
            ContentBlock.GoToFloor("跳转", "12000", "23", 2, "引用作者"),
            ContentBlock.Attachment("https://example.org/file.zip", "示例附件.zip", null),
        )
        val floor = PostFloor("24", 3, 1, "321", "楼层作者", null, "昨天", false, null, null, null, blocks)
        var preset by mutableStateOf(HiColorPresets.Brand)
        compose.setContent {
            HiTheme(themeMode = HiThemeMode.LIGHT, seed = preset.toSeed(), showAvatars = false) {
                PostFloorCard(
                    ThreadDetailFloorItem(floor, isAuthorBlocked = false), isOp = true,
                    listState = rememberLazyListState(), onOpenImageViewer = {}, onAuthorClick = { _, _ -> },
                    onToggleAuthorOnly = {}, onJumpToFloor = { _, _ -> },
                )
            }
        }
        for (choice in listOf(HiColorPresets.Brand, HiColorPresets.Red, HiColorPresets.Brand)) {
            preset = choice
            compose.waitForIdle()
            for (label in listOf("楼层作者", "楼主", "查看网页", "hi@example.org", "查看原楼", "第 2 楼 · 引用作者", "示例附件.zip")) {
                val image = compose.onNodeWithText(label, useUnmergedTree = true).captureToImage().asAndroidBitmap()
                val pixels = IntArray(image.width * image.height)
                image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
                val expected = when (label) {
                    "楼主" -> TextColorContrastAdjuster.adjustForBackground(
                        choice.color, choice.color.copy(alpha = 0.12f).compositeOver(Color.White),
                    )
                    else -> choice.color
                }
                assertTrue("${choice.id} $label 应显示 $expected", expected.toArgb() in pixels)
            }
        }
    }
}
