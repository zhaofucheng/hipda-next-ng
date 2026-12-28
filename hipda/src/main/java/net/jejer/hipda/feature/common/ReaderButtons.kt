package net.jejer.hipda.feature.common

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import net.jejer.hipda.R
import net.jejer.hipda.feature.threaddetail.chrome.ThreadBottomToolbar
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.glass.hiGlassSource
import net.jejer.hipda.ui.designsystem.glass.rememberHiGlassState

@Immutable
data class ReaderButtons(val scalePercent: Int = 100, val transparency: Int = 50) {
    val scale get() = scalePercent.coerceIn(80, 120) / 100f
    fun opacity(active: Boolean) = 1f - transparency.coerceIn(0, 80) / 100f * if (active) 0.2f else 1f
}

/** 仅读取触点，不消费手势，翻页和长按拖拽仍由原按钮处理。 */
internal fun Modifier.followPress(onChange: (Boolean) -> Unit) = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        onChange(true)
        try {
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
            } while (event.changes.any { it.pressed })
        } finally {
            onChange(false)
        }
    }
}

@Composable
internal fun ReaderButtonPanel(
    controller: ReadingTypographyController,
    compact: Boolean,
    modifier: Modifier = Modifier,
    short: Boolean = false,
) {
    var style by remember(controller.floatingStyle) { mutableStateOf(controller.floatingStyle) }
    val ink = HiTheme.state.eInkMode
    fun commit() = controller.onSetFloatingControls(style.scalePercent, style.transparency)
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 10.dp)) {
        if (!compact) Text(stringResource(R.string.reader_buttons), style = MaterialTheme.typography.titleMedium)
        val glass = rememberHiGlassState()
        BoxWithConstraints(Modifier.fillMaxWidth().clip(HiShapeTokens.Medium)) {
            val previewHeight = if (short && maxWidth >= 350.dp) 108.dp else 174.dp
            Box(Modifier.fillMaxWidth().height(previewHeight)) {
                Column(
                    Modifier.fillMaxSize().hiGlassSource(glass).background(MaterialTheme.colorScheme.surface).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        stringResource(R.string.reader_example), Modifier.padding(end = 46.dp),
                        style = MaterialTheme.typography.bodyMedium, maxLines = if (short) 1 else 3,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                    // 模拟文字行穿过按钮底部，让透明度变化在浅色和纯黑背景上都清晰可见。
                    repeat(8) { line ->
                        Box(Modifier.fillMaxWidth(if (line % 3 == 1) 0.68f else 0.96f).height(5.dp)
                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f), HiShapeTokens.Full))
                    }
                }
                ThreadBottomToolbar(3, 12, glass, false, false, {}, {}, {}, buttons = style, preview = true)
                CompositionLocalProvider(LocalFloatingRefreshConfig provides FloatingRefreshConfig(pagingEnabled = true, yRatio = 0.05f)) {
                    HiFloatingRefreshButton(false, {}, onPageUp = {}, onPageDown = {}, buttons = style, preview = true)
                }
            }
        }
        PercentControl(stringResource(R.string.reader_size), style.scalePercent, 80..120,
            change = { style = style.copy(scalePercent = it) }, commit = ::commit)
        PercentControl(stringResource(R.string.reader_alpha), style.transparency, 0..80, !ink,
            change = { style = style.copy(transparency = it) }, commit = ::commit)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.reader_clear), style = MaterialTheme.typography.labelSmall)
            Text(stringResource(R.string.reader_transparent), style = MaterialTheme.typography.labelSmall)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(if (ink) R.string.reader_ink_hint else R.string.reader_button_hint),
                Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = { style = ReaderButtons(); commit() }) { Text(stringResource(if (compact) R.string.typography_reset_defaults else R.string.reader_reset)) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PercentControl(label: String, value: Int, range: IntRange, enabled: Boolean = true, change: (Int) -> Unit, commit: () -> Unit) {
    val state = remember(range) { SliderState(value.toFloat(), (range.last - range.first) / 5 - 1, range.first.toFloat()..range.last.toFloat()) }
    if (!state.isDragging && state.value != value.toFloat()) state.value = value.toFloat()
    val less = stringResource(R.string.reader_less, label)
    val more = stringResource(R.string.reader_more, label)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text("$value%", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton({ change(value - 5); commit() }, Modifier.semantics { contentDescription = less }, enabled && value > range.first) { Text("−") }
        Slider(
            state = state, enabled = enabled,
            onValueChange = { state.value = it; change(((it / 5).roundToInt() * 5).coerceIn(range)) },
            onValueChangeFinished = commit,
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp).heightIn(min = 48.dp)
                .semantics { contentDescription = label; stateDescription = "$value%" },
        )
        IconButton({ change(value + 5); commit() }, Modifier.semantics { contentDescription = more }, enabled && value < range.last) { Text("＋") }
    }
}
