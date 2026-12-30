package net.jejer.hipda.feature.forum

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import net.jejer.hipda.feature.common.ForumListSource
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.HiThemeMode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34])
class ForumPeriodMenuTest {
    @get:Rule val compose = createComposeRule()

    @Test @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun hot() = checkPeriod("hot", ForumListSource.HotDay, "近一天", "近一周", 168)

    @Test @Config(qualifiers = "w460dp-h891dp-xhdpi")
    fun newWide() = checkPeriod("hours", ForumListSource.TodayNew, "24小时", "8小时", 8)

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 1.3f)
    fun newNarrow() = checkPeriod("new", ForumListSource.TodayNew, "24小时", "4小时", 4)

    @Test @Config(qualifiers = "w240dp-h640dp-xhdpi", fontScale = 1.3f)
    fun inkPane() = checkPeriod("ink", ForumListSource.HotDay, "近一天", "近两天", 48)

    private fun checkPeriod(name: String, source: ForumListSource, initial: String, target: String, expected: Int) {
        var selectedHours by mutableIntStateOf(24)
        var toTop = 0
        var changes = 0
        compose.setContent {
            HiTheme(themeMode = if (name == "new") HiThemeMode.DARK else HiThemeMode.LIGHT, eInkMode = name == "ink") {
                ForumTopBar(
                    title = if (source == ForumListSource.HotDay) "D 版热帖" else "今日新帖",
                    source = source, followedForums = emptyList(), sortByPostTime = false, showForumTabs = false,
                    glassState = null, isScrolled = { true }, scrollState = rememberForumTopBarScrollState(false),
                    onSelectSource = {}, onNewThreadClick = {}, onSelectSortByPostTime = {}, onManageForumsClick = {},
                    onOpenSidebar = {}, onRefresh = {}, onSearchClick = {}, onTogglePreviewExpanded = {},
                    periodHours = selectedHours, onSelectPeriod = { changes++; selectedHours = it },
                    onScrollToTop = { toTop++ },
                    modifier = Modifier.background(MaterialTheme.colorScheme.surface).testTag("bar"),
                )
            }
        }
        val bar = compose.onNodeWithTag("bar")
        val height = bar.fetchSemanticsNode().size.height
        compose.onNodeWithContentDescription("发新帖").assertIsDisplayed()
        if (name != "ink") compose.onNodeWithContentDescription("搜索").assertIsDisplayed()
        compose.onNodeWithText("D 版热帖").assertDoesNotExist()
        compose.onNodeWithText("今日新帖").assertDoesNotExist()
        compose.onNodeWithText("新帖").assertDoesNotExist()
        compose.onNodeWithText("热帖").assertDoesNotExist()
        compose.onNodeWithText(target).assertDoesNotExist()
        val sourceName = if (source == ForumListSource.HotDay) "热帖" else "新帖"
        compose.onNodeWithContentDescription("$sourceName，$initial").assertIsDisplayed().performTouchInput { click() }
        compose.onNode(hasText(initial) and isSelected()).assertIsDisplayed()
        if (name == "ink") {
            compose.onNodeWithText("搜索").assertIsDisplayed()
            compose.onNodeWithText("刷新").assertIsDisplayed()
            compose.onNodeWithContentDescription("展开摘要").assertIsDisplayed()
        }
        compose.onNodeWithText(target).assertIsDisplayed().performTouchInput { click() }
        compose.waitForIdle()
        assertEquals(expected, selectedHours)
        assertEquals(0, toTop)
        assertEquals(height, bar.fetchSemanticsNode().size.height)
        compose.onNodeWithText(target).assertIsDisplayed().performClick()
        compose.onNode(hasText(target) and isSelected()).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(initial).assertDoesNotExist()
        compose.onNodeWithContentDescription("$sourceName，$target").assertIsDisplayed()
        assertEquals(1, changes)
        assertEquals(0, toTop)
    }
}
