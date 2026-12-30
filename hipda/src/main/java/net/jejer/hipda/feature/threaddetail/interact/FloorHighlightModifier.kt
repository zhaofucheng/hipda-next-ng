package net.jejer.hipda.feature.threaddetail.interact

import androidx.compose.animation.core.Animatable
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import kotlinx.coroutines.delay
import net.jejer.hipda.R
import net.jejer.hipda.feature.threaddetail.HighlightedFloor
import net.jejer.hipda.feature.threaddetail.body.TextColorContrastAdjuster
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.motion.HiMotion

private const val FLOOR_HIGHLIGHT_PEAK_ALPHA = 0.45f

/** 追更分界由列表确认滚动后撤下，普通楼层高亮仍按时结束。 */
@Composable
internal fun Modifier.floorHighlight(
    highlight: HighlightedFloor?,
    reserveReplyBoundary: Boolean,
    onHighlightFinished: (Long) -> Unit,
): Modifier {
    if (highlight == null && !reserveReplyBoundary) return this
    val boundary = highlight?.isNewReplyBoundary == true
    val height = if (boundary || reserveReplyBoundary) with(LocalDensity.current) { 18.sp.toDp() } else 0.dp
    val card = if (height > 0.dp) padding(top = height) else this
    val highlightToken = highlight?.tokenId ?: return card
    val eInkMode = HiTheme.state.eInkMode
    val cs = MaterialTheme.colorScheme
    val description = stringResource(
        if (boundary) R.string.thread_detail_new_reply_boundary else R.string.thread_detail_floor_highlighted,
    )
    val target = (if (boundary) this else card).semantics { stateDescription = description }
    if (boundary) {
        val measurer = rememberTextMeasurer()
        val style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold)
        val label = measurer.measure(description, style = style, maxLines = 1)
        val color = if (eInkMode) HiEInkTokens.InkBlack else remember(cs.primary, cs.background) {
            TextColorContrastAdjuster.adjustForBackground(cs.primary, cs.background)
        }
        return target.drawBehind {
            val y = height.toPx() / 2f
            val inner = label.size.width / 2f + 8.dp.toPx()
            val outer = minOf(center.x, inner + 28.dp.toPx())
            val line = color.copy(alpha = if (eInkMode) 1f else 0.52f)
            if (outer > inner) {
                drawLine(line, Offset(center.x - outer, y), Offset(center.x - inner, y), 1.dp.toPx())
                drawLine(line, Offset(center.x + inner, y), Offset(center.x + outer, y), 1.dp.toPx())
            }
            drawText(label, color = color, topLeft = Offset(center.x - label.size.width / 2f, y - label.size.height / 2f))
        }.padding(top = height)
    }
    val reducedMotion = HiTheme.isReducedMotion || eInkMode
    val latestOnFinished by rememberUpdatedState(onHighlightFinished)
    val alphaAnim = remember(highlightToken, reducedMotion) { Animatable(if (reducedMotion) 1f else 0f) }
    var finished by remember(highlightToken) { mutableStateOf(false) }

    LaunchedEffect(highlightToken, reducedMotion) {
        if (!reducedMotion) {
            alphaAnim.animateTo(targetValue = 1f, animationSpec = HiMotion.effectsDefault())
        }
        delay(HiMotion.highlightHold)
        if (!reducedMotion) alphaAnim.animateTo(targetValue = 0f, animationSpec = HiMotion.effectsSlow())
        finished = true
        latestOnFinished(highlightToken)
    }

    DisposableEffect(highlightToken) {
        onDispose {
            if (!finished) latestOnFinished(highlightToken)
        }
    }

    if (finished) return card
    if (eInkMode) return target.drawBehind {
        val x = 3.dp.toPx()
        drawLine(HiEInkTokens.InkBlack, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
    }
    val fill = cs.primaryContainer.copy(alpha = FLOOR_HIGHLIGHT_PEAK_ALPHA)
    return target.drawBehind { drawRect(color = fill.copy(alpha = fill.alpha * alphaAnim.value)) }
}
