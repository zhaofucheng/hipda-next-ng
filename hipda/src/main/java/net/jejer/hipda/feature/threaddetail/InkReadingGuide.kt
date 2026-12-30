package net.jejer.hipda.feature.threaddetail

import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import net.jejer.hipda.ui.designsystem.HiEInkTokens

/** 用实际滚动距离计算重叠区域的边界。最后一屏可能只移动几行。 */
internal fun readingGuideY(top: Int, bottom: Int, moved: Float): Float? {
    val y = if (moved > 0f) bottom - moved else top - moved
    return y.takeIf { it > top && it < bottom }
}

internal class InkReadingGuide {
    private data class Mark(val y: Float, val key: Any, val offset: Int, val height: Int, val viewport: IntSize)
    private var mark by mutableStateOf<Mark?>(null)

    fun clear() { mark = null }

    fun show(layout: LazyListLayoutInfo, moved: Float) {
        val top = layout.beforeContentPadding
        val y = readingGuideY(top, layout.viewportSize.height - layout.afterContentPadding, moved) ?: return
        val anchor = layout.visibleItemsInfo.firstOrNull { it.offset + it.size > 0 } ?: return
        mark = Mark(y, anchor.key, anchor.offset, anchor.size, layout.viewportSize)
    }

    fun stale(list: LazyListState): Boolean {
        val m = mark ?: return false
        val layout = list.layoutInfo
        val anchor = layout.visibleItemsInfo.firstOrNull { it.offset + it.size > 0 }
        return list.isScrollInProgress || anchor == null || anchor.key != m.key || anchor.offset != m.offset ||
            anchor.size != m.height || layout.viewportSize != m.viewport
    }

    val modifier = Modifier.drawWithContent {
        drawContent()
        val y = mark?.y ?: return@drawWithContent
        drawReadingGuide(y, HiEInkTokens.InkBlack)
    }
}

/** 实际标记和设置示意共用几何形状。两侧尖端对应分界，不横穿字行或图片。 */
internal fun DrawScope.drawReadingGuide(y: Float, color: Color, scale: Float = 1f) {
    val margin = (size.width - PostMaxContentWidth.toPx()).coerceAtLeast(0f) / 2f
    val edge = margin + 1.dp.toPx() * scale
    val tip = margin + (PostHorizontalPadding - 2.dp).toPx() * scale
    val half = 6.dp.toPx() * scale
    val markers = Path().apply {
        moveTo(edge, y - half)
        lineTo(tip, y)
        lineTo(edge, y + half)
        close()
        moveTo(size.width - edge, y - half)
        lineTo(size.width - tip, y)
        lineTo(size.width - edge, y + half)
        close()
    }
    drawPath(markers, color)
}

@Composable
internal fun rememberInkReadingGuide(list: LazyListState, enabled: Boolean, tid: String, epoch: Long): InkReadingGuide? {
    if (!enabled) return null
    val guide = remember(list, tid, epoch) { InkReadingGuide() }
    LaunchedEffect(guide) {
        // 没有标记时不观察列表，不在滚动期间触发页面重组。
        snapshotFlow { guide.stale(list) }.collect { if (it) guide.clear() }
    }
    return guide
}
