package net.jejer.hipda.feature.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.res.stringResource
import coil3.ImageLoader
import coil3.memory.MemoryCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import net.jejer.hipda.R
import net.jejer.hipda.data.network.ImageBytes
import net.jejer.hipda.data.network.ImageTransfers
import net.jejer.hipda.feature.threaddetail.media.ImageSizeFormatter
import net.jejer.hipda.ui.designsystem.HiTheme

@Composable
internal fun imageProgressLabel(fraction: Float?, read: Long): String {
    if (fraction != null) return "${(fraction * 100).toInt().coerceIn(0, 100)}%"
    val size = ImageSizeFormatter.formatOrNull(read) ?: return stringResource(R.string.image_loading)
    return stringResource(R.string.image_downloaded, size)
}

/** 切图即清空旧值。只有显示进度的子组件订阅，避免更新整条楼层。 */
@Composable
internal fun imageBytes(url: String?): ImageBytes? {
    if (url == null) return null
    val eInk = HiTheme.state.eInkMode
    return key(url, eInk) {
        val bytes by produceState<ImageBytes?>(null) {
            ImageTransfers.observe(url).collect {
                value = it
                // 墨水屏只取最新读数。这里只限制界面刷新，下载与图片就绪均不等待。
                if (eInk && it != null && it.read > 0) delay(1_000L)
            }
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
