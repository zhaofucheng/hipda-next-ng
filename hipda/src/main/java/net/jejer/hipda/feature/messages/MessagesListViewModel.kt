package net.jejer.hipda.feature.messages

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import net.jejer.hipda.R
import net.jejer.hipda.data.account.SavedAccount
import net.jejer.hipda.data.auth.*
import net.jejer.hipda.data.message.*
import net.jejer.hipda.data.network.access.*
import net.jejer.hipda.feature.common.*
import net.jejer.hipda.parser.message.SmsConversationItem
import net.jejer.hipda.ui.challenge.ChallengeFailureKind
import net.jejer.hipda.ui.shell.ShellSidebarEntry

@Immutable
data class NewSmsInlineError(
    val messageRes: Int, val serverMessage: String? = null, val cooldownSeconds: Int? = null,
    val requiresLogin: Boolean = false, val requiresReverify: Boolean = false,
)

@Immutable
data class NewSmsComposeUiState(
    val isVisible: Boolean = false, val recipient: String = "", val body: String = "",
    val recipientErrorRes: Int? = null, val bodyErrorRes: Int? = null,
    val isSending: Boolean = false, val cooldownSeconds: Int = 0, val sendError: NewSmsInlineError? = null,
)

@Immutable
data class SmsTabUiState(
    val items: List<SmsConversationItem> = emptyList(),
    val hasLoadedOnce: Boolean = false, val isLoading: Boolean = false, val isRefreshing: Boolean = false,
    val clearingUid: String? = null, val error: UiError? = null, val challengeFailure: ChallengeFailureKind? = null,
    val ownerUid: String? = null,
    val previews: Map<String, SmsLastMessagePreview> = emptyMap(),
    val loadingPreviews: Set<String> = emptySet(),
    val loadedBatchId: Long? = null,
)

@Immutable
data class NotifyTabUiState(
    val entries: List<NotifyEntry> = emptyList(),
    val hasLoadedOnce: Boolean = false, val isLoading: Boolean = false, val isRefreshing: Boolean = false,
    val isMarkingAllRead: Boolean = false, val error: UiError? = null, val challengeFailure: ChallengeFailureKind? = null,
    val loadedBatchId: Long? = null,
)

@Immutable
data class MessagesListUiState(
    val isLoggedIn: Boolean = false, val smsUnreadCount: Int = 0, val notifyUnreadCount: Int = 0,
    val sms: SmsTabUiState = SmsTabUiState(), val notify: NotifyTabUiState = NotifyTabUiState(),
    val challengeState: ChallengeState = ChallengeState.Idle,
    val compose: NewSmsComposeUiState = NewSmsComposeUiState(),
)

@Immutable
sealed interface MessagesListEvent {
    data object AllNotificationsMarkedRead : MessagesListEvent
    data object RequireLogin : MessagesListEvent
    @Immutable data class ShowError(val error: UiError) : MessagesListEvent
}

/** 消息页（短消息会话列表 + 提醒列表）ViewModel：管理双标签、未读角标、新建短消息、清空会话、提醒按单条已读与独立全部已读。 */
@HiltViewModel
class MessagesListViewModel internal constructor(
    private val smsRepository: SmsRepository,
    private val notifyRepository: NotifyRepository,
    private val authRepository: AuthRepository,
    private val siteAccessGateway: SiteAccessGateway,
    private val clockMs: () -> Long,
) : ViewModel() {

    @Inject
    constructor(smsRepository: SmsRepository, notifyRepository: NotifyRepository, authRepository: AuthRepository, siteAccessGateway: SiteAccessGateway) :
        this(smsRepository, notifyRepository, authRepository, siteAccessGateway, System::currentTimeMillis)

    private var authGeneration = 0
    private var activeTab: ShellSidebarEntry = ShellSidebarEntry.Sms
    private var smsLoadJob: Job? = null
    private var notifyLoadJob: Job? = null
    private var composeSendJob: Job? = null
    private var smsRequestedInGen = false
    private var notifyRequestedInGen = false
    internal val unreadBatch get() = notifyRepository.unreadPillBatch
    private var requestedSmsBatch: Long? = null
    private var requestedNotifyBatch: Long? = null
    private var syncedSmsUnread = 0
    private var syncedNotifyUnread = 0
    private var smsNeedsRefreshOnEntry = false
    private var notifyNeedsRefreshOnEntry = false
    private val previewSlots = Semaphore(2)
    // Keep preview eligibility separate from row rendering.
    private val previewCandidates = MutableStateFlow<Map<String, SmsConversationItem>>(emptyMap())

    private val isSignedIn: Boolean get() = authRepository.currentAccount.value != null
    private val smsState = MutableStateFlow(if (isSignedIn) SmsTabUiState() else signedOutSms())
    private val notifyState = MutableStateFlow(if (isSignedIn) NotifyTabUiState() else signedOutNotify())
    private val composeState = MutableStateFlow(NewSmsComposeUiState(cooldownSeconds = smsRepository.getRemainingCooldownSeconds().coerceAtLeast(0)))
    private val _events = MutableSharedFlow<MessagesListEvent>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val events: SharedFlow<MessagesListEvent> = _events.asSharedFlow()

    private fun SmsTabUiState.withUnreadPeers(peers: UnreadSmsPeers?): SmsTabUiState {
        if (peers == null || ownerUid == null || ownerUid != peers.ownerUid) return this
        return copy(items = items.map { row ->
            val summary = peers.summaries[row.uid]
            when {
                summary != null -> row.copy(isNew = true, summary = summary.ifBlank { row.summary })
                row.isNew && peers.count == peers.summaries.size -> row.copy(isNew = false)
                else -> row
            }
        })
    }

    val uiState: StateFlow<MessagesListUiState> = combine(
        authRepository.currentAccount, notifyRepository.smsUnreadCount, notifyRepository.notifyUnreadCount,
        notifyRepository.notifications, smsState, notifyState, siteAccessGateway.challengeState, composeState,
    ) { v ->
        val account = v[0] as? SavedAccount
        @Suppress("UNCHECKED_CAST")
        val repoEntries = v[3] as List<NotifyEntry>
        val notify = v[5] as NotifyTabUiState
        val visible = if (account == null || notify.error?.action == UiErrorAction.Login) emptyList() else repoEntries
        val sms = v[4] as SmsTabUiState
        val currentSms = if (sms.ownerUid == null || sms.ownerUid == account?.uid) sms else SmsTabUiState()
        MessagesListUiState(account != null, v[1] as Int, v[2] as Int, currentSms, notify.copy(entries = visible), v[6] as ChallengeState, v[7] as NewSmsComposeUiState)
    }.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000L, replayExpirationMillis = 0L),
        MessagesListUiState(isSignedIn, notifyRepository.smsUnreadCount.value, notifyRepository.notifyUnreadCount.value, smsState.value, notifyState.value, siteAccessGateway.challengeState.value, composeState.value),
    )

    init {
        viewModelScope.launch {
            smsRepository.cooldownUntilMs.collectLatest { untilMs ->
                if (untilMs <= 0L) { composeState.update { it.copy(cooldownSeconds = 0) }; return@collectLatest }
                while (true) {
                    val remaining = smsRepository.getRemainingCooldownSeconds().coerceAtLeast(0)
                    composeState.update { it.copy(cooldownSeconds = remaining) }
                    if (remaining <= 0) break
                    delay(nextCooldownTickDelayMs(untilMs, clockMs()))
                }
            }
        }
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) { notifyRepository.smsUnreadCount.collect { syncUnreadWatermark(false, it) } }
        notifyRepository.unreadSmsPeers?.let { peers ->
            viewModelScope.launch {
                peers.collect { unread -> smsState.update { it.withUnreadPeers(unread) } }
            }
        }
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) { notifyRepository.notifyUnreadCount.collect { syncUnreadWatermark(true, it) } }
        viewModelScope.observeMessageAuthChanges(
            authRepository, { smsState.value.error?.action == UiErrorAction.Login || notifyState.value.error?.action == UiErrorAction.Login || composeState.value.sendError?.requiresLogin == true },
        ) { uidChanged, signedIn ->
            authGeneration++; smsLoadJob?.cancel(); notifyLoadJob?.cancel(); composeSendJob?.cancel()
            previewCandidates.value = emptyMap()
            smsRequestedInGen = false; notifyRequestedInGen = false
            syncedSmsUnread = 0; syncedNotifyUnread = 0
            smsNeedsRefreshOnEntry = false; notifyNeedsRefreshOnEntry = false
            val cd = smsRepository.getRemainingCooldownSeconds().coerceAtLeast(0)
            if (signedIn) {
                if (uidChanged) composeState.value = NewSmsComposeUiState(cooldownSeconds = cd)
                else composeState.update { it.copy(isSending = false, cooldownSeconds = cd, sendError = if (it.sendError?.requiresLogin == true) null else it.sendError) }
                smsState.value = SmsTabUiState(); notifyState.value = NotifyTabUiState(); loadTab(activeTab, false, AccessPriority.UserBlocking)
            } else {
                composeState.value = NewSmsComposeUiState()
                applySignedOutState()
            }
        }
    }

    /** The caller owns this collection, so leaving the SMS tab also cancels queued and active GETs. */
    internal suspend fun observeVisibleSms(visibleUids: Flow<List<String>>) {
        authRepository.currentAccount.map { it?.uid }.distinctUntilChanged().collectLatest { owner ->
            if (owner.isNullOrBlank()) return@collectLatest
            coroutineScope {
                val attempted = mutableSetOf<Pair<String, String>>()
                val jobs = mutableMapOf<Pair<String, String>, Job>()
                val listOwner = smsState.map { it.ownerUid }.distinctUntilChanged()
                combine(visibleUids, previewCandidates, smsRepository.observePreviews(owner), listOwner) { visible, candidates, cache, loadedOwner ->
                    if (owner != loadedOwner || smsState.value.ownerUid != owner) return@combine emptyMap()
                    smsState.update { it.copy(previews = cache) }
                    visible.take(10).mapNotNull { candidates[it] }
                        .filter { cache[it.uid]?.lastMessageTime != it.time }
                        .associateBy { it.uid to it.time }
                }.collect { wanted ->
                    for (key in jobs.keys - wanted.keys) jobs.remove(key)?.cancel()
                    for ((key, item) in wanted) {
                        if (key in jobs || key in attempted) continue
                        jobs[key] = launch {
                            setPreviewLoading(owner, item.uid, true)
                            try {
                                previewSlots.withPermit {
                                    if (authRepository.currentAccount.value?.uid != owner ||
                                        smsState.value.ownerUid != owner ||
                                        previewCandidates.value[item.uid] != item || !attempted.add(key)
                                    ) return@withPermit
                                    smsRepository.backfillPreview(owner, item)
                                }
                            } finally {
                                setPreviewLoading(owner, item.uid, false)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun setPreviewLoading(owner: String, peer: String, loading: Boolean) {
        smsState.update { state ->
            if (state.ownerUid != owner) state else state.copy(
                loadingPreviews = if (loading) state.loadingPreviews + peer else state.loadingPreviews - peer,
            )
        }
    }

    fun onNewSmsClick() {
        if (!isSignedIn) { _events.tryEmit(MessagesListEvent.RequireLogin); return }
        if (!composeState.value.isVisible) composeState.value = NewSmsComposeUiState(isVisible = true, cooldownSeconds = smsRepository.getRemainingCooldownSeconds().coerceAtLeast(0))
    }

    fun dismissNewSmsDialog() {
        if (!composeState.value.isSending) composeState.update { NewSmsComposeUiState(cooldownSeconds = it.cooldownSeconds) }
    }

    fun onNewSmsRecipientChange(value: String) {
        if (!composeState.value.isSending) composeState.update { it.copy(recipient = value, recipientErrorRes = null, sendError = null) }
    }

    fun onNewSmsBodyChange(value: String) {
        if (!composeState.value.isSending) composeState.update { it.copy(body = value, bodyErrorRes = null, sendError = null) }
    }

    fun sendNewSms() {
        val cur = composeState.value
        if (!cur.isVisible || cur.isSending) return
        if (!isSignedIn) { composeState.value = NewSmsComposeUiState(); _events.tryEmit(MessagesListEvent.RequireLogin); return }
        val recipient = cur.recipient.trim()
        val body = cur.body.trim()
        val recipientErr = if (recipient.isEmpty()) R.string.messages_new_sms_recipient_empty else null
        val bodyErr = if (body.isEmpty()) R.string.messages_new_sms_content_empty else null
        if (recipientErr != null || bodyErr != null) { composeState.update { it.copy(recipientErrorRes = recipientErr, bodyErrorRes = bodyErr, sendError = null) }; return }
        val activeCooldown = maxOf(cur.cooldownSeconds, smsRepository.getRemainingCooldownSeconds().coerceAtLeast(0))
        if (activeCooldown > 0) { composeState.update { it.copy(cooldownSeconds = activeCooldown, sendError = NewSmsInlineError(R.string.messages_error_cooldown, cooldownSeconds = activeCooldown)) }; return }
        val gen = authGeneration
        val priority = if (cur.sendError?.requiresReverify == true) AccessPriority.UserExplicit else AccessPriority.UserBlocking
        composeState.update { it.copy(isSending = true, recipientErrorRes = null, bodyErrorRes = null, sendError = null) }
        composeSendJob = viewModelScope.launch {
            val outcome = smsRepository.sendSms(uid = null, username = recipient, message = body, priority = priority)
            if (authGeneration != gen) return@launch
            when (outcome) {
                SmsSendOutcome.Sent -> {
                    composeState.value = NewSmsComposeUiState(cooldownSeconds = smsRepository.getRemainingCooldownSeconds().coerceAtLeast(0))
                    loadTab(ShellSidebarEntry.Sms, isRefresh = smsState.value.items.isNotEmpty(), priority = AccessPriority.UserBlocking)
                }
                is SmsSendOutcome.CooldownActive -> {
                    val secs = outcome.remainingSeconds.coerceAtLeast(1)
                    composeState.update { it.copy(isSending = false, cooldownSeconds = secs, sendError = NewSmsInlineError(R.string.messages_error_cooldown, cooldownSeconds = secs)) }
                }
                else -> composeState.update { it.copy(isSending = false, sendError = mapNewSmsSendFailure(outcome)) }
            }
        }
    }

    fun bindEntry(entry: ShellSidebarEntry) {
        activeTab = normalizeMessageEntry(entry)
        if (!isSignedIn) { applySignedOutState(); return }
        val isNotify = activeTab == ShellSidebarEntry.Notify
        if (!(if (isNotify) notifyRequestedInGen else smsRequestedInGen)) { loadTab(activeTab, false, AccessPriority.UserBlocking); return }
        syncUnreadWatermark(isNotify, if (isNotify) notifyRepository.notifyUnreadCount.value else notifyRepository.smsUnreadCount.value)
        val batch = notifyRepository.unreadPillBatch?.value
        val shouldRefresh = if (isNotify) {
            val newBatch = batch != null && batch.notifyUnreadCount > 0 && batch.notifyRevision != requestedNotifyBatch
            (newBatch || notifyNeedsRefreshOnEntry) && notifyLoadJob?.isActive != true
        } else {
            val newBatch = batch != null && batch.smsUnreadCount > 0 && batch.smsRevision != requestedSmsBatch
            (newBatch || smsNeedsRefreshOnEntry) && smsLoadJob?.isActive != true
        }
        if (!shouldRefresh) return
        val hasItems = if (isNotify) uiState.value.notify.entries.isNotEmpty() else smsState.value.items.isNotEmpty()
        loadTab(activeTab, hasItems, AccessPriority.UserBlocking)
    }

    fun refresh(entry: ShellSidebarEntry, priority: AccessPriority = AccessPriority.UserBlocking, forceFullLoad: Boolean = false) {
        activeTab = normalizeMessageEntry(entry)
        if (!isSignedIn) { applySignedOutState(); return }
        val pending = if (activeTab == ShellSidebarEntry.Notify) notifyLoadJob else smsLoadJob
        if (!forceFullLoad && pending?.isActive == true) return
        val hasItems = !forceFullLoad && if (activeTab == ShellSidebarEntry.Notify) uiState.value.notify.entries.isNotEmpty() else smsState.value.items.isNotEmpty()
        loadTab(activeTab, hasItems, priority)
    }

    fun onConversationOpening(uid: String) {
        val trimmed = uid.trim().ifEmpty { return }
        previewCandidates.update { it - trimmed }
        smsNeedsRefreshOnEntry = true
    }

    fun clearConversation(uid: String) {
        val trimmed = uid.trim()
        if (trimmed.isEmpty() || smsState.value.clearingUid != null) return
        val gen = authGeneration
        previewCandidates.update { it - trimmed }
        smsState.update { it.copy(clearingUid = trimmed) }
        viewModelScope.launch {
            val outcome = smsRepository.clearConversation(trimmed, AccessPriority.UserBlocking)
            if (authGeneration != gen) return@launch
            if (outcome == SmsClearOutcome.Cleared) smsState.update { it.copy(items = it.items.filterNot { item -> item.uid == trimmed }, clearingUid = null) }
            else { smsState.update { it.copy(clearingUid = null) }; mapClearFailure(outcome)?.let { _events.tryEmit(MessagesListEvent.ShowError(it)) } }
        }
    }

    internal fun notificationTarget(entry: NotifyEntry, open: (ThreadNavArgs) -> Unit) =
        notifyRepository.notificationTarget(entry, open)

    internal fun expandedNotice(entry: NotifyEntry) = ExpandedNotice(entry, notifyRepository.readConfirmation(entry))

    fun onNotificationOpened(entry: NotifyEntry) {
        val confirm = notifyRepository.readConfirmation(entry) ?: return
        val gen = authGeneration
        viewModelScope.launch { if (authGeneration == gen) confirm() }
    }

    fun markAllNotificationsRead(displayed: List<NotifyEntry> = uiState.value.notify.entries) {
        if (notifyState.value.isMarkingAllRead || !isSignedIn) return
        val gen = authGeneration
        val batch = notifyRepository.visibleBatch(displayed, allowPartial = true) ?: return
        notifyState.update { it.copy(isMarkingAllRead = true) }
        viewModelScope.launch {
            val complete = try {
                notifyRepository.markNotificationsRead(batch)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (authGeneration != gen) return@launch
            notifyState.update { it.copy(isMarkingAllRead = false) }
            when {
                !complete -> _events.tryEmit(MessagesListEvent.ShowError(UiError(R.string.messages_mark_all_incomplete)))
                !batch.partial -> _events.tryEmit(MessagesListEvent.AllNotificationsMarkedRead)
            }
        }
    }

    internal fun onTabDisplayed(entry: ShellSidebarEntry, revision: Long) {
        val batch = unreadBatch?.value ?: return
        if (batch.accountUid != authRepository.currentAccount.value?.uid) return
        val sms = entry == ShellSidebarEntry.Sms
        if (sms) {
            if (revision != batch.smsRevision || batch.smsUnreadCount == 0) return
            val peers = uiState.value.sms.items.unreadPeers()
            if (peers.size != batch.smsUnreadCount || notifyRepository.unreadSmsPeers?.value?.let {
                    !peers.containsAll(it.summaries.keys)
                } == true) return
        } else if (revision != batch.notifyRevision || batch.notifyUnreadCount == 0 ||
            notifyRepository.visibleBatch(uiState.value.notify.entries) == null
        ) return
        notifyRepository.onUnreadBatchOpened(batch.id, sms = sms, notify = !sms)
    }

    private fun loadTab(entry: ShellSidebarEntry, isRefresh: Boolean, priority: AccessPriority) {
        val batch = unreadBatch?.value
        if (entry == ShellSidebarEntry.Sms) {
            val batchId = batch?.takeIf { it.smsUnreadCount > 0 }?.smsRevision
            requestedSmsBatch = batchId
            val owner = authRepository.currentAccount.value?.uid
            previewCandidates.value = emptyMap()
            // Consume this batch at dispatch. Failure must not retry until a new rise or an explicit refresh.
            smsRequestedInGen = true
            smsNeedsRefreshOnEntry = false
            syncedSmsUnread = notifyRepository.smsUnreadCount.value
            smsLoadJob?.cancel()
            val had = smsState.value.items.isNotEmpty()
            smsState.update { it.copy(isLoading = !isRefresh && !had, isRefreshing = isRefresh && had, error = if (had) it.error else null, challengeFailure = if (had) it.challengeFailure else null) }
            smsLoadJob = launchTabFetch({ smsRepository.getConversations(false, priority) }, { smsState.value.items.isNotEmpty() },
                { page ->
                    if (owner == null || owner != authRepository.currentAccount.value?.uid) return@launchTabFetch
                    smsNeedsRefreshOnEntry = false; syncedSmsUnread = notifyRepository.smsUnreadCount.value
                    val displayed = batchId ?: unreadBatch?.value?.takeIf { it.smsUnreadCount > 0 }?.smsRevision
                    requestedSmsBatch = displayed
                    smsState.update {
                        it.copy(
                            ownerUid = owner, items = page.items, hasLoadedOnce = true, isLoading = false,
                            isRefreshing = false, error = null, challengeFailure = null,
                            loadedBatchId = displayed,
                        ).withUnreadPeers(notifyRepository.unreadSmsPeers?.value)
                    }
                    // Ambiguous duplicate UIDs can include an unread row. Never request them by UID.
                    previewCandidates.value = page.items.groupBy { it.uid }.mapNotNull { (uid, rows) ->
                        val item = rows.singleOrNull() ?: return@mapNotNull null
                        if (item.isNew || item.summary.isNotBlank() || uid.isBlank() || uid == smsState.value.clearingUid) null
                        else uid to item
                    }.toMap()
                },
                { err, ch, ex, auth ->
                    smsState.update {
                        if (auth) SmsTabUiState(hasLoadedOnce = true, error = err)
                        else it.copy(hasLoadedOnce = true, isLoading = false, isRefreshing = false, error = if (!ex) err else null, challengeFailure = if (!ex) ch else null)
                    }
                },
            )
        } else {
            val batchId = batch?.takeIf { it.notifyUnreadCount > 0 }?.notifyRevision
            requestedNotifyBatch = batchId
            notifyRequestedInGen = true
            notifyNeedsRefreshOnEntry = false
            syncedNotifyUnread = notifyRepository.notifyUnreadCount.value
            notifyLoadJob?.cancel()
            val had = uiState.value.notify.entries.isNotEmpty()
            notifyState.update { it.copy(isLoading = !isRefresh && !had, isRefreshing = isRefresh && had, error = if (had) it.error else null, challengeFailure = if (had) it.challengeFailure else null) }
            notifyLoadJob = launchTabFetch({
                if (batchId == null || priority == AccessPriority.UserExplicit) notifyRepository.getNotifications(priority)
                else notifyRepository.getUnreadNotifications(priority)
            }, { uiState.value.notify.entries.isNotEmpty() },
                { _ ->
                    notifyNeedsRefreshOnEntry = false; syncedNotifyUnread = notifyRepository.notifyUnreadCount.value
                    val displayed = batchId ?: unreadBatch?.value?.takeIf { it.notifyUnreadCount > 0 }?.notifyRevision
                    requestedNotifyBatch = displayed
                    notifyState.update {
                        it.copy(
                            hasLoadedOnce = true, isLoading = false, isRefreshing = false, error = null, challengeFailure = null,
                            loadedBatchId = displayed,
                        )
                    }
                },
                { err, ch, ex, auth -> notifyState.update { it.copy(hasLoadedOnce = true, isLoading = false, isRefreshing = false, error = if (!ex || auth) err else null, challengeFailure = if (!ex) ch else null) } },
            )
        }
    }

    private fun syncUnreadWatermark(isNotify: Boolean, count: Int) {
        if (isNotify) {
            if (notifyRequestedInGen) { if (count < syncedNotifyUnread) syncedNotifyUnread = count else if (count > syncedNotifyUnread) notifyNeedsRefreshOnEntry = true }
        } else if (smsRequestedInGen) {
            if (count < syncedSmsUnread) syncedSmsUnread = count else if (count > syncedSmsUnread) {
                smsNeedsRefreshOnEntry = true
                previewCandidates.value = emptyMap()
            }
        }
    }

    private fun <T> launchTabFetch(
        fetch: suspend () -> MessageResult<T>, hasItems: () -> Boolean,
        onSuccess: (T) -> Unit, onFailure: (UiError, ChallengeFailureKind?, Boolean, Boolean) -> Unit,
    ): Job {
        val gen = authGeneration
        return viewModelScope.launch {
            val res = fetch()
            if (authGeneration != gen) return@launch
            if (res is MessageResult.Success) onSuccess(res.data)
            else {
                val (uiError, challenge) = mapMessageResultFailure(res) ?: return@launch
                val existing = hasItems()
                val isAuth = res is MessageResult.AuthRequired
                onFailure(uiError, challenge, existing, isAuth)
                if (existing && !isAuth) _events.tryEmit(MessagesListEvent.ShowError(uiError))
            }
        }
    }

    private fun applySignedOutState() { smsState.value = signedOutSms(); notifyState.value = signedOutNotify() }
    private fun signedOutSms() = SmsTabUiState(hasLoadedOnce = true, error = UiErrorMapper.mapAuthRequired(AuthRequiredReason.NOT_LOGGED_IN))
    private fun signedOutNotify() = NotifyTabUiState(hasLoadedOnce = true, error = UiErrorMapper.mapAuthRequired(AuthRequiredReason.NOT_LOGGED_IN))

    private companion object {
        fun nextCooldownTickDelayMs(untilMs: Long, nowMs: Long): Long =
            (untilMs - nowMs).let { raw -> if (raw !in 1L..30_000L) 250L else (raw % 1_000L).let { if (it == 0L) 1_000L else it } }

        fun mapNewSmsSendFailure(outcome: SmsSendOutcome): NewSmsInlineError = when (outcome) {
            is SmsSendOutcome.Rejected -> NewSmsInlineError(R.string.messages_status_send_failed, serverMessage = outcome.message.trim().ifEmpty { null })
            is SmsSendOutcome.AuthRequired -> NewSmsInlineError(UiErrorMapper.mapAuthRequired(outcome.reason ?: AuthRequiredReason.RELOGIN_FAILED).messageRes, requiresLogin = true)
            is SmsSendOutcome.ChallengeRequired -> NewSmsInlineError(if (outcome.rejected) R.string.challenge_status_rejected else R.string.challenge_status_incomplete, requiresReverify = true)
            is SmsSendOutcome.Error -> when (outcome.cause) {
                is ChallengeAbandonedException -> NewSmsInlineError(R.string.challenge_status_incomplete, requiresReverify = true)
                is IOException -> NewSmsInlineError(R.string.common_error_network)
                else -> NewSmsInlineError(R.string.messages_status_send_failed)
            }
            SmsSendOutcome.FormhashMissing -> NewSmsInlineError(R.string.messages_status_send_failed)
            is SmsSendOutcome.CooldownActive -> NewSmsInlineError(R.string.messages_error_cooldown, cooldownSeconds = outcome.remainingSeconds.coerceAtLeast(1))
            SmsSendOutcome.Sent -> NewSmsInlineError(R.string.messages_status_send_failed)
        }
    }
}

internal fun normalizeMessageEntry(entry: ShellSidebarEntry): ShellSidebarEntry =
    if (entry == ShellSidebarEntry.Notify) ShellSidebarEntry.Notify else ShellSidebarEntry.Sms
