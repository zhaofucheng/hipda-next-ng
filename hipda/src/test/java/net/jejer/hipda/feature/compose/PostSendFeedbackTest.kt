package net.jejer.hipda.feature.compose

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import net.jejer.hipda.data.local.DraftEntity
import net.jejer.hipda.data.local.DraftKey
import net.jejer.hipda.data.post.PostSubmitRequest
import net.jejer.hipda.data.post.PostSubmitResult
import net.jejer.hipda.feature.common.SingleHostPaneSnackbarController
import net.jejer.hipda.feature.common.ThreadNavArgs
import net.jejer.hipda.ui.designsystem.feedback.HiSnackbarHost
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class PostSendFeedbackTest {
    @get:Rule val compose = createComposeRule()

    private val scheduler = TestCoroutineScheduler()
    private val worker = CoroutineScope(StandardTestDispatcher(scheduler))
    private val auth = FakeQuickReplyAuthRepository()
    private val owner = requireNotNull(auth.currentAccount.value)
    private val posts = FakePostRepository()
    private val queue = PostSendQueue(posts, auth, worker)
    private val host = SnackbarHostState()
    private val snackbar = SingleHostPaneSnackbarController(host)
    private val replies = mutableListOf<String>()
    private val edits = mutableListOf<FullEditorRequest>()
    private val opened = mutableListOf<ThreadNavArgs>()
    private var refreshes = 0

    @After
    fun tearDown() {
        worker.cancel()
        scheduler.runCurrent()
    }

    private fun mount() {
        compose.setContent {
            PostSendFeedback(queue, snackbar, "42", { refreshes++ }, { opened += it }, { replies += it.tid }, { edits += it })
            // Match the root's sibling order: the shell and its shared host are composed later.
            Box(Modifier.fillMaxSize()) {
                Text("标题", Modifier.height(48.dp))
                HiSnackbarHost(host, bottomClearance = 16.dp)
            }
        }
    }

    private fun enqueue(vararg pending: PendingPost) {
        worker.launch {
            for (post in pending) check(queue.enqueue(post, owner.uid, null) == null)
        }
        scheduler.runCurrent()
        compose.waitForIdle()
    }

    @Test
    fun suspendedFailureAndOpenDialog_doNotBlockSuccesses_orLoseTheOriginalEdit() {
        mount()
        val failed = reply("41")
        posts.submitHandler = { PostSubmitResult.SiteError("版块已关闭") }
        enqueue(failed)
        assertEquals("重试 / 重新编辑", host.currentSnackbarData?.visuals?.actionLabel)

        posts.submitHandler = { if (it is PostSubmitRequest.NewThread) PostSubmitResult.Success("99") else PostSubmitResult.Success("42") }
        enqueue(reply("42"), newThread())
        assertEquals(listOf("42"), replies)
        assertEquals(1, refreshes)
        assertTrue(queue.attempts.value.single().failed)
        compose.runOnIdle { requireNotNull(host.currentSnackbarData).performAction() }
        compose.onNodeWithText("重新编辑").assertIsDisplayed()

        enqueue(reply("42"))
        assertEquals(listOf("42", "42"), replies)
        compose.onNodeWithText("重新编辑").performClick()
        compose.waitForIdle()
        assertEquals(listOf(failed.editor), edits)
        assertEquals(failed.draft.content, posts.draftFor(failed.key)?.content)
        assertTrue(queue.attempts.value.isEmpty())
        assertEquals(1, refreshes)
        assertEquals(2, replies.size)
    }

    @Test
    fun slowSend_staysBelowTitle_leavesHostFree_andFinishesWhileAnotherNoticeIsVisible() {
        val gate = CompletableDeferred<PostSubmitResult>()
        posts.submitHandler = { gate.await() }
        mount()
        enqueue(reply("42"))
        compose.mainClock.advanceTimeBy(5_000L)
        scheduler.advanceTimeBy(17_999L)
        val sending = compose.onNodeWithText("正在发送…").assertIsDisplayed().fetchSemanticsNode()
        val title = compose.onNodeWithText("标题").fetchSemanticsNode()
        assertTrue(sending.boundsInRoot.top >= title.boundsInRoot.bottom)
        assertNull(host.currentSnackbarData)

        worker.launch { snackbar.show("其他通知") }
        scheduler.runCurrent()
        compose.onNodeWithText("其他通知").assertIsDisplayed()
        compose.onNodeWithText("正在发送…").assertIsDisplayed()
        gate.complete(PostSubmitResult.Success("42"))
        scheduler.runCurrent()
        compose.onNodeWithText("正在发送…").assertDoesNotExist()
        compose.onNodeWithText("其他通知").assertIsDisplayed()
        assertEquals(listOf("42"), replies)
    }

    @Test
    fun accountSwitch_cancelsVisibleAndQueuedSuccessNotices_withoutReplayingRefreshes() {
        mount()
        enqueue(newThread(), reply("42"))
        assertEquals(1, refreshes)
        assertEquals(listOf("42"), replies)
        val oldNotice = requireNotNull(host.currentSnackbarData)
        auth.setSignedIn(owner.copy(uid = "2002"))
        scheduler.runCurrent()
        compose.waitForIdle()
        assertNull(host.currentSnackbarData)
        auth.setSignedIn(owner)
        scheduler.runCurrent()
        compose.waitForIdle()
        compose.runOnIdle { oldNotice.performAction() }
        compose.waitForIdle()
        assertNull(host.currentSnackbarData)
        assertTrue(opened.isEmpty())
        assertEquals(1, refreshes)
        assertEquals(listOf("42"), replies)
    }

    private fun reply(tid: String): PendingPost {
        val key = DraftKey.reply(tid)
        val text = "测试回复内容"
        return PendingPost(
            PostSubmitRequest.ReplyThread(tid, text), key, DraftEntity(key.value, content = text, updatedAt = 0L),
            FullEditorRequest.Reply(FullEditorHandoff(tid, 2, text, 0, 0)),
        )
    }

    private fun newThread(): PendingPost {
        val key = DraftKey.newThread("2")
        val request = PostSubmitRequest.NewThread(2, "测试发帖标题", "测试发帖正文")
        return PendingPost(
            request, key, DraftEntity(key.value, subject = request.subject, content = request.content, updatedAt = 0L),
            FullEditorRequest.NewThread(2),
        )
    }
}
