package net.jejer.hipda.data.message

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import net.jejer.hipda.di.NotifyReadStateDataStore

/**
 * Per-account persisted read/unread notification state stored in the non-sensitive
 * `notify_read_state` Preferences DataStore.
 */
@Serializable
data class AccountNotifyReadState(
    /** Ordered recently-read notification keys (oldest first, newest last; capped at [NotifyReadStateStore.MAX_READ_KEYS]). */
    val readKeys: List<String> = emptyList(),
    /** Unopened notification keys from the last `notice.php` load (capped at [NotifyReadStateStore.MAX_UNREAD_KEYS]). */
    val unreadKeys: List<String> = emptyList(),
    /** Server prompt watermark suppressed by `markAllNotificationsRead()` before the next `notice.php` visit. */
    val suppressedServerNotifyCount: Int = 0,
    /** Epoch timestamp (ms) when `markAllNotificationsRead()` was last invoked. */
    val markAllReadAtMs: Long = 0L,
    /** Fingerprint of the last unread snapshot that already triggered a system notification alert. */
    val lastNotifiedFingerprint: String = "",
    // 仅保存聚合提醒的版本摘要，不保存回复人、标题或正文。
    val threadEvents: Map<String, ThreadNoticeEvent> = emptyMap(),
)

@Serializable
data class ThreadNoticeEvent(
    val version: String,
    val previous: String? = null,
    val archived: Boolean = false,
)

internal data class NoticeMerge(
    val state: AccountNotifyReadState,
    val resolved: Int,
    val stale: Set<String>,
)

/**
 * Non-sensitive per-account local read-state persistence backed by `notify_read_state.preferences_pb`.
 */
@Singleton
class NotifyReadStateStore @Inject constructor(
    @NotifyReadStateDataStore
    private val dataStore: DataStore<Preferences>,
) {
    private val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private fun safePreferencesFlow(): Flow<Preferences> = dataStore.data.catch { error ->
        if (error is IOException) {
            emit(emptyPreferences())
        } else {
            throw error
        }
    }

    fun observeState(ownerUid: String): Flow<AccountNotifyReadState> {
        val trimmedUid = ownerUid.trim()
        if (trimmedUid.isEmpty()) return flowOf(AccountNotifyReadState())
        return safePreferencesFlow()
            .map { prefs -> decodeState(prefs, trimmedUid) }
            .distinctUntilChanged()
    }

    suspend fun getState(ownerUid: String): AccountNotifyReadState {
        val trimmedUid = ownerUid.trim()
        if (trimmedUid.isEmpty()) return AccountNotifyReadState()
        val prefs = safePreferencesFlow().first()
        return decodeState(prefs, trimmedUid)
    }

    suspend fun syncLoadedFeed(ownerUid: String, feedKeys: List<String>): AccountNotifyReadState =
        syncLoadedFeedWithNewFlags(ownerUid, feedKeys.map { it to true }).state

    /** 同一稳定行可能汇总多次回复。版本只用于确认这轮更新，不能作为新增行重复计数。 */
    internal suspend fun syncLoadedFeedWithNewFlags(
        ownerUid: String,
        feedItems: List<Pair<String, Boolean>>,
        expectedServerNewCount: Int = 0,
        excludeKnownUnread: Boolean = false,
        allowFallback: Boolean = true,
        versions: Map<String, String> = emptyMap(),
        confirmedNewFlags: Boolean = false,
    ): NoticeMerge {
        val trimmedUid = ownerUid.trim()
        if (trimmedUid.isEmpty()) return NoticeMerge(AccountNotifyReadState(), 0, emptySet())
        lateinit var result: NoticeMerge
        dataStore.edit { prefs ->
            val current = decodeState(prefs, trimmedUid)
            val existingReadSet = current.readKeys.toMutableSet()
            val existingUnreadSet = current.unreadKeys.toSet()
            val events = current.threadEvents.toMutableMap()
            val refreshed = mutableSetOf<String>()
            val stale = mutableSetOf<String>()
            for ((key, marked) in feedItems) {
                val version = versions[key] ?: continue
                val old = events[key]
                if (old?.previous == version) {
                    stale.add(key)
                    continue
                }
                // 旧版没有版本。已读行须由当前页的新标和计数共同确认；未读行还可核对刚从零上升的提示。
                val changed = when {
                    old != null -> old.archived || old.version != version
                    key in existingUnreadSet -> confirmedNewFlags || excludeKnownUnread
                    else -> confirmedNewFlags
                }
                if (marked && changed) {
                    refreshed.add(key)
                    existingReadSet.remove(key)
                }
            }
            fun countsTowardHeader(key: String) =
                !excludeKnownUnread || key !in existingUnreadSet || key in refreshed

            // 列表由新到旧。先给有标记和已确认的未读留出名额，再从最新的缺标行补差。
            // 有新标时不越过最后一个可信新标去猜历史记录。缺页重试丢失新标时只看已知未读之前。
            val lastMarked = feedItems.indexOfLast { (key, marked) ->
                marked && key.isNotBlank() && key.trim() !in existingReadSet && key !in stale
            }
            val limit = when {
                lastMarked >= 0 -> lastMarked
                allowFallback && feedItems.none { it.second } -> feedItems.size
                else -> feedItems.indexOfFirst { (key, _) -> key.trim() in existingUnreadSet }
            }
            val confirmed = feedItems.count { (rawKey, marked) ->
                val key = rawKey.trim()
                if (key in existingUnreadSet) countsTowardHeader(key)
                else marked && key.isNotEmpty() && key !in existingReadSet
            }
            var fallbackNewBudget = expectedServerNewCount - confirmed
            val newlyArchivedRead = ArrayList<String>()
            val unread = LinkedHashSet<String>()
            for ((index, item) in feedItems.withIndex()) {
                val (rawKey, isNew) = item
                val key = rawKey.trim()
                if (key.isEmpty()) continue
                when {
                    key in existingReadSet -> Unit
                    key in existingUnreadSet || isNew -> {
                        if (unread.size < MAX_UNREAD_KEYS) unread.add(key)
                    }
                    index < limit && fallbackNewBudget > 0 -> {
                        if (unread.size < MAX_UNREAD_KEYS && unread.add(key)) fallbackNewBudget--
                    }
                    else -> newlyArchivedRead.add(key)
                }
            }
            val resolved = unread.count(::countsTowardHeader)
            val updatedRead = if (newlyArchivedRead.isEmpty() || resolved < expectedServerNewCount) {
                existingReadSet.toList()
            } else {
                deduplicateTail(existingReadSet + newlyArchivedRead, MAX_READ_KEYS)
            }
            // A partial feed is not a read receipt for older entries outside this page.
            for (key in current.unreadKeys) {
                if (unread.size >= MAX_UNREAD_KEYS) break
                if (key !in existingReadSet) unread.add(key)
            }
            val retained = updatedRead.toMutableSet().apply { addAll(unread) }
            events.keys.retainAll(retained)
            for ((key, version) in versions) {
                if (key !in retained || key in stale) continue
                val old = events[key]
                when {
                    old == null -> events[key] = ThreadNoticeEvent(version, archived = key !in existingReadSet && key !in unread)
                    key in refreshed -> events[key] = ThreadNoticeEvent(version, old.version.takeUnless { it == version })
                }
            }
            val next = current.copy(
                readKeys = updatedRead,
                unreadKeys = unread.toList(),
                suppressedServerNotifyCount = 0,
                threadEvents = events,
            )
            result = NoticeMerge(next, resolved, stale)
            if (next != current) prefs[stringPreferencesKey(preferenceKeyName(trimmedUid))] = json.encodeToString(next)
        }
        return result
    }

    suspend fun markRead(ownerUid: String, key: String): AccountNotifyReadState {
        val trimmedUid = ownerUid.trim()
        val trimmedKey = key.trim()
        if (trimmedUid.isEmpty()) return AccountNotifyReadState()
        if (trimmedKey.isEmpty()) return getState(trimmedUid)

        return markRead(trimmedUid, setOf(trimmedKey))
    }

    suspend fun markAllRead(
        ownerUid: String,
        knownKeys: Collection<String>,
        suppressedServerCount: Int,
        timestampMs: Long,
    ): AccountNotifyReadState = markRead(ownerUid, knownKeys.toSet(), suppressedServerCount, timestampMs)

    suspend fun markRead(
        ownerUid: String,
        confirmed: Set<String>,
        suppressedServerCount: Int? = null,
        timestampMs: Long? = null,
    ): AccountNotifyReadState {
        val trimmedUid = ownerUid.trim()
        if (trimmedUid.isEmpty()) return AccountNotifyReadState()

        var result = AccountNotifyReadState()
        dataStore.edit { prefs ->
            val current = decodeState(prefs, trimmedUid)
            val remaining = current.unreadKeys.filterNot { it in confirmed }
            result = current.copy(
                readKeys = deduplicateTail(current.readKeys + confirmed, MAX_READ_KEYS),
                unreadKeys = remaining,
                suppressedServerNotifyCount = suppressedServerCount?.coerceAtLeast(0) ?: current.suppressedServerNotifyCount,
                markAllReadAtMs = timestampMs?.coerceAtLeast(0L) ?: current.markAllReadAtMs,
            )
            prefs[stringPreferencesKey(preferenceKeyName(trimmedUid))] = json.encodeToString(result)
        }
        return result
    }

    suspend fun clearSuppressedServerCount(ownerUid: String): AccountNotifyReadState {
        val trimmedUid = ownerUid.trim()
        if (trimmedUid.isEmpty()) return AccountNotifyReadState()

        var result = AccountNotifyReadState()
        dataStore.edit { prefs ->
            val current = decodeState(prefs, trimmedUid)
            if (current.suppressedServerNotifyCount == 0) {
                result = current
            } else {
                result = current.copy(suppressedServerNotifyCount = 0)
                prefs[stringPreferencesKey(preferenceKeyName(trimmedUid))] = json.encodeToString(result)
            }
        }
        return result
    }

    suspend fun updateLastNotifiedFingerprint(ownerUid: String, fingerprint: String): AccountNotifyReadState {
        val trimmedUid = ownerUid.trim()
        if (trimmedUid.isEmpty()) return AccountNotifyReadState()
        val normalized = fingerprint.trim()
        var result = AccountNotifyReadState()
        dataStore.edit { prefs ->
            val current = decodeState(prefs, trimmedUid)
            if (current.lastNotifiedFingerprint == normalized) {
                result = current
            } else {
                result = current.copy(lastNotifiedFingerprint = normalized)
                prefs[stringPreferencesKey(preferenceKeyName(trimmedUid))] = json.encodeToString(result)
            }
        }
        return result
    }

    private fun decodeState(prefs: Preferences, trimmedUid: String): AccountNotifyReadState {
        val key = stringPreferencesKey(preferenceKeyName(trimmedUid))
        val raw = prefs.asMap()[key] as? String ?: return AccountNotifyReadState()
        val decoded = runCatching { json.decodeFromString<AccountNotifyReadState>(raw) }.getOrNull()
            ?: return AccountNotifyReadState()
        return normalizeState(decoded)
    }

    private fun normalizeState(state: AccountNotifyReadState): AccountNotifyReadState {
        val normalizedRead = deduplicateTail(state.readKeys, MAX_READ_KEYS)
        val readSet = normalizedRead.toSet()
        val normalizedUnread = state.unreadKeys.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .filterNot { it in readSet }
            .take(MAX_UNREAD_KEYS)
            .toList()
        return AccountNotifyReadState(
            readKeys = normalizedRead,
            unreadKeys = normalizedUnread,
            suppressedServerNotifyCount = state.suppressedServerNotifyCount.coerceAtLeast(0),
            markAllReadAtMs = state.markAllReadAtMs.coerceAtLeast(0L),
            lastNotifiedFingerprint = state.lastNotifiedFingerprint.trim(),
            threadEvents = state.threadEvents,
        )
    }

    private fun deduplicateTail(keys: Collection<String>, maxSize: Int): List<String> {
        val ordered = LinkedHashSet<String>()
        for (raw in keys) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) continue
            ordered.remove(trimmed)
            ordered.add(trimmed)
        }
        val list = ordered.toList()
        return if (list.size > maxSize) list.takeLast(maxSize) else list
    }

    companion object {
        const val MAX_READ_KEYS: Int = 500
        const val MAX_UNREAD_KEYS: Int = 500

        internal fun preferenceKeyName(ownerUid: String): String = "account_${ownerUid.trim()}"
    }
}
