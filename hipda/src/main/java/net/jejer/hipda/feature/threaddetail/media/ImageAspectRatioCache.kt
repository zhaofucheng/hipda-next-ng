package net.jejer.hipda.feature.threaddetail.media

import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import okio.ByteString.Companion.encodeUtf8

/**
 * 帖子图片真实宽高比内存 LRU 缓存（按规范化 URL 键控，线程安全）。
 *
 * 用于回收再入视口时首帧直接以真实比例占位，避免回退 `4:3` 触发二次高度跳动。
 */
class ImageAspectRatioCache(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) {
    init {
        require(maxEntries > 0) { "maxEntries must be positive, got $maxEntries" }
    }

    private val entries = LinkedHashMap<String, Float>(32, 0.75f, true)
    private val changes = Channel<Unit>(Channel.CONFLATED)

    @Synchronized
    fun put(url: String, width: Int, height: Int): Float? {
        if (width <= 0 || height <= 0) return null
        val ratio = width.toFloat() / height.toFloat()
        if (!ratio.isFinite() || ratio <= 0f) return null
        val key = normalizeKey(url)
        if (key.isEmpty()) return null
        val clamped = ratio.coerceIn(MIN_ASPECT_RATIO, MAX_ASPECT_RATIO)
        if (entries.put(key, clamped) != clamped) changes.trySend(Unit)
        while (entries.size > maxEntries) {
            entries.remove(entries.entries.iterator().next().key)
        }
        return clamped
    }

    /** 占位宽高比解析顺序：优先命中缓存（`displayUrl` → `fallbackUrl`）→ 默认 `4:3`。 */
    @Synchronized
    fun resolveInitialAspectRatio(displayUrl: String, fallbackUrl: String? = null): Float =
        entries[normalizeKey(displayUrl)]
            ?: fallbackUrl?.let { entries[normalizeKey(it)] }
            ?: DEFAULT_ASPECT_RATIO

    @Synchronized
    fun clear() {
        entries.clear()
        changes.trySend(Unit)
    }

    /** 由应用 IO 作用域启动一次。冷启动期间已解码的尺寸优先，批量落盘时不持有缓存锁。 */
    internal suspend fun persist(preferences: SharedPreferences) {
        restore(preferences.all)
        for (change in changes) {
            delay(500)
            val snapshot = synchronized(this) { entries.toMap() }
            preferences.edit {
                clear()
                for ((key, value) in snapshot) putFloat(key, value)
            }
        }
    }

    @Synchronized
    internal fun restore(saved: Map<String, *>) {
        val recent = entries.toMap()
        entries.clear()
        for ((key, value) in saved) {
            if (entries.size >= maxEntries - recent.size) break
            if (key.length == 64 && key !in recent && value is Float && value in MIN_ASPECT_RATIO..MAX_ASPECT_RATIO) {
                entries[key] = value
            }
        }
        entries.putAll(recent)
    }

    // 不把附件地址中的用户标识、查询参数等明文写入偏好文件。
    private fun normalizeKey(url: String): String {
        val normalized = sanitizeImageUrl(url) ?: url.trim()
        return if (normalized.isEmpty()) "" else normalized.encodeUtf8().sha256().hex()
    }

    companion object {
        const val DEFAULT_ASPECT_RATIO: Float = 4f / 3f
        const val MIN_ASPECT_RATIO: Float = 0.25f
        const val MAX_ASPECT_RATIO: Float = 4f
        const val DEFAULT_MAX_ENTRIES: Int = 512

        val Default: ImageAspectRatioCache = ImageAspectRatioCache()
    }
}
