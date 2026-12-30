package net.jejer.hipda.feature.threaddetail.chrome

import android.app.Application
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import net.jejer.hipda.data.settings.ReadingDividerStyle
import net.jejer.hipda.feature.common.ReaderButtons
import net.jejer.hipda.feature.common.ReadingTypographyController
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.HiThemeMode
import net.jejer.hipda.ui.designsystem.OnlineFontManager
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
    fun resetAndUndoInsideTheOpenDialogRestoresDivider() {
        var divider by mutableStateOf(ReadingDividerStyle.STRONG)
        var size by mutableIntStateOf(21)
        val linkedWrites = mutableListOf<Int>()
        compose.setContent {
            HiTheme {
                ReadingTypographySheet(
                    ReadingTypographyController(
                        titleFontSizeSp = size,
                        bodyFontSizeSp = size,
                        onSetLinkedFontSizeSp = { size = it; linkedWrites += it },
                        onSetTitleFontSizeSp = { error("同步时不应单独写标题字号") },
                        onSetBodyFontSizeSp = { error("同步时不应单独写正文字号") },
                        readingDividerStyle = divider,
                        onSetReadingDividerStyle = { divider = it },
                        onResetDefaults = { divider = ReadingDividerStyle.STANDARD; size = 16 },
                    ),
                    onDismiss = { error("撤销不应关闭 Aa 面板") },
                )
            }
        }
        compose.onNodeWithText("恢复排版").performScrollTo().performClick()
        compose.onNodeWithText("已恢复默认排版").assertIsDisplayed()
        assertEquals(ReadingDividerStyle.STANDARD, divider)
        compose.onNodeWithText("撤销").assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("reader_controls_card").assertIsDisplayed()
        assertEquals(ReadingDividerStyle.STRONG, divider)
        assertEquals(listOf(21), linkedWrites)
        compose.onNodeWithText("21sp").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun syncUsesBodySizeAndDraggingOnlyCommitsOnceOnRelease() {
        var linked by mutableStateOf(false)
        var title by mutableIntStateOf(22)
        var body by mutableIntStateOf(17)
        var lineHeight by mutableFloatStateOf(1.6f)
        val linkedWrites = mutableListOf<Int>()
        val lineWrites = mutableListOf<Float>()
        compose.setContent {
            HiTheme {
                ReadingTypographySheet(
                    ReadingTypographyController(
                        titleFontSizeSp = title,
                        bodyFontSizeSp = body,
                        linkTitleBodyFontSize = linked,
                        lineHeightMultiplier = lineHeight,
                        onSetLinkedFontSizeSp = {
                            linkedWrites += it
                            linked = true
                            title = it
                            body = it
                        },
                        onSetLinkTitleBodyFontSize = { assertFalse(it); linked = it },
                        onSetLineHeightMultiplier = { lineWrites += it; lineHeight = it },
                    ),
                    onDismiss = {},
                )
            }
        }
        compose.onNodeWithContentDescription("减小列表标题字号").assertExists()
        compose.onNodeWithContentDescription("增大帖子正文字号").assertExists()
        compose.onNodeWithText("同步标题").assertIsOff().performClick().assertIsOn()
        assertEquals(listOf(17), linkedWrites)
        val sizeSlider = compose.onNodeWithContentDescription("字号").performScrollTo()
        sizeSlider.performTouchInput {
            down(center)
            moveTo(percentOffset(0.75f, 0.5f))
            moveTo(percentOffset(0.95f, 0.5f))
        }
        compose.waitForIdle()
        assertEquals(listOf(17), linkedWrites)
        compose.onNodeWithText("17sp").assertDoesNotExist()
        sizeSlider.performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(2, linkedWrites.size)
        assertTrue(body > 17)
        assertEquals(title, body)
        compose.onNodeWithText("适中").performClick()
        assertTrue(lineWrites.isEmpty())
        val lineSlider = compose.onNodeWithContentDescription("行距").performScrollTo()
        lineSlider.performTouchInput {
            down(center)
            moveTo(percentOffset(0.7f, 0.5f))
            moveTo(percentOffset(0.9f, 0.5f))
        }
        compose.waitForIdle()
        assertTrue(lineWrites.isEmpty())
        lineSlider.performTouchInput { up() }
        compose.waitForIdle()
        assertTrue(lineWrites.single() > 1.6f)
        compose.onNodeWithText("同步标题").performClick().assertIsOff()
        assertEquals(2, linkedWrites.size)
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 1.3f)
    fun extraSpecimensAreLoadedOnDemandAndKeepPositionAcrossTabs() {
        compose.setContent {
            HiTheme {
                ReadingTypographySheet(ReadingTypographyController(), onDismiss = {})
            }
        }
        val lastFont = OnlineFontManager.CuratedFonts.last().displayName
        compose.onNodeWithText("更多字体").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(lastFont).assertDoesNotExist()
        compose.onNodeWithText("展开其余", substring = true).performScrollTo().performClick()
        compose.onNodeWithText(lastFont).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("收起字体").performScrollTo()
        compose.onNodeWithText("悬浮按钮").performClick()
        compose.onNodeWithText("底部间距").assertIsDisplayed()
        compose.onNodeWithText("字号排版").performClick()
        compose.onNodeWithText("收起字体").assertIsDisplayed().performClick()
        compose.onNodeWithText(lastFont).assertDoesNotExist()
    }

    @Test @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun standard() = inspect(411, 891, ReaderButtons())

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 1.3f)
    fun narrowLargeText() = inspect(320, 640, ReaderButtons(120, 80), dark = true)

    @Test @Config(qualifiers = "w891dp-h411dp-land-xhdpi")
    fun landscape() = inspect(891, 411, ReaderButtons(80, 0))

    @Test @Config(qualifiers = "w340dp-h800dp-xhdpi")
    fun ink() = inspect(340, 800, ReaderButtons(100, 65), ink = true)

    private fun inspect(width: Int, height: Int, original: ReaderButtons, dark: Boolean = false, ink: Boolean = false) {
        var divider by mutableStateOf(ReadingDividerStyle.STANDARD)
        var dividerWrites = 0
        var current by mutableStateOf(original)
        var refreshOn by mutableStateOf(true)
        var pagingOn by mutableStateOf(true)
        compose.setContent {
            HiTheme(themeMode = if (dark) HiThemeMode.DARK else HiThemeMode.LIGHT, pureBlack = dark, eInkMode = ink) {
                ReadingTypographySheet(
                    ReadingTypographyController(
                        readingDividerStyle = divider,
                        onSetReadingDividerStyle = { divider = it; dividerWrites++ },
                        floatingStyle = current,
                        onSetFloatingControls = { size, alpha, gap -> current = ReaderButtons(size, alpha, gap) },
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
        compose.onNodeWithContentDescription("帖子分隔线").performScrollTo().performSemanticsAction(
            androidx.compose.ui.semantics.SemanticsActions.SetProgress,
        ) { it(2f) }
        compose.onNodeWithText("清晰").assertIsDisplayed()
        compose.onNodeWithContentDescription("增大帖子分隔线").assertIsNotEnabled()
        assertEquals(1, dividerWrites)
        compose.waitForIdle()
        assertEquals(ReadingDividerStyle.STRONG, divider)
        compose.onNodeWithText("悬浮按钮").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("稍后待读 3").assertExists()
        compose.onNodeWithContentDescription("下一屏").assertIsDisplayed()
        compose.onNodeWithContentDescription("翻页与回复的底部间距").assertIsDisplayed()
        val card = compose.onNodeWithTag("reader_controls_card").assertIsDisplayed()
        val bounds = card.fetchSemanticsNode().boundsInRoot
        with(compose.density) {
            assertTrue(bounds.width <= minOf(488.dp, (width - 20).dp).toPx() + 1)
            assertTrue(bounds.height <= minOf(624.dp, (height - 20).dp).toPx() + 1)
        }
        fun toolbarY(label: String) = compose.onNodeWithContentDescription(label).fetchSemanticsNode().boundsInRoot.center.y
        val replyY = toolbarY("回复主题")
        val pageY = toolbarY("第 3 / 12 页，点按展开跳页")
        compose.onNodeWithContentDescription("翻页与回复的底部间距").performSemanticsAction(
            androidx.compose.ui.semantics.SemanticsActions.SetProgress,
        ) { it(40f) }
        compose.waitForIdle()
        assertEquals(40, current.toolbarGapDp)
        val previewDensity = compose.onNodeWithContentDescription("回复主题").fetchSemanticsNode().layoutInfo.density
        val lift = with(previewDensity) { (40 - original.toolbarGapDp).dp.toPx() }
        assertEquals(lift, replyY - toolbarY("回复主题"), 1f)
        assertEquals(lift, pageY - toolbarY("第 3 / 12 页，点按展开跳页"), 1f)
        compose.onNodeWithContentDescription("增大翻页与回复的底部间距").assertIsNotEnabled()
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
        if (ink) compose.onNodeWithContentDescription("背景透明度").assertDoesNotExist()
        compose.onNodeWithText("悬浮翻屏").performScrollTo().performClick()
        compose.onNodeWithText("恢复样式").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(if (ink) ReaderButtons(transparency = original.transparency) else ReaderButtons(), current)
        assertTrue(refreshOn)
        assertFalse(pagingOn)
        assertEquals(ReadingDividerStyle.STRONG, divider)
    }
}
