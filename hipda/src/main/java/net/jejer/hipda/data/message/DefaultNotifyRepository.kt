package net.jejer.hipda.data.message

import android.os.SystemClock
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.jejer.hipda.data.auth.AuthRepository
import net.jejer.hipda.data.auth.AuthRequiredException
import net.jejer.hipda.data.auth.ForumHttpClient
import net.jejer.hipda.data.auth.ForumHttpException
import net.jejer.hipda.data.auth.SilentReloginFailureReason
import net.jejer.hipda.data.auth.SilentReloginResult
import net.jejer.hipda.data.network.access.AccessPriority
import net.jejer.hipda.data.network.access.ChallengeAbandonedException
import net.jejer.hipda.data.network.access.ChallengeIncompleteException
import net.jejer.hipda.data.network.access.ChallengeRejectedException
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.SettingsRepository
import net.jejer.hipda.di.ApplicationScope
import net.jejer.hipda.parser.common.DiscuzUrlHelper
import net.jejer.hipda.parser.common.PromptCounts
import net.jejer.hipda.parser.message.NotifyParser
import net.jejer.hipda.parser.message.SmsListPage
import net.jejer.hipda.parser.message.SmsParser

@Singleton
class DefaultNotifyRepository internal constructor(
    private val forumHttpClient: ForumHttpClient,
    private val settingsRepository: SettingsRepository,
    private val authRepository: AuthRepository,
    private val readStateStore: NotifyReadStateStore,
    private val nowMs: () -> Long,
    private val scope: CoroutineScope,
    snapshotClockMs: () -> Long = nowMs,
) : NotifyRepository {

    @Inject
    constructor(
        forumHttpClient: ForumHttpClient,
        settingsRepository: SettingsRepository,
        authRepository: AuthRepository,
        readStateStore: NotifyReadStateStore,
        @ApplicationScope scope: CoroutineScope,
    ) : this(
        forumHttpClient = forumHttpClient,
        settingsRepository = settingsRepository,
        authRepository = authRepository,
        readStateStore = readStateStore,
        nowMs = System::currentTimeMillis,
        snapshotClockMs = SystemClock::elapsedRealtime,
        scope = scope,
    )

    private data class InternalState(
        val activeOwnerUid: String? = null,
        val hydratedOwnerUid: String? = null,
        val hasSignedOut: Boolean = false,
        val accountGeneration: Long = 0L,
        val readKeys: Set<String> = emptySet(),
        val localUnreadKeys: Set<String> = emptySet(),
        val loadedEntries: List<NotifyEntry> = emptyList(),
        val lastServerNotifyCount: Int = 0,
        val suppressedServerNotifyCount: Int = 0,
        val smsSummaries: Map<String, String> = emptyMap(),
        val smsUnreadCount: Int = 0,
    ) {
        val unreadSmsUids get() = smsSummaries.keys
        val effectiveServerNotifyCount: Int
            get() = (lastServerNotifyCount - suppressedServerNotifyCount).coerceAtLeast(0)

        val notifyUnreadCount: Int
            get() = maxOf(localUnreadKeys.size, effectiveServerNotifyCount)
    }

    private val stateLock = Any()
    private val storeMutex = Mutex()
    private val liveSettings = settingsRepository.settings as? StateFlow<AppSettings>
    private var server = liveSettings?.value?.forumServer?.trim()
    private var epoch = authRepository.sessionEpoch
    private val smsPages = UnreadPageCache<SmsListPage>(stateLock, scope, snapshotClockMs)
    private val notifyPages = UnreadPageCache<NotifyFeed>(stateLock, scope, snapshotClockMs)
    private val generation = MutableStateFlow(0L)
    private val pill = UnreadPillTracker()
    private var notifyRevision = 0L
    override val unreadPillBatch = pill.batch
    override val unreadGeneration: StateFlow<Long>
        get() {
            syncAccountChangeIfNeeded()
            return generation
        }

    override fun onUnreadBatchOpened(batchId: Long, sms: Boolean, notify: Boolean) {
        synchronized(stateLock) {
            syncAccountChangeIfNeeded()
            pill.opened(batchId, sms, notify)
        }
    }

    private var state: InternalState = InternalState(
        activeOwnerUid = authRepository.currentAccount.value?.uid,
    )

    private val _smsUnreadCount = MutableStateFlow(0)
    override val smsUnreadCount: StateFlow<Int> = _smsUnreadCount.asStateFlow()

    override fun canBackfillSmsPreview(accountUid: String, peerUid: String): Boolean = synchronized(stateLock) {
        syncAccountChangeIfNeeded()
        state.activeOwnerUid == accountUid && state.smsUnreadCount <= state.unreadSmsUids.size &&
            peerUid !in state.unreadSmsUids
    }

    private val _notifyUnreadCount = MutableStateFlow(0)
    override val notifyUnreadCount: StateFlow<Int> = _notifyUnreadCount.asStateFlow()

    private val _notifications = MutableStateFlow<List<NotifyEntry>>(emptyList())
    override val notifications: StateFlow<List<NotifyEntry>> = _notifications.asStateFlow()

    init {
        scope.launch {
            combine(
                authRepository.currentAccount,
                authRepository.authState,
                settingsRepository.settings.map { it.forumServer.trim() }.distinctUntilChanged(),
            ) { _, _, _ -> Unit }.conflate().collect { ensureAccountSynchronized() }
        }
    }

    override suspend fun getNotifications(priority: AccessPriority) =
        loadNotifications(priority, reuseSnapshot = false)

    override suspend fun getUnreadNotifications(priority: AccessPriority) =
        loadNotifications(priority, reuseSnapshot = priority != AccessPriority.UserExplicit)

    private suspend fun loadNotifications(priority: AccessPriority, reuseSnapshot: Boolean): MessageResult<NotifyFeed> {
        val (startUid, startGen) = ensureAccountSynchronized()
        val lane = if (priority == AccessPriority.BackgroundSilent) 1 else 0
        val result = notifyPages.load(reuseSnapshot, lane = lane) { version ->
            fetchNotifications(priority, startUid, startGen, version)
        }
        if (!isGenerationCurrent(startGen)) return MessageResult.AuthRequired()
        return result
    }

    private suspend fun fetchNotifications(
        priority: AccessPriority, startUid: String?, startGen: Long, version: Long,
    ): MessageResult<NotifyFeed> {
        if (!isGenerationCurrent(startGen)) return MessageResult.AuthRequired()
        val avatarBaseUrl = DiscuzUrlHelper.avatarBaseUrl(settingsRepository.settings.first().forumServer)
        val response = try {
            forumHttpClient.getHtml(
                relativePath = NOTIFY_PATH,
                priority = priority,
                requireAuth = true,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return mapExceptionToMessageResult(e)
        }

        val page = NotifyParser.parseNotifyList(response.parsedDocumentOrParse(), avatarBaseUrl = avatarBaseUrl)
        val siteError = page.meta.errorMessage
        if (!page.hasFeedContainer && !siteError.isNullOrBlank()) {
            return MessageResult.Error(siteError)
        }

        val (currentUid, currentGen) = ensureAccountSynchronized()
        if (!isInFlightResponseValid(startUid, startGen, currentUid, currentGen, page.meta.session.uid)) {
            return MessageResult.AuthRequired(null)
        }

        val keyedItems = page.items.map { item -> NotifyEntry.computeKey(item) to item }.distinctBy { it.first }
        val effectiveOwnerUid = currentUid ?: page.meta.session.uid

        return storeMutex.withLock {
            syncAccountChangeIfNeeded()
            if (!isGenerationCurrent(currentGen)) {
                return@withLock MessageResult.AuthRequired(null)
            }

            if (!notifyPages.isCurrent(version)) return@withLock MessageResult.Error("提醒已更新，请重试")
            val expectedServerNewCount = synchronized(stateLock) { state.effectiveServerNotifyCount }
            if (keyedItems.isEmpty() && synchronized(stateLock) { state.notifyUnreadCount > 0 }) {
                return@withLock MessageResult.Error("未获取到未读提醒")
            }
            val persisted = if (!effectiveOwnerUid.isNullOrBlank()) {
                try {
                    readStateStore.syncLoadedFeedWithNewFlags(
                        effectiveOwnerUid,
                        keyedItems.map { (key, item) -> key to item.isNew },
                        expectedServerNewCount = expectedServerNewCount,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (_: IOException) {
                    val (currentRead, currentUnread) = synchronized(stateLock) { state.readKeys to state.localUnreadKeys }
                    val archived = keyedItems.filter { (key, item) -> key !in currentRead && key !in currentUnread && !item.isNew }.map { it.first }
                    val mergedRead = (currentRead + archived).distinct()
                    val mergedReadSet = mergedRead.toSet()
                    AccountNotifyReadState(
                        readKeys = mergedRead,
                        unreadKeys = (keyedItems.map { it.first } + currentUnread)
                            .distinct()
                            .filterNot { it in mergedReadSet },
                    )
                }
            } else {
                val readKeys = keyedItems.filter { !it.second.isNew }.map { it.first }.distinct()
                val readSetFallback = readKeys.toSet()
                AccountNotifyReadState(
                    readKeys = readKeys,
                    unreadKeys = keyedItems.map { it.first }.distinct().filterNot { it in readSetFallback },
                )
            }
            val readSet = persisted.readKeys.toSet()
            val entries = keyedItems.map { (key, item) ->
                NotifyEntry(
                    key = key,
                    item = item,
                    isRead = key in readSet,
                )
            }

            val committed = synchronized(stateLock) {
                if (!isGenerationCurrent(currentGen) || !notifyPages.isCurrent(version)) {
                    false
                } else {
                    updateStateLocked(
                        state.copy(
                            activeOwnerUid = state.activeOwnerUid ?: effectiveOwnerUid,
                            hydratedOwnerUid = effectiveOwnerUid ?: state.hydratedOwnerUid,
                            readKeys = readSet,
                            localUnreadKeys = persisted.unreadKeys.toSet(),
                            loadedEntries = entries,
                            // A short feed is not proof that all header-only notifications were loaded.
                            lastServerNotifyCount = expectedServerNewCount.takeIf { expected ->
                                expected > keyedItems.count { (key, item) -> item.isNew || key in persisted.unreadKeys }
                            } ?: 0,
                            suppressedServerNotifyCount = 0,
                        ),
                    )
                    true
                }
            }
            if (!committed) {
                MessageResult.AuthRequired(null)
            } else {
                MessageResult.Success(
                    NotifyFeed(
                        entries = entries,
                        meta = page.meta,
                        hasFeedContainer = page.hasFeedContainer,
                    ),
                )
            }
        }
    }

    override suspend fun markNotificationRead(key: String) {
        val trimmedKey = key.trim()
        if (trimmedKey.isEmpty()) return

        withContext(NonCancellable) {
            val (ownerUid, gen) = ensureAccountSynchronized()
            storeMutex.withLock {
                syncAccountChangeIfNeeded()
                if (!isGenerationCurrent(gen)) return@withLock

                val effectiveUid = ownerUid ?: synchronized(stateLock) { state.activeOwnerUid }
                val persisted = if (!effectiveUid.isNullOrBlank()) {
                    try {
                        readStateStore.markRead(effectiveUid, trimmedKey)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: IOException) {
                        null
                    }
                } else {
                    null
                }

                synchronized(stateLock) {
                    if (state.accountGeneration != gen) return@synchronized
                    notifyPages.invalidate()
                    val wasUnread = trimmedKey in state.localUnreadKeys ||
                        (trimmedKey !in state.readKeys && state.loadedEntries.any { it.key == trimmedKey && !it.isRead })
                    val newReadKeys = persisted?.readKeys?.toSet() ?: (state.readKeys + trimmedKey)
                    val newUnreadKeys = persisted?.unreadKeys?.toSet() ?: (state.localUnreadKeys - trimmedKey)
                    val newEntries = state.loadedEntries.map { entry ->
                        if (entry.key == trimmedKey && !entry.isRead) entry.copy(isRead = true) else entry
                    }
                    val newServerCount = if (wasUnread && state.lastServerNotifyCount > 0) {
                        (state.lastServerNotifyCount - 1).coerceAtLeast(0)
                    } else {
                        state.lastServerNotifyCount
                    }
                    updateStateLocked(
                        state.copy(
                            readKeys = newReadKeys,
                            localUnreadKeys = newUnreadKeys,
                            loadedEntries = newEntries,
                            lastServerNotifyCount = newServerCount,
                        ),
                    )
                }
            }
        }
    }

    override fun unreadBatchForMarking(): NotificationReadBatch = synchronized(stateLock) {
        NotificationReadBatch(
            generation = state.accountGeneration,
            keys = state.localUnreadKeys + state.loadedEntries.filterNot { it.isRead }.map { it.key },
            expected = state.notifyUnreadCount,
            ownerUid = state.activeOwnerUid,
            serverCount = state.lastServerNotifyCount,
        )
    }

    override suspend fun markAllNotificationsRead() {
        markNotificationsRead(unreadBatchForMarking())
    }

    override suspend fun markNotificationsRead(batch: NotificationReadBatch): Boolean {
        val (owner, gen) = ensureAccountSynchronized()
        if (owner == null || owner != batch.ownerUid || gen != batch.generation) return false
        val keys = if (batch.expected > batch.keys.size) {
            // Do not clear a header count on trust. If the detail snapshot has changed or is
            // partial, leave it visible so the user can review it before confirming again.
            val result = getNotifications(AccessPriority.UserExplicit)
            if (result !is MessageResult.Success || !isGenerationCurrent(gen)) return false
            val loaded = result.data.entries.filterNot { it.isRead }.mapTo(mutableSetOf()) { it.key }
            if (loaded.size != batch.expected || !loaded.containsAll(batch.keys)) return false
            loaded
        } else batch.keys
        if (keys.isEmpty()) return notifyUnreadCount.value == 0

        return withContext(NonCancellable) {
            storeMutex.withLock {
                if (!isGenerationCurrent(gen)) return@withLock false
                val persisted = try {
                    readStateStore.markAllRead(owner, keys, batch.serverCount, nowMs())
                } catch (_: IOException) {
                    return@withLock false
                }
                if (!isGenerationCurrent(gen)) return@withLock false
                synchronized(stateLock) {
                    if (state.accountGeneration != gen) return@synchronized false
                    notifyPages.invalidate()
                    updateStateLocked(
                        state.copy(
                            readKeys = persisted.readKeys.toSet(),
                            localUnreadKeys = (state.localUnreadKeys - keys) + persisted.unreadKeys,
                            loadedEntries = state.loadedEntries.map { entry ->
                                if (entry.key in keys) entry.copy(isRead = true) else entry
                            },
                            suppressedServerNotifyCount = batch.serverCount,
                        ),
                    )
                    state.notifyUnreadCount == 0
                }
            }
        }
    }

    override suspend fun pollUnreadCounts(priority: AccessPriority): NotificationPollResult {
        // Explicit polls refresh the snapshot. The sheet can also join a silent poll already in progress.
        val (owner, gen) = ensureAccountSynchronized()
        return when (val result = loadUnreadSms(priority, owner, gen, poll = true)) {
            is MessageResult.Success -> synchronized(stateLock) {
                if (!isGenerationCurrent(gen)) return NotificationPollResult.AuthRequired()
                NotificationPollResult.Success(
                    UnreadSnapshot(
                        smsUnreadCount = state.smsUnreadCount,
                        notifyUnreadCount = state.notifyUnreadCount,
                        latestUnreadSms = result.data.items.singleOrNull()?.takeIf { state.smsUnreadCount == 1 },
                        promptCounts = result.data.meta.promptCounts,
                        generation = gen,
                    ),
                )
            }
            MessageResult.ChallengeAbandoned -> NotificationPollResult.ChallengeAbandoned
            is MessageResult.AuthRequired -> NotificationPollResult.AuthRequired(result.reason)
            is MessageResult.ChallengeRequired -> NotificationPollResult.Failed("安全验证未完成")
            is MessageResult.Error -> NotificationPollResult.Failed(result.message, result.cause)
        }
    }

    override suspend fun getUnreadSmsPage(priority: AccessPriority): MessageResult<SmsListPage> {
        val (owner, gen) = ensureAccountSynchronized()
        return loadUnreadSms(priority, owner, gen, poll = false)
    }

    private suspend fun loadUnreadSms(
        priority: AccessPriority, owner: String?, gen: Long, poll: Boolean,
    ): MessageResult<SmsListPage> {
        val lane = (if (poll) POLL_LANE else 0) or (if (priority == AccessPriority.BackgroundSilent) SILENT_LANE else 0)
        // A newly opened sheet may join a running silent poll. A poll never joins a sheet
        // request, since only a real poll may consume header counts or confirm an empty inbox.
        val result = smsPages.load(
            reuseSnapshot = !poll && priority != AccessPriority.UserExplicit,
            lane = lane,
            joinLane = if (!poll && priority == AccessPriority.UserBlocking) POLL_LANE or SILENT_LANE else null,
        ) { version ->
            fetchUnreadSms(priority, owner, gen, version, poll)
        }
        if (!isGenerationCurrent(gen)) return MessageResult.AuthRequired()
        return result
    }

    private suspend fun fetchUnreadSms(
        priority: AccessPriority, owner: String?, gen: Long, version: Long, poll: Boolean,
    ): MessageResult<SmsListPage> {
        if (!isGenerationCurrent(gen)) return MessageResult.AuthRequired()
        val (notifyVersion, initialSmsCount) = synchronized(stateLock) { notifyRevision to state.smsUnreadCount }
        val response = try {
            forumHttpClient.getHtml(relativePath = NEW_PM_PATH, priority = priority, requireAuth = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return mapExceptionToMessageResult(e)
        }
        val doc = response.parsedDocumentOrParse()
        val page = SmsParser.parseSmsList(doc)
        val (currentUid, currentGen) = ensureAccountSynchronized()
        if (currentUid == null || !isInFlightResponseValid(owner, gen, currentUid, currentGen, page.meta.session.uid)) {
            return MessageResult.AuthRequired()
        }
        page.meta.errorMessage?.takeIf { it.isNotBlank() }?.let { return MessageResult.Error(it) }
        val prompts = page.meta.promptCounts
        val items = page.items.distinctBy { it.uid.trim() }.map { if (it.isNew) it else it.copy(isNew = true) }
        if ((!page.hasContainer && doc.selectFirst(".nodata") == null) ||
            (items.isEmpty() && (prompts.pm > 0 || doc.selectFirst("ul.pm_list li") != null)) ||
            items.any { it.uid.isBlank() }
        ) return MessageResult.Error("未获取到完整的未读短消息列表")

        val hasNotifyPrompt = doc.hasNotificationPrompts()
        val clearSuppression = synchronized(stateLock) {
            if (!isGenerationCurrent(gen)) return MessageResult.AuthRequired()
            if (!smsPages.isCurrent(version)) return MessageResult.Error("短消息已更新，请重试")
            // Opening the sheet is not a read receipt. Only a poll can confirm an empty inbox.
            if ((!poll && items.isEmpty() && state.smsUnreadCount > 0) ||
                (state.smsUnreadCount > initialSmsCount && state.smsUnreadCount > maxOf(items.size, prompts.pm))
            ) return MessageResult.Error("短消息已更新，请重试")
            // A PM header must never undo a concurrent notice load or mark-read action.
            val useHeader = poll && hasNotifyPrompt && notifyRevision == notifyVersion
            val serverCount = if (useHeader) prompts.notifyTotal.coerceAtLeast(0) else state.lastServerNotifyCount
            val clear = useHeader && serverCount == 0 && state.suppressedServerNotifyCount > 0
            val summaries = items.associate { item ->
                val uid = item.uid.trim()
                uid to item.summary.trim().ifBlank { state.smsSummaries[uid].orEmpty() }
            }
            updateStateLocked(
                state.copy(
                    smsSummaries = summaries,
                    smsUnreadCount = maxOf(items.size, prompts.pm),
                    lastServerNotifyCount = serverCount,
                    suppressedServerNotifyCount = if (clear) 0 else state.suppressedServerNotifyCount,
                ),
            )
            clear
        }
        if (clearSuppression) clearSuppressedServerCountSafely(currentUid, gen)
        return MessageResult.Success(page.copy(items = items))
    }

    override fun updateFromPageMeta(promptCounts: PromptCounts) {
        syncAccountChangeIfNeeded()
        var clearRequest: Pair<String, Long>? = null
        synchronized(stateLock) {
            if (state.activeOwnerUid == null && state.hasSignedOut) return
            val serverNotify = promptCounts.notifyTotal.coerceAtLeast(0)
            val shouldClearPersisted = serverNotify == 0 && state.suppressedServerNotifyCount > 0
            val ownerUid = state.activeOwnerUid
            if (shouldClearPersisted && !ownerUid.isNullOrBlank()) {
                clearRequest = ownerUid to state.accountGeneration
            }
            val nextSuppressed = if (serverNotify == 0) 0 else state.suppressedServerNotifyCount
            val nextSmsCount = if (promptCounts.pm > 0) {
                maxOf(state.smsUnreadCount, promptCounts.pm)
            } else {
                state.smsUnreadCount
            }
            if (nextSmsCount != state.smsUnreadCount) smsPages.dropSnapshot()
            updateStateLocked(
                state.copy(
                    lastServerNotifyCount = serverNotify,
                    suppressedServerNotifyCount = nextSuppressed,
                    smsUnreadCount = nextSmsCount,
                ),
            )
        }
        clearRequest?.let { (ownerUid, expectedGen) ->
            scope.launch {
                clearSuppressedServerCountSafely(ownerUid = ownerUid, expectedGen = expectedGen)
            }
        }
    }

    private suspend fun clearSuppressedServerCountSafely(
        ownerUid: String,
        expectedGen: Long,
    ) {
        try {
            storeMutex.withLock {
                val stillShouldClear = synchronized(stateLock) {
                    state.accountGeneration == expectedGen &&
                        state.activeOwnerUid == ownerUid &&
                        state.suppressedServerNotifyCount == 0
                }
                if (stillShouldClear) {
                    readStateStore.clearSuppressedServerCount(ownerUid)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            // Best-effort disk watermark cleanup; in-memory state is already cleared.
        }
    }

    override fun mergeSmsList(page: SmsListPage): SmsListPage = synchronized(stateLock) {
        syncAccountChangeIfNeeded()
        val summaries = state.smsSummaries.toMutableMap()
        val rows = page.items.map { item ->
            val uid = item.uid.trim()
            if (uid.isBlank() || (!item.isNew && uid !in summaries)) return@map item
            if (item.isNew) summaries[uid] = item.summary.trim().ifBlank { summaries[uid].orEmpty() }
            if (item.isNew) item else item.copy(isNew = true)
        }
        val count = maxOf(state.smsUnreadCount, summaries.size, page.meta.promptCounts.pm)
        if (count != state.smsUnreadCount || summaries != state.smsSummaries) {
            smsPages.invalidate()
            updateStateLocked(state.copy(smsSummaries = summaries, smsUnreadCount = count))
        }
        page.copy(items = rows)
    }

    override fun updateSmsUnreadState(unreadConversationUids: Set<String>, unreadCount: Int) {
        syncAccountChangeIfNeeded()
        synchronized(stateLock) {
            if (state.activeOwnerUid == null && state.hasSignedOut) return
            val normalizedUids = unreadConversationUids
                .mapNotNull { it.trim().ifEmpty { null } }
                .toSet()
            val resolvedCount = maxOf(normalizedUids.size, unreadCount.coerceAtLeast(0))
            if (normalizedUids != state.unreadSmsUids || resolvedCount != state.smsUnreadCount) smsPages.invalidate()
            updateStateLocked(
                state.copy(
                    smsSummaries = normalizedUids.associateWith { state.smsSummaries[it].orEmpty() },
                    smsUnreadCount = resolvedCount,
                ),
            )
        }
    }

    override fun markSmsConversationRead(uid: String, hadUnreadMessages: Boolean) {
        val trimmedUid = uid.trim()
        if (trimmedUid.isEmpty()) return
        syncAccountChangeIfNeeded()
        var clearWatermarkTarget: Pair<String, Long>? = null
        synchronized(stateLock) {
            smsPages.invalidate()
            val currentUids = state.unreadSmsUids
            when {
                trimmedUid in currentUids -> {
                    val remaining = currentUids - trimmedUid
                    val nextCount = if (state.smsUnreadCount > currentUids.size) {
                        (state.smsUnreadCount - 1).coerceAtLeast(remaining.size)
                    } else {
                        remaining.size
                    }
                    updateStateLocked(
                        state.copy(
                            smsSummaries = state.smsSummaries - trimmedUid,
                            smsUnreadCount = nextCount,
                        ),
                    )
                }

                hadUnreadMessages && state.smsUnreadCount > currentUids.size -> {
                    updateStateLocked(
                        state.copy(smsUnreadCount = (state.smsUnreadCount - 1).coerceAtLeast(0)),
                    )
                }
            }
            val ownerUid = state.activeOwnerUid
            if (state.smsUnreadCount == 0 && state.notifyUnreadCount == 0 && !ownerUid.isNullOrBlank()) {
                clearWatermarkTarget = ownerUid to state.accountGeneration
            }
        }
        clearWatermarkTarget?.let { (ownerUid, expectedGen) ->
            scope.launch {
                storeMutex.withLock {
                    if (isGenerationCurrent(expectedGen)) {
                        try {
                            readStateStore.updateLastNotifiedFingerprint(ownerUid, "")
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: IOException) {
                        }
                    }
                }
            }
        }
    }

    override suspend fun postNotificationIfChanged(snapshot: UnreadSnapshot, submit: () -> Boolean): Boolean {
        val (ownerUid, gen) = ensureAccountSynchronized()
        if (snapshot.generation != null && snapshot.generation != gen) return false
        val effectiveUid = ownerUid ?: synchronized(stateLock) { state.activeOwnerUid }
        if (effectiveUid.isNullOrBlank()) return false
        val batch = synchronized(stateLock) { state }
        if (batch.accountGeneration != gen || batch.activeOwnerUid != effectiveUid) return false
        if (snapshot.generation != null && (batch.smsUnreadCount != snapshot.smsUnreadCount ||
                batch.notifyUnreadCount != snapshot.notifyUnreadCount)
        ) return false
        val smsUidsKey = batch.unreadSmsUids.sorted().joinToString(",")
        val notifyKeysKey = batch.localUnreadKeys.sorted().joinToString(",")
        val latestSms = snapshot.latestUnreadSms
        val fingerprint = buildString {
            append(snapshot.smsUnreadCount.coerceAtLeast(0))
            append('|')
            append(smsUidsKey)
            append('|')
            append(latestSms?.uid?.trim().orEmpty())
            append('|')
            append(latestSms?.summary?.trim()?.hashCode()?.toString().orEmpty())
            append('|')
            append(snapshot.notifyUnreadCount.coerceAtLeast(0))
            append('|')
            append(notifyKeysKey)
        }
        return storeMutex.withLock {
            if (!isGenerationCurrent(gen)) return@withLock false
            val current = try {
                readStateStore.getState(effectiveUid)
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                null
            }
            fun batchCurrent() = isGenerationCurrent(gen) && synchronized(stateLock) {
                state.smsSummaries == batch.smsSummaries && state.localUnreadKeys == batch.localUnreadKeys &&
                    state.smsUnreadCount == batch.smsUnreadCount && state.notifyUnreadCount == batch.notifyUnreadCount
            }
            if (current?.lastNotifiedFingerprint == fingerprint || !batchCurrent() || !submit()) {
                false
            } else {
                if (!batchCurrent()) return@withLock false
                try {
                    readStateStore.updateLastNotifiedFingerprint(effectiveUid, fingerprint)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: IOException) {
                }
                true
            }
        }
    }

    override suspend fun clearNotificationAlertWatermark() {
        val (ownerUid, gen) = ensureAccountSynchronized()
        val effectiveUid = ownerUid ?: synchronized(stateLock) { state.activeOwnerUid }
        if (effectiveUid.isNullOrBlank()) return
        storeMutex.withLock {
            if (!isGenerationCurrent(gen)) return@withLock
            try {
                readStateStore.updateLastNotifiedFingerprint(effectiveUid, "")
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
            }
        }
    }

    private suspend fun ensureAccountSynchronized(): Pair<String?, Long> {
        val currentServer = (liveSettings?.value ?: settingsRepository.settings.first()).forumServer.trim()
        val (targetUid, gen, needsHydration) = syncActiveAccountLocked(currentServer)
        if (needsHydration && targetUid != null) {
            hydrateAccount(targetUid, gen)
        }
        return targetUid to gen
    }

    private fun syncAccountChangeIfNeeded() {
        syncActiveAccountLocked()
    }

    /**
     * Reads [AuthRepository.currentAccount] inside [stateLock] so lagging collector frames can
     * never move [state] backwards in time (e.g. a cold-start `null` arriving after `"10000"`
     * causing a phantom logout):
     * - `A -> null` (logout) or `A -> B` (switch): increments generation and clears all in-memory
     *   counts and entries immediately so no data leaks across accounts or after logout.
     * - `null -> A` (cold-start hydration before `AuthRepository` finishes reading storage): binds
     *   `activeOwnerUid = A` without discarding cold-start state and schedules persistence
     *   hydration for `A`.
     */
    private fun syncActiveAccountLocked(observedServer: String? = null): Triple<String?, Long, Boolean> =
        synchronized(stateLock) {
            val newUid = authRepository.currentAccount.value?.uid
            val previousUid = state.activeOwnerUid
            val newServer = liveSettings?.value?.forumServer?.trim() ?: observedServer ?: server
            val newEpoch = authRepository.sessionEpoch
            val serverChanged = server != null && server != newServer
            server = newServer
            epoch = newEpoch
            when {
                !serverChanged && previousUid == newUid -> Triple(
                    newUid,
                    state.accountGeneration,
                    newUid != null && state.hydratedOwnerUid != newUid,
                )

                !serverChanged && previousUid == null && newUid != null && !state.hasSignedOut -> {
                    // Cold-start hydration before AuthRepository finishes initial credential load.
                    updateStateLocked(
                        state.copy(
                            activeOwnerUid = newUid,
                            hydratedOwnerUid = null,
                        ),
                    )
                    Triple(newUid, state.accountGeneration, true)
                }

                else -> {
                    smsPages.invalidate()
                    notifyPages.invalidate()
                    val nextGen = state.accountGeneration + 1L
                    updateStateLocked(
                        InternalState(
                            activeOwnerUid = newUid,
                            hydratedOwnerUid = null,
                            hasSignedOut = newUid == null,
                            accountGeneration = nextGen,
                        ),
                    )
                    Triple(newUid, nextGen, newUid != null)
                }
            }
        }

    private fun isInFlightResponseValid(
        startUid: String?,
        startGen: Long,
        currentUid: String?,
        currentGen: Long,
        responseSessionUid: String?,
    ): Boolean {
        if (currentGen != startGen) return false
        if (startUid != null && currentUid != startUid) return false
        if (startUid != null && responseSessionUid != null && responseSessionUid != startUid) return false
        if (startUid == null && currentUid != null && (responseSessionUid == null || responseSessionUid != currentUid)) {
            return false
        }
        return true
    }

    private suspend fun hydrateAccount(ownerUid: String, expectedGen: Long) {
        storeMutex.withLock {
            val shouldLoad = synchronized(stateLock) {
                state.accountGeneration == expectedGen &&
                    state.activeOwnerUid == ownerUid &&
                    state.hydratedOwnerUid != ownerUid
            }
            if (!shouldLoad) return@withLock

            val persisted = readStateStore.getState(ownerUid)
            synchronized(stateLock) {
                if (state.accountGeneration != expectedGen || state.activeOwnerUid != ownerUid) {
                    return@synchronized
                }
                val mergedRead = state.readKeys + persisted.readKeys
                val mergedUnread = (state.localUnreadKeys + persisted.unreadKeys) - mergedRead
                val updatedEntries = if (state.loadedEntries.isEmpty()) {
                    state.loadedEntries
                } else {
                    state.loadedEntries.map { entry ->
                        if (!entry.isRead && entry.key in mergedRead) entry.copy(isRead = true) else entry
                    }
                }
                updateStateLocked(
                    state.copy(
                        hydratedOwnerUid = ownerUid,
                        readKeys = mergedRead,
                        localUnreadKeys = mergedUnread,
                        loadedEntries = updatedEntries,
                        suppressedServerNotifyCount = maxOf(
                            state.suppressedServerNotifyCount,
                            persisted.suppressedServerNotifyCount,
                        ),
                    ),
                )
            }
        }
    }

    private fun isGenerationCurrent(expectedGen: Long): Boolean = synchronized(stateLock) {
        syncActiveAccountLocked().second == expectedGen
    }

    private fun updateStateLocked(next: InternalState) {
        if (next.notifyUnreadCount != state.notifyUnreadCount || next.localUnreadKeys != state.localUnreadKeys ||
            next.lastServerNotifyCount != state.lastServerNotifyCount || next.suppressedServerNotifyCount != state.suppressedServerNotifyCount
        ) {
            notifyRevision++
            notifyPages.dropSnapshot()
        }
        state = next
        generation.value = next.accountGeneration
        pill.update(
            next.activeOwnerUid, next.accountGeneration, next.smsUnreadCount, next.notifyUnreadCount,
            next.smsSummaries, next.localUnreadKeys,
        )
        _smsUnreadCount.value = next.smsUnreadCount
        _notifyUnreadCount.value = next.notifyUnreadCount
        _notifications.value = next.loadedEntries
    }

    companion object {
        private const val POLL_LANE = 2
        private const val SILENT_LANE = 1
        private const val NOTIFY_PATH = "notice.php"
        private const val NEW_PM_PATH = "pm.php?filter=newpm"
    }
}

internal fun org.jsoup.nodes.Document.hasNotificationPrompts(): Boolean =
    selectFirst("#prompt_threads, #prompt_friend, #prompt_systempm") != null

internal fun <T> mapExceptionToMessageResult(e: Exception): MessageResult<T> = when (e) {
    is ChallengeAbandonedException -> MessageResult.ChallengeAbandoned
    is AuthRequiredException -> {
        val failedRelogin = e.reloginResult as? SilentReloginResult.Failed
        if (failedRelogin?.reason == SilentReloginFailureReason.CHALLENGE_ABANDONED) {
            MessageResult.ChallengeAbandoned
        } else {
            MessageResult.AuthRequired(reason = e.reason)
        }
    }

    is ChallengeIncompleteException -> MessageResult.ChallengeRequired(
        cooldownUntilMs = e.cooldownUntilMs,
        rejected = false,
    )

    is ChallengeRejectedException -> MessageResult.ChallengeRequired(
        cooldownUntilMs = e.cooldownUntilMs,
        rejected = true,
    )

    is ForumHttpException -> MessageResult.Error(
        message = e.message ?: "请求失败",
        cause = e,
    )

    is IOException -> MessageResult.Error(
        message = e.message ?: "网络请求失败",
        cause = e,
    )

    else -> MessageResult.Error(
        message = e.message ?: "未知错误",
        cause = e,
    )
}
