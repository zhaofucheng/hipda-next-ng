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
import net.jejer.hipda.parser.message.NotifyItem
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
    private val snapshotClockMs: () -> Long = nowMs,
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
        // A rise after zero may be a new row or an update to an existing unread thread.
        val sawZeroHeader: Boolean = false,
        val suppressedServerNotifyCount: Int = 0,
        val smsSummaries: Map<String, String> = emptyMap(),
        val smsUnreadCount: Int = 0,
    ) {
        val unreadSmsUids get() = smsSummaries.keys
        val effectiveServerNotifyCount: Int
            get() = (lastServerNotifyCount - suppressedServerNotifyCount).coerceAtLeast(0)

        fun serverCountAfterReading(count: Int): Int =
            if (needsReconciliation) lastServerNotifyCount else (lastServerNotifyCount - count).coerceAtLeast(0)

        val needsReconciliation: Boolean
            get() = sawZeroHeader && effectiveServerNotifyCount > 0 && localUnreadKeys.isNotEmpty()
        val notifyUnreadCount: Int
            // Do not sum two potentially overlapping sets. Reserve one slot until the feed identifies them.
            get() = maxOf(localUnreadKeys.size + (if (needsReconciliation) 1 else 0), effectiveServerNotifyCount)
    }

    private val stateLock = Any()
    private val storeMutex = Mutex()
    private val liveSettings = settingsRepository.settings as? StateFlow<AppSettings>
    private var server = liveSettings?.value?.forumServer?.trim()
    private val smsPages = UnreadPageCache<SmsListPage>(stateLock, scope, clockMs = snapshotClockMs)
    private val notifyPages = UnreadPageCache<NotifyFeed>(stateLock, scope, finishStartedRequest = true, clockMs = snapshotClockMs)
    private var pendingNoticeSince: Long? = null
    private var partialNotice = false
    private val generation = MutableStateFlow(0L)
    private val pill = UnreadPillTracker()
    private var notifyRevision = 0L
    private var smsRevision = 0L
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
    private val _unreadSmsPeers = MutableStateFlow(UnreadSmsPeers(null, emptyMap(), 0))
    override val unreadSmsPeers = _unreadSmsPeers.asStateFlow()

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
        // 保留进行中的请求合并，但从快览进入消息页时不能重放明细不全的快照。
        val reuse = reuseSnapshot && synchronized(stateLock) {
            !partialNotice && state.loadedEntries.count { !it.isRead } == state.notifyUnreadCount
        }
        val result = notifyPages.load(reuse, lane = lane) { version ->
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
        synchronized(stateLock) {
            if (!isGenerationCurrent(startGen) || !notifyPages.isCurrent(version)) return MessageResult.AuthRequired()
            if (!partialNotice && state.effectiveServerNotifyCount > 0 && pendingNoticeSince == null) pendingNoticeSince = snapshotClockMs()
        }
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

        val doc = response.parsedDocumentOrParse()
        val page = NotifyParser.parseNotifyList(doc, avatarBaseUrl = avatarBaseUrl)
        val siteError = page.meta.errorMessage
        if (!page.hasFeedContainer && !siteError.isNullOrBlank()) {
            return MessageResult.Error(siteError)
        }

        val (currentUid, currentGen) = ensureAccountSynchronized()
        if (!isInFlightResponseValid(startUid, startGen, currentUid, currentGen, page.meta.session.uid)) {
            return MessageResult.AuthRequired(null)
        }

        val keyedItems = linkedMapOf<String, NotifyItem>()
        for (item in page.items) {
            val key = NotifyEntry.computeKey(item)
            val prior = keyedItems[key]
            keyedItems[key] = when {
                prior == null -> item
                item.isNew != prior.isNew -> if (item.isNew) item else prior
                item.info.length + item.title.length > prior.info.length + prior.title.length -> item
                else -> prior
            }
        }
        val feed = keyedItems.map { (key, item) -> NotifyEntry(key, item, isRead = false) }
        val versions = feed.unreadVersions()
        val zeroHeader = page.meta.hasCompleteNotifyCounts && page.meta.promptCounts.notifyTotal == 0
        val effectiveOwnerUid = currentUid ?: page.meta.session.uid

        return storeMutex.withLock {
            syncAccountChangeIfNeeded()
            if (!isGenerationCurrent(currentGen)) {
                return@withLock MessageResult.AuthRequired(null)
            }

            if (!notifyPages.isCurrent(version)) return@withLock MessageResult.Error("提醒已更新，请重试")
            val (before, wasPartial) = synchronized(stateLock) { state to partialNotice }
            val expectedServerNewCount = before.effectiveServerNotifyCount
            val confirmedEmpty = keyedItems.isEmpty() && doc.selectFirst(".nodata") != null &&
                doc.selectFirst("ul.feed li") == null && page.meta.promptCounts.notifyTotal == 0
            if (keyedItems.isEmpty() && before.notifyUnreadCount > 0 && (!confirmedEmpty || before.localUnreadKeys.isNotEmpty())) {
                return@withLock MessageResult.Error("未获取到未读提醒")
            }
            val merge = if (!effectiveOwnerUid.isNullOrBlank()) {
                try {
                    readStateStore.syncLoadedFeedWithNewFlags(
                        effectiveOwnerUid,
                        keyedItems.map { (key, item) -> key to item.isNew },
                        expectedServerNewCount = expectedServerNewCount,
                        excludeKnownUnread = before.needsReconciliation,
                        allowFallback = !wasPartial,
                        versions = versions,
                        confirmedNewFlags = page.meta.hasCompleteNotifyCounts && page.meta.promptCounts.thread > 0 &&
                            before.suppressedServerNotifyCount == 0,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (_: IOException) {
                    null
                }
            } else null
            val persisted = merge?.state
            val readSet = persisted?.readKeys?.toSet() ?: before.readKeys
            val unreadSet = persisted?.unreadKeys?.toSet()
                ?: (before.localUnreadKeys + keyedItems.filterValues { it.isNew }.keys) - readSet
            val stale = merge?.stale.orEmpty()
            val previous = if (stale.isEmpty()) emptyMap() else before.loadedEntries.associateBy { it.key }
            val entries = feed.mapNotNull { entry ->
                when {
                    entry.key in stale -> previous[entry.key]
                    entry.key in unreadSet -> entry
                    else -> entry.copy(isRead = true)
                }
            } + before.loadedEntries.filter { it.key in unreadSet && it.key !in keyedItems }
            val resolved = merge?.resolved ?: keyedItems.keys.count { key ->
                key in unreadSet && (!before.needsReconciliation || key !in before.localUnreadKeys)
            }

            val committed = synchronized(stateLock) {
                if (!isGenerationCurrent(currentGen) || !notifyPages.isCurrent(version)) {
                    false
                } else {
                    val changedHeader = state.lastServerNotifyCount != before.lastServerNotifyCount
                    val remainingHeader = when {
                        changedHeader -> state.lastServerNotifyCount
                        confirmedEmpty || resolved >= expectedServerNewCount -> 0
                        before.needsReconciliation -> expectedServerNewCount - resolved
                        else -> expectedServerNewCount
                    }
                    // A partial response protects the unresolved count against ordinary page headers.
                    // The next complete poll may reconcile it without waiting out a failed-GET timeout.
                    partialNotice = remainingHeader > 0
                    pendingNoticeSince = null
                    updateStateLocked(
                        state.copy(
                            activeOwnerUid = state.activeOwnerUid ?: effectiveOwnerUid,
                            hydratedOwnerUid = effectiveOwnerUid ?: state.hydratedOwnerUid,
                            readKeys = readSet,
                            localUnreadKeys = unreadSet,
                            loadedEntries = entries,
                            // A short feed is not proof that all header-only notifications were loaded.
                            lastServerNotifyCount = remainingHeader,
                            sawZeroHeader = if (remainingHeader == 0) zeroHeader else changedHeader || before.needsReconciliation,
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

    override suspend fun markNotificationRead(key: String) = markRead(key, unreadGeneration.value, null)

    override suspend fun markNotificationRead(entry: NotifyEntry, generation: Long?) {
        if (!entry.isRead) markRead(entry.key, generation, entry)
    }

    private suspend fun markRead(key: String, generation: Long?, expected: NotifyEntry?) {
        val trimmedKey = key.trim()
        if (trimmedKey.isEmpty()) return

        withContext(NonCancellable) {
            val (ownerUid, gen) = ensureAccountSynchronized()
            if (generation != gen) return@withContext
            storeMutex.withLock {
                syncAccountChangeIfNeeded()
                if (!isGenerationCurrent(gen)) return@withLock
                // 详情页实际显示时再核对，不能用旧页回执清掉刚合并进来的新回复。
                if (expected != null && synchronized(stateLock) {
                    state.loadedEntries.none { it.key == trimmedKey && !it.isRead && it.eventVersion == expected.eventVersion }
                }) return@withLock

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
                    updateStateLocked(
                        state.copy(
                            readKeys = newReadKeys,
                            localUnreadKeys = newUnreadKeys,
                            loadedEntries = newEntries,
                            lastServerNotifyCount = state.serverCountAfterReading(if (wasUnread) 1 else 0),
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
            needsReconciliation = state.needsReconciliation,
            versions = state.loadedEntries.unreadVersions(),
        )
    }

    override suspend fun markAllNotificationsRead() {
        markNotificationsRead(unreadBatchForMarking())
    }

    override suspend fun markNotificationsRead(batch: NotificationReadBatch): Boolean {
        val (owner, gen) = ensureAccountSynchronized()
        if (owner == null || owner != batch.ownerUid || gen != batch.generation) return false
        var versions = batch.versions
        val requested = if (!batch.partial && batch.expected > batch.keys.size) {
            // Do not clear a header count on trust. If the detail snapshot has changed or is
            // partial, leave it visible so the user can review it before confirming again.
            val result = getNotifications(AccessPriority.UserExplicit)
            if (result !is MessageResult.Success || !isGenerationCurrent(gen)) return false
            val loaded = result.data.entries.filterNot { it.isRead }.mapTo(mutableSetOf()) { it.key }
            // A newly resolved row wasn't in the list the user confirmed. Show it first.
            if (batch.needsReconciliation || loaded.size != batch.expected || !loaded.containsAll(batch.keys)) return false
            versions = versions + result.data.entries.unreadVersions().filterKeys { it !in batch.keys }
            loaded
        } else batch.keys
        if (requested.isEmpty()) return notifyUnreadCount.value == 0

        return withContext(NonCancellable) {
            storeMutex.withLock {
                if (!isGenerationCurrent(gen)) return@withLock false
                val keys = synchronized(stateLock) {
                    val current = state.loadedEntries.unreadVersions()
                    requested.filterTo(mutableSetOf()) { it in state.localUnreadKeys && current[it] == versions[it] }
                }
                if (keys.isEmpty()) return@withLock notifyUnreadCount.value == 0
                val confirmedAll = !batch.partial && keys.size == requested.size
                val persisted = try {
                    if (confirmedAll) readStateStore.markAllRead(owner, keys, batch.serverCount, nowMs())
                    else readStateStore.markRead(owner, keys)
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
                            lastServerNotifyCount = if (confirmedAll) state.lastServerNotifyCount
                            else state.serverCountAfterReading(keys.size),
                            suppressedServerNotifyCount = if (confirmedAll) batch.serverCount else state.suppressedServerNotifyCount,
                        ),
                    )
                    if (batch.partial) keys.size == requested.size else state.notifyUnreadCount == 0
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
        val skippedRows = doc.select("ul.pm_list > li").size > page.items.size
        val confirmedEmpty = doc.selectFirst(".nodata") != null
        if ((!page.hasContainer && !confirmedEmpty) ||
            (poll && initialSmsCount > 0 && items.isEmpty() && !confirmedEmpty && !page.meta.hasPmCount) ||
            (items.isEmpty() && (prompts.pm > 0 || doc.selectFirst("ul.pm_list li") != null)) ||
            items.any { it.uid.isBlank() } || (poll && skippedRows)
        ) return MessageResult.Error("未获取到完整的未读短消息列表")

        val hasNotifyPrompt = page.meta.hasCompleteNotifyCounts
        val clearSuppression = synchronized(stateLock) {
            if (!isGenerationCurrent(gen)) return MessageResult.AuthRequired()
            if (!smsPages.isCurrent(version)) return MessageResult.Error("短消息已更新，请重试")
            // Opening the sheet is not a read receipt. Only a poll can confirm an empty inbox.
            if ((!poll && items.isEmpty() && state.smsUnreadCount > 0) ||
                (state.smsUnreadCount > initialSmsCount && state.smsUnreadCount > maxOf(items.size, prompts.pm))
            ) return MessageResult.Error("短消息已更新，请重试")
            // A PM header must never undo a concurrent notice load or mark-read action.
            val useHeader = poll && notifyRevision == notifyVersion && (hasNotifyPrompt || prompts.notifyTotal > state.lastServerNotifyCount)
            val serverCount = if (useHeader) notifyCountFromHeaderLocked(prompts, poll = true) else state.lastServerNotifyCount
            val clear = useHeader && serverCount == 0 && state.suppressedServerNotifyCount > 0
            val summaries = items.associate { item ->
                val uid = item.uid.trim()
                uid to item.summary.trim().ifBlank { state.smsSummaries[uid].orEmpty() }
            }
            // A sheet can enrich a poll, but a partial list cannot confirm that a missing
            // conversation was read elsewhere. Keep known peers until the next complete poll.
            val partial = !poll && (skippedRows || items.size < state.smsUnreadCount ||
                !summaries.keys.containsAll(state.unreadSmsUids))
            val peers = if (partial) state.smsSummaries + summaries else summaries
            updateStateLocked(
                state.copy(
                    smsSummaries = peers,
                    smsUnreadCount = maxOf(peers.size, prompts.pm, if (partial) state.smsUnreadCount else 0),
                    lastServerNotifyCount = serverCount,
                    sawZeroHeader = state.sawZeroHeader || (useHeader && serverCount == 0),
                    suppressedServerNotifyCount = if (clear) 0 else state.suppressedServerNotifyCount,
                ),
            )
            clear
        }
        if (clearSuppression) clearSuppressedServerCountSafely(currentUid, gen)
        return MessageResult.Success(page.copy(items = items))
    }

    private fun notifyCountFromHeaderLocked(prompts: PromptCounts, poll: Boolean = false): Int {
        val count = prompts.notifyTotal.coerceAtLeast(0)
        // notice.php may reset the header even if its response was lost. Allow one normal poll
        // interval for retry. A valid detail page settles it sooner, including an empty inbox.
        val retrying = pendingNoticeSince?.let {
            snapshotClockMs() - it <= ForegroundUnreadPoller.FOREGROUND_POLL_INTERVAL_MS
        } == true
        if (count < state.lastServerNotifyCount && state.effectiveServerNotifyCount > 0 &&
            (notifyPages.isLoading() || retrying || (partialNotice && !poll))
        ) {
            return state.lastServerNotifyCount
        }
        if (count != state.lastServerNotifyCount) pendingNoticeSince = null
        if (count == 0) partialNotice = false
        return count
    }

    override fun unreadRevision(): UnreadRevision = synchronized(stateLock) {
        syncAccountChangeIfNeeded()
        UnreadRevision(state.accountGeneration, notifyRevision, smsRevision)
    }

    override fun updateFromPageMeta(promptCounts: PromptCounts) = updateFromPageMeta(promptCounts, null, true)

    override fun updateFromPageMeta(promptCounts: PromptCounts, revision: UnreadRevision?, complete: Boolean) {
        syncAccountChangeIfNeeded()
        var clearRequest: Pair<String, Long>? = null
        synchronized(stateLock) {
            if (state.activeOwnerUid == null && state.hasSignedOut) return
            if (revision != null && revision.generation != state.accountGeneration) return
            val useNotice = (revision == null || revision.notices == notifyRevision) &&
                (complete || promptCounts.notifyTotal > state.lastServerNotifyCount)
            val serverNotify = if (useNotice) notifyCountFromHeaderLocked(promptCounts) else state.lastServerNotifyCount
            val shouldClearPersisted = serverNotify == 0 && state.suppressedServerNotifyCount > 0
            val ownerUid = state.activeOwnerUid
            if (shouldClearPersisted && !ownerUid.isNullOrBlank()) {
                clearRequest = ownerUid to state.accountGeneration
            }
            val nextSuppressed = if (serverNotify == 0) 0 else state.suppressedServerNotifyCount
            val nextSmsCount = if (promptCounts.pm > 0 && (revision == null || revision.sms == smsRevision)) {
                maxOf(state.smsUnreadCount, promptCounts.pm)
            } else {
                state.smsUnreadCount
            }
            if (nextSmsCount != state.smsUnreadCount) smsPages.dropSnapshot()
            updateStateLocked(
                state.copy(
                    lastServerNotifyCount = serverNotify,
                    sawZeroHeader = state.sawZeroHeader || (useNotice && serverNotify == 0),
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
            if (item.isNew) item else item.copy(isNew = true, summary = summaries[uid].orEmpty().ifBlank { item.summary })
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
        }
    }

    override suspend fun postNotificationIfChanged(
        snapshot: UnreadSnapshot,
        updateExisting: () -> Unit,
        submit: () -> Boolean,
    ): Boolean {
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
        val summaryHashes = batch.smsSummaries.entries.asSequence()
            .filter { it.value.isNotBlank() }.sortedBy { it.key }
            .joinToString(",") { it.key + ":" + it.value.trim().hashCode() }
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
            append('|')
            append(summaryHashes)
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
            val previous = current?.lastNotifiedFingerprint.orEmpty()
            if (previous == fingerprint || !batchCurrent()) return@withLock false
            val shouldPost = hasNewAlert(previous, snapshot, batch)
            if (shouldPost) {
                if (!submit()) return@withLock false
            } else {
                updateExisting()
            }
            if (!batchCurrent()) return@withLock false
            // Advance the comparison baseline even when only resolving IDs or reading a subset.
            try {
                readStateStore.updateLastNotifiedFingerprint(effectiveUid, fingerprint)
            } catch (_: IOException) {
            }
            shouldPost
        }
    }

    private fun hasNewAlert(previous: String, snapshot: UnreadSnapshot, batch: InternalState): Boolean {
        val parts = previous.split('|')
        if (parts.size !in 6..7) return true
        fun ids(value: String) = if (value.isEmpty()) emptySet() else value.split(',').toSet()
        val oldSmsCount = parts[0].toIntOrNull() ?: return true
        val oldNotifyCount = parts[4].toIntOrNull() ?: return true
        if (hasNewUnread(snapshot.smsUnreadCount, batch.unreadSmsUids, oldSmsCount, ids(parts[1])) ||
            hasNewUnread(snapshot.notifyUnreadCount, batch.localUnreadKeys, oldNotifyCount, ids(parts[5]))
        ) return true
        // More than one peer: the aggregate notification has no single preview, but a peer
        // can still receive new mail without changing the number of unread conversations.
        if (parts.size == 7 && parts[6].isNotEmpty()) {
            for (token in parts[6].split(',')) {
                val text = batch.smsSummaries[token.substringBefore(':')] ?: continue
                if (text.isNotBlank() && text.trim().hashCode().toString() != token.substringAfter(':')) return true
            }
        }
        val sms = snapshot.latestUnreadSms ?: return false
        return parts[2] == sms.uid.trim() && parts[3].isNotEmpty() && sms.summary.isNotBlank() &&
            parts[3] != sms.summary.trim().hashCode().toString()
    }

    override suspend fun clearNotificationAlertWatermark() {
        val (ownerUid, gen) = ensureAccountSynchronized()
        val effectiveUid = ownerUid ?: synchronized(stateLock) { state.activeOwnerUid }
        if (effectiveUid.isNullOrBlank()) return
        clearWatermarkIfEmpty(effectiveUid, gen)
    }

    private suspend fun clearWatermarkIfEmpty(effectiveUid: String, gen: Long) {
        storeMutex.withLock {
            val clear = synchronized(stateLock) {
                isGenerationCurrent(gen) && state.activeOwnerUid == effectiveUid &&
                    state.smsUnreadCount == 0 && state.notifyUnreadCount == 0
            }
            if (!clear) return@withLock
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
            val serverChanged = server != null && server != newServer
            server = newServer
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
                    pendingNoticeSince = null
                    partialNotice = false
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
            next.lastServerNotifyCount != state.lastServerNotifyCount || next.suppressedServerNotifyCount != state.suppressedServerNotifyCount ||
            next.loadedEntries !== state.loadedEntries && next.loadedEntries != state.loadedEntries
        ) {
            notifyRevision++
            notifyPages.dropSnapshot()
        }
        if (next.smsUnreadCount != state.smsUnreadCount || next.smsSummaries != state.smsSummaries) smsRevision++
        val clear = next.accountGeneration == state.accountGeneration &&
            next.smsUnreadCount == 0 && next.notifyUnreadCount == 0 &&
            (state.smsUnreadCount > 0 || state.notifyUnreadCount > 0)
        state = next
        if (clear && next.activeOwnerUid != null) scope.launch {
            clearWatermarkIfEmpty(next.activeOwnerUid, next.accountGeneration)
        }
        generation.value = next.accountGeneration
        pill.update(
            next.activeOwnerUid, next.accountGeneration, next.smsUnreadCount, next.notifyUnreadCount,
            next.smsSummaries, next.localUnreadKeys,
        )
        _smsUnreadCount.value = next.smsUnreadCount
        val previousPeers = _unreadSmsPeers.value
        if (previousPeers.ownerUid != next.activeOwnerUid || previousPeers.summaries != next.smsSummaries ||
            previousPeers.count != next.smsUnreadCount
        ) _unreadSmsPeers.value = UnreadSmsPeers(next.activeOwnerUid, next.smsSummaries, next.smsUnreadCount)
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
