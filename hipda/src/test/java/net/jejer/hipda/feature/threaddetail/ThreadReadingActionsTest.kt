package net.jejer.hipda.feature.threaddetail

import androidx.lifecycle.viewModelScope
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.CancellationException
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
import net.jejer.hipda.data.auth.AuthRequiredReason
import net.jejer.hipda.data.local.ReadingPositionEntity
import net.jejer.hipda.data.network.access.AccessPriority
import net.jejer.hipda.data.settings.FakeSettingsRepository
import net.jejer.hipda.data.threaddetail.CachedPage1Snapshot
import net.jejer.hipda.data.threaddetail.ThreadDetailError
import net.jejer.hipda.data.threaddetail.ThreadDetailFilter
import net.jejer.hipda.data.threaddetail.ThreadDetailLoadResult
import net.jejer.hipda.data.threaddetail.ThreadDetailRepository
import net.jejer.hipda.feature.common.ThreadNavArgs
import net.jejer.hipda.feature.common.UiErrorAction
import net.jejer.hipda.feature.compose.FakeComposeThreadDetailRepository
import net.jejer.hipda.feature.compose.FakeQuickReplyAuthRepository
import net.jejer.hipda.feature.compose.createIdleComposeGateway
import net.jejer.hipda.parser.threaddetail.PostFloor
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ThreadReadingActionsTest {
    @Test
    fun singlePageOrderRoundTrip_worksOfflineAndRestoresOffset() = readingTest(1) { vm, repo ->
        vm.onReadingPositionChanged(1, "105", 31)
        repo.fail = true
        vm.switchOrder(ReadingOrder.Latest)
        runCurrent()
        assertEquals(listOf(1) + (10 downTo 2), vm.uiState.value.floors.map { it.floor.floor })
        vm.switchOrder(ReadingOrder.Default)
        runCurrent()
        assertEquals((1..10).toList(), vm.uiState.value.floors.map { it.floor.floor })
        assertEquals("105", vm.uiState.value.pendingScroll?.postId)
        assertEquals(31, vm.uiState.value.pendingScroll?.scrollOffset)
        assertEquals(listOf(1), repo.pages)
        assertEquals(0, repo.lastPageRequests)
    }

    @Test
    fun repeatedModeAndDeltaTaps_joinPendingRequest() = readingTest(3) { vm, repo ->
        val gate = CompletableDeferred<Unit>()
        repo.gate = gate
        repeat(2) { vm.switchOrder(ReadingOrder.Latest); runCurrent() }
        assertEquals(1, repo.lastPageRequests)
        assertTrue(vm.uiState.value.modeLoading)
        gate.complete(Unit)
        runCurrent()
        assertTrue(vm.uiState.value.latestFirst)

        val chase = CompletableDeferred<Unit>()
        repo.gate = chase
        vm.bindArgs(ThreadNavArgs("111", navSeq = 42, replyCountAtOpen = 29, previousReplies = 12, openNewReplies = true))
        runCurrent()
        vm.openNewReplies()
        runCurrent()
        assertTrue(vm.uiState.value.modeLoading)
        assertEquals(listOf(1, 2), repo.pages)
        chase.complete(Unit)
        runCurrent()
        assertEquals("204", vm.uiState.value.landingPid)
    }

    @Test
    fun authorMenuAndCapsule_failureKeepsCurrentModeAndRestoreAnchor() = readingTest { vm, repo ->
        val initial = vm.uiState.value.floors
        repo.fail = true
        vm.toggleAuthorOnly("105", 31)
        runCurrent()
        assertEquals(initial, vm.uiState.value.floors)
        assertEquals(ThreadDetailFilterUi.All, vm.uiState.value.filter)
        assertEquals(ReadingOrder.Author, vm.uiState.value.failedOrder)
        repo.fail = false
        vm.toggleAuthorOnly("105", 31)
        runCurrent()
        repo.fail = true
        vm.clearFilter()
        runCurrent()
        assertTrue(vm.uiState.value.filter is ThreadDetailFilterUi.AuthorOnly)
        assertEquals(ReadingOrder.Default, vm.uiState.value.failedOrder)
        repo.fail = false
        vm.clearFilter()
        runCurrent()
        assertEquals("105", vm.uiState.value.pendingScroll?.postId)
        assertEquals(31, vm.uiState.value.pendingScroll?.scrollOffset)
    }

    @Test
    fun latest_keepsOnlyOpAboveRealTail_thenAppendsEarlierPages_andExportsInOriginalOrder() = readingTest(3) { vm, repo ->
        vm.prefetchReadingPages()
        runCurrent()
        vm.switchOrder(ReadingOrder.Latest)
        runCurrent()
        assertEquals(0, repo.lastPageRequests)
        assertEquals(listOf(1) + (30 downTo 21), vm.uiState.value.floors.map { it.floor.floor })
        assertEquals(3, vm.uiState.value.firstLoadedPage)
        assertTrue(vm.uiState.value.hasNextPage)
        assertFalse(vm.uiState.value.hasPreviousPage)
        val search = ThreadSearch().apply { input = "第 2 楼正文"; submit() }
        vm.scanThread(search)
        assertEquals("102", search.hits.single().pid)
        val exported = vm.fetchAllPagesForExport()
        assertEquals((1..30).toList(), exported.floors.map { it.floor })
        repeat(2) { vm.loadNextPage(); runCurrent() }
        assertEquals(listOf(1) + (30 downTo 2), vm.uiState.value.floors.map { it.floor.floor })
        assertFalse(vm.uiState.value.hasNextPage)
        assertTrue(repo.confirmations.isEmpty())
        vm.jumpToFloor("203")
        runCurrent()
        assertFalse(vm.uiState.value.latestFirst)
        assertEquals("203", vm.uiState.value.pendingScroll?.postId)
    }

    @Test
    fun latest_fromMiddleReusesFirstBeforeResolvingTail_andPreviewsItOffline() = readingTest(3) { vm, repo ->
        vm.loadPage(2)
        runCurrent()
        val first = repo.source.loadPage("111", 1) as ThreadDetailLoadResult.Success
        repo.cachedFirst = CachedPage1Snapshot(first, isStaleForRevalidate = false)
        vm.switchOrder(ReadingOrder.Latest)
        runCurrent()
        assertEquals(listOf(1, 2), repo.pages)
        assertEquals(1, repo.lastPageRequests)
        assertTrue(vm.uiState.value.latestFirst)
        assertEquals("101", vm.uiState.value.floors.first().postId)
        assertEquals("101", vm.loadReplyPreview("101", null)?.postId)
        assertTrue(repo.lookups.isEmpty())
    }

    @Test
    fun latest_missingFirstKeepsWindowOnFailure_thenRetriesWithoutDuplicateOp() = readingTest(3) { vm, repo ->
        vm.loadPage(2)
        runCurrent()
        val before = vm.uiState.value
        repo.failFirst = true
        vm.switchOrder(ReadingOrder.Latest)
        runCurrent()
        assertEquals(ReadingOrder.Latest, vm.uiState.value.failedOrder)
        assertFalse(vm.uiState.value.latestFirst)
        assertEquals(before.floors, vm.uiState.value.floors)
        repo.failFirst = false
        vm.switchOrder(ReadingOrder.Latest)
        runCurrent()
        assertTrue(vm.uiState.value.latestFirst)
        assertEquals(listOf(1) + (30 downTo 21), vm.uiState.value.floors.map { it.floor.floor })
    }

    @Test
    fun failedOrderChange_keepsWindowAndRetry_doesNotReloadSelectedOrder() = readingTest { vm, repo ->
        val before = vm.uiState.value.floors
        repo.fail = true
        vm.switchOrder(ReadingOrder.Latest)
        runCurrent()
        assertEquals(before, vm.uiState.value.floors)
        assertFalse(vm.uiState.value.latestFirst)
        assertEquals(ReadingOrder.Latest, vm.uiState.value.failedOrder)
        repo.fail = false
        vm.switchOrder(ReadingOrder.Latest)
        runCurrent()
        vm.switchOrder(ReadingOrder.Latest)
        runCurrent()
        assertEquals(2, repo.lastPageRequests)
        assertTrue(vm.uiState.value.latestFirst)
    }

    @Test
    fun delta_requiresVisiblePid_andPassivePagingKeepsClickCount() = readingTest(3) { vm, repo ->
        val args = ThreadNavArgs("111", navSeq = 42, replyCountAtOpen = 27, previousReplies = 12, openNewReplies = true)
        vm.bindArgs(args)
        runCurrent()
        val state = vm.uiState.value
        assertEquals("204", state.landingPid)
        val token = checkNotNull(state.pendingScroll).id
        assertNull(state.highlightedFloor)
        vm.consumePendingScroll(token)
        vm.confirmVisible("111", state.resetEpoch, setOf("201"))
        assertTrue(repo.confirmations.isEmpty())
        runCurrent()
        assertNull(vm.uiState.value.highlightedFloor)
        vm.confirmVisible("111", state.resetEpoch, setOf("204"))
        runCurrent()
        assertNull(vm.uiState.value.landingPid)
        assertEquals(HighlightedFloor("204", token, isNewReplyBoundary = true), vm.uiState.value.highlightedFloor)
        vm.bindArgs(args)
        vm.loadNextPage()
        runCurrent()
        assertEquals(listOf(27), repo.confirmations)
        assertEquals(0, vm.uiState.value.replyDelta)
        assertEquals(3, vm.uiState.value.lastLoadedPage)
    }

    @Test
    fun delta_recentLanding_marksVisibleBoundaryWithoutNoticeAndIgnoresPreviousExpiry() = readingTest { vm, _ ->
        val args = ThreadNavArgs("222", navSeq = 2, replyCountAtOpen = 19, previousReplies = 12, openNewReplies = true)
        vm.bindArgs(args)
        runCurrent()
        val first = vm.uiState.value
        val oldToken = checkNotNull(first.pendingScroll).id
        vm.consumePendingScroll(oldToken)
        vm.confirmVisible("222", first.resetEpoch, setOf("204"), landingTopVisible = false)
        runCurrent()
        assertEquals(HighlightedFloor("204", oldToken), vm.uiState.value.highlightedFloor)

        // 末页已有更多回复，仍在本次可读范围内。使用相同的最近回复分界，不弹底部通知。
        vm.bindArgs(args.copy(navSeq = 3, replyCountAtOpen = 18))
        runCurrent()
        val recent = vm.uiState.value
        assertNull(recent.notice)
        val token = checkNotNull(recent.pendingScroll).id
        vm.consumePendingScroll(token)
        vm.confirmVisible("222", recent.resetEpoch, setOf("204"))
        vm.onHighlightFinished(oldToken)
        runCurrent()
        assertEquals(HighlightedFloor("204", token, isNewReplyBoundary = true), vm.uiState.value.highlightedFloor)
        vm.onHighlightFinished(token)
        runCurrent()
        assertNull(vm.uiState.value.highlightedFloor)
    }

    @Test
    fun delta_skipsHiddenNewRepliesEvenAcrossPageBoundary() = readingTest { vm, repo ->
        repo.blocked = setOf(19)
        vm.bindArgs(ThreadNavArgs("222", navSeq = 2, replyCountAtOpen = 19, previousReplies = 17, openNewReplies = true))
        runCurrent()
        assertEquals("210", vm.uiState.value.landingPid)
        val state = vm.uiState.value
        vm.consumePendingScroll(checkNotNull(state.pendingScroll).id)
        vm.confirmVisible("222", state.resetEpoch, setOf("210"))
        runCurrent()
        assertTrue(vm.uiState.value.highlightedFloor?.isNewReplyBoundary == true)
        repo.blocked = setOf(10)
        vm.bindArgs(ThreadNavArgs("333", navSeq = 3, replyCountAtOpen = 19, previousReplies = 8, openNewReplies = true))
        runCurrent()
        assertEquals("201", vm.uiState.value.landingPid)
        assertEquals(listOf(1, 1), repo.pages)
        assertEquals(2, repo.lastPageRequests)
    }

    @Test
    fun delta_neverAcknowledgesOldFloorAfterBlockingOrDeletion() = readingTest { vm, repo ->
        repo.blocked = setOf(19, 20)
        vm.bindArgs(ThreadNavArgs("222", navSeq = 2, replyCountAtOpen = 19, previousReplies = 17, openNewReplies = true))
        runCurrent()
        assertNull(vm.uiState.value.landingPid)
        assertEquals(2, vm.uiState.value.replyDelta)
        repo.blocked = emptySet()
        vm.bindArgs(ThreadNavArgs("333", navSeq = 3, replyCountAtOpen = 20, previousReplies = 18, openNewReplies = true))
        runCurrent()
        val state = vm.uiState.value
        vm.confirmVisible("333", state.resetEpoch, setOf("201"))
        assertNull(state.landingPid)
        assertEquals(2, vm.uiState.value.replyDelta)
        assertTrue(repo.confirmations.isEmpty())
    }

    @Test
    fun delta_retryPreservesChallengeAndNetworkError() = readingTest { vm, repo ->
        repo.failure = ThreadDetailError.ChallengeRequired()
        vm.bindArgs(ThreadNavArgs("222", navSeq = 2, replyCountAtOpen = 19, previousReplies = 12, openNewReplies = true))
        runCurrent()
        assertEquals(UiErrorAction.Reverify, vm.uiState.value.error?.action)
        assertNotNull(vm.uiState.value.challengeFailure)
        repo.failure = ThreadDetailError.NetworkError("offline")
        vm.retry()
        runCurrent()
        assertEquals(UiErrorAction.Retry, vm.uiState.value.error?.action)
        assertEquals(7, vm.uiState.value.replyDelta)
        repo.failure = null
        vm.retry()
        runCurrent()
        assertEquals("204", vm.uiState.value.landingPid)
        assertTrue(repo.confirmations.isEmpty())
    }

    @Test
    fun guestRestoredWhileOpeningNewReplies_preservesLandingAndSharesSuccessfulLoad() {
        val auth = FakeQuickReplyAuthRepository(null)
        readingTest(auth = auth) { vm, repo ->
            val gate = CompletableDeferred<Unit>()
            repo.gate = gate
            vm.bindArgs(ThreadNavArgs("222", navSeq = 2, replyCountAtOpen = 19, previousReplies = 12, openNewReplies = true))
            runCurrent()
            auth.setSignedIn()
            runCurrent()
            gate.complete(Unit)
            runCurrent()
            assertEquals("204", vm.uiState.value.landingPid)
            assertEquals(7, vm.uiState.value.replyDelta)
            assertEquals(1, repo.lastPageRequests)
            assertEquals(listOf(1), repo.pages)
        }
    }

    @Test
    fun guestRestoredDuringPidLookup_retriesOnlyTheFailedTargetOnce() {
        val auth = FakeQuickReplyAuthRepository(null)
        readingTest(3, auth) { vm, repo ->
            val gate = CompletableDeferred<Unit>()
            repo.gate = gate
            repo.failure = ThreadDetailError.AuthRequired(AuthRequiredReason.NOT_LOGGED_IN)
            vm.bindArgs(ThreadNavArgs("222", navSeq = 2, targetPid = "307"))
            runCurrent()
            auth.setSignedIn()
            runCurrent()
            assertEquals(listOf("307"), repo.lookups)
            repo.failure = null
            gate.complete(Unit)
            runCurrent()
            assertEquals(listOf("307", "307"), repo.lookups)
            assertEquals("307", vm.uiState.value.pendingScroll?.highlightPostId)
            assertEquals(listOf(1), repo.pages)
            assertFalse(vm.uiState.value.isLoading)
        }
    }

    @Test
    fun delta_guestLoginRetriesTheOriginalTarget() {
        val auth = FakeQuickReplyAuthRepository(null)
        readingTest(auth = auth) { vm, repo ->
            repo.failure = ThreadDetailError.AuthRequired(AuthRequiredReason.NOT_LOGGED_IN)
            vm.bindArgs(ThreadNavArgs("222", navSeq = 2, replyCountAtOpen = 19, previousReplies = 12, openNewReplies = true))
            runCurrent()
            assertEquals(UiErrorAction.Login, vm.uiState.value.error?.action)
            repo.failure = null
            auth.setSignedIn()
            runCurrent()
            assertEquals("204", vm.uiState.value.landingPid)
            assertEquals(7, vm.uiState.value.replyDelta)
        }
    }

    @Test
    fun retryPostId_afterNetworkFailureAndLogin_keepsHighlightAndClearsOnSuccess() {
        val auth = FakeQuickReplyAuthRepository(null)
        readingTest(3, auth) { vm, repo ->
            repo.failure = ThreadDetailError.NetworkError("offline")
            vm.bindArgs(ThreadNavArgs("222", navSeq = 2, targetPid = "307"))
            runCurrent()
            repo.failure = ThreadDetailError.AuthRequired(AuthRequiredReason.NOT_LOGGED_IN)
            vm.retry()
            runCurrent()
            repo.failure = null
            auth.setSignedIn()
            runCurrent()
            assertEquals(listOf("307", "307", "307"), repo.lookups)
            assertEquals(listOf(1), repo.pages)
            assertEquals("307", vm.uiState.value.pendingScroll?.highlightPostId)
            assertEquals(0, vm.uiState.value.pendingScroll?.scrollOffset)
            vm.retry()
            runCurrent()
            assertEquals(listOf(1, 3), repo.pages)
        }
    }

    @Test
    fun previewAuthorOnly_returnsToSavedUnfilteredFloor() = readingTest(3) { vm, repo ->
        repo.saved = ReadingPositionEntity("222", 2, "207", 43, updatedAt = 1L)
        vm.bindArgs(ThreadNavArgs("222", navSeq = 2, authorOnly = true))
        runCurrent()
        assertTrue(vm.uiState.value.filter is ThreadDetailFilterUi.AuthorOnly)
        vm.clearFilter()
        runCurrent()
        assertEquals(listOf(1, 1, 2), repo.pages)
        assertEquals("207", vm.uiState.value.pendingScroll?.postId)
        assertEquals(43, vm.uiState.value.pendingScroll?.scrollOffset)
    }

    @Test
    fun retryRestoresSavedPageAndOffset() = readingTest(3) { vm, repo ->
        repo.saved = ReadingPositionEntity("222", 2, "207", 43, updatedAt = 1L)
        repo.fail = true
        vm.bindArgs(ThreadNavArgs("222", navSeq = 2))
        runCurrent()
        repo.fail = false
        vm.retry()
        runCurrent()
        assertEquals(listOf(1, 2, 2), repo.pages)
        assertEquals("207", vm.uiState.value.pendingScroll?.postId)
        assertEquals(43, vm.uiState.value.pendingScroll?.scrollOffset)
    }

    @Test
    fun chase_failureAndThreadChange_doNotAcknowledge() = readingTest { vm, repo ->
        repo.fail = true
        vm.bindArgs(ThreadNavArgs("222", navSeq = 2, replyCountAtOpen = 19, previousReplies = 12, openNewReplies = true))
        runCurrent()
        assertEquals(7, vm.uiState.value.replyDelta)
        assertTrue(repo.confirmations.isEmpty())
        repo.fail = false
        vm.retry()
        runCurrent()
        val landed = vm.uiState.value
        assertEquals("204", landed.landingPid)
        vm.bindArgs(ThreadNavArgs("333", navSeq = 3))
        runCurrent()
        vm.confirmVisible("222", landed.resetEpoch, setOf("204"))
        assertTrue(repo.confirmations.isEmpty())
    }

    @Test
    fun sameThreadAuthorAction_onlyAppliesOnce_andLeavingLatestKeepsOriginalPosition() = readingTest(3) { vm, repo ->
        vm.onReadingPositionChanged(1, "105", 31)
        vm.switchOrder(ReadingOrder.Latest)
        runCurrent()
        val target = ThreadNavArgs("111", authorOnly = true, navSeq = 3)
        vm.bindArgs(target)
        runCurrent()
        val loads = repo.pages.size
        vm.bindArgs(target)
        runCurrent()
        assertTrue(vm.uiState.value.filter is ThreadDetailFilterUi.AuthorOnly)
        assertFalse(vm.uiState.value.latestFirst)
        assertEquals(loads, repo.pages.size)
        vm.switchOrder(ReadingOrder.Default)
        runCurrent()
        assertEquals("105", vm.uiState.value.pendingScroll?.postId)
        assertEquals(31, vm.uiState.value.pendingScroll?.scrollOffset)
    }

    @Test
    fun canceledSearch_doesNotReportFailedPage() = readingTest(3) { vm, repo ->
        val search = ThreadSearch().apply { input = "正文"; submit() }
        val gate = CompletableDeferred<Unit>()
        repo.gate = gate
        val started = CompletableDeferred<Unit>()
        repo.pageStarted = started
        val scan = launch { vm.scanThread(search) }
        started.await()
        assertTrue(search.done.isNotEmpty())
        search.running = false
        vm.jumpToFloor("105")
        gate.complete(Unit)
        scan.join()
        assertNull(search.failedPage)
    }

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
    fun prefetch_jumpToTailAndReadBackJoinsPreviousPage() = readingTest(3) { vm, repo ->
        val gate = CompletableDeferred<Unit>()
        repo.gate = gate
        vm.prefetchReadingPages()
        runCurrent()
        vm.jumpToLastPage()
        runCurrent()
        assertEquals(3, vm.uiState.value.page)
        vm.loadPreviousPage()
        runCurrent()
        assertTrue(vm.uiState.value.isPrepending)
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf(1, 2, 3), repo.pages)
        assertEquals(2, vm.uiState.value.firstLoadedPage)
        assertFalse(vm.uiState.value.latestFirst)
    }

    @Test
    fun prefetch_jumpToTailAndReadBackReusesCompletedPageOnlyForSameFilter() = readingTest(3) { vm, repo ->
        vm.prefetchReadingPages()
        runCurrent()
        vm.jumpToLastPage()
        runCurrent()
        vm.loadPreviousPage()
        runCurrent()
        assertEquals(listOf(1, 2, 3), repo.pages)
        vm.switchOrder(ReadingOrder.Author)
        runCurrent()
        assertTrue(vm.uiState.value.filter is ThreadDetailFilterUi.AuthorOnly)
        assertEquals(1, vm.uiState.value.floors.size)
    }

    @Test
    fun prefetch_jumpWhileInFlight_andLoadedRangeNavigationNeverRefetch() = readingTest(4) { vm, repo ->
        val gate = CompletableDeferred<Unit>()
        repo.gate = gate
        vm.prefetchReadingPages()
        vm.jumpToPage(2)
        runCurrent()
        assertTrue(vm.uiState.value.isAppending)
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
    fun feedback_directPageSkipsOldProgressAndCache_andRetryKeepsTheTarget() = readingTest { vm, repo ->
        repo.fail = true
        val args = ThreadNavArgs("3482118", targetPid = "201", targetPage = 2, replyAuthorUid = "1001", navSeq = 1)
        vm.bindArgs(args)
        runCurrent()
        assertNotNull(vm.uiState.value.error)
        repo.fail = false
        vm.retry()
        runCurrent()
        vm.bindArgs(args)
        runCurrent()
        assertTrue(repo.bypassCache)
        assertEquals(listOf(1, 2, 2), repo.pages)
        assertTrue(repo.lookups.isEmpty())
        assertEquals(0, repo.lastPageRequests)
        assertEquals("201", vm.uiState.value.pendingScroll?.highlightPostId)
    }

    @Test
    fun feedback_movedFloorResolvesByPid_andMissingTargetNeverHighlightsSomeoneElse() = readingTest { vm, repo ->
        vm.bindArgs(ThreadNavArgs("3482118", targetPid = "203", targetPage = 1, replyAuthorUid = "1003", navSeq = 1))
        runCurrent()
        assertEquals(listOf("203"), repo.lookups)
        assertEquals(AccessPriority.UserBlocking, repo.priority)
        assertEquals("203", vm.uiState.value.pendingScroll?.highlightPostId)
        vm.bindArgs(ThreadNavArgs("3482118", targetPid = "999", replyAuthorUid = "1003", navSeq = 2))
        runCurrent()
        assertEquals(listOf("203", "999"), repo.lookups)
        assertNull(vm.uiState.value.pendingScroll?.highlightPostId)
        assertNull(vm.uiState.value.highlightedFloor)
    }

    @Test
    fun feedback_missingPid_readsLastPageOnceAndFindsSenderEvenAfterLaterReplies() = readingTest { vm, repo ->
        vm.bindArgs(ThreadNavArgs("3482118", replyAuthorUid = "1004", navSeq = 1))
        runCurrent()
        assertEquals(1, repo.lastPageRequests)
        assertTrue(repo.lookups.isEmpty())
        assertEquals("204", vm.uiState.value.pendingScroll?.postId)
        assertNull(vm.uiState.value.highlightedFloor)
        vm.bindArgs(ThreadNavArgs("3482118", replyAuthorUid = "777", navSeq = 2))
        runCurrent()
        assertEquals("210", vm.uiState.value.pendingScroll?.postId)
        assertNull(vm.uiState.value.pendingScroll?.highlightPostId)
    }

    @Test
    fun confirmedReply_readsReceiptPageOnce_keepsEarlierFloorsAndTargetsExactPid() = readingTest { vm, repo ->
        vm.loadNextPage()
        runCurrent()
        val start = repo.pages.size
        vm.jumpToNewReply("209", targetPage = 2, atTail = true)
        runCurrent()
        assertEquals(listOf(2), repo.pages.drop(start))
        assertTrue(repo.bypassCache)
        assertEquals(0, repo.lastPageRequests)
        assertTrue(repo.lookups.isEmpty())
        assertEquals(1, vm.uiState.value.firstLoadedPage)
        assertEquals(20, vm.uiState.value.floors.size)
        assertEquals("209", vm.uiState.value.pendingScroll?.postId)
        assertEquals(true, vm.uiState.value.pendingScroll?.smooth)
        val visible = vm.uiState.value.floors
        repo.fail = true
        vm.jumpToNewReply("210", targetPage = 2)
        runCurrent()
        assertEquals(visible, vm.uiState.value.floors)
        assertNotNull(vm.uiState.value.notice)
    }

    @Test
    fun nextPageTap_joinOngoingAppend_andRetryOnceWithoutMovingOnFailure() = readingTest(3) { vm, repo ->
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
        repo.fail = false
        vm.jumpToPage(2)
        runCurrent()
        assertEquals(2, vm.uiState.value.page)
        assertEquals("201", vm.uiState.value.pendingScroll?.postId)
        assertEquals(listOf(1, 2, 2), repo.pages)
    }

    @Test
    fun distantAndLastPage_failuresKeepPosition_andRepeatedTapSharesRetry() = readingTest(5) { vm, repo ->
        val initialFloors = vm.uiState.value.floors
        repo.fail = true
        vm.jumpToPage(3)
        runCurrent()
        assertNotNull(vm.uiState.value.notice)
        assertEquals(initialFloors, vm.uiState.value.floors)
        assertNull(vm.uiState.value.pendingScroll)
        vm.jumpToLastPage()
        runCurrent()
        assertEquals(1, vm.uiState.value.page)
        assertEquals(10, vm.uiState.value.floors.size)

        repo.fail = false
        val gate = CompletableDeferred<Unit>()
        repo.gate = gate
        vm.jumpToLastPage()
        vm.jumpToLastPage()
        runCurrent()
        assertEquals(2, repo.lastPageRequests)
        assertTrue(vm.uiState.value.isLoading)
        gate.complete(Unit)
        runCurrent()
        assertEquals("510", vm.uiState.value.pendingScroll?.postId)
        assertTrue(vm.uiState.value.pendingScroll!!.alignToEnd)
        assertEquals(5, vm.uiState.value.page)
        assertEquals(listOf(1, 3), repo.pages)
    }

    @Test
    fun readingEnd_reverseSkipsIntermediatePages_andLatestRemainsASeparateTarget() = readingTest(4) { vm, repo ->
        vm.switchOrder(ReadingOrder.Latest)
        runCurrent()
        vm.jumpToReadingEnd()
        runCurrent()
        val bottom = vm.uiState.value
        assertTrue(bottom.latestFirst)
        assertEquals(1, bottom.page)
        assertTrue(bottom.pendingScroll!!.alignToEnd)
        assertEquals("102", bottom.floors.last().postId)
        assertEquals(listOf(1, 1), repo.pages)

        vm.jumpToLastPage()
        runCurrent()
        val latest = vm.uiState.value
        assertTrue(latest.latestFirst)
        assertEquals(4, latest.pendingScroll?.startOfPage)
        assertFalse(latest.pendingScroll!!.alignToEnd)
        assertEquals("410", latest.floors[1].postId)
        assertEquals(listOf(1, 1, 4), repo.pages)
        assertTrue(repo.lookups.isEmpty())
    }

    @Test
    fun readingEnd_reverseJoinsPendingAppend_andReusesBothPages() = readingTest { vm, repo ->
        vm.switchOrder(ReadingOrder.Latest)
        runCurrent()
        val gate = CompletableDeferred<Unit>()
        repo.gate = gate
        vm.loadNextPage()
        runCurrent()
        repeat(2) { vm.jumpToReadingEnd() }
        gate.complete(Unit)
        runCurrent()
        assertTrue(vm.uiState.value.pendingScroll!!.alignToEnd)
        assertEquals(20, vm.uiState.value.floors.size)
        vm.jumpToPage(2)
        runCurrent()
        assertEquals("210", vm.uiState.value.pendingScroll?.postId)
        vm.jumpToReadingEnd()
        runCurrent()
        assertTrue(vm.uiState.value.pendingScroll!!.alignToEnd)
        assertEquals(listOf(1, 1), repo.pages)
        assertEquals(1, repo.lastPageRequests)
    }

    @Test
    fun readingEnd_authorOnlyStaysFilteredInBothDirections() = readingTest(3) { vm, repo ->
        repo.simulateMissingOp = true
        vm.switchOrder(ReadingOrder.Author)
        runCurrent()
        vm.jumpToReadingEnd()
        runCurrent()
        val end = vm.uiState.value
        assertTrue(end.filter is ThreadDetailFilterUi.AuthorOnly)
        assertEquals(2, end.page)
        assertTrue(end.pendingScroll!!.alignToEnd)
        vm.jumpToFirstFloor()
        runCurrent()
        assertEquals(1, vm.uiState.value.page)
        assertEquals(end.filter, vm.uiState.value.filter)
        assertEquals(listOf("1001", "1001"), repo.authorIds)
        assertEquals(0, repo.lastPageRequests)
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
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf(1, 2), repo.pages)
        assertEquals(20, vm.uiState.value.floors.size)
        assertEquals("210", vm.uiState.value.pendingScroll?.postId)
        assertTrue(vm.uiState.value.pendingScroll!!.alignToEnd)
    }

    @Test
    fun exitDuringDistantJump_cancelsLoadWithoutFetchingEarlierPages() = readingTest(5) { vm, repo ->
        vm.jumpToPage(2)
        runCurrent()
        vm.consumePendingScroll(vm.uiState.value.pendingScroll!!.id)
        val gate = CompletableDeferred<Unit>()
        repo.gate = gate
        vm.jumpToPage(4)
        runCurrent()
        assertTrue(vm.uiState.value.isLoading)
        vm.viewModelScope.cancel()
        runCurrent()
        assertEquals(4, repo.cancelledPage)
        gate.complete(Unit)
        runCurrent()
        assertEquals(2, vm.uiState.value.page)
        assertNull(vm.uiState.value.pendingScroll)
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
        cache.prepare(3, null) { repo.source.loadPage("111", it) }
        runCurrent()
        clock += 31.seconds
        assertEquals(3, cache.take(3)?.pageNumber)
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
        assertEquals(AccessPriority.BackgroundSilent, repo.priority)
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

    @Test
    fun refreshInLatest_retriesTheRefreshAndKeepsOrder() = readingTest(3) { vm, repo ->
        vm.switchOrder(ReadingOrder.Latest)
        runCurrent()
        val before = vm.uiState.value.floors
        repo.fail = true
        vm.refreshCurrentPage()
        runCurrent()
        assertEquals(before, vm.uiState.value.floors)
        assertNull(vm.uiState.value.failedOrder)
        assertTrue(vm.uiState.value.notice?.retryRefresh == true)
        repo.fail = false
        vm.refreshCurrentPage()
        runCurrent()
        assertEquals(3, repo.lastPageRequests)
        assertTrue(vm.uiState.value.latestFirst)
        assertNull(vm.uiState.value.notice)
        assertEquals(0, vm.uiState.value.refreshFeedback?.newRepliesCount)
    }

    @Test
    fun latestWithIndependentFirst_carriesAuthorIdIntoFilterAndPaging() = readingTest(3) { vm, repo ->
        repo.simulateMissingOp = true
        vm.bindArgs(ThreadNavArgs("222", navSeq = 42, openLastPage = true))
        runCurrent()
        assertNull(vm.uiState.value.threadAuthorId)
        vm.switchOrder(ReadingOrder.Latest)
        runCurrent()
        vm.switchOrder(ReadingOrder.Author)
        runCurrent()
        vm.uiState.value.pendingScroll?.let { vm.consumePendingScroll(it.id) }
        vm.loadNextPage()
        runCurrent()
        assertEquals(listOf("1001", "1001"), repo.authorIds)
    }

    private fun readingTest(
        totalPages: Int = 2,
        auth: FakeQuickReplyAuthRepository? = null,
        body: suspend TestScope.(ThreadDetailViewModel, RecordingRepository) -> Unit,
    ) = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val repo = RecordingRepository(FakeComposeThreadDetailRepository(totalPages = totalPages))
        val vm = ThreadDetailViewModel(repo, createIdleComposeGateway(), authRepository = auth, settingsRepository = repo.settings)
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
        var simulateMissingOp = false
        val authorIds = mutableListOf<String?>()
        val confirmations = mutableListOf<Int?>()
        override fun scheduleRecordBrowseHistory(
            result: ThreadDetailLoadResult.Success, forumName: String?, replyCountAtOpen: Int?,
        ) {
            confirmations += replyCountAtOpen
        }
        val lookups = mutableListOf<String>()
        var gate: CompletableDeferred<Unit>? = null
        var pageStarted: CompletableDeferred<Unit>? = null
        var priority: AccessPriority? = null
        var recordHistory = false
        var bypassCache = false
        var fail = false
        var failFirst = false
        var nextPageExists = false
        var lastPageRequests = 0
        var cancelledPage: Int? = null
        var saved: ReadingPositionEntity? = null
        var blocked = emptySet<Int>()
        var failure: ThreadDetailError? = null
        var cachedFirst: CachedPage1Snapshot? = null

        override suspend fun getReadingPosition(tid: String) = saved?.takeIf { it.tid == tid }
        override fun peekCachedPage1(tid: String, expectedFingerprint: String?) = cachedFirst?.takeIf { it.result.tid == tid }
        override fun filterBlockedFloors(floors: List<PostFloor>, blockedUsernames: Set<String>?) =
            floors.filterNot { it.floor in blocked }

        override suspend fun loadLastPage(
            tid: String, recordHistory: Boolean, forumName: String?, priority: AccessPriority,
        ): ThreadDetailLoadResult {
            lastPageRequests++
            cachedFirst = null
            failure?.let { return it }
            gate?.also { gate = null }?.await()
            if (fail) return ThreadDetailError.NetworkError("offline")
            val result = source.loadLastPage(tid, recordHistory, forumName, priority)
            return if (simulateMissingOp && result is ThreadDetailLoadResult.Success) result.copy(threadAuthorId = null) else result
        }

        override suspend fun loadPage(
            tid: String, page: Int, filter: ThreadDetailFilter, recordHistory: Boolean,
            forumName: String?, priority: AccessPriority,
        ): ThreadDetailLoadResult {
            pages += page
            pageStarted?.complete(Unit)
            this.priority = priority
            this.recordHistory = recordHistory
            try {
                gate?.also { gate = null }?.await()
            } catch (cancelled: CancellationException) {
                cancelledPage = page
                throw cancelled
            }
            if (fail || (failFirst && page == 1)) return ThreadDetailError.NetworkError("offline")
            val result = source.loadPage(tid, page, filter, recordHistory, forumName, priority) as ThreadDetailLoadResult.Success
            if (simulateMissingOp && filter is ThreadDetailFilter.AuthorOnly) {
                authorIds += filter.authorId
                return result.copy(filter = ThreadDetailFilter.AuthorOnly("1001"), page = result.page.copy(lastPage = 2))
            }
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
            val startedFailure = failure
            gate?.also { gate = null }?.await()
            startedFailure?.let { return it }
            assertFalse(recordHistory)
            this.priority = priority
            return source.loadByPostId(pid, tid, recordHistory, forumName, priority)
        }
    }
}
