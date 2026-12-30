package net.jejer.hipda.feature.common

import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import net.jejer.hipda.feature.threaddetail.rememberInkReadingGuide
import org.robolectric.annotation.GraphicsMode
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import android.app.Application
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.geometry.Rect
import net.jejer.hipda.ui.designsystem.HiTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import net.jejer.hipda.data.settings.SwipePagingMode
import net.jejer.hipda.feature.threaddetail.readingGuideY
import net.jejer.hipda.testing.withAnimatorDurationScale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class SwipePagingTest {
    @Test
    fun modeOnlyInterceptsTheRequestedScreens() {
        for (mode in SwipePagingMode.entries) {
            val config = FloatingRefreshConfig(swipePagingMode = mode)
            assertEquals(mode == SwipePagingMode.ALWAYS, config.isSwipePagingActive(false))
            assertEquals(mode != SwipePagingMode.OFF, config.isSwipePagingActive(true))
        }
    }

    @Test
    fun dockAvoidsVisibleButtonsAndReturnsWhenTheyLeave() {
        val limits = Rect(16f, 60f, 290f, 130f)
        val buttons = listOf(Rect(284f, 75f, 334f, 220f))
        val left = avoidDockOverlap(290f, 100f, 42f, 42f, limits, buttons, 6f)
        assertEquals(Offset(236f, 100f), left)
        assertEquals(Offset(290f, 100f), avoidDockOverlap(290f, 100f, 42f, 42f, limits, emptyList(), 6f))
    }

    @Test
    fun smallWindowUsesOneHorizontalRowAndReturnsToVertical() = withAnimatorDurationScale(0f) {
        var height by mutableStateOf(260.dp)
        setContent {
            HiTheme {
                CompositionLocalProvider(LocalFloatingRefreshConfig provides FloatingRefreshConfig(enabled = true, pagingEnabled = true)) {
                    Box(Modifier.height(height).fillMaxWidth()) {
                        HiFloatingRefreshButton(
                            isRefreshing = false, onRefresh = {}, onPageUp = {}, onPageDown = {},
                            bottomInset = 100.dp, buttons = ReaderButtons(scalePercent = 120),
                        )
                    }
                }
            }
        }
        fun bounds(label: String) = onNodeWithContentDescription(label).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val up = bounds("上一屏")
        val down = bounds("下一屏")
        val refresh = bounds("刷新")
        assertTrue(up.right <= down.left && down.right <= refresh.left)
        assertTrue(refresh.bottom <= with(density) { 160.dp.toPx() } + 1f)
        runOnIdle { height = 600.dp }
        waitForIdle()
        assertTrue(bounds("上一屏").bottom <= bounds("下一屏").top)
    }

    @Test
    fun inkGuideUsesActualMovementInsideReadingArea() {
        assertEquals(250f, readingGuideY(100, 1100, 850f))
        assertEquals(950f, readingGuideY(100, 1100, -850f))
        assertEquals(1050f, readingGuideY(100, 1100, 50f))
        assertEquals(150f, readingGuideY(100, 1100, -50f))
        assertEquals(null, readingGuideY(100, 1100, 0f))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun inkGuide_staysInBothMarginsUntilOrdinaryScrollingResumes() = withAnimatorDurationScale(0f) {
        lateinit var move: (Boolean) -> Unit
        setContent {
            val list = rememberLazyListState()
            val guide = checkNotNull(rememberInkReadingGuide(list, true, "post", 0L))
            val scope = rememberCoroutineScope()
            move = { mark ->
                scope.launch {
                    val moved = list.pageByViewport(down = true, instant = true)
                    if (mark) guide.show(list.layoutInfo, moved)
                }
            }
            LazyColumn(
                Modifier.testTag("page").fillMaxWidth().height(200.dp).background(Color.White).then(guide.modifier),
                state = list,
            ) {
                items(100) { Box(Modifier.fillMaxWidth().height(40.dp)) }
            }
        }
        runOnIdle { move(true) }
        waitForIdle()
        val page = onNodeWithTag("page")
        val pixels = page.captureToImage().toPixelMap()
        val y = pixels.height * 15 / 100
        val gutter = with(density) { 12.dp.roundToPx() }
        assertEquals(Color.Black, pixels[gutter / 2, y])
        assertEquals(Color.Black, pixels[pixels.width - gutter / 2, y])
        assertTrue((gutter until pixels.width - gutter).all { pixels[it, y] == Color.White })
        runOnIdle { move(false) }
        waitForIdle()
        val scrolled = page.captureToImage().toPixelMap()
        assertTrue((0 until scrolled.width).all { scrolled[it, y] == Color.White })
    }

    @Test
    fun shortViewportRetainsOverlapInBothDirections() = withAnimatorDurationScale(0f) {
        lateinit var list: androidx.compose.foundation.lazy.LazyListState
        lateinit var page: (Boolean) -> Unit
        setContent {
            list = rememberLazyListState()
            val scope = rememberCoroutineScope()
            page = { down -> scope.launch { list.pageByViewport(down, instant = true) } }
            LazyColumn(Modifier.height(80.dp), state = list) {
                items(30) { Box(Modifier.fillMaxWidth().height(10.dp)) }
            }
        }
        runOnIdle { page(true) }
        waitForIdle()
        assertEquals(6, list.firstVisibleItemIndex)
        runOnIdle { page(false) }
        waitForIdle()
        assertEquals(0, list.firstVisibleItemIndex)
        assertEquals(0, list.firstVisibleItemScrollOffset)
    }

    @Test
    fun twoFingers_scrollByDistanceStopOnReleaseAndNeverTriggerRefresh() = withAnimatorDurationScale(0f) {
        lateinit var list: LazyListState
        var ink by mutableStateOf(true)
        val config = FloatingRefreshConfig(swipePagingMode = SwipePagingMode.ALWAYS)
        var taps = 0
        var refreshes = 0
        var pages = 0
        var scrolls = 0
        val hook = object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                assertEquals(NestedScrollSource.UserInput, source)
                if (consumed.y != 0f) scrolls++
                return Offset.Zero
            }
        }
        setContent {
            list = rememberLazyListState()
            LazyColumn(
                state = list, userScrollEnabled = false,
                modifier = Modifier.height(400.dp).testTag("pages")
                    .hiSwipePaging(config.isSwipePagingActive(ink), list, { pages++ }, { pages++ }, { refreshes++ },
                        pagingConnection = hook),
            ) {
                items(100) { Box(Modifier.fillMaxWidth().height(40.dp).clickable { taps++ }) }
            }
        }
        val view = onNodeWithTag("pages")
        val row = with(density) { 40.dp.roundToPx() }
        fun position() = list.firstVisibleItemIndex * row + list.firstVisibleItemScrollOffset
        fun TouchInjectionScope.startPair() {
            down(0, centerLeft + Offset(48.dp.toPx(), 0f))
            down(1, centerRight - Offset(48.dp.toPx(), 0f))
        }
        fun TouchInjectionScope.dragPair(dy: Float) {
            updatePointerBy(0, Offset(0f, dy))
            updatePointerBy(1, Offset(0f, dy))
            move()
        }
        view.performTouchInput { startPair(); dragPair(-row * 2f) }
        waitForIdle()
        val first = position()
        assertTrue(first in 1..(row * 2))
        view.performTouchInput { dragPair(-row.toFloat()) }
        waitForIdle()
        assertEquals(first + row, position())
        assertTrue(scrolls >= 2)
        view.performTouchInput {
            up(0)
            moveBy(1, Offset(0f, -row * 2f))
            up(1)
        }
        waitForIdle()
        assertEquals(first + row, position())
        assertTrue(!list.isScrollInProgress)
        view.performTouchInput { startPair(); dragPair(row * 4f); up(1); up(0) }
        waitForIdle()
        assertEquals(0, position())
        view.performTouchInput { startPair(); dragPair(row * 3f); up(0); up(1) }
        view.performTouchInput { startPair(); up(0); up(1) }
        view.performTouchInput {
            startPair()
            updatePointerBy(0, Offset(0f, -row * 2f))
            updatePointerBy(1, Offset(0f, row.toFloat()))
            move()
            up(1); up(0)
        }
        view.performTouchInput {
            startPair()
            down(2, center)
            dragPair(-row * 2f)
            up(2); up(1); up(0)
        }
        assertEquals(0, position())
        assertEquals(0, pages)
        assertEquals(0, taps)
        assertEquals(0, refreshes)

        // 已越过单指阈值后，第二指不会再移动列表。切到普通屏后，始终开启仍可双指滑动。
        view.performTouchInput {
            down(0, center)
            moveBy(0, Offset(0f, -row * 1.5f))
            down(1, center + Offset(row.toFloat(), 0f))
            dragPair(-row * 2f)
            up(1); up(0)
        }
        assertEquals(1, pages)
        assertEquals(0, position())
        view.performTouchInput {
            down(0, center)
            moveBy(0, Offset(0f, -row / 2f))
            down(1, center + Offset(row.toFloat(), 0f))
            dragPair(-row * 2f)
            cancel()
        }
        waitForIdle()
        assertTrue(!list.isScrollInProgress)
        val afterCancel = position()
        assertTrue(afterCancel in 1..(row * 2))
        runOnIdle { ink = false }
        waitForIdle()
        view.performTouchInput { startPair(); dragPair(-row * 2f); up(1); up(0) }
        waitForIdle()
        assertTrue(position() in (afterCancel + 1)..(afterCancel + row * 2))
        assertTrue(!list.isScrollInProgress)
        assertEquals(0, taps)
        assertEquals(0, refreshes)
        assertEquals(1, pages)
        view.performTouchInput { swipeUp() }
        assertEquals(2, pages)
    }

    @Test
    fun horizontalContentKeepsItsOwnGesture() = withAnimatorDurationScale(0f) {
        var offset = 0
        setContent {
            val scroll = rememberScrollState()
            offset = scroll.value
            Box(Modifier.testTag("code").hiSwipePaging(true, rememberLazyListState(), { error("page up") }, { error("page down") })) {
                Box(Modifier.horizontalScroll(scroll).width(900.dp).height(100.dp))
            }
        }
        onNodeWithTag("code").performTouchInput { swipeLeft() }
        waitForIdle()
        assertTrue(offset > 0)
    }

    @Test
    fun pagesBeforeReleaseOnceAndPreservesRefreshTapsAndNativeScroll() = withAnimatorDurationScale(1f) {
        var enabled by mutableStateOf(true)
        var taps = 0
        var refreshes = 0
        var pages = 0
        var first = 0
        setContent {
            val list = rememberLazyListState()
            val scope = rememberCoroutineScope()
            fun page(down: Boolean) {
                pages++
                scope.launch { list.pageByViewport(down, instant = true) }
            }
            first = list.firstVisibleItemIndex
            LazyColumn(
                state = list, userScrollEnabled = !enabled,
                modifier = Modifier.height(400.dp).testTag("pages")
                    .hiSwipePaging(enabled, list, { page(false) }, { page(true) }, { refreshes++ }),
            ) {
                items(100) { Box(Modifier.fillMaxWidth().height(40.dp).clickable { taps++ }) }
            }
        }
        val view = onNodeWithTag("pages")
        view.performTouchInput { click(center) }
        waitForIdle()
        assertEquals(1, taps)
        view.performTouchInput { swipeLeft() }
        waitForIdle()
        assertEquals("横滑不应误点帖子", 1, taps)
        view.performTouchInput { down(center); moveBy(Offset(0f, -24.dp.toPx())); up() }
        waitForIdle()
        assertEquals(1, taps)
        assertEquals(0, pages)
        view.performTouchInput { down(center); moveBy(Offset(0f, -48.dp.toPx())) }
        waitForIdle()
        assertEquals(1, pages)
        assertEquals(8, first)
        view.performTouchInput { moveBy(Offset(0f, -90.dp.toPx())); up() }
        waitForIdle()
        assertEquals(1, pages)
        view.performTouchInput { swipeDown() }
        waitForIdle()
        assertEquals(2, pages)
        assertEquals(0, first)
        assertEquals(0, refreshes)
        view.performTouchInput { down(center); moveBy(Offset(0f, 110.dp.toPx())) }
        waitForIdle()
        assertEquals(0, refreshes)
        view.performTouchInput { up() }
        waitForIdle()
        assertEquals(1, refreshes)
        enabled = false
        waitForIdle()
        view.performTouchInput { swipeUp() }
        waitForIdle()
        assertEquals(2, pages)
        assertTrue(first > 0)
    }
}
