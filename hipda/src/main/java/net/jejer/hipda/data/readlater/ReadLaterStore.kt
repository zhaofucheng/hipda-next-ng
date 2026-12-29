package net.jejer.hipda.data.readlater

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Immutable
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
    internal const val MAX_ITEMS: Int = 6
    internal const val DEFAULT_ICON_COLOR: String = "theme"
    private const val PREFS_NAME: String = "hipda_read_later"
    private const val KEY_PREFIX: String = "later_"
    private const val KEY_AUTO_REMOVE_ON_OPEN: String = "auto_remove_on_open"
    private const val KEY_ICON_COLOR: String = "icon_color"
    private const val KEY_DOCK_X_RATIO: String = "x_ratio"
    private const val KEY_DOCK_RIGHT: String = "right"
    private const val KEY_DOCK_Y_RATIO: String = "ratio"
    private const val GUEST_ACCOUNT_KEY: String = "guest"

    @Immutable
    data class DockState(
        val hasCustomDock: Boolean = false,
        val xRatio: Float = 0f,
        val yRatio: Float = 0.62f,
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()

    @Volatile
    private var prefs: SharedPreferences? = null

    @Volatile
    private var activeAccountKey: String = GUEST_ACCOUNT_KEY

    @Volatile
    private var requestedAccountKey: String = GUEST_ACCOUNT_KEY

    private val _entries = MutableStateFlow<List<ReadLaterEntry>>(emptyList())
    val entries: StateFlow<List<ReadLaterEntry>> = _entries.asStateFlow()

    private val _autoRemoveOnOpen = MutableStateFlow(false)
    val autoRemoveOnOpen: StateFlow<Boolean> = _autoRemoveOnOpen.asStateFlow()

    private val _iconColorId = MutableStateFlow(DEFAULT_ICON_COLOR)
    val iconColorId: StateFlow<String> = _iconColorId.asStateFlow()

    private val _dockState = MutableStateFlow(DockState())
    val dockState: StateFlow<DockState> = _dockState.asStateFlow()

    // Only the app host selects an account. Empty lists are valid loaded data.
    suspend fun ensureInitialized(context: Context, uid: String? = null) {
        val target = normalizeAccountKey(uid)
        requestedAccountKey = target
        if (prefs != null && activeAccountKey == target) return
        val (storage, loaded, autoRemove, colorId, dock) = withContext(Dispatchers.IO) {
            // 旧文件仅包含已下线的本地固定列表，清理所有账号，不迁移到待读。
            if (prefs == null) context.applicationContext.deleteSharedPreferences("hipda_pinned_threads")
            val storage = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val hasCustom = storage.contains(KEY_DOCK_X_RATIO) || storage.contains(KEY_DOCK_RIGHT)
            val xRatio = if (storage.contains(KEY_DOCK_X_RATIO)) {
                storage.getFloat(KEY_DOCK_X_RATIO, 0f).takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
            } else {
                if (storage.getBoolean(KEY_DOCK_RIGHT, false)) 1f else 0f
            }
            val yRatio = storage.getFloat(KEY_DOCK_Y_RATIO, 0.62f).takeIf { it.isFinite() }?.coerceIn(0.08f, 0.95f) ?: 0.62f
            ReadLaterInitSnapshot(
                storage = storage,
                entries = load(storage, target),
                autoRemove = storage.getBoolean(KEY_AUTO_REMOVE_ON_OPEN, false),
                iconColorId = storage.getString(KEY_ICON_COLOR, DEFAULT_ICON_COLOR)?.takeIf { it.isNotBlank() } ?: DEFAULT_ICON_COLOR,
                dockState = DockState(hasCustomDock = hasCustom, xRatio = xRatio, yRatio = yRatio),
            )
        }
        synchronized(lock) {
            if (requestedAccountKey == target && (prefs == null || activeAccountKey != target)) {
                prefs = storage
                activeAccountKey = target
                _entries.value = loaded
                _autoRemoveOnOpen.value = autoRemove
                _iconColorId.value = colorId
                _dockState.value = dock
            }
        }
    }

    private data class ReadLaterInitSnapshot(
        val storage: SharedPreferences,
        val entries: List<ReadLaterEntry>,
        val autoRemove: Boolean,
        val iconColorId: String,
        val dockState: DockState,
    )

    fun saveDockPosition(context: Context, nextX: Float, nextY: Float) {
        val clampedX = nextX.coerceIn(0f, 1f)
        val clampedY = nextY.coerceIn(0.08f, 0.95f)
        synchronized(lock) {
            _dockState.value = DockState(hasCustomDock = true, xRatio = clampedX, yRatio = clampedY)
            val storage = prefs ?: context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).also { prefs = it }
            storage.edit {
                putFloat(KEY_DOCK_X_RATIO, clampedX)
                putBoolean(KEY_DOCK_RIGHT, clampedX >= 0.5f)
                putFloat(KEY_DOCK_Y_RATIO, clampedY)
            }
        }
    }

    fun setAutoRemoveOnOpen(context: Context, enabled: Boolean) {
        synchronized(lock) {
            _autoRemoveOnOpen.value = enabled
            val storage = prefs ?: context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).also { prefs = it }
            storage.edit { putBoolean(KEY_AUTO_REMOVE_ON_OPEN, enabled) }
        }
    }

    fun setIconColor(context: Context, colorId: String) {
        val normalized = colorId.trim().ifEmpty { DEFAULT_ICON_COLOR }
        synchronized(lock) {
            _iconColorId.value = normalized
            val storage = prefs ?: context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).also { prefs = it }
            storage.edit { putString(KEY_ICON_COLOR, normalized) }
        }
    }

    fun resetPreferences(context: Context) = synchronized(lock) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            remove(KEY_DOCK_X_RATIO)
            remove(KEY_DOCK_RIGHT)
            remove(KEY_DOCK_Y_RATIO)
            remove(KEY_AUTO_REMOVE_ON_OPEN)
            remove(KEY_ICON_COLOR)
        }
        _autoRemoveOnOpen.value = false
        _iconColorId.value = DEFAULT_ICON_COLOR
        _dockState.value = DockState()
    }

    /** Object identity distinguishes even two additions in the same millisecond. */
    fun removalForCurrent(tid: String): (() -> Unit)? = synchronized(lock) {
        val owner = activeAccountKey
        val entry = _entries.value.firstOrNull { it.tid == tid.trim() } ?: return null
        val consume: () -> Unit = {
            synchronized(lock) {
                if (activeAccountKey == owner && requestedAccountKey == owner && _entries.value.any { it === entry }) {
                    save(_entries.value.filterNot { it === entry })
                }
            }
        }
        consume
    }

    fun contains(tid: String) = _entries.value.any { it.tid == tid.trim() }

    /** 在加入时固定条目身份，避免稍后获取撤销回调时误绑定其他账号或新条目。 */
    internal class Addition(val undo: (() -> Unit)?)

    fun add(entry: ReadLaterEntry): Boolean = addWithUndo(entry) != null

    internal fun addWithUndo(entry: ReadLaterEntry): Addition? = synchronized(lock) {
        if (requestedAccountKey != activeAccountKey) return null
        val tid = entry.tid.trim()
        if (tid.isEmpty()) return null
        val rest = _entries.value.filterNot { it.tid == tid }
        if (rest.size >= MAX_ITEMS) return null
        val existed = rest.size != _entries.value.size
        val updated = entry.copy(
            tid = tid, title = entry.title.trim().take(160).ifEmpty { "#$tid" },
            forumName = entry.forumName?.trim()?.take(48), author = entry.author?.trim()?.take(64),
            addedAtMs = System.currentTimeMillis(),
        )
        save(listOf(updated) + rest)
        Addition(if (existed) null else removalForCurrent(tid))
    }

    fun moveUp(tid: String): Boolean = synchronized(lock) {
        val current = _entries.value
        val idx = current.indexOfFirst { it.tid == tid.trim() }
        if (idx <= 0) return false
        val reordered = current.toMutableList()
        val item = reordered.removeAt(idx)
        reordered.add(idx - 1, item)
        save(reordered)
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
                if (activeAccountKey == owner && requestedAccountKey == owner) {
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
            requestedAccountKey = GUEST_ACCOUNT_KEY
            _entries.value = emptyList()
            _autoRemoveOnOpen.value = false
            _iconColorId.value = DEFAULT_ICON_COLOR
            _dockState.value = DockState()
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
