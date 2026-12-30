package net.jejer.hipda.feature.compose

import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.*
import net.jejer.hipda.R
import net.jejer.hipda.data.auth.AuthRepository
import net.jejer.hipda.data.local.DraftEntity
import net.jejer.hipda.data.local.DraftKey
import net.jejer.hipda.data.post.*
import net.jejer.hipda.data.settings.SettingsRepository
import net.jejer.hipda.feature.common.UiError
import net.jejer.hipda.feature.common.UiErrorAction
import net.jejer.hipda.feature.common.UiErrorMapper
import net.jejer.hipda.parser.post.PrePostInfo
import net.jejer.hipda.parser.threaddetail.ThreadDetailPage
import net.jejer.hipda.ui.shell.ForumMetadata
import net.jejer.hipda.ui.shell.ForumMetadataRegistry

/** 完整编辑器模式（涵盖发新帖、回复/引用与 E6b 编辑已发表楼层）。 */
@Immutable
sealed interface FullEditorMode {
    @Immutable data class NewThread(val initialFid: Int? = null) : FullEditorMode
    @Immutable sealed interface Reply : FullEditorMode { val tid: String; val fid: Int; val threadAuthor: String? }
    @Immutable data class ReplyThread(override val tid: String, override val fid: Int = 0, override val threadAuthor: String? = null) : Reply
    @Immutable data class ReplyPost(override val tid: String, override val fid: Int = 0, val targetPid: String, val targetAuthor: String? = null, val targetFloor: Int? = null, override val threadAuthor: String? = null, val targetExcerpt: String? = null) : Reply
    @Immutable data class QuotePost(override val tid: String, override val fid: Int = 0, val targetPid: String, val targetAuthor: String? = null, val targetFloor: Int? = null, override val threadAuthor: String? = null, val quoteRestoredFromDraft: Boolean = false, val targetExcerpt: String? = null) : Reply
    @Immutable data class EditPost(val fid: Int, val tid: String, val pid: String, val page: Int = 1, val isFirstFloor: Boolean = false, val floorNumber: Int? = null, val author: String? = null) : FullEditorMode
}

/** 完整编辑器打开请求（由 `ForumPane` 发新帖、`QuickReplySheet` 交接、`ThreadDetailPane` 编辑楼层或单例 `FullEditorRequestBus` 发出）。 */
@Immutable
sealed interface FullEditorRequest {
    @Immutable data class NewThread(val initialFid: Int? = null) : FullEditorRequest
    @Immutable data class Reply(val handoff: FullEditorHandoff) : FullEditorRequest {
        val mode: FullEditorMode.Reply = with(handoff) {
            val id = tid.trim()
            val quote = quotePid?.trim()?.takeIf { it.isNotEmpty() }
            val reply = replyPid?.trim()?.takeIf { it.isNotEmpty() }
            when {
                quote != null -> FullEditorMode.QuotePost(id, fid, quote, quoteAuthor, quoteFloor, threadAuthor, quoteRestoredFromDraft, targetExcerpt)
                reply != null -> FullEditorMode.ReplyPost(id, fid, reply, quoteAuthor, quoteFloor, threadAuthor, targetExcerpt)
                else -> FullEditorMode.ReplyThread(id, fid, threadAuthor)
            }
        }
    }
    @Immutable data class EditPost(val fid: Int, val tid: String, val pid: String, val page: Int = 1, val isFirstFloor: Boolean = false, val floorNumber: Int? = null, val author: String? = null, val imageSources: Map<String, String> = emptyMap()) : FullEditorRequest

    companion object {
        fun fromHandoff(handoff: FullEditorHandoff): FullEditorRequest =
            handoff.editPid?.trim()?.takeIf { it.isNotEmpty() }?.let { pid ->
                EditPost(handoff.fid, handoff.tid.trim(), pid, handoff.editPage.coerceAtLeast(1), handoff.isFirstFloor, handoff.quoteFloor, handoff.quoteAuthor, handoff.editImageSources)
            } ?: Reply(handoff)
    }
}

/** 编辑楼层线上原文基准快照（用于判定 `还原原文` 显隐、计算 `deletedAttachments` 与退出草稿差异比较）。 */
@Immutable data class EditOriginalSnapshot(val subject: String, val typeId: String, val serializedBody: String, val imageIds: List<String>)

/** 点击 `还原原文` 后触发可撤销 Snackbar 的独立令牌事件。 */
@Immutable data class RestoreOriginalSnackbarEvent(val id: Long, val tokenId: Long)

private data class RestoreOriginalUndoToken(val id: Long, val sessionId: Long, val subject: String, val selectedTypeId: String, val body: EditorBodyDocument, val uploads: List<UploadAttachmentItem>, val showDraftRestoredBanner: Boolean, val deletedIds: Set<String>)

@Immutable
sealed interface UploadAttachmentStatus {
    data object Compressing : UploadAttachmentStatus
    @Immutable data class Uploading(val fraction: Float) : UploadAttachmentStatus
    @Immutable data class Uploaded(val imageId: String) : UploadAttachmentStatus
    @Immutable data class Failed(val reason: String? = null) : UploadAttachmentStatus
}

@Immutable
data class UploadAttachmentItem(val localId: String, val contentUri: Uri? = null, val status: UploadAttachmentStatus = UploadAttachmentStatus.Compressing) {
    val imageIdOrNull: String? get() = (status as? UploadAttachmentStatus.Uploaded)?.imageId
    val isInProgress: Boolean get() = status is UploadAttachmentStatus.Compressing || status is UploadAttachmentStatus.Uploading
    val isFailed: Boolean get() = status is UploadAttachmentStatus.Failed
}

enum class FullEditorValidationError(@param:StringRes val messageRes: Int) {
    SelectForum(R.string.compose_validation_select_forum),
    SelectCategory(R.string.compose_validation_select_category),
    EnterTitle(R.string.compose_validation_enter_title),
    TitleTooShort(R.string.compose_validation_title_min_length),
    ContentTooShort(R.string.compose_validation_content_min_length),
}

@Immutable
data class FullEditorInlineError(val uiError: UiError? = null, val cooldownMessageSeconds: Int? = null, val customMessage: String? = null)

enum class DraftPrompt { ChooseForum, SelectAndSave, SaveFailed, RestoreEdit, ReplaceEdit, SwitchForum }

@Immutable
data class FullEditorUiState(
    val draftPrompt: DraftPrompt? = null,
    val pendingDraft: DraftEntity? = null,
    val pendingFid: Int? = null,
    val draftVersion: DraftEntity? = null,
    val deletedIds: Set<String> = emptySet(),
    val savingDraft: Boolean = false,
    val isOpen: Boolean = false,
    val sessionId: Long = 0L,
    val mode: FullEditorMode = FullEditorMode.NewThread(null),
    val selectedFid: Int? = null,
    val availableForums: List<ForumMetadata> = ForumMetadataRegistry.BuiltInForums,
    val typeOptions: Map<String, String> = emptyMap(),
    val selectedTypeId: String = "0",
    val subject: String = "",
    val body: EditorBodyDocument = EditorBodyDocument.empty(),
    val bodySyncVersion: Long = 0L,
    val focusRequestVersion: Long = 0L,
    val uploads: List<UploadAttachmentItem> = emptyList(),
    val uploadBatchTotal: Int = 0,
    val uploadBatchCompleted: Int = 0,
    val prePostInfo: PrePostInfo? = null,
    val isLoggedIn: Boolean = false,
    val isSubmitting: Boolean = false,
    val cooldownSeconds: Int = 0,
    val hadPersistedDraft: Boolean = false,
    val showDraftRestoredBanner: Boolean = false,
    val validationError: FullEditorValidationError? = null,
    val inlineError: FullEditorInlineError? = null,
    val pendingImagePickerTrigger: Long = 0L,
    val editOriginal: EditOriginalSnapshot? = null,
    val isLoadingEditOriginal: Boolean = false,
    val editLoadError: FullEditorInlineError? = null,
    val restoreSnackbarEvent: RestoreOriginalSnackbarEvent? = null,
    val snackbarResetSeq: Long = 0L,
    val isFeedback: Boolean = false,
) {
    val isNewThread: Boolean get() = mode is FullEditorMode.NewThread
    val isEditPost: Boolean get() = mode is FullEditorMode.EditPost
    val hasSelectableCategories: Boolean get() = typeOptions.keys.any { it.isNotBlank() && it != "0" }
    val showsEditSubjectField: Boolean
        get() = (mode as? FullEditorMode.EditPost)?.isFirstFloor == true || !editOriginal?.subject.isNullOrEmpty() || hasSelectableCategories
    val uploadedImageIds: List<String> get() = uploads.mapNotNull { it.imageIdOrNull }
    val insertedImageIds: Set<String> get() = body.insertedImageIds()
    val hasActiveUploads: Boolean get() = uploads.any { it.isInProgress }
    val hasFailedUploads: Boolean get() = uploads.any { it.isFailed }
    val effectiveCooldownSeconds: Int get() = if (isEditPost) 0 else cooldownSeconds
    val canRestoreOriginal: Boolean get() = isEditPost && editOriginal != null && FullEditorViewModel.isDifferentFromEditOriginal(this)
    val newEditAttachmentIds: List<String>
        get() = if (!isEditPost) uploadedImageIds else editOriginal?.imageIds?.toSet().orEmpty().let { orig -> uploadedImageIds.filter { it !in orig } }
    val deletedEditAttachmentIds: List<String>
        get() = if (!isEditPost) emptyList() else editOriginal?.imageIds.orEmpty().filter { it in deletedIds && it !in uploadedImageIds }
    val canTapSend: Boolean get() = isLoggedIn && !isSubmitting && !savingDraft && effectiveCooldownSeconds <= 0 && (!isEditPost || (editOriginal != null && prePostInfo != null && !isLoadingEditOriginal))
    val hasSendableContent: Boolean get() = !body.isVisuallyEmpty() || uploads.any { it.imageIdOrNull != null } ||
        (isEditPost && !prePostInfo?.existingAttachments.isNullOrEmpty())
    val uploadSummaryProgress: Pair<Int, Int>?
        get() = if (!hasActiveUploads) null else maxOf(uploadBatchTotal, uploads.count { it.isInProgress }).takeIf { it > 0 }?.let { (uploadBatchCompleted + 1).coerceIn(1, it) to it }
}

@Immutable
sealed interface FullEditorEvent {
    @Immutable data class PostEdited(val tid: String, val pid: String, val page: Int, val isFirstFloor: Boolean, val redirectedPage: ThreadDetailPage?) : FullEditorEvent
    @Immutable data class DraftSaved(val draftKey: DraftKey, val version: DraftEntity, val ownerUid: String?) : FullEditorEvent {
        val isReply: Boolean get() = draftKey.kind != DraftKey.Kind.NEW
    }
    data object Closed : FullEditorEvent
}

/** 完整编辑器 ViewModel（发新帖 R-D1、回复/引用零丢失交接、多图并发上传与取消、草稿自动保存与 R-D6 S2、冷却与提交）。 */
@HiltViewModel
class FullEditorViewModel internal constructor(
    private val postRepository: PostRepository,
    private val imageUploadRepository: ImageUploadRepository,
    private val authRepository: AuthRepository,
    private val settingsRepository: SettingsRepository,
    internal val sendQueue: PostSendQueue,
    private val clockMs: () -> Long,
) : ViewModel() {

    @Inject
    constructor(postRepository: PostRepository, imageUploadRepository: ImageUploadRepository, authRepository: AuthRepository, settingsRepository: SettingsRepository, sendQueue: PostSendQueue) :
        this(postRepository, imageUploadRepository, authRepository, settingsRepository, sendQueue, System::currentTimeMillis)

    private val _uiState = MutableStateFlow(
        FullEditorUiState(
            isLoggedIn = resolveComposeLoggedIn(authRepository.currentAccount.value, authRepository.authState.value),
            cooldownSeconds = postRepository.getRemainingCooldownSeconds().coerceAtLeast(0),
        ),
    )
    val uiState: StateFlow<FullEditorUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<FullEditorEvent>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val events: SharedFlow<FullEditorEvent> = _events.asSharedFlow()

    private val uploadIdSeq = AtomicLong(0L)
    private val uploadJobs = LinkedHashMap<String, Job>()
    private var openDraftJob: Job? = null
    private var prePostJob: Deferred<PrePostInfo?>? = null
    private var submitJob: Job? = null
    private var localCooldownJob: Job? = null
    private var draftMutationJob: Job? = null
    private var sessionToken: Long = 0L
    private var floorImageSources: Map<String, String> = emptyMap()
    private var ownerUid: String? = null
    private var restoreUndoTokenSeq: Long = 0L
    private var restoreSnackbarSeq: Long = 0L
    private var snackbarResetSeq: Long = 0L
    private var activeRestoreUndoToken: RestoreOriginalUndoToken? = null

    init {
        viewModelScope.launch {
            var wasLoggedIn = _uiState.value.isLoggedIn
            combine(authRepository.currentAccount, authRepository.authState, ::resolveComposeLoggedIn).collect { loggedIn ->
                val uid = authRepository.currentAccount.value?.uid
                if (ownerUid != null && ownerUid != uid && _uiState.value.isOpen) {
                    cancelSessionJobs()
                    _uiState.update { it.copy(prePostInfo = null, isSubmitting = false) }
                    requestClose(emitSavedSnackbar = false)
                }
                if (loggedIn && ownerUid == null) ownerUid = uid
                val becameLoggedIn = !wasLoggedIn && loggedIn
                wasLoggedIn = loggedIn
                _uiState.update { cur ->
                    val nextErr = if (loggedIn && cur.inlineError?.uiError?.action == UiErrorAction.Login) null else cur.inlineError
                    val nextEditErr = if (loggedIn && cur.editLoadError?.uiError?.action == UiErrorAction.Login) null else cur.editLoadError
                    val bumpFocus = becameLoggedIn && cur.isOpen && !cur.isEditPost
                    if (cur.isLoggedIn == loggedIn && cur.inlineError == nextErr && cur.editLoadError == nextEditErr && !bumpFocus) cur
                    else cur.copy(
                        isLoggedIn = loggedIn,
                        inlineError = nextErr,
                        editLoadError = nextEditErr,
                        focusRequestVersion = if (bumpFocus) cur.focusRequestVersion + 1L else cur.focusRequestVersion,
                    )
                }
                val snap = _uiState.value
                if (becameLoggedIn && snap.isOpen && snap.prePostInfo == null && prePostJob?.isActive != true) {
                    if (snap.isEditPost) loadEditPostSession(sessionToken, preserveRestoredInput = snap.editOriginal != null)
                    else prefetchPrePostIfEligible(sessionToken)
                }
            }
        }
        viewModelScope.launch {
            combine(settingsRepository.settings, authRepository.currentAccount) { settings, account ->
                ForumMetadataRegistry.followed(settings, account?.uid)
            }.distinctUntilChanged().collect { followed ->
                val ordered = ForumMetadataRegistry.orderedChoices(followed)
                _uiState.update { if (it.availableForums == ordered) it else it.copy(availableForums = ordered) }
            }
        }
        viewModelScope.launch {
            postRepository.cooldownUntilMs.collectLatest { untilMs ->
                localCooldownJob?.cancel(); localCooldownJob = null
                if (untilMs <= 0L) updateCooldown(0) else runCooldownTickerLoop(untilMs, clockMs, postRepository::getRemainingCooldownSeconds, ::updateCooldown)
            }
        }
    }

    /** 打开完整编辑器：同草稿键幂等保活并聚焦；不同草稿键先按退出规则保存/清理前序草稿再切换会话。 */
    fun open(request: FullEditorRequest) {
        val cur = _uiState.value
        if (cur.isOpen) {
            if (isSameSessionTarget(cur, request)) {
                val pick = (request as? FullEditorRequest.Reply)?.handoff?.openImagePickerImmediately == true
                _uiState.update {
                    it.copy(
                        focusRequestVersion = if (it.isLoggedIn) it.focusRequestVersion + 1L else it.focusRequestVersion,
                        pendingImagePickerTrigger = if (pick) it.pendingImagePickerTrigger + 1L else it.pendingImagePickerTrigger,
                    )
                }
                return
            }
            closeAfterSave(cur, emitSavedSnackbar = true) { open(request) }
            return
        }
        cancelSessionJobs()
        val token = ++sessionToken
        ownerUid = (request as? FullEditorRequest.Reply)?.handoff?.ownerUid ?: authRepository.currentAccount.value?.uid
        activeRestoreUndoToken = null
        when (request) {
            is FullEditorRequest.NewThread -> {
                val fid = request.initialFid?.takeIf { it > 0 }
                resetSession(isOpen = true, sessionId = token, mode = FullEditorMode.NewThread(fid), selectedFid = fid)
                if (fid != null) { loadNewThreadDraft(fid, token); prefetchPrePostIfEligible(token) }
            }
            is FullEditorRequest.Reply -> {
                val h = request.handoff
                val mode = request.mode
                val tid = mode.tid
                val doc = EditorBodyDocument.parse(h.text, h.selectionStart, h.selectionEnd)
                resetSession(
                    isOpen = true, sessionId = token, mode = mode, selectedFid = h.fid.takeIf { it > 0 },
                    body = doc, uploads = toUploadedItems((h.uploadedImageIds + doc.insertedImageIds()).distinct()),
                    hadPersistedDraft = h.hadPersistedDraft, showDraftBanner = h.showDraftRestoredBanner,
                    bumpPickerTrigger = h.openImagePickerImmediately, isFeedback = h.isFeedback,
                )
                // 交接包含本次输入的附件。只补查尚未恢复的同文草稿，不能将另一版图片追加到新正文。
                if (h.restoredVersion != null) {
                    _uiState.update { it.copy(draftVersion = h.restoredVersion) }
                } else if (h.hadPersistedDraft || h.text.isNotBlank()) {
                    launchDraftRead(safeReplyDraftKey(tid), token) { draft ->
                        if (draft.content == h.text && draft.attachments == h.uploadedImageIds) {
                            _uiState.update { it.copy(hadPersistedDraft = true, draftVersion = draft) }
                        }
                    }
                }
                prefetchPrePostIfEligible(token)
            }
            is FullEditorRequest.EditPost -> {
                floorImageSources = request.imageSources
                val mode = FullEditorMode.EditPost(request.fid.coerceAtLeast(0), request.tid.trim(), request.pid.trim(), request.page.coerceAtLeast(1), request.isFirstFloor, request.floorNumber, request.author)
                resetSession(isOpen = true, sessionId = token, mode = mode, selectedFid = mode.fid.takeIf { it > 0 }, isLoadingEditOriginal = true)
                loadEditPostSession(token, preserveRestoredInput = false)
            }
        }
    }

    /** 进程回收重建后无损恢复打开态与输入内容（仅当 ViewModel 为全新未打开实例时生效）。 */
    fun restoreSavedStateIfFresh(saved: FullEditorSavedState?) {
        if (saved == null || !saved.isOpen || _uiState.value.isOpen) return
        if (saved.ownerUid != null && saved.ownerUid != authRepository.currentAccount.value?.uid) return
        val token = ++sessionToken
        ownerUid = saved.ownerUid ?: authRepository.currentAccount.value?.uid
        val doc = EditorBodyDocument.parse(saved.serializedBody, preserveSource = saved.mode is FullEditorMode.EditPost).selectTextBlockByOrdinal(saved.activeTextBlockOrdinal, saved.selectionStart, saved.selectionEnd)
        val restoredOrig = saved.editOriginalSubject?.takeIf { saved.mode is FullEditorMode.EditPost }?.let {
            EditOriginalSnapshot(it, saved.editOriginalTypeId.ifBlank { "0" }, saved.editOriginalSerializedBody, saved.editOriginalImageIds)
        }
        resetSession(
            isOpen = true, sessionId = token, mode = saved.mode, selectedFid = saved.selectedFid?.takeIf { it > 0 },
            selectedTypeId = saved.selectedTypeId.ifBlank { "0" }, subject = saved.subject, body = doc,
            uploads = toUploadedItems((saved.uploadedImageIds + doc.insertedImageIds()).distinct()),
            hadPersistedDraft = saved.hadPersistedDraft, showDraftBanner = saved.showDraftRestoredBanner,
            editOriginal = restoredOrig, isLoadingEditOriginal = saved.mode is FullEditorMode.EditPost && restoredOrig == null,
            requestFocus = false, isFeedback = saved.isFeedback,
        )
        if (saved.ownerUid != null && restoredOrig != null) {
            _uiState.update { it.copy(deletedIds = saved.deletedIds.intersect(restoredOrig.imageIds.toSet())) }
        }
        if (saved.hadPersistedDraft) launchDraftRead(currentDraftKey(), token) { draft ->
            if (saved.draftUpdatedAt == draft.updatedAt) _uiState.update { it.copy(draftVersion = draft) }
        }
        if (saved.mode is FullEditorMode.EditPost) loadEditPostSession(token, preserveRestoredInput = restoredOrig != null) else prefetchPrePostIfEligible(token)
    }

    fun exportSavedState(): FullEditorSavedState = _uiState.value.let { s ->
        FullEditorSavedState(s.isOpen, s.mode, s.selectedFid, s.selectedTypeId, s.subject, s.body.serialize(), s.body.activeSelectionStart, s.body.activeSelectionEnd, s.uploadedImageIds, s.hadPersistedDraft, s.showDraftRestoredBanner, s.body.activeTextBlockOrdinal(), s.editOriginal?.subject, s.editOriginal?.typeId ?: "0", s.editOriginal?.serializedBody.orEmpty(), s.editOriginal?.imageIds.orEmpty(), ownerUid, s.isFeedback, s.deletedIds.toList(), s.draftVersion?.updatedAt)
    }

    fun retryEditLoad() {
        val snap = _uiState.value
        if (snap.isOpen && snap.isEditPost && snap.prePostInfo == null && prePostJob?.isActive != true) loadEditPostSession(sessionToken, preserveRestoredInput = snap.editOriginal != null)
    }

    private fun FullEditorUiState.withOriginal(original: EditOriginalSnapshot) = copy(
        deletedIds = emptySet(), subject = original.subject, selectedTypeId = original.typeId,
        body = EditorBodyDocument.parse(original.serializedBody, preserveSource = true),
        bodySyncVersion = bodySyncVersion + 1, uploads = toUploadedItems(original.imageIds),
        uploadBatchTotal = 0, uploadBatchCompleted = 0, showDraftRestoredBanner = false,
        validationError = null, inlineError = null,
    )

    /** 顶栏「还原原文」同时恢复原图与删除状态，生成独立撤销令牌。 */
    fun restoreOriginal() {
        val cur = _uiState.value
        val orig = cur.editOriginal ?: return
        if (!cur.isOpen || !cur.isEditPost || cur.isSubmitting || !cur.canRestoreOriginal) return
        cancelUploadJobs()
        val tokenId = ++restoreUndoTokenSeq
        activeRestoreUndoToken = RestoreOriginalUndoToken(tokenId, cur.sessionId, cur.subject, cur.selectedTypeId, cur.body, cur.uploads.filter { it.imageIdOrNull != null }, cur.showDraftRestoredBanner, cur.deletedIds)
        val nextReset = ++snackbarResetSeq; val nextEventId = ++restoreSnackbarSeq
        _uiState.update { state ->
            state.withOriginal(orig).copy(
                restoreSnackbarEvent = RestoreOriginalSnackbarEvent(nextEventId, tokenId), snackbarResetSeq = nextReset,
            )
        }
    }

    /** 撤销本次「还原原文」：严格按独立令牌恢复点击前的标题、分类、正文与图片集合；过期/失效令牌静默忽略。 */
    fun undoRestoreOriginal(tokenId: Long) {
        val cur = _uiState.value
        val token = activeRestoreUndoToken?.takeIf { it.id == tokenId && it.sessionId == cur.sessionId } ?: return
        if (!cur.isOpen || cur.isSubmitting || cur.canRestoreOriginal) return
        activeRestoreUndoToken = null
        _uiState.update { it.copy(deletedIds = token.deletedIds, subject = token.subject, selectedTypeId = token.selectedTypeId, body = token.body, bodySyncVersion = it.bodySyncVersion + 1L, uploads = token.uploads, showDraftRestoredBanner = token.showDraftRestoredBanner, validationError = null, inlineError = null, restoreSnackbarEvent = null) }
    }

    fun consumeRestoreSnackbarEvent(eventId: Long) = _uiState.update { cur -> if (cur.restoreSnackbarEvent?.id == eventId) cur.copy(restoreSnackbarEvent = null) else cur }

    fun consumeImagePickerTrigger(triggerId: Long) = _uiState.update { if (it.pendingImagePickerTrigger == triggerId) it.copy(pendingImagePickerTrigger = 0L) else it }

    /** 发新帖选择版块（R-D1：仅正整数 `fid > 0` 建 `DraftKey.newThread(fid)` 读草稿并预取分类与上传参数）。 */
    fun selectForum(fid: Int) {
        val snap = _uiState.value
        if (fid <= 0 || !snap.isNewThread || snap.selectedFid == fid || snap.isSubmitting || snap.savingDraft) return
        if (snap.hasActiveUploads || snap.hasFailedUploads) {
            _uiState.update { it.copy(inlineError = FullEditorInlineError(UiError(if (snap.hasActiveUploads) R.string.compose_upload_in_progress_hint else R.string.compose_upload_has_failed_hint))) }
            return
        }
        val saveAndClose = snap.draftPrompt == DraftPrompt.SelectAndSave
        val owner = ownerUid
        val key = safeNewThreadDraftKey(fid) ?: return
        openDraftJob?.cancel()
        runDraftAction(snap) {
            persistDraft(snap, owner, false)
            val draft = postRepository.observeDraft(key).first()
            if (!sameInput(snap) || owner != authRepository.currentAccount.value?.uid) return@runDraftAction
            if (draft != null && (snap.selectedFid != null || snap.hasInput())) {
                _uiState.update { it.copy(draftPrompt = DraftPrompt.SwitchForum, pendingFid = fid, pendingDraft = draft) }
            } else {
                switchForum(fid, draft)
                if (saveAndClose) requestClose()
            }
        }
    }

    private fun switchForum(fid: Int, draft: DraftEntity?) {
        prePostJob?.cancel()
        _uiState.update { cur ->
            val next = cur.copy(selectedFid = fid, typeOptions = emptyMap(), selectedTypeId = "0",
                prePostInfo = null, hadPersistedDraft = false, draftVersion = null, showDraftRestoredBanner = false,
                validationError = null, inlineError = null, draftPrompt = null, pendingFid = null, pendingDraft = null, savingDraft = false)
            if (draft == null) next else next.restoreDraft(draft)
        }
        prefetchPrePostIfEligible(sessionToken)
    }

    fun cancelDraftPrompt() = _uiState.update {
        it.copy(draftPrompt = null, pendingFid = null, pendingDraft = if (it.isEditPost) it.pendingDraft else null)
    }

    fun confirmDraftPrompt() {
        val snap = _uiState.value
        when (snap.draftPrompt) {
            DraftPrompt.ChooseForum -> _uiState.update { it.copy(draftPrompt = DraftPrompt.SelectAndSave) }
            DraftPrompt.RestoreEdit -> snap.pendingDraft?.let { draft -> _uiState.update { it.restoreDraft(draft) } }
            DraftPrompt.SwitchForum -> switchForum(snap.pendingFid ?: return, snap.pendingDraft)
            DraftPrompt.ReplaceEdit -> {
                _uiState.update { it.copy(draftVersion = it.pendingDraft, pendingDraft = null, draftPrompt = null) }
                requestClose()
            }
            DraftPrompt.SaveFailed -> { cancelDraftPrompt(); requestClose() }
            else -> Unit
        }
    }

    private fun FullEditorUiState.restoreDraft(draft: DraftEntity): FullEditorUiState {
        val doc = EditorBodyDocument.parse(draft.content, preserveSource = isEditPost)
        val draftIds = (draft.attachments + doc.insertedImageIds()).distinct()
        val restored = editOriginal?.imageIds.orEmpty() - draftIds.toSet()
        val ids = draftIds + restored
        return copy(
            subject = draft.subject, body = doc, bodySyncVersion = bodySyncVersion + 1,
            selectedTypeId = draft.typeId.takeIf { it.isNotBlank() && (typeOptions.isEmpty() || it in typeOptions) } ?: selectedTypeId,
            focusRequestVersion = if (isLoggedIn && draft.subject.isNotBlank()) focusRequestVersion + 1 else focusRequestVersion,
            uploads = toUploadedItems(ids), hadPersistedDraft = true, showDraftRestoredBanner = true,
            draftVersion = draft, pendingDraft = null, draftPrompt = null, deletedIds = emptySet(),
            inlineError = if (restored.isNotEmpty()) FullEditorInlineError(UiError(R.string.compose_edit_review_images)) else null,
        )
    }

    private fun FullEditorUiState.invalidateUndo(): FullEditorUiState {
        if (activeRestoreUndoToken == null) return this
        activeRestoreUndoToken = null
        return copy(restoreSnackbarEvent = null, snackbarResetSeq = ++this@FullEditorViewModel.snackbarResetSeq)
    }

    fun selectCategory(typeId: String) = _uiState.update { cur -> if (cur.selectedTypeId == typeId) cur else cur.invalidateUndo().copy(selectedTypeId = typeId, validationError = cur.validationError.takeUnless { it == FullEditorValidationError.SelectCategory }) }

    fun onSubjectChanged(newSubject: String) = _uiState.update { cur ->
        if (cur.subject == newSubject) cur
        else cur.invalidateUndo().copy(subject = newSubject, validationError = cur.validationError.takeUnless { it == FullEditorValidationError.EnterTitle || it == FullEditorValidationError.TitleTooShort }, inlineError = clearRetryError(cur.inlineError))
    }

    fun onTextBlockChanged(blockId: String, newText: String, selectionStart: Int, selectionEnd: Int) = _uiState.update { cur ->
        val next = cur.body.updateTextBlock(blockId, newText, selectionStart, selectionEnd)
        if (next.unsafeEdit) return@update cur.rejectUnsafeEdit()
        if (next == cur.body) cur
        else (if (next.blocks != cur.body.blocks) cur.invalidateUndo() else cur).copy(body = next, bodySyncVersion = if (next.blocks.size != cur.body.blocks.size) cur.bodySyncVersion + 1L else cur.bodySyncVersion, validationError = cur.validationError.takeUnless { it == FullEditorValidationError.ContentTooShort }, inlineError = clearRetryError(cur.inlineError))
    }

    fun onTextBlockSelectionChanged(blockId: String, selectionStart: Int, selectionEnd: Int) = _uiState.update { cur ->
        val next = cur.body.updateSelection(blockId, selectionStart, selectionEnd)
        if (next == cur.body) cur else cur.copy(body = next)
    }

    internal fun applyTag(tag: String, parameter: String? = null, label: String? = null, removeOnly: Boolean = false) =
        updateBodyAndBump(true) { it.applyTag(tag, parameter, label, removeOnly) }

    internal fun applyPaste(change: PasteChange) = updateBodyAndBump(true, change::apply)

    internal fun onFormat(format: BBCode) = updateBodyAndBump(true) { it.wrapSelection(format) }
    fun onInsertEmoji(code: String) = updateBodyAndBump(true) { it.insertTextAtCursor(code) }
    fun onBackspace() = updateBodyAndBump(false) { it.backspaceAtCursor() }
    fun onRemoveInlineImageBlock(blockId: String) = updateBodyAndBump(false) { it.removeImageBlock(blockId) }
    fun onInsertUploadedImage(localId: String) { _uiState.value.uploads.firstOrNull { it.localId == localId }?.imageIdOrNull?.let { id -> updateBodyAndBump(true) { it.insertImageAtCursor(id) } } }

    /** 系统多图选择返回：校验 `content://` 白名单后并发压缩上传（默认 `original = false`，闭合 R-D6 S1）。 */
    fun onPickImages(uris: List<Uri>) {
        if (uris.isEmpty() || !_uiState.value.isOpen) return
        val (valid, invalid) = uris.partition(::isAllowedUploadContentUri)
        if (invalid.isNotEmpty()) _uiState.update { it.copy(inlineError = FullEditorInlineError(UiError(R.string.compose_upload_invalid_uri))) }
        if (valid.isEmpty()) return
        val snap = _uiState.value
        if (!snap.isLoggedIn) { showLoginError(); return }
        if (snap.isNewThread && (snap.selectedFid ?: 0) <= 0) { _uiState.update { it.copy(validationError = FullEditorValidationError.SelectForum) }; return }
        val items = valid.map { UploadAttachmentItem(nextUploadLocalId(), contentUri = it) }
        enqueueUploadBatch(items, keepError = invalid.isNotEmpty()) { it + items }
    }

    fun retryUpload(localId: String) {
        val snap = _uiState.value
        val item = snap.uploads.firstOrNull { it.localId == localId }?.takeIf { it.isFailed && it.contentUri != null } ?: return
        if (!snap.isLoggedIn) { showLoginError(); return }
        if (snap.prePostInfo?.hash.isNullOrBlank() || snap.prePostInfo.uid != ownerUid) {
            if (prePostJob?.isActive != true) {
                val token = sessionToken
                prePostJob = viewModelScope.async { fetchPrePostAndApply(token, reportAuthError = true) }
            }
        }
        val reset = item.copy(status = UploadAttachmentStatus.Compressing)
        enqueueUploadBatch(listOf(reset), keepError = false) { list -> list.map { if (it.localId == localId) reset else it } }
    }

    fun removeUpload(localId: String) {
        uploadJobs.remove(localId)?.cancel()
        _uiState.update { cur ->
            val removed = cur.uploads.firstOrNull { it.localId == localId } ?: return@update cur
            val remaining = cur.uploads.filterNot { it.localId == localId }
            val nextBody = removed.imageIdOrNull?.let { cur.body.removeImagesByImageId(it) } ?: cur.body
            if (nextBody.unsafeEdit) return@update cur.rejectUnsafeEdit()
            val active = remaining.any { it.isInProgress }
            val deleted = removed.imageIdOrNull?.takeIf { it in cur.editOriginal?.imageIds.orEmpty() }
            cur.invalidateUndo().copy(
                deletedIds = if (deleted == null) cur.deletedIds else cur.deletedIds + deleted,
                uploads = remaining, body = nextBody, bodySyncVersion = if (nextBody != cur.body) cur.bodySyncVersion + 1L else cur.bodySyncVersion,
                uploadBatchTotal = if (active) maxOf(1, cur.uploadBatchTotal - if (removed.isInProgress) 1 else 0) else 0,
                uploadBatchCompleted = if (active) cur.uploadBatchCompleted else 0, inlineError = clearUploadHintError(cur.inlineError),
            )
        }
    }

    /** 清空草稿时，旧帖回到线上原文，普通回复回到空表单。 */
    fun clearRestoredDraft() {
        cancelUploadJobs()
        openDraftJob?.cancel(); openDraftJob = null
        activeRestoreUndoToken = null
        val key = currentDraftKey()
        val owner = ownerUid
        val version = _uiState.value.draftVersion
        val nextReset = ++snackbarResetSeq
        _uiState.update { cur ->
            cur.editOriginal?.let { original ->
                return@update cur.withOriginal(original).copy(
                    draftVersion = null, hadPersistedDraft = false, restoreSnackbarEvent = null, snackbarResetSeq = nextReset,
                )
            }
            val nextMode = (cur.mode as? FullEditorMode.QuotePost)
                ?.takeIf { it.quoteRestoredFromDraft }
                ?.let { FullEditorMode.ReplyThread(it.tid, it.fid, it.threadAuthor) }
                ?: cur.mode
            cur.copy(
                mode = nextMode, draftVersion = null, subject = "", selectedTypeId = "0", body = EditorBodyDocument.empty(), bodySyncVersion = cur.bodySyncVersion + 1L,
                uploads = emptyList(), uploadBatchTotal = 0, uploadBatchCompleted = 0,
                hadPersistedDraft = false, showDraftRestoredBanner = false, validationError = null, inlineError = null,
                restoreSnackbarEvent = null, snackbarResetSeq = nextReset,
            )
        }
        if (key != null && version != null) enqueueDraftMutation { postRepository.deleteDraftIfUnchanged(key, version, owner) }
    }

    fun discardSavedDraft(event: FullEditorEvent.DraftSaved) = enqueueDraftMutation {
        postRepository.deleteDraftIfUnchanged(event.draftKey, event.version, event.ownerUid)
    }

    /** 统一退出与草稿保存/清理出口（闭合 R-D6 S2 与 R-D1）。 */
    fun requestClose(emitSavedSnackbar: Boolean = true) {
        closeAfterSave(_uiState.value, emitSavedSnackbar)
    }

    private fun closeAfterSave(snap: FullEditorUiState, emitSavedSnackbar: Boolean, after: () -> Unit = {}) {
        if (!snap.isOpen || snap.savingDraft || snap.isSubmitting) return
        if (snap.isNewThread && snap.selectedFid == null && snap.hasInput()) {
            _uiState.update { it.copy(draftPrompt = DraftPrompt.ChooseForum) }
            return
        }
        val owner = ownerUid
        runDraftAction(snap) {
            if (!persistDraft(snap, owner, emitSavedSnackbar) || !sameInput(snap)) return@runDraftAction
            discardAndClose()
            after()
        }
    }

    fun discardAndClose() {
        cancelSessionJobs()
        activeRestoreUndoToken = null
        floorImageSources = emptyMap()
        resetSession(isOpen = false, resetSnackbar = true)
        _events.tryEmit(FullEditorEvent.Closed)
    }

    fun submit() {
        val snap = _uiState.value
        if (!snap.isOpen || snap.isSubmitting || submitJob?.isActive == true) return
        if (snap.savingDraft || ownerUid != authRepository.currentAccount.value?.uid || snap.draftPrompt != null) return
        if (snap.isEditPost && (snap.editOriginal == null || snap.isLoadingEditOriginal || snap.prePostInfo == null)) return
        if (!snap.isLoggedIn) { showLoginError(); return }
        if (snap.hasActiveUploads) { _uiState.update { it.copy(inlineError = FullEditorInlineError(UiError(R.string.compose_upload_in_progress_hint))) }; return }
        if (snap.hasFailedUploads) { _uiState.update { it.copy(inlineError = FullEditorInlineError(UiError(R.string.compose_upload_has_failed_hint))) }; return }
        validateForSubmit(snap)?.let { err -> _uiState.update { it.copy(validationError = err, inlineError = null) }; return }
        if (!snap.isEditPost) {
            val remCd = maxOf(snap.cooldownSeconds, postRepository.getRemainingCooldownSeconds().coerceAtLeast(0))
            if (remCd > 0) { applyCooldownFailure(remCd); return }
        }

        val serialized = snap.body.serialize()
        val uploadedIds = snap.uploadedImageIds
        val key = currentDraftKey(snap) ?: return
        val mode = snap.mode
        val request = buildSubmitRequest(snap, serialized, uploadedIds, null) ?: return
        if (mode !is FullEditorMode.EditPost) {
            enqueuePost(snap, request, key, serialized, uploadedIds)
            return
        }
        val owner = ownerUid
        val token = sessionToken
        _uiState.update { it.copy(isSubmitting = true, validationError = null, inlineError = null) }
        submitJob = viewModelScope.launch {
            val result = runCatching { postRepository.submitPost(request) }.onFailure { if (it is CancellationException) throw it }.getOrElse { PostSubmitResult.NetworkError(it.message.orEmpty(), it) }
            if (token != sessionToken) return@launch
            when (result) {
                is PostSubmitResult.Success -> {
                    snap.draftVersion?.let { version ->
                        enqueueDraftMutation { postRepository.deleteDraftIfUnchanged(key, version, owner) }
                    }
                    activeRestoreUndoToken = null
                    cancelSessionJobs()
                    resetSession(isOpen = false, cooldownSeconds = postRepository.getRemainingCooldownSeconds(), resetSnackbar = true)
                    _events.tryEmit(FullEditorEvent.PostEdited(mode.tid, mode.pid, mode.page, mode.isFirstFloor, result.redirectedPage))
                }
                is PostSubmitResult.CooldownActive -> { _uiState.update { it.copy(isSubmitting = false) }; applyCooldownFailure(result.remainingSeconds.coerceAtLeast(1)) }
                else -> _uiState.update { it.copy(isSubmitting = false, inlineError = mapSubmitFailure(result)) }
            }
        }
    }

    private fun enqueuePost(
        snap: FullEditorUiState, request: PostSubmitRequest, key: DraftKey, body: String, ids: List<String>,
    ) {
        val quote = snap.mode as? FullEditorMode.QuotePost
        val reply = snap.mode as? FullEditorMode.ReplyPost
        val editor = when (val mode = snap.mode) {
            is FullEditorMode.NewThread -> FullEditorRequest.NewThread(snap.selectedFid)
            is FullEditorMode.Reply -> FullEditorRequest.Reply(
                FullEditorHandoff(
                    mode.tid, mode.fid, body, body.length, body.length,
                    targetExcerpt = quote?.targetExcerpt ?: reply?.targetExcerpt,
                    quotePid = quote?.targetPid, replyPid = reply?.targetPid, threadAuthor = mode.threadAuthor,
                    quoteAuthor = quote?.targetAuthor ?: reply?.targetAuthor, quoteFloor = quote?.targetFloor ?: reply?.targetFloor,
                    hadPersistedDraft = true, showDraftRestoredBanner = true,
                    quoteRestoredFromDraft = quote?.quoteRestoredFromDraft == true, ownerUid = ownerUid,
                    isFeedback = snap.isFeedback, uploadedImageIds = ids,
                ),
            )
            is FullEditorMode.EditPost -> error("Editing an existing floor stays in the editor")
        }
        val draft = DraftEntity(key.value, snap.subject, if (snap.isNewThread) snap.selectedTypeId else "", body, quote?.targetPid, ids, 0L)
        val owner = ownerUid
        openDraftJob?.cancel()
        _uiState.update { it.copy(isSubmitting = true, validationError = null, inlineError = null) }
        submitJob = viewModelScope.launch {
            val error = sendQueue.enqueue(PendingPost(request, key, draft, editor), owner, draftMutationJob, prePostJob)
            if (snap.sessionId != sessionToken || !_uiState.value.isOpen) return@launch
            val current = _uiState.value
            if (error != null) {
                _uiState.update { it.copy(isSubmitting = false, inlineError = FullEditorInlineError(error)) }
            } else if (current.subject != snap.subject || current.body.blocks != snap.body.blocks || current.uploads != snap.uploads ||
                current.selectedFid != snap.selectedFid || current.selectedTypeId != snap.selectedTypeId
            ) {
                _uiState.update { it.copy(isSubmitting = false) }
            } else {
                prePostJob = null // The queue may still be waiting for this form.
                resetSession(isOpen = false, resetSnackbar = true)
                _events.tryEmit(FullEditorEvent.Closed)
            }
        }
    }

    override fun onCleared() {
        if (_uiState.value.isOpen) requestClose(emitSavedSnackbar = false)
    }

    private fun enqueueUploadBatch(items: List<UploadAttachmentItem>, keepError: Boolean, updateList: (List<UploadAttachmentItem>) -> List<UploadAttachmentItem>) {
        _uiState.update { cur ->
            val active = cur.hasActiveUploads
            cur.invalidateUndo().copy(
                uploads = updateList(cur.uploads),
                uploadBatchTotal = if (active) cur.uploadBatchTotal + items.size else items.size,
                uploadBatchCompleted = if (active) cur.uploadBatchCompleted else 0,
                inlineError = if (keepError) cur.inlineError else clearUploadHintError(cur.inlineError),
            )
        }
        items.forEach { startUploadJob(it, sessionToken) }
    }

    private fun FullEditorUiState.hasInput() = subject.isNotBlank() || !body.isVisuallyEmpty() || uploads.isNotEmpty()

    private fun sameInput(snap: FullEditorUiState): Boolean = _uiState.value.let {
        it.isOpen && it.sessionId == snap.sessionId && it.selectedFid == snap.selectedFid &&
            it.subject == snap.subject && it.body.blocks == snap.body.blocks && it.uploads == snap.uploads
    }

    private fun runDraftAction(snap: FullEditorUiState, action: suspend () -> Unit) {
        _uiState.update { it.copy(savingDraft = true, draftPrompt = null) }
        enqueueDraftMutation {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (snap.sessionId == sessionToken) _uiState.update { it.copy(draftPrompt = DraftPrompt.SaveFailed) }
            } finally {
                if (snap.sessionId == sessionToken) _uiState.update { it.copy(savingDraft = false) }
            }
        }
    }

    private suspend fun persistDraft(snap: FullEditorUiState, owner: String?, emitSavedSnackbar: Boolean): Boolean {
        val key = currentDraftKey(snap) ?: return true
        if (snap.isEditPost && snap.editOriginal == null) return true
        if (!snap.hasInput() || (snap.isEditPost && !isDifferentFromEditOriginal(snap))) {
            snap.draftVersion?.let { postRepository.deleteDraftIfUnchanged(key, it, owner) }
            return true
        }
        if (snap.isEditPost && owner != authRepository.currentAccount.value?.uid && snap.pendingDraft != null) return true
        if (snap.isEditPost && owner == authRepository.currentAccount.value?.uid) {
            val existing = postRepository.observeDraft(key).first()
            if (existing != null && existing != snap.draftVersion) {
                _uiState.update { it.copy(pendingDraft = existing, draftPrompt = DraftPrompt.ReplaceEdit) }
                return false
            }
        }
        check(!snap.hasActiveUploads && !snap.hasFailedUploads)
        val quotePid = (snap.mode as? FullEditorMode.QuotePost)?.targetPid
        val typeId = if (snap.isNewThread || (snap.isEditPost && snap.hasSelectableCategories)) snap.selectedTypeId else ""
        val draft = DraftEntity(key.value, snap.subject, typeId, snap.body.serialize(), quotePid, snap.uploadedImageIds, 0L)
        val version = postRepository.stageDraft(key, draft, owner)
        if (emitSavedSnackbar && owner == authRepository.currentAccount.value?.uid) {
            _events.tryEmit(FullEditorEvent.DraftSaved(key, version, owner))
        }
        return true
    }

    private fun startUploadJob(item: UploadAttachmentItem, token: Long) {
        val uri = item.contentUri ?: return
        uploadJobs.remove(item.localId)?.cancel()
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val current = coroutineContext.job
            fun isCurrent() = token == sessionToken && uploadJobs[item.localId] === current && current.isActive
            try {
                val prePost = awaitOrFetchPrePost(token)
                if (!isCurrent()) return@launch
                val uid = prePost?.uid?.takeIf { it.isNotBlank() }
                val hash = prePost?.hash?.takeIf { it.isNotBlank() }
                if (prePost == null || uid == null || hash == null || uid != ownerUid || uid != authRepository.currentAccount.value?.uid) {
                    markUploadTerminal(item.localId, UploadAttachmentStatus.Failed(), token)
                    _uiState.update { it.copy(inlineError = FullEditorInlineError(UiError(R.string.compose_upload_missing_credentials))) }
                    return@launch
                }
                imageUploadRepository.uploadImage(ImageUploadInput.ContentUri(uri), uid, hash, prePost.maxUploadFileSizeBytes).collect { p ->
                    if (!isCurrent()) return@collect
                    when (p) {
                        ImageUploadProgress.Compressing -> updateUploadStatus(item.localId, UploadAttachmentStatus.Compressing)
                        is ImageUploadProgress.Uploading -> updateUploadStatus(item.localId, UploadAttachmentStatus.Uploading(p.fraction))
                        is ImageUploadProgress.Succeeded -> markUploadTerminal(item.localId, UploadAttachmentStatus.Uploaded(p.imageId), token)
                        is ImageUploadProgress.Failed -> {
                            if (p.error is ImageUploadError.AuthRequired) _uiState.update { it.copy(inlineError = FullEditorInlineError(UiErrorMapper.mapAuthRequired(p.error.reason))) }
                            markUploadTerminal(item.localId, UploadAttachmentStatus.Failed(p.error.message), token)
                        }
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (isCurrent()) markUploadTerminal(item.localId, UploadAttachmentStatus.Failed(e.message), token) }
            finally { uploadJobs.remove(item.localId, current) }
        }
        uploadJobs[item.localId] = job
        job.start()
    }

    private suspend fun awaitOrFetchPrePost(token: Long): PrePostInfo? {
        prePostJob?.join()
        if (token != sessionToken) return null
        _uiState.value.prePostInfo?.let { return it }
        if (_uiState.value.isEditPost) return null
        return fetchPrePostAndApply(token, reportAuthError = true)
    }

    private fun prefetchPrePostIfEligible(token: Long) {
        val snap = _uiState.value
        if (!snap.isOpen || !snap.isLoggedIn || buildPrePostRequest(snap) == null) return
        prePostJob?.cancel()
        prePostJob = viewModelScope.async { fetchPrePostAndApply(token, reportAuthError = false) }
    }

    private suspend fun fetchPrePostAndApply(token: Long, reportAuthError: Boolean): PrePostInfo? {
        val req = buildPrePostRequest(_uiState.value) ?: return null
        val res = runCatching { postRepository.fetchPrePost(req) }.onFailure { if (it is CancellationException) throw it }.getOrNull()
        if (token != sessionToken || !_uiState.value.isOpen || req != buildPrePostRequest(_uiState.value) || ownerUid != authRepository.currentAccount.value?.uid) {
            // The send queue may still own this prefetch after the editor closes.
            return (res as? PrePostResult.Success)?.info
        }
        return when (res) {
            is PrePostResult.Success -> {
                val info = res.info
                _uiState.update { cur ->
                    if (cur.isEditPost && cur.prePostInfo != null) {
                        // Retrying an upload must not replace the edit baseline or its preview URLs.
                        return@update cur.copy(prePostInfo = cur.prePostInfo.copy(
                            uid = info.uid, hash = info.hash, maxUploadFileSizeBytes = info.maxUploadFileSizeBytes,
                        ))
                    }
                    val opts = if (cur.isNewThread) info.typeOptions else cur.typeOptions
                    val infoType = info.typeId
                    val nextType = when {
                        !cur.isNewThread -> cur.selectedTypeId
                        cur.selectedTypeId.isNotBlank() && cur.selectedTypeId != "0" && cur.selectedTypeId in opts -> cur.selectedTypeId
                        !infoType.isNullOrBlank() && infoType in opts -> infoType
                        else -> "0"
                    }
                    cur.copy(prePostInfo = info, typeOptions = opts, selectedTypeId = nextType)
                }
                info
            }
            is PrePostResult.AuthRequired -> {
                _uiState.update { it.copy(inlineError = if (reportAuthError) FullEditorInlineError(UiErrorMapper.mapAuthRequired(res.reason)) else it.inlineError) }
                null
            }
            else -> null
        }
    }

    private fun launchDraftRead(key: DraftKey?, token: Long, onLoaded: (DraftEntity) -> Unit) {
        if (key == null) return
        openDraftJob?.cancel()
        openDraftJob = viewModelScope.launch {
            draftMutationJob?.join()
            if (sendQueue.isPending(key)) return@launch
            val draft = runCatching { postRepository.observeDraft(key).first() }.onFailure { if (it is CancellationException) throw it }.getOrNull()
            if (token != sessionToken || !_uiState.value.isOpen || ownerUid != authRepository.currentAccount.value?.uid || draft == null) return@launch
            onLoaded(draft)
        }
    }

    private fun loadNewThreadDraft(fid: Int, token: Long) = launchDraftRead(safeNewThreadDraftKey(fid), token) { draft ->
        _uiState.update { cur ->
            if (cur.selectedFid != fid || cur.hasInput() || cur.savingDraft || cur.selectedTypeId != "0") cur
            else cur.restoreDraft(draft)
        }
    }

    private fun loadEditPostSession(token: Long, preserveRestoredInput: Boolean) {
        val snap = _uiState.value
        val mode = snap.mode as? FullEditorMode.EditPost ?: return
        if (!snap.isLoggedIn) {
            if (!preserveRestoredInput) _uiState.update { it.copy(isLoadingEditOriginal = false, editLoadError = FullEditorInlineError(UiError(R.string.thread_detail_login_to_operate, action = UiErrorAction.Login))) }
            return
        }
        prePostJob?.cancel()
        _uiState.update { it.copy(isLoadingEditOriginal = true, prePostInfo = null, editLoadError = null) }
        prePostJob = viewModelScope.async {
            val res = runCatching { postRepository.fetchPrePost(PrePostRequest.EditPost(mode.fid, mode.tid, mode.pid, mode.page)) }
                .onFailure { if (it is CancellationException) throw it }.getOrElse { PrePostResult.NetworkError(it.message.orEmpty(), it) }
            if (token != sessionToken || !_uiState.value.isOpen) return@async null
            if (res !is PrePostResult.Success) {
                _uiState.update { cur -> cur.copy(isLoadingEditOriginal = false, editLoadError = mapPrePostFailure(res)) }
                return@async null
            }
            val origDoc = EditorBodyDocument.parse(res.info.text, preserveSource = true)
            val origImages = (res.info.existingImages + origDoc.insertedImageIds()).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            // 优先复用原楼的缩略图或已加载原图。表单补足未出现在正文的附件，地址不能决定附件的增删。
            val sources = (res.info.imageSources + floorImageSources).filterKeys { it in origImages }
            val info = res.info.copy(imageSources = sources)
            val origType = info.typeId?.takeIf { it.isNotBlank() && it in info.typeOptions } ?: "0"
            val original = EditOriginalSnapshot(info.subject.orEmpty(), origType, info.text, origImages)
            draftMutationJob?.join()
            val key = safeEditDraftKey(mode.pid)
            val draft = try {
                key?.let { postRepository.observeDraft(it).first() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update { it.copy(isLoadingEditOriginal = false, editLoadError = FullEditorInlineError(UiError(R.string.common_error_load_failed, action = UiErrorAction.Retry))) }
                return@async null
            }
            if (token != sessionToken || !_uiState.value.isOpen || ownerUid != authRepository.currentAccount.value?.uid) return@async null
            _uiState.update { cur ->
                val pending = draft?.takeIf {
                    it != cur.draftVersion && (it.subject != original.subject || it.content != info.text ||
                        it.attachments.toSet() != origImages.toSet() || it.typeId.ifBlank { origType } != origType)
                }
                val loaded = cur.copy(
                    prePostInfo = info, typeOptions = info.typeOptions, editOriginal = original,
                    pendingDraft = pending, isLoadingEditOriginal = false, editLoadError = null,
                )
                if (preserveRestoredInput) {
                    // Process restoration carries an owner-scoped snapshot. A persisted draft alone
                    // has no deletion history, so a missing image can never authorize attachdel[].
                    val changed = cur.editOriginal != original
                    val deleted = if (changed) emptySet() else cur.deletedIds
                    val missing = origImages - cur.uploadedImageIds.toSet() - deleted
                    // Attachments removed on the web are not newly uploaded local images.
                    val stale = cur.editOriginal?.imageIds.orEmpty().toSet() - origImages.toSet()
                    loaded.copy(
                        uploads = cur.uploads.filterNot { it.imageIdOrNull in stale } + toUploadedItems(missing),
                        deletedIds = deleted,
                        inlineError = when {
                            changed -> FullEditorInlineError(UiError(R.string.compose_edit_review_version))
                            missing.isNotEmpty() -> FullEditorInlineError(UiError(R.string.compose_edit_review_images))
                            else -> cur.inlineError
                        },
                    )
                } else loaded.copy(
                    subject = original.subject, selectedTypeId = origType, body = origDoc, bodySyncVersion = cur.bodySyncVersion + 1L,
                    focusRequestVersion = if (cur.isLoggedIn) cur.focusRequestVersion + 1L else cur.focusRequestVersion,
                    uploads = toUploadedItems(origImages), draftPrompt = pending?.let { DraftPrompt.RestoreEdit },
                )
            }
            info
        }
    }

    private fun resetSession(
        isOpen: Boolean, sessionId: Long = _uiState.value.sessionId, mode: FullEditorMode = _uiState.value.mode,
        selectedFid: Int? = null, selectedTypeId: String = "0", subject: String = "",
        body: EditorBodyDocument = EditorBodyDocument.empty(), uploads: List<UploadAttachmentItem> = emptyList(),
        hadPersistedDraft: Boolean = false, showDraftBanner: Boolean = false, cooldownSeconds: Int? = null, bumpPickerTrigger: Boolean = false,
        editOriginal: EditOriginalSnapshot? = null, isLoadingEditOriginal: Boolean = false, resetSnackbar: Boolean = false,
        requestFocus: Boolean = true, isFeedback: Boolean = false,
    ) = _uiState.update { cur ->
        val nextReset = if (resetSnackbar) ++snackbarResetSeq else cur.snackbarResetSeq
        cur.copy(
            deletedIds = emptySet(), draftVersion = null, pendingDraft = null, pendingFid = null,
            draftPrompt = null, savingDraft = false,
            isOpen = isOpen, sessionId = sessionId, mode = mode, isFeedback = isFeedback, selectedFid = selectedFid, typeOptions = emptyMap(), selectedTypeId = selectedTypeId,
            subject = subject, body = body, bodySyncVersion = cur.bodySyncVersion + 1L,
            focusRequestVersion = if (isOpen && requestFocus && cur.isLoggedIn) cur.focusRequestVersion + 1L else cur.focusRequestVersion,
            uploads = uploads, uploadBatchTotal = 0, uploadBatchCompleted = 0,
            prePostInfo = null, isSubmitting = false,
            cooldownSeconds = cooldownSeconds ?: maxOf(cur.cooldownSeconds, postRepository.getRemainingCooldownSeconds().coerceAtLeast(0)),
            hadPersistedDraft = hadPersistedDraft, showDraftRestoredBanner = showDraftBanner, validationError = null, inlineError = null,
            pendingImagePickerTrigger = if (bumpPickerTrigger) cur.pendingImagePickerTrigger + 1L else 0L,
            editOriginal = editOriginal, isLoadingEditOriginal = isLoadingEditOriginal, editLoadError = null,
            restoreSnackbarEvent = null, snackbarResetSeq = nextReset,
        )
    }

    private fun updateBodyAndBump(clearContentErr: Boolean, transform: (EditorBodyDocument) -> EditorBodyDocument) = _uiState.update { cur ->
        val next = transform(cur.body)
        if (next.unsafeEdit) return@update cur.rejectUnsafeEdit()
        if (next == cur.body) cur else (if (next.blocks != cur.body.blocks) cur.invalidateUndo() else cur).copy(body = next, bodySyncVersion = cur.bodySyncVersion + 1L, validationError = if (clearContentErr) cur.validationError.takeUnless { it == FullEditorValidationError.ContentTooShort } else cur.validationError)
    }

    private fun FullEditorUiState.rejectUnsafeEdit() = copy(
        bodySyncVersion = bodySyncVersion + 1,
        inlineError = FullEditorInlineError(UiError(R.string.compose_edit_preserve_layout)),
    )

    private fun showLoginError() = _uiState.update { it.copy(inlineError = FullEditorInlineError(UiError(R.string.thread_detail_login_to_operate, action = UiErrorAction.Login))) }
    private fun toUploadedItems(ids: Collection<String>): List<UploadAttachmentItem> = ids.map { UploadAttachmentItem(nextUploadLocalId(), status = UploadAttachmentStatus.Uploaded(it)) }

    private fun updateUploadStatus(localId: String, status: UploadAttachmentStatus) = _uiState.update { cur ->
        val idx = cur.uploads.indexOfFirst { it.localId == localId }
        if (idx < 0 || cur.uploads[idx].status == status) cur else cur.copy(uploads = cur.uploads.toMutableList().apply { this[idx] = this[idx].copy(status = status) })
    }

    private fun markUploadTerminal(localId: String, status: UploadAttachmentStatus, token: Long) {
        if (token != sessionToken) return
        _uiState.update { cur ->
            val idx = cur.uploads.indexOfFirst { it.localId == localId }
            if (idx < 0) return@update cur
            val next = cur.uploads.toMutableList().apply { this[idx] = this[idx].copy(status = status) }
            val active = next.any { it.isInProgress }
            cur.copy(uploads = next, uploadBatchCompleted = if (active) cur.uploadBatchCompleted + 1 else 0, uploadBatchTotal = if (active) cur.uploadBatchTotal else 0, inlineError = if (!active && next.none { it.isFailed }) clearUploadHintError(cur.inlineError) else cur.inlineError)
        }
    }

    private fun cancelSessionJobs() { openDraftJob?.cancel(); openDraftJob = null; prePostJob?.cancel(); prePostJob = null; submitJob?.cancel(); submitJob = null; cancelUploadJobs() }
    private fun cancelUploadJobs() {
        val jobs = uploadJobs.values.toList()
        uploadJobs.clear()
        jobs.forEach { it.cancel() }
    }

    private fun updateCooldown(seconds: Int) = _uiState.update { cur ->
        val nextErr = if (seconds <= 0 && cur.inlineError?.cooldownMessageSeconds != null) null else cur.inlineError
        if (cur.cooldownSeconds == seconds && cur.inlineError == nextErr) cur else cur.copy(cooldownSeconds = seconds, inlineError = nextErr)
    }

    private fun applyCooldownFailure(seconds: Int) {
        val safeSec = seconds.coerceAtLeast(1)
        _uiState.update { it.copy(cooldownSeconds = maxOf(it.cooldownSeconds, safeSec), inlineError = FullEditorInlineError(cooldownMessageSeconds = safeSec)) }
        if (postRepository.cooldownUntilMs.value <= clockMs()) {
            localCooldownJob?.cancel()
            val untilMs = clockMs() + safeSec * 1_000L
            localCooldownJob = viewModelScope.launch { runCooldownTickerLoop(untilMs, clockMs, { ((untilMs - clockMs()).takeIf { it > 0L }?.let { (it + 999L) / 1_000L } ?: 0L).toInt() }, ::updateCooldown) }
        }
    }

    private fun enqueueDraftMutation(action: suspend () -> Unit) { draftMutationJob = viewModelScope.enqueueSerialDraftMutation(draftMutationJob, action) }
    private fun nextUploadLocalId(): String = "att_${uploadIdSeq.incrementAndGet()}"
    private fun currentDraftKey(state: FullEditorUiState = _uiState.value): DraftKey? = when (val m = state.mode) {
        is FullEditorMode.Reply -> safeReplyDraftKey(m.tid)
        is FullEditorMode.EditPost -> safeEditDraftKey(m.pid)
        is FullEditorMode.NewThread -> state.selectedFid?.takeIf { it > 0 }?.let(::safeNewThreadDraftKey)
    }

    companion object {
        const val MIN_TITLE_CODE_POINTS: Int = 6
        const val MIN_CONTENT_CODE_POINTS: Int = 6

        internal fun safeNewThreadDraftKey(fid: Int): DraftKey? = if (fid <= 0) null else runCatching { DraftKey.newThread(fid.toString()) }.getOrNull()

        internal fun isDifferentFromEditOriginal(state: FullEditorUiState): Boolean {
            val orig = state.editOriginal ?: return false
            if (state.hasActiveUploads || state.hasFailedUploads) return true
            val curSubject = if (state.showsEditSubjectField) state.subject else orig.subject
            val curTypeId = if (state.hasSelectableCategories) state.selectedTypeId.ifBlank { "0" } else orig.typeId
            return curSubject != orig.subject || curTypeId != orig.typeId ||
                !state.body.matchesSource(orig.serializedBody) || state.uploadedImageIds.toSet() != orig.imageIds.toSet()
        }

        private fun isSameSessionTarget(cur: FullEditorUiState, req: FullEditorRequest): Boolean {
            // 同帖共用草稿，但引用、普通回复及不同楼层使用不同的提交表单。
            return when (req) {
                is FullEditorRequest.Reply -> cur.mode is FullEditorMode.Reply &&
                    cur.mode.formRequest() == req.mode.formRequest() && cur.isFeedback == req.handoff.isFeedback
                is FullEditorRequest.EditPost -> cur.mode is FullEditorMode.EditPost && cur.mode.pid == req.pid.trim()
                is FullEditorRequest.NewThread -> cur.isNewThread &&
                    ((req.initialFid ?: 0) <= 0 || cur.selectedFid == req.initialFid)
            }
        }

        internal fun validateForSubmit(state: FullEditorUiState): FullEditorValidationError? {
            when (val m = state.mode) {
                is FullEditorMode.NewThread -> {
                    if ((state.selectedFid ?: 0) <= 0) return FullEditorValidationError.SelectForum
                    if (state.hasSelectableCategories && (state.selectedTypeId.isBlank() || state.selectedTypeId == "0")) return FullEditorValidationError.SelectCategory
                    val trimmed = state.subject.trim()
                    if (trimmed.isEmpty()) return FullEditorValidationError.EnterTitle
                    if (trimmed.codePointCount(0, trimmed.length) < MIN_TITLE_CODE_POINTS) return FullEditorValidationError.TitleTooShort
                }
                is FullEditorMode.EditPost -> {
                    if (m.isFirstFloor) {
                        if (state.hasSelectableCategories && (state.selectedTypeId.isBlank() || state.selectedTypeId == "0")) return FullEditorValidationError.SelectCategory
                        val trimmed = state.subject.trim()
                        if (trimmed.isEmpty()) return FullEditorValidationError.EnterTitle
                        val origTrimmed = state.editOriginal?.subject?.trim().orEmpty()
                        val origLen = origTrimmed.codePointCount(0, origTrimmed.length)
                        if (trimmed.codePointCount(0, trimmed.length) < MIN_TITLE_CODE_POINTS && (trimmed != origTrimmed || origLen >= MIN_TITLE_CODE_POINTS)) {
                            return FullEditorValidationError.TitleTooShort
                        }
                    }
                    return if (state.body.isVisuallyEmpty() && state.uploadedImageIds.isEmpty() && state.prePostInfo?.existingAttachments.isNullOrEmpty()) FullEditorValidationError.ContentTooShort else null
                }
                is FullEditorMode.Reply -> Unit
            }
            return if (state.body.plainTextTrimmedCodePoints() < MIN_CONTENT_CODE_POINTS && state.uploadedImageIds.isEmpty()) FullEditorValidationError.ContentTooShort else null
        }

        private fun FullEditorMode.Reply.formRequest(): PrePostRequest = when (this) {
            is FullEditorMode.ReplyThread -> PrePostRequest.ReplyThread(tid, quickReply = false)
            is FullEditorMode.ReplyPost -> PrePostRequest.ReplyPost(tid, targetPid)
            is FullEditorMode.QuotePost -> PrePostRequest.QuotePost(tid, targetPid)
        }

        private fun buildPrePostRequest(state: FullEditorUiState): PrePostRequest? = when (val m = state.mode) {
            is FullEditorMode.NewThread -> state.selectedFid?.takeIf { it > 0 }?.let(PrePostRequest::NewThread)
            is FullEditorMode.Reply -> m.takeIf { it.tid.isNotBlank() }?.formRequest()
            is FullEditorMode.EditPost -> m.tid.takeIf { it.isNotBlank() && m.pid.isNotBlank() }?.let { PrePostRequest.EditPost(m.fid, it, m.pid, m.page) }
        }

        private fun buildSubmitRequest(s: FullEditorUiState, content: String, ids: List<String>, key: DraftKey?): PostSubmitRequest? = when (val m = s.mode) {
            is FullEditorMode.NewThread -> s.selectedFid?.takeIf { it > 0 }?.let { PostSubmitRequest.NewThread(it, s.subject.trim(), content, s.selectedTypeId.ifBlank { "0" }, key, ids, prePostInfo = s.prePostInfo) }
            is FullEditorMode.ReplyThread -> PostSubmitRequest.ReplyThread(m.tid, content, quickReply = false, key, ids, prePostInfo = s.prePostInfo)
            is FullEditorMode.ReplyPost -> PostSubmitRequest.ReplyPost(m.tid, m.targetPid, content, key, ids, prePostInfo = s.prePostInfo)
            is FullEditorMode.QuotePost -> PostSubmitRequest.QuotePost(m.tid, m.targetPid, content, key, ids, prePostInfo = s.prePostInfo)
            is FullEditorMode.EditPost -> PostSubmitRequest.EditPost(
                fid = m.fid, tid = m.tid, pid = m.pid, content = content,
                subject = if (s.showsEditSubjectField) s.subject.trim() else s.editOriginal?.subject?.takeIf { it.isNotEmpty() },
                typeId = if (s.hasSelectableCategories) s.selectedTypeId.ifBlank { "0" } else s.editOriginal?.typeId?.takeIf { it.isNotEmpty() && it != "0" },
                page = m.page, draftKey = key, newAttachments = s.newEditAttachmentIds, deletedAttachments = s.deletedEditAttachmentIds, prePostInfo = s.prePostInfo,
            )
        }

        private fun mapPrePostFailure(result: PrePostResult): FullEditorInlineError = when (result) {
            is PrePostResult.AuthRequired -> FullEditorInlineError(UiErrorMapper.mapAuthRequired(result.reason))
            is PrePostResult.ChallengeRequired -> FullEditorInlineError(UiError(if (result.rejected) R.string.challenge_status_rejected else R.string.challenge_status_incomplete, action = UiErrorAction.Reverify))
            PrePostResult.RealNameBindRequired -> FullEditorInlineError(UiError(R.string.compose_error_real_name_required))
            is PrePostResult.SiteError -> FullEditorInlineError(UiError(R.string.common_error_load_failed, result.message.trim().ifEmpty { null }, UiErrorAction.Retry), customMessage = result.message.trim().ifEmpty { null })
            is PrePostResult.NetworkError -> FullEditorInlineError(UiError(R.string.common_error_network, result.message.trim().ifEmpty { null }, UiErrorAction.Retry))
            else -> FullEditorInlineError(UiError(R.string.common_error_load_failed, action = UiErrorAction.Retry))
        }

        private fun mapSubmitFailure(result: PostSubmitResult): FullEditorInlineError =
            if (result == PostSubmitResult.Unconfirmed) FullEditorInlineError(UiError(R.string.compose_edit_unconfirmed))
            else FullEditorInlineError(mapPostSubmitFailureUiError(result), customMessage = (result as? PostSubmitResult.SiteError)?.message?.trim()?.ifEmpty { null })

        private fun clearRetryError(err: FullEditorInlineError?): FullEditorInlineError? = if (err?.uiError?.action == UiErrorAction.Retry || err?.uiError?.messageRes == R.string.compose_edit_preserve_layout) null else err
        private fun clearUploadHintError(err: FullEditorInlineError?): FullEditorInlineError? =
            if (err?.uiError?.messageRes in setOf(R.string.compose_upload_in_progress_hint, R.string.compose_upload_has_failed_hint, R.string.compose_upload_invalid_uri, R.string.compose_upload_missing_credentials)) null else err
    }
}
