package net.jejer.hipda.data.message

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Only the in-app pill uses these counts. Badges and notifications always use the repository. */
data class UnreadPillBatch(
    val id: Long,
    val accountUid: String,
    val smsUnreadCount: Int,
    val notifyUnreadCount: Int,
    val smsRevision: Long = id,
    val notifyRevision: Long = id,
)

/** Learning the identities behind an earlier count is not an arrival. */
internal fun hasNewUnread(count: Int, keys: Set<String>, oldCount: Int, oldKeys: Set<String>): Boolean =
    count > oldCount || keys.count { it !in oldKeys } > (oldCount - oldKeys.size).coerceAtLeast(0)

/** Accessed under the repository state lock. */
internal class UnreadPillTracker {
    private val visible = MutableStateFlow<UnreadPillBatch?>(null)
    val batch = visible.asStateFlow()
    private var nextId = 0L
    private var generation = -1L
    private var smsCount = 0
    private var notifyCount = 0
    private var smsSummaries = emptyMap<String, String>()
    private var notifyKeys = emptySet<String>()

    fun update(
        owner: String?, session: Long, sms: Int, notify: Int,
        summaries: Map<String, String>, keys: Set<String>,
    ) {
        val reset = session != generation || owner == null
        if (!reset && sms == smsCount && notify == notifyCount && summaries == smsSummaries && keys == notifyKeys) return
        val previous = visible.value.takeUnless { reset }
        val newSms = sms > 0 && (reset || hasNewUnread(sms, summaries.keys, smsCount, smsSummaries.keys) ||
            summaries.any { (uid, text) ->
                val old = smsSummaries[uid]
                !old.isNullOrBlank() && text.isNotBlank() && text != old
            })
        val newNotify = notify > 0 && (reset || hasNewUnread(notify, keys, notifyCount, notifyKeys))
        generation = session
        smsCount = if (owner == null) 0 else sms
        notifyCount = if (owner == null) 0 else notify
        smsSummaries = if (owner == null) emptyMap() else summaries
        notifyKeys = if (owner == null) emptySet() else keys
        val showSms = newSms || (previous?.smsUnreadCount ?: 0) > 0
        val showNotify = newNotify || (previous?.notifyUnreadCount ?: 0) > 0
        visible.value = if (owner == null || !(showSms && sms > 0 || showNotify && notify > 0)) null else {
            val id = if (previous == null || newSms || newNotify) ++nextId else previous.id
            UnreadPillBatch(
                id, owner, if (showSms) sms else 0, if (showNotify) notify else 0,
                smsRevision = if (newSms) id else previous?.smsRevision ?: id,
                notifyRevision = if (newNotify) id else previous?.notifyRevision ?: id,
            )
        }
    }

    fun opened(id: Long, sms: Boolean, notify: Boolean) {
        val current = visible.value?.takeIf { it.id == id } ?: return
        visible.value = current.copy(
            smsUnreadCount = if (sms) 0 else current.smsUnreadCount,
            notifyUnreadCount = if (notify) 0 else current.notifyUnreadCount,
        ).takeIf { it.smsUnreadCount > 0 || it.notifyUnreadCount > 0 }
    }
}
