package net.jejer.hipda.feature.compose

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import net.jejer.hipda.R
import net.jejer.hipda.data.auth.AuthRepository
import net.jejer.hipda.data.local.DraftEntity
import net.jejer.hipda.data.local.DraftKey
import net.jejer.hipda.data.network.access.AccessPriority
import net.jejer.hipda.data.post.PostRepository
import net.jejer.hipda.data.post.PostSubmitRequest
import net.jejer.hipda.data.post.PrePostResult
import net.jejer.hipda.data.post.toPrePostRequest
import net.jejer.hipda.feature.common.UiError
import net.jejer.hipda.feature.common.UiErrorAction
import net.jejer.hipda.parser.post.PrePostInfo

/** 快速回复内联错误状态（有按钮仅写原因，冷却提示写原因与等待秒数）。 */
@Immutable
data class QuickReplyInlineError(
    val uiError: UiError? = null,
    val cooldownMessageSeconds: Int? = null,
)

@Immutable
data class QuickReplyUiState(
    val target: QuickReplyTarget = QuickReplyTarget(tid = ""),
    val text: String = "",
    val textSyncVersion: Long = 0L,
    val isLoggedIn: Boolean = false,
    val isSubmitting: Boolean = false,
    val cooldownSeconds: Int = 0,
    val hadPersistedDraft: Boolean = false,
    internal val restoredAttachments: List<String> = emptyList(),
    val inlineError: QuickReplyInlineError? = null,
    val draftVersion: DraftEntity? = null,
    val saveFailed: Boolean = false,
    val savingDraft: Boolean = false,
) {
    val restoredImageCount: Int get() = restoredAttachments.size
    val showDraftRestoredBanner: Boolean get() = hadPersistedDraft
    val canSend: Boolean
        get() = isLoggedIn && !isSubmitting && !savingDraft && cooldownSeconds <= 0 && (text.isNotBlank() || restoredAttachments.isNotEmpty())
}

@Immutable
sealed interface QuickReplyEvent {
    data object Queued : QuickReplyEvent

    @Immutable
    data class DraftSaved(val draftKey: DraftKey, val version: DraftEntity, val ownerUid: String?) : QuickReplyEvent
}

/** 毛玻璃快速回复面板 ViewModel（草稿 / `R-D6 S2` 清空旧草稿删除 / 30 秒冷却与提交流程）。 */
@HiltViewModel
class QuickReplyViewModel internal constructor(
    private val postRepository: PostRepository,
    private val authRepository: AuthRepository,
    internal val sendQueue: PostSendQueue,
    private val clockMs: () -> Long,
) : ViewModel() {

    @Inject
    constructor(postRepository: PostRepository, authRepository: AuthRepository, sendQueue: PostSendQueue) :
        this(postRepository, authRepository, sendQueue, System::currentTimeMillis)

    private val _uiState = MutableStateFlow(
        QuickReplyUiState(
            isLoggedIn = resolveComposeLoggedIn(authRepository.currentAccount.value, authRepository.authState.value),
            cooldownSeconds = postRepository.getRemainingCooldownSeconds().coerceAtLeast(0),
        ),
    )
    val uiState: StateFlow<QuickReplyUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<QuickReplyEvent>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val events: SharedFlow<QuickReplyEvent> = _events.asSharedFlow()

    private var textClearedByUser = false
    private var openJob: Job? = null
    private var form: Deferred<PrePostInfo?>? = null
    private var submitJob: Job? = null
    private var localCooldownJob: Job? = null
    private var draftMutationJob: Job? = null
    private var isSessionActive: Boolean = false
    private var sessionToken: Long = 0L
    private var ownerUid: String? = null
    private var openedTarget: QuickReplyTarget? = null

    init {
        viewModelScope.launch {
            combine(authRepository.currentAccount, authRepository.authState, ::resolveComposeLoggedIn)
                .collect { loggedIn ->
                    val uid = authRepository.currentAccount.value?.uid
                    if (loggedIn && ownerUid != uid && isSessionActive) {
                        val target = openedTarget
                        onDismissSession(emitSavedSnackbar = false)
                        if (target != null) open(target)
                    }
                    if (loggedIn && ownerUid == null) ownerUid = uid
                    _uiState.update { cur ->
                        val nextErr = if (loggedIn && cur.inlineError?.uiError?.action == UiErrorAction.Login) null else cur.inlineError
                        if (cur.isLoggedIn == loggedIn && cur.inlineError == nextErr) cur else cur.copy(isLoggedIn = loggedIn, inlineError = nextErr)
                    }
                }
        }
        viewModelScope.launch {
            postRepository.cooldownUntilMs.collectLatest { untilMs ->
                localCooldownJob?.cancel(); localCooldownJob = null
                if (untilMs <= 0L) updateCooldown(0) else runCooldownTickerLoop(untilMs, clockMs, postRepository::getRemainingCooldownSeconds, ::updateCooldown)
            }
        }
    }

    /** 打开或切换快速回复目标并从 `PostRepository` 恢复 `reply:<tid>` 草稿（如有）。 */
    fun open(target: QuickReplyTarget, resolveFloorInfo: ((pid: String) -> Pair<Int, String>?)? = null) {
        val cleanTid = target.tid.trim()
        val normalized = target.copy(
            tid = cleanTid,
            targetPid = target.targetPid?.trim()?.takeIf { it.isNotEmpty() },
            targetAuthor = target.targetAuthor?.trim()?.takeIf { it.isNotEmpty() },
            threadAuthor = target.threadAuthor?.trim()?.takeIf { it.isNotEmpty() },
        )
        val uid = authRepository.currentAccount.value?.uid
        if (isSessionActive && normalized == openedTarget && ownerUid == uid) return
        cancelForm()
        val tidChanged = _uiState.value.target.tid != cleanTid || ownerUid != uid
        ownerUid = uid
        openedTarget = normalized
        val myToken = ++sessionToken
        isSessionActive = true
        textClearedByUser = false
        openJob?.cancel()
        _uiState.update { cur ->
            val keepText = !tidChanged && cur.text.isNotEmpty()
            cur.copy(
                target = normalized, isSubmitting = false,
                text = if (keepText) cur.text else "",
                textSyncVersion = if (keepText) cur.textSyncVersion else cur.textSyncVersion + 1L,
                cooldownSeconds = maxOf(cur.cooldownSeconds, postRepository.getRemainingCooldownSeconds().coerceAtLeast(0)),
                hadPersistedDraft = keepText && cur.hadPersistedDraft,
                draftVersion = cur.draftVersion.takeIf { keepText }, saveFailed = false, savingDraft = false,
                restoredAttachments = if (keepText) cur.restoredAttachments else emptyList(),
                inlineError = null,
            )
        }
        if (uid == null || _uiState.value.text.isNotEmpty()) return
        val draftKey = safeReplyDraftKey(cleanTid) ?: return
        openJob = viewModelScope.launch {
            draftMutationJob?.join()
            val draft = runCatching { if (sendQueue.isPending(draftKey)) null else postRepository.observeDraft(draftKey).first() }
                .onFailure { if (it is CancellationException) throw it }
                .getOrNull()
            if (myToken != sessionToken || !isSessionActive || authRepository.currentAccount.value?.uid != uid) return@launch
            if (draft != null && (draft.content.isNotBlank() || draft.attachments.isNotEmpty())) {
                // 迟到的草稿不得给用户刚输入的新正文附加旧图片或引用。
                if (_uiState.value.text.isNotEmpty() || textClearedByUser) return@launch
                _uiState.update { cur ->
                    val restoredTarget = if (cur.target.mode == QuickReplyMode.ReplyThread && !draft.quotePid.isNullOrBlank()) {
                        val floorInfo = resolveFloorInfo?.invoke(draft.quotePid)
                        cur.target.copy(
                            mode = QuickReplyMode.QuotePost,
                            targetPid = draft.quotePid,
                            targetFloor = floorInfo?.first ?: cur.target.targetFloor,
                            targetAuthor = floorInfo?.second ?: cur.target.targetAuthor,
                            quoteRestoredFromDraft = true,
                        )
                    } else cur.target
                    cur.copy(
                        target = restoredTarget,
                        text = draft.content,
                        textSyncVersion = cur.textSyncVersion + 1L,
                        hadPersistedDraft = true, draftVersion = draft,
                        restoredAttachments = draft.attachments,
                    )
                }
            }
        }
    }

    fun onTextChanged(newText: String) {
        val state = _uiState.value
        if (isSessionActive && state.isLoggedIn && !state.isSubmitting && form == null && newText.isNotBlank()) {
            // Start once on actual input, after draft restoration has selected the reply/quote target.
            val request = buildSubmitRequest(state.target, newText, null).toPrePostRequest()
            form = viewModelScope.async {
                val result = postRepository.fetchPrePost(request, AccessPriority.BackgroundSilent)
                (result as? PrePostResult.Success)?.info
            }
        }
        _uiState.update { cur ->
            if (cur.text == newText) cur
            else {
                if (cur.text.isNotBlank() && newText.isEmpty()) textClearedByUser = true
                else if (newText.isNotBlank()) textClearedByUser = false
                cur.copy(
                    text = newText,
                    inlineError = if (cur.inlineError?.uiError?.action == UiErrorAction.Retry) null else cur.inlineError,
                )
            }
        }
    }

    /** 点击「已恢复上次草稿」横条右侧 `清空`：清空正文、还原打开时的原始目标并显式删除旧草稿（闭合 `R-D6 S2`）。 */
    fun clearRestoredDraft() {
        cancelForm()
        openJob?.cancel()
        val draftKey = safeReplyDraftKey(_uiState.value.target.tid)
        val owner = ownerUid
        val version = _uiState.value.draftVersion
        resetInputState(restoreOpenedTarget = true)
        if (draftKey != null && version != null) enqueueDraftMutation {
            postRepository.deleteDraftIfUnchanged(draftKey, version, owner)
        }
    }

    /** 旧提示只能放弃它对应的那一版草稿，不能清空后来打开的输入框。 */
    fun discardSavedDraft(event: QuickReplyEvent.DraftSaved) = enqueueDraftMutation {
        postRepository.deleteDraftIfUnchanged(event.draftKey, event.version, event.ownerUid)
    }

    /**
     * 退出面板统一草稿落盘/清理出口（下拉关闭 / 点暗罩 / 返回键 / 把手无障碍关闭共用）：
     * - 非空：静默 `saveDraft` 并触发 `已保存草稿` Snackbar；
     * - 内容为空但曾恢复旧草稿（`hadPersistedDraft == true`）：显式调用 `deleteDraft`（闭合 `R-D6 S2`），不弹提示；
     * - 内容为空且从未有草稿：不保存不提示。
     */
    fun onDismissSession(emitSavedSnackbar: Boolean = true, onSaved: () -> Unit = {}) {
        val snap = _uiState.value
        if (!isSessionActive || snap.savingDraft || snap.isSubmitting || submitJob?.isActive == true) return
        cancelForm()
        openJob?.cancel()
        val key = safeReplyDraftKey(snap.target.tid)
        val owner = ownerUid
        val token = sessionToken
        _uiState.update { it.copy(savingDraft = true, saveFailed = false) }
        enqueueDraftMutation {
            try {
                if (key != null) {
                    if (snap.text.isBlank() && snap.restoredAttachments.isEmpty()) {
                        snap.draftVersion?.let { postRepository.deleteDraftIfUnchanged(key, it, owner) }
                    } else {
                        val quotePid = snap.target.targetPid?.takeIf { snap.target.mode == QuickReplyMode.QuotePost }
                        val draft = DraftEntity(key.value, content = snap.text, quotePid = quotePid, attachments = snap.restoredAttachments, updatedAt = 0L)
                        val version = postRepository.stageDraft(key, draft, owner)
                        if (emitSavedSnackbar && owner == authRepository.currentAccount.value?.uid) {
                            _events.tryEmit(QuickReplyEvent.DraftSaved(key, version, owner))
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (sessionToken == token) _uiState.update { it.copy(savingDraft = false, saveFailed = true) }
                return@enqueueDraftMutation
            }
            if (sessionToken != token || !isSessionActive) return@enqueueDraftMutation
            if (_uiState.value.text != snap.text) {
                _uiState.update { it.copy(savingDraft = false) }
                return@enqueueDraftMutation
            }
            abandonSession()
            onSaved()
        }
    }

    fun continueWriting() = _uiState.update { it.copy(saveFailed = false) }

    fun abandonSession() {
        isSessionActive = false
        resetInputState()
    }

    /** 交接至 `E6` 完整编辑器：静默收尾当前会话，透传 `hadPersistedDraft` 与横条态，不重复保存草稿、不弹 `已保存草稿` 提示。 */
    fun onHandoffToFullEditor(
        text: String,
        selectionStart: Int,
        selectionEnd: Int,
        openImagePickerImmediately: Boolean,
    ): FullEditorHandoff {
        isSessionActive = false
        cancelForm()
        openJob?.cancel()
        val snap = _uiState.value
        resetInputState()
        return snap.handoff(text, selectionStart, selectionEnd, openImagePickerImmediately)
    }

    private fun QuickReplyUiState.handoff(
        text: String, selectionStart: Int, selectionEnd: Int, openImagePickerImmediately: Boolean,
    ): FullEditorHandoff {
        val isQuote = target.mode == QuickReplyMode.QuotePost
        val isReplyPost = target.mode == QuickReplyMode.ReplyPost
        val hasFloorCtx = isQuote || isReplyPost
        val effectiveAttachments = if (text.isEmpty() && textClearedByUser) emptyList() else restoredAttachments
        return FullEditorHandoff(
            targetExcerpt = target.targetExcerpt,
            tid = target.tid, fid = target.fid, text = text,
            selectionStart = selectionStart.coerceIn(0, text.length), selectionEnd = selectionEnd.coerceIn(0, text.length),
            quotePid = target.targetPid?.takeIf { isQuote }, quoteAuthor = target.targetAuthor?.takeIf { hasFloorCtx },
            quoteFloor = target.targetFloor?.takeIf { hasFloorCtx }, openImagePickerImmediately = openImagePickerImmediately,
            replyPid = target.targetPid?.takeIf { isReplyPost }, threadAuthor = target.threadAuthor,
            hadPersistedDraft = hadPersistedDraft, showDraftRestoredBanner = hadPersistedDraft && (text.isNotBlank() || effectiveAttachments.isNotEmpty()),
            uploadedImageIds = effectiveAttachments, restoredVersion = draftVersion,
            quoteRestoredFromDraft = isQuote && target.quoteRestoredFromDraft, ownerUid = ownerUid,
            isFeedback = target.isFeedback,
        )
    }

    /** 保存草稿后立即收起，发送结果由应用宿主处理。 */
    fun submit() {
        val snap = _uiState.value
        if (!isSessionActive || snap.isSubmitting || snap.savingDraft || submitJob?.isActive == true) return
        if (!snap.isLoggedIn) {
            _uiState.update { it.copy(inlineError = QuickReplyInlineError(UiError(R.string.thread_detail_login_to_operate, action = UiErrorAction.Login))) }
            return
        }
        val content = snap.text
        val attachmentsToSubmit = snap.restoredAttachments
        if (content.isBlank() && attachmentsToSubmit.isEmpty()) return
        val remainingCooldown = maxOf(snap.cooldownSeconds, postRepository.getRemainingCooldownSeconds().coerceAtLeast(0))
        if (remainingCooldown > 0) {
            applyCooldownFailure(remainingCooldown)
            return
        }
        val key = safeReplyDraftKey(snap.target.tid) ?: return
        val handoff = snap.handoff(content, content.length, content.length, false).copy(
            hadPersistedDraft = true, showDraftRestoredBanner = true, restoredVersion = null,
        )
        val post = PendingPost(
            request = buildSubmitRequest(snap.target, content, null, attachmentsToSubmit),
            key = key,
            draft = DraftEntity(key.value, content = content, quotePid = handoff.quotePid, attachments = attachmentsToSubmit, updatedAt = 0L),
            editor = FullEditorRequest.Reply(handoff),
        )
        val myToken = sessionToken
        val owner = ownerUid
        openJob?.cancel()
        _uiState.update { it.copy(isSubmitting = true, inlineError = null) }
        val prepared = form
        form = null
        submitJob = viewModelScope.launch {
            val error = sendQueue.enqueue(post, owner, draftMutationJob, prepared)
            if (error != null) prepared?.cancel()
            if (myToken != sessionToken) return@launch
            _uiState.update { it.copy(isSubmitting = false) }
            if (error != null) {
                _uiState.update { it.copy(inlineError = QuickReplyInlineError(error)) }
            } else if (_uiState.value.text == content) {
                isSessionActive = false
                resetInputState()
                _events.tryEmit(QuickReplyEvent.Queued)
            }
        }
    }

    override fun onCleared() {
        onDismissSession(emitSavedSnackbar = false)
    }

    private fun cancelForm() {
        form?.cancel()
        form = null
    }

    private fun resetInputState(restoreOpenedTarget: Boolean = false) {
        val restoredTarget = if (restoreOpenedTarget) openedTarget else null
        _uiState.update {
            it.copy(
                target = restoredTarget ?: it.target,
                text = "", textSyncVersion = it.textSyncVersion + 1L,
                hadPersistedDraft = false, restoredAttachments = emptyList(), inlineError = null,
                savingDraft = false, saveFailed = false, draftVersion = null,
            )
        }
    }

    private fun updateCooldown(seconds: Int) {
        _uiState.update { cur ->
            val nextErr = if (seconds <= 0 && cur.inlineError?.cooldownMessageSeconds != null) null else cur.inlineError
            if (cur.cooldownSeconds == seconds && cur.inlineError == nextErr) cur else cur.copy(cooldownSeconds = seconds, inlineError = nextErr)
        }
    }

    private fun applyCooldownFailure(seconds: Int) {
        val safeSec = seconds.coerceAtLeast(1)
        _uiState.update { it.copy(cooldownSeconds = maxOf(it.cooldownSeconds, safeSec), inlineError = QuickReplyInlineError(cooldownMessageSeconds = safeSec)) }
        if (postRepository.cooldownUntilMs.value <= clockMs()) {
            localCooldownJob?.cancel()
            val untilMs = clockMs() + safeSec * 1_000L
            localCooldownJob = viewModelScope.launch {
                runCooldownTickerLoop(untilMs, clockMs, { ((untilMs - clockMs()).takeIf { it > 0L }?.let { (it + 999L) / 1_000L } ?: 0L).toInt() }, ::updateCooldown)
            }
        }
    }

    private fun enqueueDraftMutation(action: suspend () -> Unit) {
        draftMutationJob = viewModelScope.enqueueSerialDraftMutation(draftMutationJob, action)
    }

    companion object {
        internal fun buildSubmitRequest(
            target: QuickReplyTarget,
            content: String,
            draftKey: DraftKey?,
            newAttachments: List<String> = emptyList(),
        ): PostSubmitRequest {
            val pid = target.targetPid?.trim()?.takeIf { it.isNotEmpty() }
            return when {
                target.mode == QuickReplyMode.QuotePost && pid != null ->
                    PostSubmitRequest.QuotePost(target.tid, pid, content, draftKey, newAttachments = newAttachments)
                target.mode == QuickReplyMode.ReplyPost && pid != null ->
                    PostSubmitRequest.ReplyPost(target.tid, pid, content, draftKey, newAttachments = newAttachments)
                else ->
                    PostSubmitRequest.ReplyThread(target.tid, content, quickReply = true, draftKey = draftKey, newAttachments = newAttachments)
            }
        }
    }
}
