package net.jejer.hipda.feature.threaddetail.chrome

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import java.io.File
import net.jejer.hipda.feature.common.ReaderButtons
import net.jejer.hipda.feature.common.ReadingTypographyController
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.HiThemeMode
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34])
class ReadingControlsTest {
    @get:Rule val compose = createComposeRule()

    @Test @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun standard() = inspect("standard", 411, 891, ReaderButtons())

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 1.3f)
    fun narrowLargeText() = inspect("narrow", 320, 640, ReaderButtons(120, 80), dark = true)

    @Test @Config(qualifiers = "w891dp-h411dp-land-xhdpi")
    fun landscape() = inspect("landscape", 891, 411, ReaderButtons(80, 0))

    @Test @Config(qualifiers = "w340dp-h800dp-xhdpi")
    fun ink() = inspect("ink", 340, 800, ReaderButtons(100, 65), ink = true)

    private fun inspect(name: String, width: Int, height: Int, original: ReaderButtons, dark: Boolean = false, ink: Boolean = false) {
        var current by mutableStateOf(original)
        var refreshOn by mutableStateOf(true)
        var pagingOn by mutableStateOf(true)
        compose.setContent {
            HiTheme(themeMode = if (dark) HiThemeMode.DARK else HiThemeMode.LIGHT, pureBlack = dark, eInkMode = ink) {
                ReadingTypographySheet(
                    ReadingTypographyController(
                        floatingStyle = current,
                        onSetFloatingControls = { size, alpha -> current = ReaderButtons(size, alpha) },
                        floatingRefreshEnabled = refreshOn,
                        floatingPagingEnabled = pagingOn,
                        onToggleFloatingRefresh = { refreshOn = it },
                        onToggleFloatingPaging = { pagingOn = it },
                    ),
                    onDismiss = {},
                )
            }
        }
        compose.onNodeWithText("字号排版").assertIsDisplayed()
        compose.onNodeWithText("悬浮按钮").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("稍后待读 3").assertExists()
        compose.onNodeWithText("长按直达顶楼或最新回复", substring = true).assertExists()
        compose.onNodeWithText("悬浮刷新").assertIsDisplayed()
        compose.onNodeWithText("悬浮翻屏").assertIsDisplayed()
        val card = compose.onNodeWithTag("reader_controls_card").assertIsDisplayed()
        val bounds = card.fetchSemanticsNode().boundsInRoot
        with(compose.density) {
            assertTrue(bounds.width <= minOf(460.dp, (width - 36).dp).toPx() + 1)
            assertTrue(bounds.height <= minOf(580.dp, height.dp * 0.84f).toPx() + 1)
        }
        val image = card.captureToImage().asAndroidBitmap()
        val file = File("build/reports/controls/$name.png")
        requireNotNull(file.parentFile).mkdirs()
        file.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        compose.onNodeWithText("悬浮刷新").performScrollTo().performClick()
        compose.waitForIdle()
        assertFalse(refreshOn)
        compose.onNodeWithText("悬浮刷新").performClick()
        compose.waitForIdle()
        assertTrue(refreshOn)
        compose.onNodeWithContentDescription("按钮大小").performScrollTo().performSemanticsAction(
            androidx.compose.ui.semantics.SemanticsActions.SetProgress,
        ) { it(if (original.scalePercent == 120) 80f else 120f) }
        compose.waitForIdle()
        assertEquals(if (original.scalePercent == 120) 80 else 120, current.scalePercent)
        if (ink) compose.onNodeWithContentDescription("背景透明度").assertIsNotEnabled()
        compose.onNodeWithText("恢复默认").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(ReaderButtons(), current)
    }
}
