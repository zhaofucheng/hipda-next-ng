package net.jejer.hipda.data.pin

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class PinnedThreadEntry(
    val tid: String,
    val title: String,
    val fid: Int = 0,
    val forumName: String? = null,
    val author: String? = null,
    val pinnedAtMs: Long = 0L,
)

/**
 * 参照 `lucaslus/LinDo` `PinnedTopicsStore` 实现的本地固定帖子存储（零网络、按账号隔离、上限 20 条、按 `tid` 去重）。
 */
object PinnedThreadsStore {
    internal const val MAX_ITEMS: Int = 20
    private const val PREFS_NAME: String = "hipda_pinned_threads"
    private const val KEY_PREFIX: String = "pinned_"
    private const val GUEST_ACCOUNT_KEY: String = "guest"

    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()

    @Volatile
    private var prefs: SharedPreferences? = null

    @Volatile
    private var activeAccountKey: String = GUEST_ACCOUNT_KEY

    private val _entries = MutableStateFlow<List<PinnedThreadEntry>>(emptyList())
    val entries: StateFlow<List<PinnedThreadEntry>> = _entries.asStateFlow()

    // Only the app host selects an account. Empty lists are valid loaded data.
    suspend fun ensureInitialized(context: Context, uid: String? = null) {
        val target = normalizeAccountKey(uid)
        if (prefs != null && activeAccountKey == target) return
        val (storage, loaded) = withContext(Dispatchers.IO) {
            val storage = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            storage to load(storage, target)
        }
        synchronized(lock) {
            if (prefs == null || activeAccountKey != target) {
                prefs = storage
                activeAccountKey = target
                _entries.value = loaded
            }
        }
    }

    fun isPinned(tid: String): Boolean {
        val cleanTid = tid.trim()
        if (cleanTid.isEmpty()) return false
        return _entries.value.any { it.tid == cleanTid }
    }

    /** 切换固定状态，返回切换后是否处于固定状态。 */
    fun toggle(entry: PinnedThreadEntry): Boolean {
        val cleanTid = entry.tid.trim()
        if (cleanTid.isEmpty()) return false
        return synchronized(lock) {
            val current = _entries.value
            val exists = current.any { it.tid == cleanTid }
            val updated = if (exists) {
                current.filterNot { it.tid == cleanTid }
            } else {
                val normalized = entry.copy(
                    tid = cleanTid,
                    title = entry.title.trim().take(160).ifEmpty { "#$cleanTid" },
                    forumName = entry.forumName?.trim()?.take(48)?.takeIf { it.isNotEmpty() },
                    author = entry.author?.trim()?.take(64)?.takeIf { it.isNotEmpty() },
                    pinnedAtMs = if (entry.pinnedAtMs > 0L) entry.pinnedAtMs else System.currentTimeMillis(),
                )
                (listOf(normalized) + current.filterNot { it.tid == cleanTid }).take(MAX_ITEMS)
            }
            _entries.value = updated
            persistLocked(activeAccountKey, updated)
            !exists
        }
    }

    fun unpin(tid: String) {
        val cleanTid = tid.trim()
        if (cleanTid.isEmpty()) return
        synchronized(lock) {
            val current = _entries.value
            val updated = current.filterNot { it.tid == cleanTid }
            if (updated.size != current.size) {
                _entries.value = updated
                persistLocked(activeAccountKey, updated)
            }
        }
    }

    internal fun clearInMemoryForTest() {
        synchronized(lock) {
            prefs = null
            activeAccountKey = GUEST_ACCOUNT_KEY
            _entries.value = emptyList()
        }
    }

    private fun normalizeAccountKey(uid: String?): String =
        uid?.trim()?.takeIf { it.isNotEmpty() } ?: GUEST_ACCOUNT_KEY

    private fun load(storage: SharedPreferences, accountKey: String): List<PinnedThreadEntry> {
        val raw = storage.getString("$KEY_PREFIX$accountKey", null)?.takeIf { it.isNotBlank() } ?: return emptyList()
        return runCatching { json.decodeFromString<List<PinnedThreadEntry>>(raw) }
            .getOrDefault(emptyList())
            .distinctBy { it.tid }
            .take(MAX_ITEMS)
    }

    private fun persistLocked(accountKey: String, list: List<PinnedThreadEntry>) {
        val encoded = runCatching { json.encodeToString(list) }.getOrNull() ?: return
        prefs?.edit { putString("$KEY_PREFIX$accountKey", encoded) }
    }
}
