package net.jejer.hipda.feature.forum

import android.app.Application
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import net.jejer.hipda.data.favorite.FavoriteCacheSnapshot
import net.jejer.hipda.data.settings.HapticAction
import net.jejer.hipda.data.settings.HapticFeedbackLevel
import net.jejer.hipda.data.settings.ThreadListTime
import net.jejer.hipda.data.threadlist.ThreadListItem
import net.jejer.hipda.feature.app.OfflineTestImageLoader
import net.jejer.hipda.feature.common.LocalHiImageLoader
import net.jejer.hipda.feature.common.LocalThreadRelations
import net.jejer.hipda.feature.mine.MineThreadRow
import net.jejer.hipda.parser.threadlist.ThreadSummary
import net.jejer.hipda.ui.designsystem.HiColorPresets
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiHighlighterTab
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.HiThemeMode
import net.jejer.hipda.ui.designsystem.HiThreadListLayout
import net.jejer.hipda.ui.designsystem.HiThreadListOrder
import net.jejer.hipda.ui.designsystem.feedback.LocalDisabledHaptics
import net.jejer.hipda.ui.designsystem.feedback.rememberConfiguredHapticFeedback
import net.jejer.hipda.ui.designsystem.glass.GlassDegradationReason
import net.jejer.hipda.ui.designsystem.glass.GlassEnvironmentState
import net.jejer.hipda.ui.designsystem.glass.ProvideGlassEnvironment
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
    @Test
    fun dividerAlignsWithTitleWhenAvatarColumnIsPresentOrHidden() {
        val layout = HiThreadListLayout.AVATAR
        assertEquals(60.dp, resolveThreadRowDividerStartIndent(layout, 360.dp, true))
        assertEquals(12.dp, resolveThreadRowDividerStartIndent(layout, 360.dp, false))
        assertEquals(12.dp, resolveThreadRowDividerStartIndent(layout, 360.dp, true, HiThreadListOrder.AUTHOR_TOP))
        assertEquals(12.dp, resolveThreadRowDividerStartIndent(layout, 200.dp, true))
        assertEquals(64.dp, resolveThreadRowDividerStartIndent(layout, 360.dp, true, horizontalPadding = 16.dp))
    }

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
    fun relationIcons_followKnownIdsAndLeaveTheRowClickable() {
        var relations by mutableStateOf(FavoriteCacheSnapshot(ownerUid = "1"))
        var opened = 0
        compose.setContent {
            HiTheme(showAvatars = false) {
                CompositionLocalProvider(LocalThreadRelations provides relations) {
                    ThreadListRow(
                        item = item, rowIndex = 0, selected = false, compactLayout = false,
                        availableWidth = 320.dp, onClick = { opened++ },
                    )
                }
            }
        }
        fun icon(label: String) = compose.onNodeWithContentDescription(label, useUnmergedTree = true)
        icon("已收藏").assertDoesNotExist()
        icon("已关注").assertDoesNotExist()
        compose.runOnIdle { relations = relations.copy(favoriteTids = setOf("42")) }
        icon("已收藏").assertIsDisplayed()
        icon("已关注").assertDoesNotExist()
        compose.runOnIdle { relations = relations.copy(attentionTids = setOf("42")) }
        val star = icon("已收藏").fetchSemanticsNode().boundsInRoot
        val heart = icon("已关注").fetchSemanticsNode().boundsInRoot
        assertTrue(star.right <= heart.left)
        compose.onNodeWithText("发帖时间测试", substring = true).performClick()
        compose.runOnIdle {
            assertEquals(1, opened)
            relations = FavoriteCacheSnapshot(ownerUid = "2", attentionTids = setOf("42"))
        }
        icon("已收藏").assertDoesNotExist()
        icon("已关注").assertIsDisplayed()
    }

    @Test
    fun relationIcons_trackTheRowAccentAcrossThemesAndInk() {
        var preset by mutableStateOf(HiColorPresets.Brand)
        var dark by mutableStateOf(false)
        var ink by mutableStateOf(false)
        var selected by mutableStateOf(false)
        val relations = FavoriteCacheSnapshot(ownerUid = "1", favoriteTids = setOf("42"), attentionTids = setOf("42"))
        compose.setContent {
            HiTheme(
                themeMode = if (dark) HiThemeMode.DARK else HiThemeMode.LIGHT,
                seed = preset.toSeed(), showAvatars = false, eInkMode = ink,
            ) {
                CompositionLocalProvider(LocalThreadRelations provides relations) {
                    ThreadListRow(item, rowIndex = 0, selected = selected, compactLayout = false, onClick = {})
                }
            }
        }
        fun checkIcons() {
            compose.waitForIdle()
            val count = node("+12", substring = true).config[SemanticsProperties.Text].single()
            val textColor = count.spanStyles.single().item.color
            val expected = if (ink) HiEInkTokens.InkBlack else preset.color
            if (ink) assertEquals(expected, textColor)
            for (label in listOf("已收藏", "已关注")) {
                val bitmap = compose.onNodeWithContentDescription(label, useUnmergedTree = true).captureToImage().asAndroidBitmap()
                val pixels = IntArray(bitmap.width * bitmap.height)
                bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                assertTrue("$label 主题色 $expected，dark=$dark ink=$ink", expected.toArgb() in pixels)
            }
        }
        checkIcons()
        preset = HiColorPresets.Red
        selected = true
        checkIcons()
        dark = true
        checkIcons()
        ink = true
        checkIcons()
    }

    @Test
    fun deltaHasIndependentActionOnInlineAndWrappedCounts() {
        var opened = 0
        var chased = 0
        var narrow by mutableStateOf(false)
        compose.setContent {
            HiTheme(showAvatars = false) {
                ThreadListRow(
                    item = item, rowIndex = 0, selected = false, compactLayout = false,
                    availableWidth = if (narrow) 120.dp else 500.dp,
                    onClick = { opened++ }, onNewReplies = { chased++ },
                )
            }
        }
        compose.onNodeWithText("+12", substring = true).performClick()
        compose.runOnIdle { narrow = true }
        compose.onNodeWithText("+12", substring = true).performClick()
        assertEquals(2, chased)
        assertEquals(0, opened)
        compose.onNodeWithText("发帖时间测试", substring = true).performClick()
        assertEquals(1, opened)
    }

    @Test
    fun threadRows_oneHapticPerGesture_andNoFeedbackOnScrollOrWhenOff() {
        val events = mutableListOf<HapticFeedbackType>()
        val recorder = object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) { events += hapticFeedbackType }
        }
        // 标准点击与轻柔档直接调用 View，只有标准长按转发给 Compose。
        val platform = mutableListOf<Int>()
        var disabled by mutableStateOf(emptySet<HapticAction>())
        var level by mutableStateOf(HapticFeedbackLevel.STANDARD)
        var opened = 0
        var held = 0
        var chased = 0
        var selected by mutableStateOf(false)
        compose.setContent {
            val host = LocalView.current
            val hapticView = remember(host) {
                object : View(host.context) {
                    override fun performHapticFeedback(feedbackConstant: Int): Boolean {
                        platform += feedbackConstant
                        return true
                    }
                }
            }
            CompositionLocalProvider(LocalHapticFeedback provides recorder, LocalView provides hapticView) {
                CompositionLocalProvider(
                    LocalView provides host,
                    LocalHapticFeedback provides rememberConfiguredHapticFeedback(level, HapticAction.LONG_PRESS !in disabled),
                    LocalDisabledHaptics provides disabled,
                ) {
                    HiTheme(showAvatars = false) {
                        LazyColumn {
                            item { HiHighlighterTab("切换版块", selected, { selected = true }, hapticAction = HapticAction.SWITCH_FORUM) }
                            item { MineThreadRow("历史记录", onLongClick = { held++ }) { opened++ } }
                            items(20) { index ->
                                ThreadListRow(
                                    item = item.copy(
                                        summary = item.summary.copy(title = "主题 $index"),
                                        lastReadReplies = if (index == 0) 111 else 123,
                                    ),
                                    rowIndex = index,
                                    selected = false,
                                    compactLayout = false,
                                    onClick = { opened++ },
                                    onNewReplies = { chased++ },
                                    onLongClick = { held++ },
                                )
                            }
                        }
                    }
                }
            }
        }
        val history = compose.onNodeWithText("历史记录")
        val forum = compose.onNodeWithText("主题 0")
        history.performTouchInput { longClick() }
        forum.performTouchInput { longClick() }
        assertEquals(2, held)
        assertEquals(0, opened)
        assertEquals(List(2) { HapticFeedbackType.LongPress }, events)
        assertTrue(platform.isEmpty())
        events.clear()
        history.performTouchInput { click() }
        forum.performTouchInput { click() }
        assertEquals(2, opened)
        assertEquals(List(2) { HapticFeedbackConstants.VIRTUAL_KEY }, platform)
        assertTrue(events.isEmpty())
        platform.clear()
        compose.onNodeWithText("+12", substring = true).performClick()
        assertEquals(1, chased)
        assertEquals(listOf(HapticFeedbackConstants.VIRTUAL_KEY), platform)
        platform.clear()
        val tab = compose.onNodeWithText("切换版块")
        tab.performClick()
        tab.performClick()
        assertEquals(listOf(HapticFeedbackConstants.VIRTUAL_KEY), platform)
        assertTrue(events.isEmpty())
        platform.clear()
        compose.runOnIdle { disabled = setOf(HapticAction.OPEN_THREAD) }
        compose.onNodeWithText("+12", substring = true).performClick()
        assertEquals(2, chased)
        forum.performTouchInput { click() }
        history.performTouchInput { longClick() }
        assertEquals(listOf(HapticFeedbackType.LongPress), events)
        assertTrue(platform.isEmpty())
        events.clear()
        compose.runOnIdle { disabled = setOf(HapticAction.LONG_PRESS, HapticAction.SWITCH_FORUM); selected = false }
        tab.performClick()
        history.performTouchInput { click() }
        forum.performTouchInput { longClick() }
        assertEquals(listOf(HapticFeedbackConstants.VIRTUAL_KEY), platform)
        assertTrue(events.isEmpty())
        platform.clear()
        assertTrue(selected)
        events.clear()
        compose.runOnIdle { level = HapticFeedbackLevel.OFF; disabled = emptySet() }
        forum.performTouchInput { click() }
        history.performTouchInput { longClick() }
        assertEquals(5, opened)
        assertEquals(5, held)
        assertTrue(platform.isEmpty())
        compose.runOnIdle { level = HapticFeedbackLevel.LIGHT }
        history.performTouchInput { click() }
        assertEquals(listOf(HapticFeedbackConstants.CLOCK_TICK), platform)
        platform.clear()
        compose.runOnIdle { level = HapticFeedbackLevel.STANDARD }
        forum.performTouchInput { swipeUp() }
        compose.waitForIdle()
        assertEquals(6, opened)
        assertTrue(platform.isEmpty())
        assertTrue(events.isEmpty())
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
    fun lightAuthors_keepPresetAndRespectHighContrastInBothOrders() {
        var order by mutableStateOf(HiThreadListOrder.AUTHOR_TOP)
        var preset by mutableStateOf(HiColorPresets.Brand)
        var highContrast by mutableStateOf(false)
        lateinit var scheme: ColorScheme
        compose.setContent {
            val reasons = if (highContrast) setOf(GlassDegradationReason.HIGH_CONTRAST_TEXT) else emptySet()
            ProvideGlassEnvironment(GlassEnvironmentState(reasons)) {
                HiTheme(themeMode = HiThemeMode.LIGHT, seed = preset.toSeed(), showAvatars = false, threadListOrder = order) {
                    scheme = MaterialTheme.colorScheme
                    ThreadListRow(item.copy(isVisited = false), rowIndex = 0, selected = false, compactLayout = false, onClick = {})
                }
            }
        }
        fun authorColor() = node(item.summary.author).config[SemanticsProperties.Text].single().spanStyles.single().item.color
        for (position in HiThreadListOrder.entries) {
            order = position
            highContrast = false
            for (choice in listOf(HiColorPresets.Brand, HiColorPresets.Red, HiColorPresets.Brand)) {
                preset = choice
                compose.waitForIdle()
                val expected = choice.color
                assertEquals(position.name, expected, authorColor())
                val bitmap = compose.onNodeWithText(item.summary.author, useUnmergedTree = true).captureToImage().asAndroidBitmap()
                val pixels = IntArray(bitmap.width * bitmap.height)
                bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                assertTrue("$position ${choice.id} 作者名实色像素", expected.toArgb() in pixels)
            }
            highContrast = true
            compose.waitForIdle()
            assertWcagContrastAtLeast(4.5f, scheme.surface, authorColor(), "$position 高对比度未读作者")
            assertTrue(authorColor() != scheme.onSurfaceVariant)
        }
    }

    @Test
    fun visitedAuthorAndNewReplies_followRowBackgroundAndInkMode() {
        var selected by mutableStateOf(false)
        var ink by mutableStateOf(false)
        var bold by mutableStateOf(true)
        var mode by mutableStateOf(HiThemeMode.LIGHT)
        var order by mutableStateOf(HiThreadListOrder.AUTHOR_TOP)
        lateinit var scheme: ColorScheme
        compose.setContent {
            HiTheme(themeMode = mode, showAvatars = false, threadListOrder = order, eInkMode = ink, eInkBoldText = bold, threadListZebra = true) {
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
                    val bg = if (active) resolveThreadRowSelectedBackground(scheme) else scheme.surfaceContainer
                    val author = node(item.summary.author).config[SemanticsProperties.Text].single().spanStyles.single().item
                    val delta = node("123 +12/4567").config[SemanticsProperties.Text].single().spanStyles.single().item
                    assertEquals(resolveThreadRowSecondaryColor(scheme, bg), author.color)
                    assertWcagContrastAtLeast(4.5f, bg, author.color, "$position $themeMode selected=$active 已读作者")
                    assertWcagContrastAtLeast(4.5f, bg, delta.color, "$position $themeMode selected=$active +12")
                }
            }
            ink = true
            bold = true
            compose.waitForIdle()
            assertEquals(HiEInkTokens.InkSecondary, node(item.summary.author).config[SemanticsProperties.Text].single().spanStyles.single().item.color)
            bold = false
            compose.waitForIdle()
            assertEquals(HiEInkTokens.InkVisited, node(item.summary.author).config[SemanticsProperties.Text].single().spanStyles.single().item.color)
            val delta = node("123 +12/4567").config[SemanticsProperties.Text].single().spanStyles.single().item
            assertEquals(HiEInkTokens.InkBlack, delta.color)
            assertEquals(FontWeight.Bold, delta.fontWeight)
        }
    }
}
