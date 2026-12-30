package net.jejer.hipda.data.message

import java.io.IOException
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.jejer.hipda.data.auth.AuthRepository
import net.jejer.hipda.data.auth.AuthRequiredException
import net.jejer.hipda.data.auth.ForumHtmlResponse
import net.jejer.hipda.data.auth.ForumHttpClient
import net.jejer.hipda.data.auth.ForumHttpException
import net.jejer.hipda.data.network.access.AccessPriority
import net.jejer.hipda.data.network.access.ChallengeAbandonedException
import net.jejer.hipda.data.network.access.ChallengeIncompleteException
import net.jejer.hipda.data.network.access.ChallengeRejectedException
import net.jejer.hipda.data.settings.SettingsRepository
import net.jejer.hipda.di.ApplicationScope
import net.jejer.hipda.parser.common.DiscuzCommonParser
import net.jejer.hipda.parser.common.DiscuzUrlHelper
import net.jejer.hipda.parser.message.SmsConversationItem
import net.jejer.hipda.parser.message.SmsDetailPage
import net.jejer.hipda.parser.message.SmsListPage
import net.jejer.hipda.parser.message.SmsParser
import net.jejer.hipda.parser.message.SmsSendResult

@Singleton
class DefaultSmsRepository internal constructor(
    private val forumHttpClient: ForumHttpClient,
    private val settingsRepository: SettingsRepository,
    private val authRepository: AuthRepository,
    private val notifyRepository: NotifyRepository,
    private val nowMs: () -> Long,
    private val scope: CoroutineScope,
    private val previewStore: SmsPreviewStore,
) : SmsRepository {

    @Inject
    constructor(
        forumHttpClient: ForumHttpClient,
        settingsRepository: SettingsRepository,
        authRepository: AuthRepository,
        notifyRepository: NotifyRepository,
        previewStore: SmsPreviewStore,
        @ApplicationScope scope: CoroutineScope,
    ) : this(
        forumHttpClient = forumHttpClient,
        settingsRepository = settingsRepository,
        authRepository = authRepository,
        notifyRepository = notifyRepository,
        nowMs = System::currentTimeMillis,
        scope = scope,
        previewStore = previewStore,
    )

    private val sendMutex = Mutex()
    private val cooldownLock = Any()
    // A response started before a send/clear must not overwrite or resurrect that preview.
    private val previewVersion = AtomicLong()
    private val readVersion = AtomicLong()
    private class NamedSend(val owner: String, val username: String, val preview: SmsLastMessagePreview)
    private val namedSend = AtomicReference<NamedSend?>()

    @Volatile
    private var cooldownOwnerUid: String? = authRepository.currentAccount.value?.uid

    private val _cooldownUntilMs = MutableStateFlow(0L)
    override val cooldownUntilMs: StateFlow<Long> = _cooldownUntilMs.asStateFlow()

    init {
        scope.launch {
            authRepository.currentAccount
                .map { it?.uid }
                .distinctUntilChanged()
                .conflate()
                .collect {
                    syncCooldownAccount()
                }
        }
        scope.launch {
            // savedAccounts starts empty while credentials hydrate. Don't wipe the store on startup.
            var hydrated = false
            authRepository.savedAccounts.map { accounts -> accounts.map { it.uid }.toSet() }
                .distinctUntilChanged().collect { owners ->
                    if (owners.isNotEmpty()) hydrated = true
                    if (hydrated) previewStore.retainAccounts(owners)
                }
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override fun observePreviews(accountUid: String): Flow<Map<String, SmsLastMessagePreview>> =
        authRepository.currentAccount.map { it?.uid }.distinctUntilChanged().flatMapLatest { active ->
            if (accountUid.isNotBlank() && active == accountUid) previewStore.observe(accountUid)
            else flowOf(emptyMap())
        }

    override fun getRemainingCooldownSeconds(): Int {
        syncCooldownAccount()
        return computeRemainingCooldownSeconds(
            nowMs = nowMs(),
            cooldownUntilMs = _cooldownUntilMs.value,
        )
    }

    override suspend fun getConversations(
        unreadOnly: Boolean,
        priority: AccessPriority,
    ): MessageResult<SmsListPage> {
        val accountUidAtStart = authRepository.currentAccount.value?.uid
        val version = previewVersion.get()
        val generation = notifyRepository.unreadGeneration?.value
        val readAtStart = readVersion.get()
        val revision = notifyRepository.unreadRevision()
        if (unreadOnly) notifyRepository.getUnreadSmsPage(priority)?.let { return it }
        val path = if (unreadOnly) NEW_PM_PATH else PRIVATE_PM_PATH
        val response = try {
            forumHttpClient.getHtml(
                relativePath = path,
                priority = priority,
                requireAuth = true,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return mapExceptionToMessageResult(e)
        }

        val doc = response.parsedDocumentOrParse()
        val page = SmsParser.parseSmsList(doc)
        val siteError = page.meta.errorMessage
        if (!page.hasContainer && !siteError.isNullOrBlank()) {
            return MessageResult.Error(siteError)
        }

        if (generation != notifyRepository.unreadGeneration?.value || !shouldSyncForAccount(accountUidAtStart, page.meta.session.uid)) {
            return MessageResult.AuthRequired()
        }
        if (readVersion.get() != readAtStart) return MessageResult.Error("短消息已更新，请刷新")
        val merged = if (unreadOnly) {
            notifyRepository.updateSmsUnreadState(page.items.map { it.uid }.toSet(), page.items.size)
            page
        } else notifyRepository.mergeSmsList(page)
        notifyRepository.updateFromPageMeta(page.meta.promptCounts.copy(pm = 0), revision, page.meta.hasCompleteNotifyCounts)
        val owner = accountUidAtStart ?: page.meta.session.uid
        if (owner != null && owner == authRepository.currentAccount.value?.uid) {
            cacheList(owner, merged.items, unreadOnly, version, generation)
        }
        if (generation != notifyRepository.unreadGeneration?.value) return MessageResult.AuthRequired()
        return MessageResult.Success(merged)
    }

    private suspend fun cacheList(owner: String, items: List<SmsConversationItem>, unreadOnly: Boolean, version: Long, generation: Long?) {
        val now = nowMs()
        val previews = items.distinctBy { it.uid }.mapNotNull { item ->
            val snippet = SmsParser.plainPreview(item.summary).ifEmpty { return@mapNotNull null }
            SmsLastMessagePreview(item.uid, item.time, snippet, isMine = false, updatedAtMs = now)
        }.toMutableList()
        // Sending by username does not return a peer UID. Resolve it only on the regular list
        // refresh, never by guessing from an avatar or fetching another conversation.
        val sent = namedSend.get()
        if (!unreadOnly && sent?.owner == owner && version == previewVersion.get() && namedSend.compareAndSet(sent, null)) {
            val match = items.singleOrNull { it.author == sent.username }
            if (match != null && !match.isNew && match.summary.isBlank() && now - sent.preview.updatedAtMs in 0L..60_000L) {
                previews += sent.preview.copy(peerUid = match.uid)
            }
        }
        previewStore.put(owner, previews, fromList = true) {
            owner == authRepository.currentAccount.value?.uid && version == previewVersion.get() &&
                generation == notifyRepository.unreadGeneration?.value
        }
    }

    override suspend fun getConversationDetail(
        uid: String,
        priority: AccessPriority,
    ): MessageResult<SmsDetailPage> = loadDetail(uid, priority, previewOwner = null)

    override suspend fun backfillPreview(accountUid: String, item: SmsConversationItem) {
        if (item.isNew || item.summary.isNotBlank() || item.uid.isBlank() || item.uid.any { it !in '0'..'9' }) return
        if (!canBackfill(accountUid, item.uid)) return
        if (previewStore.observe(accountUid).first()[item.uid]?.lastMessageTime == item.time) return
        loadDetail(item.uid, AccessPriority.BackgroundSilent, previewOwner = accountUid)
    }

    private fun canBackfill(owner: String, peer: String): Boolean =
        owner.isNotBlank() && owner == authRepository.currentAccount.value?.uid &&
            notifyRepository.canBackfillSmsPreview(owner, peer)

    private suspend fun loadDetail(
        uid: String,
        priority: AccessPriority,
        previewOwner: String?,
    ): MessageResult<SmsDetailPage> {
        val trimmedUid = uid.trim()
        if (trimmedUid.isEmpty()) {
            return MessageResult.Error("无效的用户编号")
        }

        val accountUidAtStart = authRepository.currentAccount.value?.uid
        val generation = notifyRepository.unreadGeneration?.value
        val version = previewVersion.get()
        val revision = notifyRepository.unreadRevision()
        val encodedUid = encodeQueryValue(trimmedUid)
        val avatarBaseUrl = DiscuzUrlHelper.avatarBaseUrl(settingsRepository.settings.first().forumServer)
        currentCoroutineContext().ensureActive()
        if (previewOwner != null && !canBackfill(previewOwner, trimmedUid)) return MessageResult.AuthRequired()
        val response = try {
            forumHttpClient.getHtml(
                relativePath = "pm.php?daterange=5&uid=$encodedUid",
                priority = priority,
                requireAuth = true,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return mapExceptionToMessageResult(e)
        }

        val doc = response.parsedDocumentOrParse()
        val page = SmsParser.parseSmsDetail(doc, avatarBaseUrl = avatarBaseUrl)
        val siteError = page.meta.errorMessage
        if (!page.hasContainer && !siteError.isNullOrBlank()) {
            return MessageResult.Error(siteError)
        }

        currentCoroutineContext().ensureActive()
        if (generation != notifyRepository.unreadGeneration?.value ||
            !shouldSyncForAccount(accountUidAtStart, page.myUid) || !shouldSyncForAccount(accountUidAtStart, page.meta.session.uid)) {
            return MessageResult.AuthRequired()
        }
        if (previewOwner == null && page.messages.isNotEmpty()) {
            readVersion.incrementAndGet()
            notifyRepository.markSmsConversationRead(
                uid = trimmedUid,
                hadUnreadMessages = page.messages.any { it.isNew },
            )
            notifyRepository.updateFromPageMeta(page.meta.promptCounts.copy(pm = 0), revision, page.meta.hasCompleteNotifyCounts)
        }
        val owner = accountUidAtStart ?: page.myUid
        val last = page.messages.lastOrNull()
        if (owner != null && last != null && (last.isMine || last.uid.isBlank() || last.uid == trimmedUid)) {
            val snippet = SmsParser.detailPreview(last.contentHtml)
            val preview = SmsLastMessagePreview(trimmedUid, last.time, snippet, last.isMine, nowMs())
            previewStore.put(owner, listOf(preview)) {
                owner == authRepository.currentAccount.value?.uid && version == previewVersion.get() &&
                    generation == notifyRepository.unreadGeneration?.value &&
                    (previewOwner == null || canBackfill(previewOwner, trimmedUid))
            }
        }
        return MessageResult.Success(page)
    }

    override suspend fun sendSms(
        uid: String?,
        username: String?,
        message: String,
        priority: AccessPriority,
    ): SmsSendOutcome {
        val normalizedUid = uid?.trim()?.ifEmpty { null }
        val normalizedUsername = username?.trim()?.ifEmpty { null }
        if (message.isBlank()) {
            return SmsSendOutcome.Rejected("短消息内容不能为空")
        }
        if (normalizedUid == null && normalizedUsername == null) {
            return SmsSendOutcome.Rejected("收件人不能为空")
        }

        return sendMutex.withLock {
            val activeUidAtStart = syncCooldownAccount()

            val remainingSeconds = computeRemainingCooldownSeconds(
                nowMs = nowMs(),
                cooldownUntilMs = _cooldownUntilMs.value,
            )
            if (remainingSeconds > 0) {
                return@withLock SmsSendOutcome.CooldownActive(remainingSeconds)
            }

            val encodedUid = normalizedUid?.let(::encodeQueryValue).orEmpty()
            val prefetchResponse = try {
                forumHttpClient.getHtml(
                    relativePath = "pm.php?daterange=1&uid=$encodedUid",
                    priority = priority,
                    requireAuth = true,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return@withLock mapExceptionToSendOutcome(e)
            }

            val formhash = DiscuzCommonParser.parseFormhash(prefetchResponse.parsedDocumentOrParse())
            if (!shouldSyncForAccount(activeUidAtStart, prefetchResponse.meta.session.uid)) {
                return@withLock SmsSendOutcome.AuthRequired()
            }
            if (formhash.isNullOrBlank()) {
                return@withLock SmsSendOutcome.FormhashMissing
            }

            val postPath = if (normalizedUid != null) {
                "pm.php?action=send&pmsubmit=yes&infloat=yes&inajax=1&uid=$encodedUid"
            } else {
                "pm.php?action=send&pmsubmit=yes&infloat=yes&inajax=1"
            }

            fun sendFields(hash: String) = buildList {
                add("formhash" to hash)
                add("lastdaterange" to nowMs().toString())
                add("handlekey" to HANDLE_KEY_PM_REPLY)
                add("message" to message)
                if (normalizedUid == null && normalizedUsername != null) add("msgto" to normalizedUsername)
            }

            val epochBeforePost = authRepository.sessionEpoch
            val postResponse = try {
                forumHttpClient.postGbkForm(
                    relativePath = postPath,
                    fields = sendFields(formhash),
                    priority = priority,
                    requireAuth = true,
                    isUnauthenticated = ::isSmsAjaxUnauthenticated,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return@withLock mapExceptionToSendOutcome(e)
            }

            var parsed = SmsParser.parseSmsSendResult(postResponse.html)
            if (parsed is SmsSendResult.Failed &&
                authRepository.sessionEpoch != epochBeforePost &&
                authRepository.currentAccount.value?.uid == activeUidAtStart
            ) {
                val retryPrefetch = try {
                    forumHttpClient.getHtml(
                        relativePath = "pm.php?daterange=1&uid=$encodedUid",
                        priority = priority,
                        requireAuth = true,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    return@withLock mapExceptionToSendOutcome(e)
                }
                val freshFormhash = DiscuzCommonParser.parseFormhash(retryPrefetch.parsedDocumentOrParse())
                if (!freshFormhash.isNullOrBlank()) {
                    val retryResponse = try {
                        forumHttpClient.postGbkForm(
                            relativePath = postPath,
                            fields = sendFields(freshFormhash),
                            priority = priority,
                            requireAuth = true,
                            isUnauthenticated = ::isSmsAjaxUnauthenticated,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        return@withLock mapExceptionToSendOutcome(e)
                    }
                    parsed = SmsParser.parseSmsSendResult(retryResponse.html)
                }
            }

            when (val result = parsed) {
                SmsSendResult.Success -> {
                    val sentAt = nowMs()
                    synchronized(cooldownLock) {
                        val currentUid = authRepository.currentAccount.value?.uid
                        if (activeUidAtStart == null || currentUid == activeUidAtStart) {
                            cooldownOwnerUid = currentUid
                            _cooldownUntilMs.value = sentAt + SMS_COOLDOWN_MS
                        }
                    }
                    val owner = activeUidAtStart ?: prefetchResponse.meta.session.uid
                    if (owner != null && owner == authRepository.currentAccount.value?.uid) {
                        val version = previewVersion.incrementAndGet()
                        val time = SMS_TIME.format(Instant.ofEpochMilli(sentAt).atZone(ZoneId.systemDefault()))
                        val preview = SmsLastMessagePreview(normalizedUid.orEmpty(), time, SmsParser.plainPreview(message), true, sentAt)
                        if (normalizedUid != null) {
                            previewStore.put(owner, listOf(preview)) {
                                owner == authRepository.currentAccount.value?.uid && version == previewVersion.get()
                            }
                        } else if (normalizedUsername != null) {
                            namedSend.set(NamedSend(owner, normalizedUsername, preview))
                        }
                    }
                    SmsSendOutcome.Sent
                }

                is SmsSendResult.Failed -> SmsSendOutcome.Rejected(result.message)
            }
        }
    }

    override suspend fun clearConversation(
        uid: String,
        priority: AccessPriority,
    ): SmsClearOutcome {
        val trimmedUid = uid.trim()
        if (trimmedUid.isEmpty()) {
            return SmsClearOutcome.Rejected("无效的用户编号")
        }

        val accountUidAtStart = authRepository.currentAccount.value?.uid
        val generation = notifyRepository.unreadGeneration?.value
        val encodedUid = encodeQueryValue(trimmedUid)
        val response = try {
            forumHttpClient.getHtml(
                relativePath = "pm.php?action=del&uid=$encodedUid&filter=privatepm",
                priority = priority,
                requireAuth = true,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: AuthRequiredException) {
            return SmsClearOutcome.AuthRequired(reason = e.reason)
        } catch (e: ChallengeIncompleteException) {
            return SmsClearOutcome.ChallengeRequired(cooldownUntilMs = e.cooldownUntilMs, rejected = false)
        } catch (e: ChallengeRejectedException) {
            return SmsClearOutcome.ChallengeRequired(cooldownUntilMs = e.cooldownUntilMs, rejected = true)
        } catch (e: ChallengeAbandonedException) {
            return SmsClearOutcome.Error(message = e.message ?: "安全验证已放弃", cause = e)
        } catch (e: ForumHttpException) {
            return SmsClearOutcome.Error(message = e.message ?: "清空对话失败", cause = e)
        } catch (e: IOException) {
            return SmsClearOutcome.Error(message = e.message ?: "网络请求失败", cause = e)
        }

        val errorMessage = response.meta.errorMessage
        if (!errorMessage.isNullOrBlank()) {
            return SmsClearOutcome.Rejected(errorMessage)
        }

        if (generation != notifyRepository.unreadGeneration?.value) return SmsClearOutcome.AuthRequired()
        if (shouldSyncForAccount(accountUidAtStart, response.meta.session.uid)) {
            readVersion.incrementAndGet()
            notifyRepository.markSmsConversationRead(uid = trimmedUid, hadUnreadMessages = false)
            previewVersion.incrementAndGet()
            namedSend.set(null)
            (accountUidAtStart ?: response.meta.session.uid)?.let { previewStore.remove(it, trimmedUid) }
        }
        return SmsClearOutcome.Cleared
    }

    private fun shouldSyncForAccount(accountUidAtStart: String?, responseSessionUid: String?): Boolean {
        val currentUid = authRepository.currentAccount.value?.uid
        if (accountUidAtStart != null) {
            return currentUid == accountUidAtStart && (responseSessionUid == null || responseSessionUid == currentUid)
        }
        return currentUid == null || responseSessionUid == null || responseSessionUid == currentUid
    }

    /**
     * Reads [AuthRepository.currentAccount] inside [cooldownLock] so a lagging collector frame
     * from cold start (`null`) can never wipe an active cooldown after the account has hydrated.
     */
    private fun syncCooldownAccount(): String? = synchronized(cooldownLock) {
        val currentUid = authRepository.currentAccount.value?.uid
        val previousUid = cooldownOwnerUid
        if (previousUid == null) {
            cooldownOwnerUid = currentUid
        } else if (previousUid != currentUid) {
            namedSend.set(null)
            previewVersion.incrementAndGet()
            cooldownOwnerUid = currentUid
            _cooldownUntilMs.value = 0L
        }
        currentUid
    }

    private fun mapExceptionToSendOutcome(e: Exception): SmsSendOutcome = when (e) {
        is AuthRequiredException -> SmsSendOutcome.AuthRequired(reason = e.reason)
        is ChallengeIncompleteException -> SmsSendOutcome.ChallengeRequired(
            cooldownUntilMs = e.cooldownUntilMs,
            rejected = false,
        )

        is ChallengeRejectedException -> SmsSendOutcome.ChallengeRequired(
            cooldownUntilMs = e.cooldownUntilMs,
            rejected = true,
        )

        is ChallengeAbandonedException -> SmsSendOutcome.Error(
            message = e.message ?: "安全验证已放弃",
            cause = e,
        )

        is ForumHttpException -> SmsSendOutcome.Error(
            message = e.message ?: "短消息发送失败",
            cause = e,
        )

        is IOException -> SmsSendOutcome.Error(
            message = e.message ?: "网络请求失败",
            cause = e,
        )

        else -> SmsSendOutcome.Error(
            message = e.message ?: "短消息发送失败",
            cause = e,
        )
    }

    private fun encodeQueryValue(raw: String): String = URLEncoder.encode(raw, "UTF-8")

    companion object {
        const val SMS_COOLDOWN_MS: Long = 15_000L
        private const val PRIVATE_PM_PATH = "pm.php?filter=privatepm"
        private const val NEW_PM_PATH = "pm.php?filter=newpm"
        private const val HANDLE_KEY_PM_REPLY = "pmreply"

        private val UNAUTH_AJAX_MARKERS: List<String> = listOf(
            "您还未登录",
            "您尚未登录",
            "尚未登录",
            "请先登录",
            "您需要先登录",
        )
        private const val LOGGED_IN_NOPERM_MARKER = "您已经登录"

        internal fun computeRemainingCooldownSeconds(nowMs: Long, cooldownUntilMs: Long): Int {
            val remainingMs = cooldownUntilMs - nowMs
            if (remainingMs <= 0L) return 0
            return ((remainingMs + 999L) / 1_000L).toInt()
        }

        /**
         * Custom `isUnauthenticated` predicate for `pm.php?action=send...&inajax=1` XML responses.
         *
         * Returns `false` immediately for [SmsSendResult.Success] so user message bodies echoed
         * inside `div.summary` can never falsely trigger a duplicate send, and returns `false` for
         * logged-in group-restricted `NOPERM` errors (`您已经登录` / bare `无权进行当前操作`).
         * Returns `true` only on explicit Discuz! unauthenticated XML errors or unexpected
         * logged-out HTML fallbacks.
         */
        internal fun isSmsAjaxUnauthenticated(response: ForumHtmlResponse): Boolean {
            val parsed = SmsParser.parseSmsSendResult(response.html)
            if (parsed is SmsSendResult.Success) {
                return false
            }
            val trimmed = response.html.trimStart()
            if (!trimmed.startsWith("<?xml", ignoreCase = true) &&
                trimmed.contains("id=\"umenu\"") &&
                !response.meta.session.isLoggedIn
            ) {
                return true
            }
            val errorText = (parsed as SmsSendResult.Failed).message
            if (errorText.contains(LOGGED_IN_NOPERM_MARKER)) {
                return false
            }
            return UNAUTH_AJAX_MARKERS.any { marker -> errorText.contains(marker) }
        }
    }
}
