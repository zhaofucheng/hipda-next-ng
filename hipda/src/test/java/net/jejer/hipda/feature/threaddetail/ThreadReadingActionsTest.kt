package net.jejer.hipda.feature.threaddetail

import androidx.lifecycle.viewModelScope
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
        vm.prefetchNextPage()
        vm.prefetchNextPage()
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
        vm.prefetchNextPage()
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
        vm.prefetchNextPage()
        runCurrent()
        assertEquals(listOf(1), repo.pages)
        repo.settings.setThreadPrefetchEnabled(true)
        runCurrent()
        repo.gate = CompletableDeferred()
        vm.prefetchNextPage()
        vm.loadNextPage()
        runCurrent()
        repo.settings.setThreadPrefetchEnabled(false)
        runCurrent()
        assertFalse(vm.uiState.value.isAppending)
        assertEquals(2, vm.uiState.value.lastLoadedPage)
        assertEquals(AccessPriority.UserBlocking, repo.priority)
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

    private fun readingTest(body: suspend TestScope.(ThreadDetailViewModel, RecordingRepository) -> Unit) = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repo = RecordingRepository()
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
        val source: FakeComposeThreadDetailRepository = FakeComposeThreadDetailRepository(totalPages = 2),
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
