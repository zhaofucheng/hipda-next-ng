package net.jejer.hipda.feature.common

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.res.stringResource
import coil3.ImageLoader
import coil3.memory.MemoryCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.withContext
import net.jejer.hipda.R
import net.jejer.hipda.data.network.ImageBytes
import net.jejer.hipda.data.network.ImageTransfers
import net.jejer.hipda.feature.threaddetail.media.ImageSizeFormatter
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.state.inkDownloadProgress

@Composable
internal fun imageProgressLabel(fraction: Float?, read: Long): String {
    if (HiTheme.state.eInkMode && (fraction == null || fraction < 0.1f)) return stringResource(R.string.image_loading)
    if (fraction != null) {
        val shown = if (HiTheme.state.eInkMode) inkDownloadProgress(fraction) else fraction
        return "${(shown * 100).toInt().coerceIn(0, 100)}%"
    }
    val size = ImageSizeFormatter.formatOrNull(read) ?: return stringResource(R.string.image_loading)
    return stringResource(R.string.image_downloaded, size)
}

/** 每个可见进度独立限频。后到的新档替换等待中的档位，清空、续传起点和传输完成不等待。 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun Flow<ImageBytes?>.inkProgress(now: () -> Long = SystemClock::elapsedRealtime): Flow<ImageBytes?> = flow {
    var last: Long? = null
    distinctUntilChangedBy { it?.total to it?.fraction?.let(::inkDownloadProgress) }
        .transformLatest { bytes ->
            val step = bytes?.fraction?.let(::inkDownloadProgress)
            if (step == null || step <= 0f || step >= 1f) {
                last = null
            } else {
                last?.let { delay(500L - (now() - it)) }
                last = now()
            }
            emit(bytes)
        }.collect { emit(it) }
}

@Composable
internal fun imageBytes(url: String?, totalOnly: Boolean = false): ImageBytes? {
    if (url == null) return null
    return key(url) { visibleImageProgress(ImageTransfers.observe(url), totalOnly) }
}

@Composable
internal fun visibleImageProgress(source: Flow<ImageBytes?>, totalOnly: Boolean = false): ImageBytes? {
    val ink = HiTheme.state.eInkMode
    return key(ink, totalOnly) {
        val bytes by produceState<ImageBytes?>(null) {
            val events = when {
                totalOnly -> source.distinctUntilChangedBy { it?.total }
                ink -> source.inkProgress()
                else -> source
            }
            events.collect { value = it }
        }
        bytes
    }
}

internal suspend fun ImageLoader.cachedImageSize(url: String): Long? = withContext(Dispatchers.IO) {
    try {
        diskCache?.openSnapshot(url)?.use { it.data.toFile().length().takeIf { size -> size > 0 } }
    } catch (_: java.io.IOException) {
        null
    } catch (_: IllegalStateException) {
        null // 查看期间可能已清理或关闭缓存。
    }
}

/** 仅用于跳过预热。正文仍由 Coil 按容器尺寸解码原图。 */
internal suspend fun ImageLoader.hasCachedOriginal(url: String): Boolean =
    memoryCache?.get(MemoryCache.Key(url))?.image?.shareable == true || cachedImageSize(url) != null
