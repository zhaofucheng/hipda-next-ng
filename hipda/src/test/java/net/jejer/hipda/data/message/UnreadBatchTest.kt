package net.jejer.hipda.data.message

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UnreadBatchTest {
    @Test
    fun closingLastWaiterDoesNotCancelStartedNoticeReconciliation() = runTest {
        val cache = UnreadPageCache<String>(Any(), backgroundScope, finishStartedRequest = true) { 0L }
        val started = CompletableDeferred<Unit>()
        val response = CompletableDeferred<String>()
        val sheet = async {
            cache.load(true) {
                started.complete(Unit)
                MessageResult.Success(response.await())
            }
        }
        started.await()
        sheet.cancelAndJoin()
        response.complete("unread")
        assertEquals(MessageResult.Success("unread"), cache.load(true) { error("duplicate GET") })
        assertTrue(!cache.isLoading())
    }

    @Test
    fun partialOpenKeepsFailedSectionAndNewArrivalSurvivesStaleCallback() {
        val tracker = UnreadPillTracker()
        tracker.update("A", 1, 2, 1, emptyMap(), emptySet())
        val first = checkNotNull(tracker.batch.value)
        tracker.opened(first.id, sms = true, notify = false)
        assertEquals(first.copy(smsUnreadCount = 0), tracker.batch.value)
        // Resolving a count into known peer IDs or notification keys does not create another batch.
        tracker.update("A", 1, 2, 1, mapOf("1" to "hello", "2" to "there"), setOf("k1"))
        assertEquals(first.copy(smsUnreadCount = 0), tracker.batch.value)
        tracker.opened(first.id, sms = false, notify = true)
        tracker.update("A", 1, 1, 1, mapOf("1" to "hello"), setOf("k1"))
        assertNull(tracker.batch.value)
        tracker.update("A", 1, 1, 1, mapOf("1" to "another message"), setOf("k1"))
        val next = checkNotNull(tracker.batch.value)
        assertTrue(next.id > first.id)
        assertEquals(0, next.notifyUnreadCount)
        tracker.opened(first.id, true, true)
        assertEquals(next, tracker.batch.value)
        tracker.opened(next.id, true, true)
        tracker.update("A", 1, 1, 1, mapOf("3" to "another message"), setOf("k2"))
        assertEquals(1, tracker.batch.value?.smsUnreadCount)
        assertEquals(1, tracker.batch.value?.notifyUnreadCount)
    }

    @Test
    fun zeroAndSessionChangeResetSuppressionButRepeatedHeadersDoNot() {
        val tracker = UnreadPillTracker()
        fun emit(session: Long, count: Int = 1) = tracker.update("A", session, count, 0, emptyMap(), emptySet())
        emit(1)
        val firstId = checkNotNull(tracker.batch.value).id
        tracker.opened(firstId, true, true)
        emit(1)
        assertNull(tracker.batch.value)
        emit(1, 0)
        emit(1)
        val secondId = checkNotNull(tracker.batch.value).id
        assertTrue(secondId > firstId)
        tracker.opened(secondId, true, true)
        emit(2)
        assertTrue(checkNotNull(tracker.batch.value).id > secondId)
        tracker.update(null, 3, 1, 2, emptyMap(), emptySet())
        assertNull(tracker.batch.value)
    }

    @Test
    fun sharedRequestSurvivesOneWaiterLeavingAndExpiresAtExactlySixtySeconds() = runTest {
        var now = 0L
        val cache = UnreadPageCache<String>(Any(), backgroundScope) { now }
        val answer = CompletableDeferred<String>()
        val poll = async(start = CoroutineStart.UNDISPATCHED) {
            cache.load(false) { MessageResult.Success(answer.await()) }
        }
        val sheet = async(start = CoroutineStart.UNDISPATCHED) { cache.load(true) { error("duplicate GET") } }
        poll.cancelAndJoin()
        answer.complete("first")
        assertEquals(MessageResult.Success("first"), sheet.await())
        now = 59_999L
        assertEquals(MessageResult.Success("first"), cache.load(true) { error("too early") })
        now = 60_000L
        assertTrue(cache.load(true) { MessageResult.Error("offline") } is MessageResult.Error)
        assertEquals(MessageResult.Success("retried"), cache.load(true) { MessageResult.Success("retried") })
    }

    @Test
    fun invalidationDuringGetRejectsLateResultAndPreservesNewSnapshot() = runTest {
        val cache = UnreadPageCache<String>(Any(), backgroundScope) { 0L }
        val answer = CompletableDeferred<String>()
        val old = async(start = CoroutineStart.UNDISPATCHED) {
            cache.load(true) { MessageResult.Success(answer.await()) }
        }
        cache.invalidate()
        assertEquals(MessageResult.Success("new"), cache.load(true) { MessageResult.Success("new") })
        answer.complete("stale")
        assertTrue(old.await() is MessageResult.Error)
        assertEquals(MessageResult.Success("new"), cache.load(true) { error("lost the latest page") })
    }
}
