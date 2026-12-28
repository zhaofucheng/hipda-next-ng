package net.jejer.hipda.feature.compose

import java.net.SocketTimeoutException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.jejer.hipda.data.auth.AuthRepository
import net.jejer.hipda.data.local.DraftEntity
import net.jejer.hipda.data.local.DraftKey
import net.jejer.hipda.data.post.PostSubmitRequest
import net.jejer.hipda.data.post.PostSubmitResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PostSendQueueTest {
    private val auth = FakeQuickReplyAuthRepository()
    private val posts = FakePostRepository()
    private val uid = requireNotNull(auth.currentAccount.value).uid

    private fun reply(tid: String = "42"): PendingPost {
        val key = DraftKey.reply(tid)
        val text = "测试回复内容"
        val images = listOf("123")
        return PendingPost(
            request = PostSubmitRequest.QuotePost(tid, "81", text, newAttachments = images, prePostInfo = defaultSamplePrePostInfo()),
            key = key,
            draft = DraftEntity(key.value, content = text, quotePid = "81", attachments = images, updatedAt = 0L),
            editor = FullEditorRequest.Reply(FullEditorHandoff(tid, 2, text, 0, 0, quotePid = "81")),
        )
    }

    @Test
    fun stagesBeforeNetwork_serializesRequests_andRejectsDoubleTap() = runTest {
        val queue = PostSendQueue(posts, auth, backgroundScope)
        val gate = CompletableDeferred<PostSubmitResult>()
        posts.submitHandler = { gate.await() }
        val first = reply()
        val second = reply("43")
        assertNull(queue.enqueue(first, uid, null))
        assertNotNull(queue.enqueue(first, uid, null))
        assertNull(queue.enqueue(second, uid, null))
        runCurrent()
        assertEquals(listOf(first.request), posts.submitRequests.toList())
        assertEquals("81", posts.draftFor(first.key)?.quotePid)
        assertEquals(listOf("123"), posts.draftFor(second.key)?.attachments)
        gate.complete(PostSubmitResult.Success("42"))
        runCurrent()
        assertEquals(listOf(first.request, second.request), posts.submitRequests.toList())
        assertNull(posts.draftFor(first.key))
        assertNull(posts.draftFor(second.key))
    }

    @Test
    fun timeoutKeepsDraft_manualRetryOnce_refetchesFormWithoutReplaying() = runTest {
        val queue = PostSendQueue(posts, auth, backgroundScope)
        val post = reply()
        posts.submitHandler = { awaitCancellation() }
        assertNull(queue.enqueue(post, uid, null))
        advanceTimeBy(17_999L)
        assertNull(queue.attempts.value.single().result)
        advanceTimeBy(1L)
        runCurrent()
        val failed = queue.attempts.value.single()
        assertTrue((failed.result as PostSubmitResult.NetworkError).cause is SocketTimeoutException)
        assertEquals(posts.draftFor(post.key), failed.post.draft)
        advanceTimeBy(90_000L)
        assertEquals(1, posts.submitRequests.size)
        posts.submitHandler = { PostSubmitResult.Success("42") }
        assertTrue(queue.retry(failed))
        assertFalse(queue.retry(failed))
        runCurrent()
        assertEquals(2, posts.submitRequests.size)
        assertNull(posts.submitRequests.last().prePostInfo)
        assertEquals(listOf("123"), posts.submitRequests.last().newAttachments)
        assertNull(posts.draftFor(post.key))
    }

    @Test
    fun finishedReply_invalidatesPrefetchEvenWhenTheReaderWasClosed() = runTest {
        val invalidations = mutableListOf<String?>()
        val threads = object : net.jejer.hipda.data.threaddetail.ThreadDetailRepository by FakeComposeThreadDetailRepository() {
            override fun invalidatePrefetchCache(tid: String?) { invalidations += tid }
        }
        val queue = PostSendQueue(posts, auth, backgroundScope, threads)
        assertNull(queue.enqueue(reply(), uid, null))
        runCurrent()
        posts.submitHandler = { PostSubmitResult.Unconfirmed }
        assertNull(queue.enqueue(reply("43"), uid, null))
        runCurrent()
        posts.submitHandler = { PostSubmitResult.SiteError("发帖过快") }
        assertNull(queue.enqueue(reply("44"), uid, null))
        runCurrent()
        assertEquals(listOf("42", "43"), invalidations)
    }

    @Test
    fun timeoutAfterBodyWrite_preservesDraftAndBlocksImmediateRetry() = runTest {
        val queue = PostSendQueue(posts, auth, backgroundScope)
        val post = reply()
        posts.submitHandler = { awaitCancellation() }
        assertNull(queue.enqueue(post, uid, null))
        runCurrent()
        val session = queue.attempts.value.single().session
        session.bodyFor(auth, net.jejer.hipda.data.network.gbkFormBody(listOf("message" to "正文"))).writeTo(okio.Buffer())
        advanceTimeBy(18_000L)
        runCurrent()
        val attempt = queue.attempts.value.single()
        assertEquals(PostSubmitResult.Unconfirmed, attempt.result)
        assertTrue(queue.canRecover(attempt))
        assertFalse(queue.retry(attempt))
        assertEquals(1, posts.submitRequests.size)
        assertEquals(attempt.post.draft, posts.draftFor(post.key))
    }

    @Test
    fun laterSaveOfIdenticalText_survivesSuccess_andInvalidatesOldFailureActions() = runTest {
        val queue = PostSendQueue(posts, auth, backgroundScope)
        val post = reply()
        val gate = CompletableDeferred<PostSubmitResult>()
        posts.submitHandler = { gate.await() }
        queue.enqueue(post, uid, null)
        val newer = posts.stageDraft(post.key, post.draft)
        gate.complete(PostSubmitResult.Success("42"))
        runCurrent()
        assertEquals(newer, posts.draftFor(post.key))
        posts.submitHandler = { PostSubmitResult.SiteError("版块已关闭") }
        queue.enqueue(post, uid, null)
        runCurrent()
        val failed = queue.attempts.value.single { it.failed }
        posts.saveDraft(post.key, content = "更新过的草稿")
        assertFalse(queue.canRecover(failed))
        assertFalse(queue.retry(failed))
        assertEquals(2, posts.submitRequests.size)
        assertEquals("更新过的草稿", posts.draftFor(post.key)?.content)
    }

    @Test
    fun accountSwitch_stopsWaitingPost_andBlocksOldRetry() = runTest {
        val queue = PostSendQueue(posts, auth, backgroundScope)
        val gate = CompletableDeferred<PostSubmitResult>()
        posts.submitHandler = { gate.await() }
        val waiting = reply("43")
        queue.enqueue(reply(), uid, null)
        queue.enqueue(waiting, uid, null)
        auth.setSignedIn(requireNotNull(auth.currentAccount.value).copy(uid = "2002"))
        gate.complete(PostSubmitResult.NetworkError("断开连接"))
        runCurrent()
        val failed = queue.attempts.value.last()
        assertTrue(failed.result is PostSubmitResult.AuthRequired)
        assertFalse(queue.retry(failed))
        assertNotNull(queue.enqueue(reply("44"), uid, null))
        assertEquals(1, posts.submitRequests.size)
        assertEquals(waiting.draft.content, posts.draftFor(waiting.key)?.content)
    }

    @Test
    fun sameDraftSentAgain_preservesBothUnclaimedSuccesses_eachConsumedOnce() = runTest {
        val queue = PostSendQueue(posts, auth, backgroundScope)
        repeat(2) {
            assertNull(queue.enqueue(reply(), uid, null))
            runCurrent()
        }
        val successes = queue.attempts.value
        assertEquals(2, successes.size)
        for (attempt in successes) {
            assertTrue(attempt.result is PostSubmitResult.Success)
            assertTrue(queue.consume(attempt))
            assertFalse(queue.consume(attempt))
        }
        assertTrue(queue.attempts.value.isEmpty())
    }

    @Test
    fun switchWithoutFeedbackHost_dropsCompletedSuccess_butLeavesFailureRecoverableForOwner() = runTest {
        val queue = PostSendQueue(posts, auth, backgroundScope)
        val owner = requireNotNull(auth.currentAccount.value)
        val failedPost = reply()
        posts.submitHandler = { request ->
            if (request == failedPost.request) PostSubmitResult.SiteError("版块已关闭")
            else PostSubmitResult.Success("43")
        }
        queue.enqueue(failedPost, uid, null)
        queue.enqueue(reply("43"), uid, null)
        runCurrent()
        val (failed, success) = queue.attempts.value
        assertTrue(success.result is PostSubmitResult.Success)
        auth.setSignedIn(owner.copy(uid = "2002"))
        runCurrent()
        assertEquals(listOf(failed), queue.attempts.value)
        assertFalse(queue.canRecover(failed))
        auth.setSignedIn(owner)
        runCurrent()
        assertFalse(queue.consume(success))
        assertTrue(queue.canRecover(failed))
    }

    @Test
    fun oldRequestFinishesAfterSwitch_cleansItsDraft_withoutPublishingSuccessOrBlockingNewOwner() = runTest {
        val queue = PostSendQueue(posts, auth, backgroundScope)
        val owner = requireNotNull(auth.currentAccount.value)
        val old = reply()
        val gate = CompletableDeferred<PostSubmitResult>()
        posts.submitHandler = { if (it == old.request) gate.await() else PostSubmitResult.Success("43") }
        queue.enqueue(old, uid, null)
        runCurrent()
        assertEquals(listOf(old.request), posts.submitRequests.toList())
        auth.setSignedIn(owner.copy(uid = "2002"))
        assertNull(queue.enqueue(reply("43"), "2002", null))
        gate.complete(PostSubmitResult.Success("42"))
        runCurrent()
        assertNull(posts.draftFor(old.key))
        assertFalse(queue.isPending(old.key))
        val fresh = queue.attempts.value.single()
        assertEquals("2002", fresh.uid)
        assertEquals(PostSubmitResult.Success("43"), fresh.result)
        auth.setSignedIn(owner)
        runCurrent()
        assertTrue(queue.attempts.value.isEmpty())
    }

    @Test
    fun switchBackBeforeCompletion_rejectsOldSessionEvenWhenUidMatches() = runTest {
        val sessions = object : AuthRepository by auth {
            override var sessionEpoch = 1L
        }
        val queue = PostSendQueue(posts, sessions, backgroundScope)
        val owner = requireNotNull(auth.currentAccount.value)
        val gate = CompletableDeferred<PostSubmitResult>()
        posts.submitHandler = { gate.await() }
        queue.enqueue(reply(), uid, null)
        runCurrent()
        assertEquals(1, posts.submitRequests.size)
        auth.setSignedOut()
        sessions.sessionEpoch++
        auth.setSignedIn(owner)
        gate.complete(PostSubmitResult.Success("42"))
        runCurrent()
        assertTrue(queue.attempts.value.isEmpty())
        assertNull(posts.draftFor(reply().key))
    }

    @Test
    fun saveFailure_neverStartsNetwork_andDoesNotBlockLaterExplicitSend() = runTest {
        val queue = PostSendQueue(posts, auth, backgroundScope)
        posts.failSave = true
        assertNotNull(queue.enqueue(reply(), uid, null))
        assertTrue(posts.submitRequests.isEmpty())
        assertTrue(queue.attempts.value.isEmpty())
        posts.failSave = false
        assertNull(queue.enqueue(reply(), uid, null))
        runCurrent()
        assertEquals(1, posts.submitRequests.size)
    }
}
