package net.jejer.hipda.data.message

import kotlinx.coroutines.flow.StateFlow
import net.jejer.hipda.data.network.access.AccessPriority
import net.jejer.hipda.parser.common.PromptCounts
import net.jejer.hipda.parser.message.SmsListPage

/**
 * Repository for forum notifications, local per-item / mark-all read persistence, strictly
 * separated SMS vs notification unread badge streams, and `D9` background unread polling.
 */
interface NotifyRepository {

    val unreadPillBatch: StateFlow<UnreadPillBatch?>? get() = null

    /** Only acknowledge sections that were actually displayed, never a newer batch. */
    fun onUnreadBatchOpened(batchId: Long, sms: Boolean = true, notify: Boolean = true) {}

    /** Changes when the active owner, forum or login session changes. */
    val unreadGeneration: StateFlow<Long>? get() = null

    /** Shared newpm request for the poller and the quick sheet, if supported. */
    suspend fun getUnreadSmsPage(priority: AccessPriority): MessageResult<SmsListPage>? = null

    suspend fun getUnreadNotifications(priority: AccessPriority): MessageResult<NotifyFeed> =
        getNotifications(priority)

    /** Unread private message count (strictly separate from [notifyUnreadCount]). */
    val smsUnreadCount: StateFlow<Int>

    /** If a poll has reported new mail without identifying its peer, defer all speculative reads. */
    fun canBackfillSmsPreview(accountUid: String, peerUid: String): Boolean = smsUnreadCount.value == 0

    /** Unread forum notification count (strictly separate from [smsUnreadCount]). */
    val notifyUnreadCount: StateFlow<Int>

    /** Latest loaded notifications merged with persisted per-account read state. */
    val notifications: StateFlow<List<NotifyEntry>>

    /**
     * Loads `notice.php` (`requireAuth = true`) and merges with local read state without
     * automatically marking unopened notifications as read.
     */
    suspend fun getNotifications(
        priority: AccessPriority = AccessPriority.UserBlocking,
    ): MessageResult<NotifyFeed>

    /** Persists a single notification [key] as read and updates [notifications] and [notifyUnreadCount]. */
    suspend fun markNotificationRead(key: String)

    suspend fun markAllNotificationsRead()

    /** Capture on the tap, before scheduling anything that can suspend. */
    fun unreadBatchForMarking(): NotificationReadBatch = NotificationReadBatch(
        generation = unreadGeneration?.value,
        keys = notifications.value.filterNot { it.isRead }.mapTo(mutableSetOf()) { it.key },
        expected = notifyUnreadCount.value,
    )

    suspend fun markNotificationsRead(batch: NotificationReadBatch): Boolean {
        if (batch.generation != unreadGeneration?.value) return false
        markAllNotificationsRead()
        return notifyUnreadCount.value == 0
    }

    /**
     * Polls `pm.php?filter=newpm` (`requireAuth = true`), forwarding [priority] verbatim for `D9`.
     */
    suspend fun pollUnreadCounts(
        priority: AccessPriority = AccessPriority.UserBlocking,
    ): NotificationPollResult

    /**
     * Incrementally syncs header [PromptCounts] parsed by other pages without wiping unopened
     * local unread notifications.
     */
    fun updateFromPageMeta(promptCounts: PromptCounts)

    /** A privatepm page can omit both the red icon and peers outside its first page. */
    fun mergeSmsList(page: SmsListPage): SmsListPage {
        val unread = page.items.filter { it.isNew }.map { it.uid }.toSet()
        updateSmsUnreadState(unread, maxOf(unread.size, page.meta.promptCounts.pm))
        return page
    }

    /** Syncs unread SMS conversation UIDs and count observed from `pm.php` list loads. */
    fun updateSmsUnreadState(
        unreadConversationUids: Set<String>,
        unreadCount: Int = unreadConversationUids.size,
    )

    /** Marks the SMS conversation with [uid] read locally after opening or clearing it. */
    fun markSmsConversationRead(
        uid: String,
        hadUnreadMessages: Boolean = false,
    )

    /**
     * 校验本次后台轮询未读快照是否与上次已弹出系统通知不同；若变化则持久化新指纹并返回 `true`，
     * 若完全一致则返回 `false` 避免用户划掉通知后每 15 分钟重复轰炸。
     */
    suspend fun consumeNotificationAlertIfChanged(snapshot: UnreadSnapshot): Boolean =
        postNotificationIfChanged(snapshot) { true }

    /** The watermark belongs to the batch that actually reached NotificationManager. */
    suspend fun postNotificationIfChanged(snapshot: UnreadSnapshot, submit: () -> Boolean): Boolean = submit()

    /** 未读归零时清除已通知指纹，确保后续新消息/新提醒到来时立即触发通知。 */
    suspend fun clearNotificationAlertWatermark() {}
}

data class NotificationReadBatch(
    val generation: Long?,
    val keys: Set<String>,
    val expected: Int,
    val ownerUid: String? = null,
    val serverCount: Int = 0,
)
