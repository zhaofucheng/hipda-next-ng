package net.jejer.hipda.feature.forum

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import net.jejer.hipda.data.settings.ThreadListTime
import net.jejer.hipda.data.threadlist.ThreadListItem
import net.jejer.hipda.feature.app.OfflineTestImageLoader
import net.jejer.hipda.feature.common.LocalHiImageLoader
import net.jejer.hipda.parser.threadlist.ThreadSummary
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.HiThemeMode
import net.jejer.hipda.ui.designsystem.HiThreadListLayout
import net.jejer.hipda.ui.designsystem.HiThreadListOrder
import net.jejer.hipda.ui.designsystem.glass.assertWcagContrastAtLeast
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34], qualifiers = "w520dp-h800dp-xhdpi")
class ThreadRowMetadataTest {
    @get:Rule val compose = createComposeRule()

    private val item = ThreadListItem(
        ThreadSummary(
            "42", "发帖时间测试", null, null, false, false, false, "长用户名测试账号", "1", null,
            "昨天 09:05", "2026-01-01 17:59", "回复者", "123", "4567", true, 5,
        ),
        isVisited = true,
        lastReadReplies = 111,
    )

    private fun node(text: String, substring: Boolean = false) =
        compose.onNodeWithText(text, substring = substring, useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode()

    private fun SemanticsNode.layout(): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        return results.single()
    }

    @Test
    fun bothOrders_keepAuthorRepliesAndCreationTime_whenResizingAt130Percent() {
        var order by mutableStateOf(HiThreadListOrder.AUTHOR_TOP)
        var width by mutableStateOf(520.dp)
        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, fontScale = 1.3f),
                LocalHiImageLoader provides OfflineTestImageLoader,
            ) {
                HiTheme(themeMode = HiThemeMode.LIGHT, threadListLayout = HiThreadListLayout.AVATAR, threadListOrder = order) {
                    Box(Modifier.width(width)) {
                        ThreadListRow(
                            item, rowIndex = 0, selected = false, compactLayout = width < FORUM_COMPACT_ROW_WIDTH_THRESHOLD,
                            onClick = {}, availableWidth = width, isPrefetched = true, timeMode = ThreadListTime.CREATED, referenceDate = LocalDate.of(2026, 1, 1),
                        )
                    }
                }
            }
        }
        for (position in HiThreadListOrder.entries) {
            order = position
            for (dp in listOf(360, 340, 300, 219, 160, 520)) {
                width = dp.dp
                compose.waitForIdle()
                val label = "$position ${dp}dp"
                val author = node(item.summary.author)
                val count = node("123 +12", substring = true)
                val time = node("2025-12-31 09:05")
                assertTrue("$label 作者应可读", author.layout().getLineEnd(0, visibleEnd = true) >= 2)
                assertFalse("$label 计数被截断", count.layout().hasVisualOverflow)
                val layout = time.layout()
                assertFalse("$label 时间被截断 $layout", layout.hasVisualOverflow)
                val a = author.boundsInRoot
                val c = count.boundsInRoot
                val t = time.boundsInRoot
                assertFalse("$label 作者与计数重叠", a.overlaps(c))
                assertFalse("$label 作者与时间重叠", a.overlaps(t))
                assertFalse("$label 计数与时间重叠", c.overlaps(t))
                assertTrue("$label 右侧越界", maxOf(c.right, t.right) <= with(compose.density) { width.toPx() } + 1f)
                val title = node(item.summary.title).boundsInRoot
                if (position == HiThreadListOrder.AUTHOR_TOP) assertTrue(label, t.bottom <= title.top)
                else assertTrue(label, title.bottom <= a.top)
                if (dp <= 300) {
                    node("123 +12")
                    assertTrue("$label 完整时间应换行", t.top >= c.bottom)
                    compose.onNodeWithContentDescription("帖子已预加载", useUnmergedTree = true).assertDoesNotExist()
                } else if (dp == 520) {
                    node("123 +12/4567")
                    assertTrue("$label 宽栏时间应与计数同行", t.left > c.right)
                    compose.onNodeWithContentDescription("帖子已预加载", useUnmergedTree = true).assertIsDisplayed()
                }
            }
        }
    }

    @Test
    fun cachedFirstPostAddsMinutesWithoutExpandingPreviewOrUsingLastReply() {
        var mode by mutableStateOf(ThreadListTime.LAST_REPLY)
        var first by mutableStateOf<String?>(null)
        val dateOnly = item.copy(summary = item.summary.copy(timeCreate = "2026-1-1"))
        compose.setContent {
            HiTheme(showAvatars = false) {
                ThreadListRow(dateOnly, rowIndex = 0, selected = false, compactLayout = false, onClick = {}, firstPostTime = first, timeMode = mode)
            }
        }
        node("2026-01-01 17:59")
        mode = ThreadListTime.CREATED
        compose.waitForIdle()
        node("2026-01-01")
        first = "2026-1-1 08:09:55"
        compose.waitForIdle()
        node("2026-01-01 08:09")
        compose.onNodeWithText("2026-01-01 17:59", useUnmergedTree = true).assertDoesNotExist()
        mode = ThreadListTime.LAST_REPLY
        compose.waitForIdle()
        node("2026-01-01 17:59")
    }

    @Test
    fun ngClassic_unreadAuthorMatchesThePresetInBothOrders() {
        var order by mutableStateOf(HiThreadListOrder.AUTHOR_TOP)
        compose.setContent {
            HiTheme(themeMode = HiThemeMode.LIGHT, showAvatars = false, threadListOrder = order) {
                ThreadListRow(item.copy(isVisited = false), rowIndex = 0, selected = false, compactLayout = false, onClick = {})
            }
        }
        for (position in HiThreadListOrder.entries) {
            order = position
            val author = node(item.summary.author).config[SemanticsProperties.Text].single().spanStyles.single().item
            assertEquals(position.name, Color(0xFF33B6EA), author.color)
        }
    }

    @Test
    fun visitedAuthorAndNewReplies_followRowBackgroundAndInkMode() {
        var selected by mutableStateOf(false)
        var ink by mutableStateOf(false)
        var mode by mutableStateOf(HiThemeMode.LIGHT)
        var order by mutableStateOf(HiThreadListOrder.AUTHOR_TOP)
        lateinit var scheme: ColorScheme
        compose.setContent {
            HiTheme(themeMode = mode, showAvatars = false, threadListOrder = order, eInkMode = ink, threadListZebra = true) {
                scheme = MaterialTheme.colorScheme
                ThreadListRow(item, rowIndex = 1, selected = selected, compactLayout = false, onClick = {})
            }
        }
        for (position in HiThreadListOrder.entries) {
            order = position
            ink = false
            for (themeMode in listOf(HiThemeMode.LIGHT, HiThemeMode.DARK)) {
                mode = themeMode
                for (active in listOf(false, true)) {
                    selected = active
                    compose.waitForIdle()
                    val bg = if (active) resolveThreadRowSelectedBackground(scheme, themeMode == HiThemeMode.DARK) else scheme.surfaceContainer
                    val author = node(item.summary.author).config[SemanticsProperties.Text].single().spanStyles.single().item
                    val delta = node("123 +12/4567").config[SemanticsProperties.Text].single().spanStyles.single().item
                    assertEquals(scheme.onSurfaceVariant, author.color)
                    assertWcagContrastAtLeast(4.5f, bg, delta.color, "$position $themeMode selected=$active +12")
                }
            }
            ink = true
            compose.waitForIdle()
            assertEquals(HiEInkTokens.InkVisited, node(item.summary.author).config[SemanticsProperties.Text].single().spanStyles.single().item.color)
            val delta = node("123 +12/4567").config[SemanticsProperties.Text].single().spanStyles.single().item
            assertEquals(HiEInkTokens.InkBlack, delta.color)
            assertEquals(FontWeight.Bold, delta.fontWeight)
        }
    }
}
