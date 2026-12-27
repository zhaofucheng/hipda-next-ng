package net.jejer.hipda.feature.imageviewer

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import coil3.memory.MemoryCache

/** 仅在同一个宿主窗口内共享。键与缩略图转场坐标一致，重复 URL 也能找到实际点击的那张图。 */
internal class ImageViewerSources {
    private val sources = mutableMapOf<String, Source>()

    class Source(
        val viewerUrl: String,
        val memoryCacheKey: MemoryCache.Key?,
        val jumpToFloor: ((Int) -> Unit)?,
    )

    fun register(key: String, source: Source) {
        sources[key] = source
    }

    fun unregister(key: String, source: Source) {
        if (sources[key] === source) sources.remove(key)
    }

    fun resolve(key: String?, url: String?): Source? = sources[key]?.takeIf { it.viewerUrl == url }
}

internal val LocalImageViewerSources = staticCompositionLocalOf<ImageViewerSources?> { null }
internal val LocalImageViewerVisible = compositionLocalOf { false }
internal val LocalViewerOpeningUrl = compositionLocalOf<String?> { null }
internal val LocalImageFloorJump = compositionLocalOf<((Int) -> Unit)?> { null }
