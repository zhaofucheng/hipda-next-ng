package net.jejer.hipda.feature.settings

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import net.jejer.hipda.data.network.DohStatus
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.DirectConnectMode
import net.jejer.hipda.testing.withAnimatorDurationScale
import net.jejer.hipda.ui.designsystem.HiDarkBackground
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.HiThemeMode
import net.jejer.hipda.ui.designsystem.glass.wcagContrastRatio
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsContrastTest {
    @Test
    fun forumAndDohControlsStayVisibleAcrossThemeChanges() = withAnimatorDurationScale(0f) {
        val settings = AppSettings(directConnectMode = DirectConnectMode.SMART)
        val network = MutableStateFlow(DohStatus())
        var forums by mutableStateOf(true)
        var dark by mutableStateOf<HiDarkBackground?>(HiDarkBackground.DARK)
        var ink by mutableStateOf(false)
        var surface = Color.Unspecified
        setContent {
            HiTheme(
                themeMode = if (dark == null) HiThemeMode.LIGHT else HiThemeMode.DARK,
                darkBackground = dark ?: HiDarkBackground.DARK,
                eInkMode = ink,
            ) {
                surface = MaterialTheme.colorScheme.surface
                if (forums) {
                    ManageForumsScreen(settings.followedForums, {}, {}, { _, _ -> }, {}, PaddingValues(0.dp))
                } else {
                    Column(Modifier.background(surface).verticalScroll(rememberScrollState())) {
                        DohSettingsBlock(settings, {}, network, listOf("forum.example.org", "img.example.org"))
                    }
                }
            }
        }

        val failures = mutableListOf<String>()
        fun checkContrast(label: String, node: SemanticsNodeInteraction, minimum: Float = 3f) {
            val pixels = node.assertIsDisplayed().captureToImage().toPixelMap()
            var visiblePixels = 0
            for (y in 0 until pixels.height) for (x in 0 until pixels.width) {
                if (wcagContrastRatio(surface, pixels[x, y]) >= minimum) visiblePixels++
            }
            if (visiblePixels < 16) failures += "$label ($dark, ink=$ink) 仅 $visiblePixels 像素达到 $minimum"
        }

        for (background in listOf(HiDarkBackground.DARK, HiDarkBackground.PURE_BLACK, HiDarkBackground.GRAY, null)) {
            dark = background
            forums = true
            waitForIdle()
            checkContrast("移除", onAllNodes(hasContentDescription("移除 ", substring = true)).onFirst())
            checkContrast("下移", onAllNodes(hasContentDescription("下移 ", substring = true)).onFirst().assertIsEnabled())
            forums = false
            waitForIdle()
            checkContrast("测速", onNodeWithContentDescription("测速 Alibaba").performScrollTo().assertIsEnabled())
            checkContrast("添加", onNodeWithContentDescription("添加节点").performScrollTo())
            checkContrast("自定义", onNodeWithText("自定义").performScrollTo(), 4.5f)
        }
        ink = true
        waitForIdle()
        checkContrast("添加", onNodeWithContentDescription("添加节点").performScrollTo())
        assertTrue(failures.joinToString(), failures.isEmpty())
    }
}
