package net.jejer.hipda.feature.messages

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import net.jejer.hipda.data.account.SavedAccount
import net.jejer.hipda.data.message.NotifyRepository
import net.jejer.hipda.data.message.UnreadSmsPeers
import net.jejer.hipda.data.message.SmsLastMessagePreview
import net.jejer.hipda.data.message.SmsRepository
import net.jejer.hipda.data.network.ChallengeDetector
import net.jejer.hipda.data.network.access.ChallengeSolver
import net.jejer.hipda.data.network.access.SiteAccessGateway
import net.jejer.hipda.data.network.access.SolveResult
import net.jejer.hipda.parser.message.SmsConversationItem
import net.jejer.hipda.ui.shell.ShellSidebarEntry
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SmsPreviewBackfillTest {
    private val dispatcher = StandardTestDispatcher()
    private val auth = FakeAuthRepository()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    private fun row(uid: String) = SmsConversationItem(uid, "Peer$uid", null, "10:00", "", false)

    private fun TestScope.viewModel(repo: SmsRepository, notify: NotifyRepository = FakeNotifyRepository()): MessagesListViewModel {
        val gateway = SiteAccessGateway(
            OkHttpClient(), ChallengeDetector(), ChallengeSolver { SolveResult.Cancelled },
            clock = System::currentTimeMillis, gatewayScope = backgroundScope,
        )
        val vm = MessagesListViewModel(repo, notify, auth, gateway)
        backgroundScope.launch { vm.uiState.collect {} }
        vm.bindEntry(ShellSidebarEntry.Sms)
        return vm
    }

    @Test
    fun previewTracksNewSummaryAndUnreadDotWaitsForSuccessfulDetail() = runTest(dispatcher) {
        val peers = MutableStateFlow(UnreadSmsPeers("10000", mapOf("1" to "A"), 1))
        val notify = object : NotifyRepository by FakeNotifyRepository(initialSmsUnread = 1) {
            override val unreadSmsPeers = peers
        }
        val vm = viewModel(FakeSmsRepository(initialConversations = listOf(row("1").copy(isNew = true, summary = "A"))), notify)
        runCurrent()
        peers.value = UnreadSmsPeers("10000", mapOf("1" to "B"), 1)
        runCurrent()
        assertEquals("B", vm.uiState.value.sms.items.single().summary)
        vm.onConversationOpening("1")
        runCurrent()
        assertTrue(vm.uiState.value.sms.items.single().isNew)
        peers.value = UnreadSmsPeers("10000", emptyMap(), 0)
        runCurrent()
        assertTrue(!vm.uiState.value.sms.items.single().isNew)
        assertEquals("B", vm.uiState.value.sms.items.single().summary)
    }

    @Test
    fun visibleOnly_ignoresUnreadLocalReadDuplicatesSummaryAndCacheHits() = runTest(dispatcher) {
        val rows = listOf(
            row("1").copy(isNew = true), row("2").copy(summary = "server"), row("3"), row("4"),
            row("5"), row("5").copy(isNew = true), row("6"),
        )
        val calls = mutableListOf<String>()
        val fake = FakeSmsRepository(initialConversations = rows)
        val repo = object : SmsRepository by fake {
            override fun observePreviews(accountUid: String) = flowOf(mapOf(
                "3" to SmsLastMessagePreview("3", "10:00", "hit", false, 1L),
                "4" to SmsLastMessagePreview("4", "09:00", "stale", true, 1L),
            ))
            override suspend fun backfillPreview(accountUid: String, item: SmsConversationItem) {
                calls += item.uid
            }
        }
        val vm = viewModel(repo)
        val visible = MutableStateFlow(listOf("1", "2", "3", "4", "5"))
        runCurrent()
        assertTrue(calls.isEmpty())
        backgroundScope.launch { vm.observeVisibleSms(visible) }
        runCurrent()
        assertEquals(listOf("4"), calls)
        assertEquals("hit", vm.uiState.value.sms.previews["3"]?.snippet)
        assertTrue(vm.uiState.value.sms.loadingPreviews.isEmpty())
        vm.onConversationOpening("1")
        visible.value = listOf("6")
        runCurrent()
        visible.value = listOf("1", "4", "6")
        runCurrent()
        assertEquals(listOf("4", "6"), calls)
    }

    @Test
    fun firstTen_twoAtATime_scrollAndDisposalCancelQueuedWork() = runTest(dispatcher) {
        val rows = (1..14).map { row(it.toString()) }
        val gate = CompletableDeferred<Unit>()
        val calls = mutableListOf<String>()
        var active = 0
        var maximum = 0
        val repo = object : SmsRepository by FakeSmsRepository(initialConversations = rows) {
            override suspend fun backfillPreview(accountUid: String, item: SmsConversationItem) {
                calls += item.uid
                maximum = maxOf(maximum, ++active)
                try {
                    if (item.uid.toInt() <= 10) gate.await() else awaitCancellation()
                } finally {
                    active--
                }
            }
        }
        val vm = viewModel(repo)
        val visible = MutableStateFlow(rows.map { it.uid })
        val visit = backgroundScope.launch { vm.observeVisibleSms(visible) }
        runCurrent()
        assertEquals(listOf("1", "2"), calls)
        assertEquals(10, vm.uiState.value.sms.loadingPreviews.size)
        gate.complete(Unit)
        runCurrent()
        assertEquals((1..10).map(Int::toString), calls)
        visible.value = rows.drop(10).map { it.uid }
        runCurrent()
        assertEquals(2, active)
        visit.cancelAndJoin()
        runCurrent()
        assertEquals(2, maximum)
        assertEquals(0, active)
        assertEquals(12, calls.size)
        assertTrue(vm.uiState.value.sms.loadingPreviews.isEmpty())
    }

    @Test
    fun switchAccountAndLogout_cancelOldJobsAndClearVisiblePreviews() = runTest(dispatcher) {
        val calls = mutableListOf<String>()
        val cancelled = mutableListOf<String>()
        val repo = object : SmsRepository by FakeSmsRepository(initialConversations = listOf(row("1"), row("2"))) {
            override fun observePreviews(accountUid: String) = flowOf(
                mapOf("1" to SmsLastMessagePreview("1", "10:00", "owner-$accountUid", false, 1L)),
            )
            override suspend fun backfillPreview(accountUid: String, item: SmsConversationItem) {
                calls += accountUid
                try { awaitCancellation() } finally { cancelled += accountUid }
            }
        }
        val vm = viewModel(repo)
        backgroundScope.launch { vm.observeVisibleSms(flowOf(listOf("1", "2"))) }
        runCurrent()
        assertEquals("owner-10000", vm.uiState.value.sms.previews["1"]?.snippet)
        auth.signIn(SavedAccount("10001", "Second", "1".repeat(32), lastLoginAt = 200L))
        runCurrent()
        assertEquals(listOf("10000"), cancelled)
        assertEquals("owner-10001", vm.uiState.value.sms.previews["1"]?.snippet)
        assertEquals(listOf("10000", "10001"), calls)
        auth.signOut()
        runCurrent()
        assertEquals(calls, cancelled)
        assertTrue(vm.uiState.value.sms.previews.isEmpty())
        assertTrue(vm.uiState.value.sms.items.isEmpty())
    }
}
