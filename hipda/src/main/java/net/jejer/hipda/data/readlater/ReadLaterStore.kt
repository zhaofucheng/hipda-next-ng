package net.jejer.hipda.data.readlater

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
data class ReadLaterEntry(
    val tid: String,
    val title: String,
    val fid: Int = 0,
    val forumName: String? = null,
    val author: String? = null,
    val addedAtMs: Long = 0L,
)

/** 每个账号独立保存，满额时只能更新已有条目，绝不静默移除。 */
object ReadLaterStore {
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

    private val _entries = MutableStateFlow<List<ReadLaterEntry>>(emptyList())
    val entries: StateFlow<List<ReadLaterEntry>> = _entries.asStateFlow()

    // Only the app host selects an account. Empty lists are valid loaded data.
    suspend fun ensureInitialized(context: Context, uid: String? = null) {
        val target = normalizeAccountKey(uid)
        if (prefs != null && activeAccountKey == target) return
        val (storage, loaded) = withContext(Dispatchers.IO) {
            // 旧文件仅包含已下线的本地固定列表，清理所有账号，不迁移到待读。
            if (prefs == null) context.applicationContext.deleteSharedPreferences("hipda_pinned_threads")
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

    fun contains(tid: String) = _entries.value.any { it.tid == tid.trim() }

    fun add(entry: ReadLaterEntry): Boolean = synchronized(lock) {
        val tid = entry.tid.trim()
        if (tid.isEmpty()) return false
        val rest = _entries.value.filterNot { it.tid == tid }
        if (rest.size >= MAX_ITEMS) return false
        val updated = entry.copy(
            tid = tid, title = entry.title.trim().take(160).ifEmpty { "#$tid" },
            forumName = entry.forumName?.trim()?.take(48), author = entry.author?.trim()?.take(64),
            addedAtMs = System.currentTimeMillis(),
        )
        save(listOf(updated) + rest)
        true
    }

    /** 撤销绑定账号和原位置，切换账号或列表已满时不覆盖后续操作。 */
    fun remove(tid: String? = null): () -> Unit = synchronized(lock) {
        val owner = activeAccountKey
        val old = _entries.value
        val removed = old.filter { tid == null || it.tid == tid }
        save(old - removed.toSet())
        val restore: () -> Unit = {
            synchronized(lock) {
                if (activeAccountKey == owner) {
                    val next = _entries.value.toMutableList()
                    for (item in removed) {
                        if (next.size >= MAX_ITEMS) break
                        if (next.none { it.tid == item.tid }) next.add(old.indexOf(item).coerceAtMost(next.size), item)
                    }
                    save(next)
                }
            }
        }
        restore
    }

    private fun save(entries: List<ReadLaterEntry>) {
        _entries.value = entries
        persistLocked(activeAccountKey, entries)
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

    private fun load(storage: SharedPreferences, accountKey: String): List<ReadLaterEntry> {
        val raw = storage.getString("$KEY_PREFIX$accountKey", null)?.takeIf { it.isNotBlank() } ?: return emptyList()
        return runCatching { json.decodeFromString<List<ReadLaterEntry>>(raw) }
            .getOrDefault(emptyList())
            .distinctBy { it.tid }
            .take(MAX_ITEMS)
    }

    private fun persistLocked(accountKey: String, list: List<ReadLaterEntry>) {
        val encoded = runCatching { json.encodeToString(list) }.getOrNull() ?: return
        prefs?.edit { putString("$KEY_PREFIX$accountKey", encoded) }
    }
}
