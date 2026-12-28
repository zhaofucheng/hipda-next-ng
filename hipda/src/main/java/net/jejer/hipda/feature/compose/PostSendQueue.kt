package net.jejer.hipda.feature.compose

import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import net.jejer.hipda.R
import net.jejer.hipda.data.auth.AuthRepository
import net.jejer.hipda.data.auth.AuthRequiredReason
import net.jejer.hipda.data.local.DraftEntity
import net.jejer.hipda.data.local.DraftKey
import net.jejer.hipda.data.post.PostRepository
import net.jejer.hipda.data.post.PostSendSession
import net.jejer.hipda.data.post.PostSubmitRequest
import net.jejer.hipda.data.post.PostSubmitResult
import net.jejer.hipda.data.threaddetail.ThreadDetailRepository
import net.jejer.hipda.di.ApplicationScope
import net.jejer.hipda.feature.common.UiError
import net.jejer.hipda.feature.common.UiErrorAction
import net.jejer.hipda.parser.post.PrePostInfo

/** The request carries no draft key. Only the version saved before this attempt may be removed. */
internal data class PendingPost(
    val request: PostSubmitRequest,
    val key: DraftKey,
    val draft: DraftEntity,
    val editor: FullEditorRequest,
) {
    init { require(request.draftKey == null && key.value == draft.key) }
}

internal data class PostAttempt(
    val id: Long,
    val session: PostSendSession,
    val post: PendingPost,
    val result: PostSubmitResult? = null,
) {
    val uid get() = session.uid
    val failed get() = result != null && result !is PostSubmitResult.Success
}

/** Application-scoped, in-memory only. A process restart can restore drafts but never submits them. */
@Singleton
class PostSendQueue @Inject constructor(
    private val posts: PostRepository,
    private val auth: AuthRepository,
    @ApplicationScope private val scope: CoroutineScope,
    private val threads: ThreadDetailRepository? = null,
) {
    private val ids = AtomicLong()
    private val sending = Mutex()
    private val active = mutableSetOf<DraftKey>()
    private val _attempts = MutableStateFlow<List<PostAttempt>>(emptyList())
    internal val attempts = _attempts.asStateFlow()
    internal val account = auth.currentAccount

    init {
        // Account changes also matter while the feedback host is stopped or being recreated.
        scope.launch {
            account.collect {
                _attempts.update { list ->
                    list.filterNot { it.result is PostSubmitResult.Success && !isCurrent(it) }
                }
            }
        }
    }

    internal fun isCurrent(attempt: PostAttempt) = attempt.session.isCurrent(auth)

    /** Await only the local save. The application owns both the save and the network worker. */
    internal suspend fun enqueue(
        post: PendingPost,
        ownerUid: String?,
        previousSave: Job?,
        form: Deferred<PrePostInfo?>? = null,
    ): UiError? {
        val session = PostSendSession.capture(auth)?.takeIf { it.uid == ownerUid } ?: return mapPostSubmitFailureUiError(accountChanged())
        if (!reserve(post.key)) return UiError(R.string.post_send_pending)
        return scope.async {
            try {
                previousSave?.join()
                if (!session.isCurrent(auth)) {
                    release(post.key)
                    return@async mapPostSubmitFailureUiError(accountChanged())
                }
                val draft = posts.stageDraft(post.key, post.draft, session.uid)
                dispatch(post.copy(draft = draft), session, form)
                null
            } catch (e: Exception) {
                release(post.key)
                if (e is CancellationException) throw e
                UiError(R.string.post_send_draft_failed, action = UiErrorAction.Retry)
            }
        }.await()
    }

    /** A stale notification cannot overwrite a newer draft or send the old text on its behalf. */
    internal suspend fun retry(attempt: PostAttempt): Boolean {
        if (attempt.result == PostSubmitResult.Unconfirmed) return false
        val session = PostSendSession.capture(auth)?.takeIf { it.uid == attempt.uid } ?: return false
        val post = attempt.post
        if (!reserve(post.key)) return false
        var dispatched = false
        try {
            if (!canRecover(attempt) || !session.isCurrent(auth)) return false
            if (!consume(attempt)) return false
            dispatch(post.copy(request = post.request.withForm(null)), session)
            dispatched = true
            return true
        } finally {
            if (!dispatched) release(post.key)
        }
    }

    internal suspend fun canRecover(attempt: PostAttempt): Boolean {
        if (!attempt.failed) return false
        val draft = try {
            posts.observeDraft(attempt.post.key).first()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return false
        }
        return draft == attempt.post.draft && account.value?.uid == attempt.uid && attempt in attempts.value
    }

    internal fun isPending(key: DraftKey) = synchronized(active) { key in active }
    private fun reserve(key: DraftKey) = synchronized(active) { active.add(key) }
    private fun release(key: DraftKey) = synchronized(active) { active.remove(key) }

    internal fun consume(attempt: PostAttempt): Boolean {
        while (true) {
            val before = _attempts.value
            if (attempt !in before) return false
            if (_attempts.compareAndSet(before, before - attempt)) return true
        }
    }

    private fun dispatch(post: PendingPost, session: PostSendSession, form: Deferred<PrePostInfo?>? = null) {
        val attempt = PostAttempt(ids.incrementAndGet(), session, post)
        _attempts.update { previous ->
            previous.filterNot { it.uid == session.uid && it.post.key == post.key && it.failed } + attempt
        }
        scope.launch {
            val result = try {
                sending.withLock {
                    if (!session.isCurrent(auth)) return@withLock accountChanged()
                    withTimeoutOrNull(PostSendSession.TIMEOUT) {
                        val info = if (post.request.prePostInfo == null) form?.awaitOrNull() else null
                        val request = if (info == null) post.request else post.request.withForm(info)
                        posts.submitQueuedPost(request, session)
                    } ?: session.networkFailure("发送超时", SocketTimeoutException())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                session.networkFailure("发送失败", e)
            }
            // The reader may already be closed when the receipt arrives.
            if (result is PostSubmitResult.Success || result == PostSubmitResult.Unconfirmed) {
                val reply = post.editor as? FullEditorRequest.Reply
                if (reply != null) threads?.invalidatePrefetchCache(reply.handoff.tid)
            }
            if (result is PostSubmitResult.Success) {
                // A cleanup failure must never turn a confirmed send into a retryable failure.
                try {
                    posts.deleteDraftIfUnchanged(post.key, post.draft, session.uid)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // The acknowledged message is already on the server. Leave the local copy intact.
                }
            }
            release(post.key)
            _attempts.update { list ->
                // The account may have changed during the request or draft cleanup.
                if (result is PostSubmitResult.Success && !session.isCurrent(auth)) list - attempt
                else list.map { if (it.id == attempt.id) it.copy(result = result) else it }
            }
        }.invokeOnCompletion { cause ->
            if (cause != null) {
                release(post.key)
                consume(attempt)
            }
        }
    }

    private fun PostSendSession.networkFailure(message: String, cause: Exception) =
        if (writeStarted) PostSubmitResult.Unconfirmed else PostSubmitResult.NetworkError(message, cause)

    private fun accountChanged() = PostSubmitResult.AuthRequired(AuthRequiredReason.SESSION_STILL_UNAUTHENTICATED)

    // The editor can be destroyed after staging. Only losing its GET is recoverable.
    private suspend fun Deferred<PrePostInfo?>.awaitOrNull(): PrePostInfo? = try {
        await()
    } catch (e: CancellationException) {
        currentCoroutineContext().ensureActive()
        null
    }

    private fun PostSubmitRequest.withForm(info: PrePostInfo?) = when (this) {
        is PostSubmitRequest.NewThread -> copy(prePostInfo = info)
        is PostSubmitRequest.ReplyThread -> copy(prePostInfo = info)
        is PostSubmitRequest.ReplyPost -> copy(prePostInfo = info)
        is PostSubmitRequest.QuotePost -> copy(prePostInfo = info)
        else -> error("Only new threads and replies can be queued")
    }
}
