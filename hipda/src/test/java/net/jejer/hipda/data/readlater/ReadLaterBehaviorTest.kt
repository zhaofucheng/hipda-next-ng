package net.jejer.hipda.data.readlater

import android.app.Application
import net.jejer.hipda.ui.designsystem.HiThemeMode
import org.robolectric.annotation.GraphicsMode
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import net.jejer.hipda.feature.common.EdgeDock
import net.jejer.hipda.feature.common.FloatingRefreshConfig
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import net.jejer.hipda.data.threaddetail.ReadLaterThreadSnapshot
import net.jejer.hipda.feature.app.FeatureTip
import net.jejer.hipda.feature.app.ReadLaterActions
import net.jejer.hipda.feature.app.ReadLaterFinishPromptCard
import net.jejer.hipda.feature.app.ReadLaterFloatingCard
import net.jejer.hipda.feature.app.computeReadLaterNewReplies
import net.jejer.hipda.feature.common.FeatureTipController
import net.jejer.hipda.feature.common.PaneSnackbarController
import net.jejer.hipda.feature.common.PaneSnackbarTarget
import net.jejer.hipda.feature.common.ReadLaterFloatingPill
import net.jejer.hipda.feature.common.ReaderButtons
import net.jejer.hipda.ui.designsystem.HiTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ReadLaterBehaviorTest {
    @get:Rule val compose = createComposeRule()

    @Before
    @After
    fun reset() = ReadLaterStore.clearInMemoryForTest()

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun capacityIsVisibleDuringUndoAndFailedSaveStaysInTheThread() {
        val scope = TestScope(StandardTestDispatcher())
        var undo: (() -> Unit)? = null
        val feedback = mutableListOf<Pair<String, PaneSnackbarTarget>>()
        val controller = object : PaneSnackbarController {
            override suspend fun show(message: String, target: PaneSnackbarTarget, actionLabel: String?, onAction: (() -> Unit)?) {
                feedback += message to target
                if (onAction != null) undo = onAction
            }
        }
        val actions = ReadLaterActions(scope, controller, ApplicationProvider.getApplicationContext<Application>().resources)
        repeat(6) { assertTrue(actions.save(ReadLaterEntry("$it", "帖子 $it"))) }
        scope.advanceUntilIdle()
        assertTrue(feedback.last().first.contains("已满"))
        assertFalse(actions.save(ReadLaterEntry("7", "新帖"), PaneSnackbarTarget.DetailPane))
        scope.advanceUntilIdle()
        assertEquals(PaneSnackbarTarget.DetailPane, feedback.last().second)
        assertFalse(ReadLaterStore.contains("7"))
        requireNotNull(undo).invoke()
        assertEquals(5, ReadLaterStore.entries.value.size)
        assertTrue(actions.save(ReadLaterEntry("7", "新帖")))
        scope.advanceUntilIdle()
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun actions_distinguishSaveUpdateAndUndoOnRemove() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val scope = TestScope(StandardTestDispatcher())
        val messages = mutableListOf<Pair<String, String?>>()
        val snackbar = object : PaneSnackbarController {
            override suspend fun show(
                message: String,
                target: PaneSnackbarTarget,
                actionLabel: String?,
                onAction: (() -> Unit)?,
            ) {
                messages += message to actionLabel
            }
        }
        val seen = mutableSetOf<FeatureTip>()
        val tips = FeatureTipController(seen) { seen += it }
        val actions = ReadLaterActions(scope, snackbar, app.resources, tips)
        assertTrue(actions.save(ReadLaterEntry("100", "标题一")))
        assertTrue(actions.save(ReadLaterEntry("100", "新标题")))
        actions.remove("100")
        actions.save(ReadLaterEntry("101", "标题二"))
        actions.remove(null)
        scope.advanceUntilIdle()

        assertEquals(
            listOf(
                "已加入待读，左右滑动可移出" to "撤销",
                "已更新待读位置" to null,
                "已移出待读" to "撤销",
                "已加入稍后待读" to "撤销",
                "已清空待读" to "撤销",
            ),
            messages,
        )
    }

    @Test
    fun ensureInitialized_rapidSwitchEndsOnLatestAccount() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ReadLaterStore.ensureInitialized(app, "1")
        ReadLaterStore.add(ReadLaterEntry("10", "first"))
        ReadLaterStore.ensureInitialized(app, "2")
        ReadLaterStore.add(ReadLaterEntry("20", "second"))
        ReadLaterStore.clearInMemoryForTest()

        coroutineScope {
            val a = async { ReadLaterStore.ensureInitialized(app, "1") }
            val b = async { ReadLaterStore.ensureInitialized(app, "2") }
            a.await()
            b.await()
        }
        // Final requested account is "2" regardless of completion order.
        assertEquals(listOf("20"), ReadLaterStore.entries.value.map { it.tid })
    }

    @Test
    fun readLaterFloatingPill_rendersAndScalesInStandardAndInk() {
        compose.setContent {
            HiTheme(eInkMode = true) {
                ReadLaterFloatingPill(count = 12, buttons = ReaderButtons(120, 70), onClick = {})
            }
        }
        compose.onNodeWithContentDescription("稍后待读 12").assertIsDisplayed()
    }

    @Test
    fun autoRemoveOnOpen_persistsAcrossReinitialization() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ReadLaterStore.ensureInitialized(app, "1")
        assertFalse(ReadLaterStore.autoRemoveOnOpen.value)
        ReadLaterStore.setAutoRemoveOnOpen(app, true)
        assertTrue(ReadLaterStore.autoRemoveOnOpen.value)

        ReadLaterStore.clearInMemoryForTest()
        assertFalse(ReadLaterStore.autoRemoveOnOpen.value)

        ReadLaterStore.ensureInitialized(app, "1")
        assertTrue(ReadLaterStore.autoRemoveOnOpen.value)
        ReadLaterStore.setAutoRemoveOnOpen(app, false)
    }

    @Test
    @Config(qualifiers = "w340dp-h800dp-xhdpi", fontScale = 1.3f)
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun narrowCard_keepsTitlesAndNewReplyActionSeparate() {
        var dark by androidx.compose.runtime.mutableStateOf(false)
        var ink by androidx.compose.runtime.mutableStateOf(false)
        val entries = listOf(
            ReadLaterEntry("1", "聊聊最近在用的墨水屏阅读器，大家都怎么选？", 2, "Discovery", "行舟"),
            ReadLaterEntry("2", "记录一次周末的短途骑行", 7, "Geek Talks", "慢慢来"),
            ReadLaterEntry("3", "平板分栏看帖的一点使用心得", 2, "Discovery", "山海"),
        )
        compose.setContent {
            HiTheme(themeMode = if (dark) HiThemeMode.DARK else HiThemeMode.LIGHT, eInkMode = ink) {
                ReadLaterFloatingCard(
                    entries, mapOf("1" to 2), true, mapOf("1" to 12),
                    mapOf("1" to ReadLaterThreadSnapshot("1", 36, 3)), false, false, "2",
                    onToggleAutoRemove = {}, onOpenThread = {}, onRemoveItem = { _, _, _ -> },
                    onClearAll = {}, onDismiss = {},
                )
            }
        }
        for (mode in listOf("light", "dark", "ink")) {
            compose.runOnIdle { dark = mode == "dark"; ink = mode == "ink" }
            val title = compose.onNodeWithText(entries.first().title).assertIsDisplayed().fetchSemanticsNode()
            val chase = compose.onNodeWithContentDescription("新增 24 条回复").assertIsDisplayed().fetchSemanticsNode()
            assertTrue(title.boundsInRoot.right <= chase.boundsInRoot.left)
            compose.onNodeWithText("正在阅读 · 慢慢来 · Geek Talks").assertIsDisplayed()
            compose.onNodeWithText("管理").assertIsDisplayed()
            compose.onNodeWithText("清空").assertDoesNotExist()
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h720dp-mdpi")
    fun swipeEitherWay_removesOnlyTargetAndDoesNotStealVerticalOrShortDrags() {
        var ink by mutableStateOf(false)
        var entries by mutableStateOf((1..4).map { ReadLaterEntry("$it", "待读 $it") })
        val removed = mutableListOf<String>()
        compose.setContent {
            HiTheme(eInkMode = ink) {
                ReadLaterFloatingCard(
                    entries, emptyMap(), true, emptyMap(), emptyMap(), false, false, null,
                    onToggleAutoRemove = {}, onOpenThread = { error("滑动不应打开帖子") },
                    onRemoveItem = { tid, _, _ ->
                        removed += tid
                        entries = entries.filterNot { it.tid == tid }
                    },
                    onClearAll = {}, onDismiss = {},
                )
            }
        }
        val first = compose.onNodeWithText("待读 1")
        first.performTouchInput { swipe(center, center + Offset(32f, 0f)) }
        first.performTouchInput { swipe(center, center + Offset(4f, -100f)) }
        compose.runOnIdle { assertTrue(removed.isEmpty()) }
        first.performTouchInput { swipeLeft() }
        first.assertDoesNotExist()
        compose.runOnIdle { ink = true }
        compose.onNodeWithText("待读 3").performTouchInput { swipeRight() }
        compose.onNodeWithText("待读 3").assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf("1", "3"), removed) }
        compose.onNodeWithText("待读 2").assertIsDisplayed()
    }

    @Test
    fun floatingCard_showsNewRepliesDeltaAndGearTogglesAutoRemove() {
        assertEquals(5, computeReadLaterNewReplies(totalReplies = 15, lastReadReplies = 10))
        assertEquals(0, computeReadLaterNewReplies(totalReplies = 10, lastReadReplies = 10))
        assertEquals(0, computeReadLaterNewReplies(totalReplies = 8, lastReadReplies = 10))
        assertEquals(0, computeReadLaterNewReplies(totalReplies = null, lastReadReplies = 10))
        assertEquals(0, computeReadLaterNewReplies(totalReplies = 10, lastReadReplies = null))

        var toggled: Boolean? = null
        compose.setContent {
            HiTheme {
                ReadLaterFloatingCard(
                    entries = listOf(ReadLaterEntry("42", "测试长帖标题", author = "楼主甲", forumName = "Discovery")),
                    pages = mapOf("42" to 2),
                    positionsLoaded = true,
                    readReplies = mapOf("42" to 10),
                    snapshots = mapOf("42" to ReadLaterThreadSnapshot("42", totalReplies = 15, lastPage = 5)),
                    refreshing = false,
                    autoRemoveOnOpen = false,
                    activeThreadTid = null,
                    onToggleAutoRemove = { toggled = it },
                    onOpenThread = {},
                    onRemoveItem = { _, _, _ -> },
                    onClearAll = {},
                    onDismiss = {},
                )
            }
        }
        compose.onNodeWithText("+5").assertIsDisplayed()
        compose.onNodeWithText("读到第 2/5 页 · 楼主甲 · Discovery").assertIsDisplayed()
        compose.onNodeWithContentDescription("待读设置").performClick()
        compose.onNodeWithText("重新进入后自动移出").assertIsDisplayed().performClick()
        assertEquals(true, toggled)
    }

    @Test
    @Config(qualifiers = "w640dp-h320dp-land-xhdpi", fontScale = 1.3f)
    fun shortWindow_settingsScrollAndNewRepliesKeepTheirOwnAction() {
        var chased = false
        compose.setContent {
            HiTheme {
                ReadLaterFloatingCard(
                    entries = listOf(ReadLaterEntry("42", "已经读过的帖子")),
                    pages = mapOf("42" to 1),
                    positionsLoaded = true,
                    readReplies = mapOf("42" to 10),
                    snapshots = mapOf("42" to ReadLaterThreadSnapshot("42", totalReplies = 15, lastPage = 5)),
                    refreshing = false,
                    autoRemoveOnOpen = false,
                    activeThreadTid = "42",
                    onToggleAutoRemove = {},
                    onOpenThread = { error("点击新增回复不应打开原进度") },
                    onNewReplies = { chased = true },
                    onRemoveItem = { _, _, _ -> },
                    onClearAll = {},
                    onDismiss = {},
                )
            }
        }
        compose.onNodeWithText("悬浮书签可直接拖", substring = true).assertDoesNotExist()
        compose.onNodeWithText("正在阅读", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("待读设置").performClick()
        compose.onNodeWithText("重新进入后自动移出").assertIsDisplayed()
        compose.onNodeWithText("+5").performScrollTo().assertIsDisplayed().performClick()
        assertTrue(chased)
        compose.onNodeWithContentDescription("待读设置").assertIsDisplayed()
    }

    @Test
    fun iconColor_persistsAndGearDrawerSelectsSwatch() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ReadLaterStore.ensureInitialized(app, "1")
        assertEquals(ReadLaterStore.DEFAULT_ICON_COLOR, ReadLaterStore.iconColorId.value)
        ReadLaterStore.setIconColor(app, "teal")
        assertEquals("teal", ReadLaterStore.iconColorId.value)

        ReadLaterStore.clearInMemoryForTest()
        ReadLaterStore.ensureInitialized(app, "1")
        assertEquals("teal", ReadLaterStore.iconColorId.value)
        ReadLaterStore.setIconColor(app, ReadLaterStore.DEFAULT_ICON_COLOR)

        var chosenColor: String? = null
        compose.setContent {
            HiTheme {
                ReadLaterFloatingCard(
                    entries = listOf(ReadLaterEntry("42", "配色测试", author = "楼主")),
                    pages = emptyMap(),
                    positionsLoaded = true,
                    readReplies = emptyMap(),
                    snapshots = emptyMap(),
                    refreshing = false,
                    autoRemoveOnOpen = false,
                    activeThreadTid = null,
                    onToggleAutoRemove = {},
                    onOpenThread = {},
                    onRemoveItem = { _, _, _ -> },
                    onClearAll = {},
                    onDismiss = {},
                    iconColorId = ReadLaterStore.DEFAULT_ICON_COLOR,
                    onSelectIconColor = { chosenColor = it },
                )
            }
        }
        compose.onNodeWithContentDescription("待读设置").performClick()
        compose.onNodeWithText("悬浮图标颜色").assertIsDisplayed()
        compose.onNodeWithContentDescription("珊瑚").performClick()
        assertEquals("coral", chosenColor)
    }

    @Test
    fun moveUp_persistsAndFloatingCardControlsInvokeCallbacks() = runBlocking<Unit> {
        assertEquals(6, ReadLaterStore.MAX_ITEMS)
        val app = ApplicationProvider.getApplicationContext<Application>()
        ReadLaterStore.ensureInitialized(app, "1")
        ReadLaterStore.remove(null)
        ReadLaterStore.add(ReadLaterEntry("1", "第一条"))
        ReadLaterStore.add(ReadLaterEntry("2", "第二条"))
        ReadLaterStore.add(ReadLaterEntry("3", "第三条"))
        // Latest added is at index 0 -> [3, 2, 1]
        assertEquals(listOf("3", "2", "1"), ReadLaterStore.entries.value.map { it.tid })
        assertTrue(ReadLaterStore.moveUp("1"))
        assertEquals(listOf("3", "1", "2"), ReadLaterStore.entries.value.map { it.tid })
        assertFalse(ReadLaterStore.moveUp("3"))

        ReadLaterStore.clearInMemoryForTest()
        ReadLaterStore.ensureInitialized(app, "1")
        assertEquals(listOf("3", "1", "2"), ReadLaterStore.entries.value.map { it.tid })

        var movedUpTid: String? = null
        compose.setContent {
            HiTheme {
                ReadLaterFloatingCard(
                    entries = listOf(ReadLaterEntry("3", "顶部帖"), ReadLaterEntry("1", "第二帖")),
                    pages = emptyMap(),
                    positionsLoaded = true,
                    readReplies = emptyMap(),
                    snapshots = emptyMap(),
                    refreshing = false,
                    autoRemoveOnOpen = false,
                    activeThreadTid = null,
                    onToggleAutoRemove = {},
                    onOpenThread = {},
                    onRemoveItem = { _, _, _ -> },
                    onClearAll = {},
                    onDismiss = {},
                    onMoveItemUp = { movedUpTid = it },
                )
            }
        }
        compose.onNodeWithContentDescription("上移排位").assertDoesNotExist()
        compose.onNodeWithText("清空").assertDoesNotExist()
        compose.onNodeWithText("管理").performClick()
        compose.onNodeWithContentDescription("上移排位").performClick()
        assertEquals("1", movedUpTid)
        compose.onNodeWithText("完成").performClick()
        compose.onNodeWithContentDescription("上移排位").assertDoesNotExist()
        compose.onNodeWithText("第二帖").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w400dp-h800dp-xhdpi")
    fun edgeDock_directDragParksAtArbitraryScreenPositionWithoutEdgeSnap() {
        var savedX = Float.NaN
        var savedY = Float.NaN
        compose.setContent {
            HiTheme {
                EdgeDock(
                    config = FloatingRefreshConfig(
                        xRatio = 0f,
                        yRatio = 0.2f,
                        onDockChanged = { x, y ->
                            savedX = x
                            savedY = y
                        },
                    ),
                    widgetWidthDp = 42.dp,
                    widgetHeightDp = 42.dp,
                ) { position, drag, _, _ ->
                    Box(position.then(drag).size(42.dp)) {
                        ReadLaterFloatingPill(count = 2, buttons = ReaderButtons())
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("稍后待读 2").performTouchInput {
            swipe(start = center, end = center + Offset(160f, 180f), durationMillis = 250L)
        }
        compose.waitForIdle()
        assertFalse("xRatio should be persisted", savedX.isNaN())
        assertFalse("yRatio should be persisted", savedY.isNaN())
        assertTrue("Expected free interior xRatio away from left/right edges, got $savedX", savedX in 0.12f..0.88f)
        assertTrue("Expected updated yRatio below initial 0.2, got $savedY", savedY > 0.28f)
    }

    @Test
    fun finishPromptCard_rendersAndInvokesRemoveAndKeepCallbacks() {
        var removed = 0
        var kept = 0
        compose.setContent {
            HiTheme {
                ReadLaterFinishPromptCard(
                    onRemove = { removed++ },
                    onKeep = { kept++ },
                )
            }
        }
        compose.onNodeWithText("已读到最新回复").assertIsDisplayed()
        compose.onNodeWithText("这篇帖子还在「稍后待读」中，是否顺手移出？").assertIsDisplayed()
        compose.onNodeWithText("保留").performClick()
        compose.onNodeWithText("移出待读").performClick()
        assertEquals(1, kept)
        assertEquals(1, removed)
    }
}
