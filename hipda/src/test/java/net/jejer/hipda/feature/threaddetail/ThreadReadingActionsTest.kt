package net.jejer.hipda.feature.threaddetail

import androidx.lifecycle.viewModelScope
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import net.jejer.hipda.data.network.access.AccessPriority
import net.jejer.hipda.data.settings.FakeSettingsRepository
import net.jejer.hipda.data.threaddetail.ThreadDetailError
import net.jejer.hipda.data.threaddetail.ThreadDetailFilter
import net.jejer.hipda.data.threaddetail.ThreadDetailLoadResult
import net.jejer.hipda.data.threaddetail.ThreadDetailRepository
import net.jejer.hipda.feature.common.ThreadNavArgs
import net.jejer.hipda.feature.compose.FakeComposeThreadDetailRepository
import net.jejer.hipda.feature.compose.createIdleComposeGateway
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ThreadReadingActionsTest {
    @Test
    fun prefetch_isSilentAndJoinedAtTail_withoutDuplicateRequests() = readingTest { vm, repo ->
        val gate = CompletableDeferred<Unit>()
        repo.gate = gate
        vm.prefetchReadingPages()
        vm.prefetchReadingPages()
        vm.checkNewReplies()
        runCurrent()
        assertEquals(listOf(1, 2), repo.pages)
        assertEquals(AccessPriority.BackgroundSilent, repo.priority)
        assertFalse(repo.recordHistory)
        assertFalse(vm.uiState.value.isAppending)
        assertEquals(1, vm.uiState.value.lastLoadedPage)
        vm.loadNextPage()
        runCurrent()
        assertTrue(vm.uiState.value.isAppending)
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf(1, 2), repo.pages)
        assertEquals(2, vm.uiState.value.lastLoadedPage)
        assertEquals(20, vm.uiState.value.floors.size)
        assertFalse(vm.uiState.value.isAppending)
    }

    @Test
    fun prefetch_failureIsSilentAndForegroundCanRetry() = readingTest { vm, repo ->
        repo.fail = true
        vm.prefetchReadingPages()
        runCurrent()
        assertNull(vm.uiState.value.appendError)
        assertNull(vm.uiState.value.notice)
        repo.fail = false
        vm.loadNextPage()
        runCurrent()
        assertEquals(listOf(1, 2, 2), repo.pages)
        assertEquals(AccessPriority.UserBlocking, repo.priority)
        assertEquals(2, vm.uiState.value.lastLoadedPage)
    }

    @Test
    fun prefetch_respectsSettingEvenWhenDisabledDuringHandoff() = readingTest { vm, repo ->
        repo.settings.setThreadPrefetchEnabled(false)
        runCurrent()
        vm.prefetchReadingPages()
        runCurrent()
        assertEquals(listOf(1), repo.pages)
        repo.settings.setThreadPrefetchEnabled(true)
        runCurrent()
        repo.gate = CompletableDeferred()
        vm.prefetchReadingPages()
        vm.loadNextPage()
        runCurrent()
        repo.settings.setThreadPrefetchEnabled(false)
        runCurrent()
        assertFalse(vm.uiState.value.isAppending)
        assertEquals(2, vm.uiState.value.lastLoadedPage)
        assertEquals(AccessPriority.UserBlocking, repo.priority)
    }

    @Test
    fun prefetch_entryAndPageJumps_reuseNextAndLastWithoutChangingVisibleContent() = readingTest(5) { vm, repo ->
        val reader = backgroundScope.launch { vm.prefetchWhileReading("111") }
        runCurrent()
        assertEquals(listOf(1, 2, 5), repo.pages)
        assertEquals(10, vm.uiState.value.floors.size)
        assertEquals(1, vm.uiState.value.page)
        assertFalse(repo.recordHistory)
        vm.jumpToPage(2)
        runCurrent()
        assertEquals(2, vm.uiState.value.page)
        assertEquals("201", vm.uiState.value.pendingScroll?.postId)
        vm.consumePendingScroll(vm.uiState.value.pendingScroll!!.id)
        runCurrent()
        assertEquals(listOf(1, 2, 5, 3), repo.pages)
        vm.jumpToLastPage()
        runCurrent()
        assertEquals(5, vm.uiState.value.page)
        assertEquals("510", vm.uiState.value.pendingScroll?.postId)
        assertEquals(0, repo.lastPageRequests)
        assertEquals(listOf(1, 2, 5, 3), repo.pages)
        reader.cancel()
    }

    @Test
    fun prefetch_jumpWhileInFlight_andLoadedRangeNavigationNeverRefetch() = readingTest(4) { vm, repo ->
        val gate = CompletableDeferred<Unit>()
        repo.gate = gate
        vm.prefetchReadingPages()
        vm.jumpToPage(2)
        runCurrent()
        assertTrue(vm.uiState.value.isAppending)
        assertFalse(vm.uiState.value.canPopPositionStack)
        gate.complete(Unit)
        runCurrent()
        assertEquals(2, vm.uiState.value.page)
        assertEquals(listOf(1, 2, 4), repo.pages)
        vm.consumePendingScroll(vm.uiState.value.pendingScroll!!.id)
        vm.loadNextPage()
        runCurrent()
        vm.jumpToPage(3)
        runCurrent()
        assertEquals("301", vm.uiState.value.pendingScroll?.postId)
        vm.jumpToPage(2)
        runCurrent()
        assertEquals("201", vm.uiState.value.pendingScroll?.postId)
        assertEquals(30, vm.uiState.value.floors.size)
        vm.jumpToFirstFloor()
        runCurrent()
        assertEquals("101", vm.uiState.value.pendingScroll?.postId)
        assertEquals(listOf(1, 2, 4, 3), repo.pages)
    }

    @Test
    fun prefetch_disposeRefreshAndReplyDiscardOldTail() = readingTest(4) { vm, repo ->
        val reader = backgroundScope.launch { vm.prefetchWhileReading("111") }
        runCurrent()
        reader.cancel()
        runCurrent()
        vm.jumpToPage(2)
        runCurrent()
        assertEquals(listOf(1, 2, 4, 2), repo.pages)
        vm.consumePendingScroll(vm.uiState.value.pendingScroll!!.id)
        vm.prefetchReadingPages()
        vm.refreshCurrentPage()
        runCurrent()
        assertTrue(repo.bypassCache)
        vm.jumpToLastPage()
        runCurrent()
        assertEquals(1, repo.lastPageRequests)
        vm.loadPage(1)
        runCurrent()
        vm.consumePendingScroll(vm.uiState.value.pendingScroll!!.id)
        vm.prefetchReadingPages()
        vm.jumpToNewReply()
        runCurrent()
        assertEquals(2, repo.lastPageRequests)
    }

    @Test
    fun nextPageTap_joinOngoingAppend_andRetryWithoutPhantomBackEntry() = readingTest(3) { vm, repo ->
        val gate = CompletableDeferred<Unit>()
        repo.gate = gate
        repo.fail = true
        vm.loadNextPage()
        vm.jumpToPage(2)
        vm.jumpToPage(2)
        runCurrent()
        assertEquals(listOf(1, 2), repo.pages)
        gate.complete(Unit)
        runCurrent()
        assertEquals(1, vm.uiState.value.page)
        assertNotNull(vm.uiState.value.notice)
        assertFalse(vm.uiState.value.canPopPositionStack)
        repo.fail = false
        vm.jumpToPage(2)
        runCurrent()
        assertEquals(2, vm.uiState.value.page)
        assertEquals("201", vm.uiState.value.pendingScroll?.postId)
        assertEquals(listOf(1, 2, 2), repo.pages)
        assertTrue(vm.popPosition())
        assertFalse(vm.popPosition())
    }

    @Test
    fun distantAndLastPage_failuresKeepPosition_andOnlySuccessfulRetryAddsBackEntry() = readingTest(5) { vm, repo ->
        vm.onReadingPositionChanged(1, "104", 25)
        repo.fail = true
        vm.jumpToPage(3)
        runCurrent()
        assertNotNull(vm.uiState.value.notice)
        assertFalse(vm.popPosition())
        vm.jumpToLastPage()
        runCurrent()
        assertEquals(1, vm.uiState.value.page)
        assertEquals(10, vm.uiState.value.floors.size)
        assertFalse(vm.uiState.value.canPopPositionStack)

        repo.fail = false
        val gate = CompletableDeferred<Unit>()
        repo.gate = gate
        vm.jumpToLastPage()
        vm.jumpToLastPage()
        runCurrent()
        assertEquals(2, repo.lastPageRequests)
        assertTrue(vm.uiState.value.isLoading)
        assertFalse(vm.uiState.value.canPopPositionStack)
        gate.complete(Unit)
        runCurrent()
        assertEquals("510", vm.uiState.value.pendingScroll?.postId)
        assertTrue(vm.popPosition())
        runCurrent()
        assertEquals("104", vm.uiState.value.pendingScroll?.postId)
        assertEquals(25, vm.uiState.value.pendingScroll?.scrollOffset)
        assertFalse(vm.popPosition())
    }

    @Test
    fun latestReply_joinsLastPageBeingAppended_andLandsAtEnd() = readingTest { vm, repo ->
        val gate = CompletableDeferred<Unit>()
        repo.gate = gate
        vm.loadNextPage()
        runCurrent()
        vm.jumpToLastPage()
        runCurrent()
        assertEquals(0, repo.lastPageRequests)
        assertFalse(vm.uiState.value.canPopPositionStack)
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf(1, 2), repo.pages)
        assertEquals(20, vm.uiState.value.floors.size)
        assertEquals("210", vm.uiState.value.pendingScroll?.postId)
        assertTrue(vm.uiState.value.pendingScroll!!.alignToEnd)
        assertTrue(vm.popPosition())
        assertFalse(vm.popPosition())
    }

    @Test
    fun backDuringDistantJump_cancelsPendingLoad_andRestoresPreviousPage() = readingTest(5) { vm, repo ->
        vm.jumpToPage(2)
        runCurrent()
        vm.consumePendingScroll(vm.uiState.value.pendingScroll!!.id)
        val gate = CompletableDeferred<Unit>()
        repo.gate = gate
        vm.jumpToPage(4)
        runCurrent()
        assertTrue(vm.uiState.value.isLoading)
        assertTrue(vm.popPosition())
        gate.complete(Unit)
        runCurrent()
        assertFalse(vm.uiState.value.isLoading)
        assertEquals(1, vm.uiState.value.page)
        assertEquals("101", vm.uiState.value.pendingScroll?.postId)
        assertFalse(vm.popPosition())
        assertEquals(listOf(1, 2, 4), repo.pages)
    }

    @Test
    fun prefetch_singlePageDoesNothing() = readingTest(1) { vm, repo ->
        backgroundScope.launch { vm.prefetchWhileReading("111") }
        runCurrent()
        vm.prefetchReadingPages()
        assertEquals(listOf(1), repo.pages)
    }

    @Test
    fun prefetch_tailExpiresSoonerAndNewerPagePreventsStaleLatestJump() = readingTest(4) { _, repo ->
        val clock = TestTimeSource()
        val cache = ReadingPagePrefetch(backgroundScope, clock)
        cache.prepare(2, 4) { repo.source.loadPage("111", it) }
        runCurrent()
        clock += 31.seconds
        assertNull(cache.take(4, requireLast = true))
        assertEquals(2, cache.take(2)?.pageNumber)
        cache.prepare(3, 3) { repo.source.loadPage("111", it) }
        runCurrent()
        assertNull(cache.take(3, requireLast = true))
    }

    @Test
    fun manualCheck_bypassesCacheDeduplicatesAndPreservesEarlierPagesAndAnchor() = readingTest { vm, repo ->
        vm.loadNextPage()
        runCurrent()
        val before = vm.uiState.value
        val newFloor = before.floors.last().floor.copy(postId = "211", floor = 21)
        repo.source.extraLastPageFloors.addAll(listOf(newFloor, newFloor))
        val gate = CompletableDeferred<Unit>()
        repo.gate = gate
        vm.checkNewReplies()
        vm.checkNewReplies()
        runCurrent()
        assertEquals(ReplyCheckState.Checking, vm.uiState.value.replyCheck)
        assertFalse(vm.uiState.value.isLoading)
        assertTrue(repo.bypassCache)
        assertFalse(repo.recordHistory)
        assertEquals(AccessPriority.UserExplicit, repo.priority)
        gate.complete(Unit)
        runCurrent()
        val after = vm.uiState.value
        assertEquals(before.floors.map { it.postId } + "211", after.floors.map { it.postId })
        assertEquals(before.resetEpoch, after.resetEpoch)
        assertEquals(before.page, after.page)
        assertNull(after.pendingScroll)
        assertEquals(1, after.refreshFeedback?.newRepliesCount)
        assertEquals(ReplyCheckState.Cooldown, after.replyCheck)
        vm.checkNewReplies()
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(listOf(1, 2, 2), repo.pages)
        assertEquals(ReplyCheckState.Idle, vm.uiState.value.replyCheck)
        vm.checkNewReplies()
        runCurrent()
        assertEquals(0, vm.uiState.value.refreshFeedback?.newRepliesCount)
        assertEquals(listOf(1, 2, 2, 2), repo.pages)
    }

    @Test
    fun manualCheck_failurePreservesContentAndCrossPageGrowthNeverPolls() = readingTest { vm, repo ->
        vm.loadNextPage()
        runCurrent()
        val before = vm.uiState.value.floors
        repo.fail = true
        vm.checkNewReplies()
        runCurrent()
        assertNotNull(vm.uiState.value.notice)
        assertNull(vm.uiState.value.error)
        assertEquals(before, vm.uiState.value.floors)
        advanceTimeBy(2_501)
        repo.fail = false
        repo.nextPageExists = true
        vm.checkNewReplies()
        advanceTimeBy(60_000)
        runCurrent()
        assertTrue(vm.uiState.value.hasNextPage)
        assertTrue(vm.uiState.value.refreshFeedback!!.hasLaterPages)
        assertEquals(2, vm.uiState.value.lastLoadedPage)
        assertEquals(listOf(1, 2, 2, 2), repo.pages)
    }

    @Test
    fun manualCheck_rebindingDropsOldResultAndUnlocksFooter() = readingTest { vm, repo ->
        vm.loadNextPage()
        runCurrent()
        val gate = CompletableDeferred<Unit>()
        repo.gate = gate
        vm.checkNewReplies()
        runCurrent()
        vm.bindArgs(ThreadNavArgs("222"))
        gate.complete(Unit)
        runCurrent()
        val state = vm.uiState.value
        assertEquals("222", state.tid)
        assertEquals(ReplyCheckState.Idle, state.replyCheck)
        assertNull(state.refreshFeedback)
        assertEquals(1, state.lastLoadedPage)
    }

    @Test
    fun replyPreview_localFirstThenReadOnlyLookupWithoutNavigation() = readingTest { vm, repo ->
        val before = vm.uiState.value
        assertEquals(2, vm.loadReplyPreview("102", null)?.floor?.floor)
        assertNull(vm.loadReplyPreview("201", "222"))
        assertTrue(repo.lookups.isEmpty())
        assertEquals(11, vm.loadReplyPreview("201", "111")?.floor?.floor)
        assertEquals(11, vm.loadReplyPreview("201", null)?.floor?.floor)
        assertEquals(listOf("201"), repo.lookups)
        assertNull(vm.loadReplyPreview("999", null))
        assertNull(vm.loadReplyPreview("999", null))
        assertEquals(listOf("201", "999", "999"), repo.lookups)
        runCurrent()
        assertEquals(before, vm.uiState.value)
    }

    @Test
    fun replyPreview_rebindDropsCrossPageCache() = readingTest { vm, repo ->
        assertNotNull(vm.loadReplyPreview("201", null))
        vm.bindArgs(ThreadNavArgs("222"))
        runCurrent()
        vm.loadReplyPreview("201", null)
        assertEquals(listOf("201", "201"), repo.lookups)
    }

    private fun readingTest(totalPages: Int = 2, body: suspend TestScope.(ThreadDetailViewModel, RecordingRepository) -> Unit) = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repo = RecordingRepository(FakeComposeThreadDetailRepository(totalPages = totalPages))
        val vm = ThreadDetailViewModel(repo, createIdleComposeGateway(), authRepository = null, settingsRepository = repo.settings)
        try {
            backgroundScope.launch { vm.uiState.collect {} }
            vm.bindArgs(ThreadNavArgs("111"))
            runCurrent()
            body(vm, repo)
        } finally {
            vm.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    private class RecordingRepository(
        val source: FakeComposeThreadDetailRepository,
    ) : ThreadDetailRepository by source {
        val settings = FakeSettingsRepository()
        val pages = mutableListOf<Int>()
        val lookups = mutableListOf<String>()
        var gate: CompletableDeferred<Unit>? = null
        var priority: AccessPriority? = null
        var recordHistory = false
        var bypassCache = false
        var fail = false
        var nextPageExists = false
        var lastPageRequests = 0

        override suspend fun loadLastPage(
            tid: String, recordHistory: Boolean, forumName: String?, priority: AccessPriority,
        ): ThreadDetailLoadResult {
            lastPageRequests++
            gate?.also { gate = null }?.await()
            if (fail) return ThreadDetailError.NetworkError("offline")
            return source.loadLastPage(tid, recordHistory, forumName, priority)
        }

        override suspend fun loadPage(
            tid: String, page: Int, filter: ThreadDetailFilter, recordHistory: Boolean,
            forumName: String?, priority: AccessPriority,
        ): ThreadDetailLoadResult {
            pages += page
            this.priority = priority
            this.recordHistory = recordHistory
            gate?.also { gate = null }?.await()
            if (fail) return ThreadDetailError.NetworkError("offline")
            val result = source.loadPage(tid, page, filter, recordHistory, forumName, priority) as ThreadDetailLoadResult.Success
            return if (nextPageExists) result.copy(page = result.page.copy(lastPage = 3)) else result
        }

        override suspend fun loadPageFresh(
            tid: String, page: Int, filter: ThreadDetailFilter, recordHistory: Boolean, forumName: String?,
            priority: AccessPriority, bypassCache: Boolean, expectedFingerprint: String?,
        ): ThreadDetailLoadResult {
            this.bypassCache = bypassCache
            return loadPage(tid, page, filter, recordHistory, forumName, priority)
        }

        override suspend fun loadByPostId(
            pid: String, tid: String?, recordHistory: Boolean, forumName: String?, priority: AccessPriority,
        ): ThreadDetailLoadResult {
            lookups += pid
            assertFalse(recordHistory)
            assertEquals(AccessPriority.BackgroundSilent, priority)
            return source.loadByPostId(pid, tid, recordHistory, forumName, priority)
        }
    }
}
