package net.jejer.hipda.feature.threaddetail

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.jejer.hipda.R
import net.jejer.hipda.feature.common.contentAccentOn
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiTheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReadingOrderBar(
    state: ThreadDetailUiState,
    modifier: Modifier,
    onSelect: (ReadingOrder) -> Unit,
    onNewReplies: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val ink = HiTheme.state.eInkMode
    val selected = when {
        state.latestFirst -> ReadingOrder.Latest
        state.filter is ThreadDetailFilterUi.AuthorOnly -> ReadingOrder.Author
        else -> ReadingOrder.Default
    }
    BoxWithConstraints(modifier.padding(horizontal = 12.dp)) {
        val style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 18.sp)
        val labels = listOf(
            ReadingOrder.Default to stringResource(R.string.reading_default),
            ReadingOrder.Latest to stringResource(R.string.reading_latest),
            ReadingOrder.Author to stringResource(R.string.reading_op),
        )
        val delta = state.replyDelta
        val actionable = delta > 0 && !state.modeLoading
        val accent = if (ink) HiEInkTokens.InkBlack else cs.contentAccentOn(cs.background)
        fun countLabel(text: String) = buildAnnotatedString {
            append(text)
            if (actionable) withStyle(SpanStyle(color = accent, fontWeight = FontWeight.Bold)) {
                append("  +$delta")
            }
        }
        val count = state.replyTotal
        val text = when {
            state.modeLoading -> countLabel(stringResource(R.string.state_loading))
            count == null -> countLabel(stringResource(R.string.reading_no_count))
            else -> {
                // 先按实际字体和数字长度收起总数；短标签仍放不下时才让分段换行。
                val measurer = rememberTextMeasurer()
                val full = countLabel(stringResource(R.string.reading_count, count))
                val required = with(LocalDensity.current) {
                    val tabs = labels.fold(0.dp) { width, (_, label) ->
                        width + maxOf(48.dp, measurer.measure(label, style, maxLines = 1).size.width.toDp() + 16.dp)
                    }
                    tabs + 8.dp + maxOf(48.dp, measurer.measure(full, style, maxLines = 1).size.width.toDp())
                }
                if (required <= maxWidth) full else countLabel(stringResource(R.string.reading_no_count))
            }
        }
        Column {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                val action = if (actionable) Modifier.clickable(
                    onClickLabel = stringResource(R.string.reading_new_count, delta), onClick = onNewReplies,
                ) else Modifier
                Box(action.sizeIn(minWidth = 48.dp, minHeight = 48.dp), contentAlignment = Alignment.CenterStart) {
                    Text(text, style = style, color = if (ink) HiEInkTokens.InkBlack else cs.onSurfaceVariant)
                }
                FlowRow(Modifier.selectableGroup()) {
                    for ((order, label) in labels) {
                        val active = selected == order
                        val description = when (order) {
                            ReadingOrder.Default -> R.string.reading_order_default
                            ReadingOrder.Latest -> R.string.reading_order_latest
                            ReadingOrder.Author -> R.string.reading_order_op
                        }
                        val hint = stringResource(description)
                        Box(
                            Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                .selectable(active, role = Role.Tab) { onSelect(order) }
                                .semantics { contentDescription = hint },
                            contentAlignment = Alignment.Center,
                        ) {
                            val shape = RoundedCornerShape(12.dp)
                            val selectedStyle = when {
                                !active -> Modifier
                                ink -> Modifier.border(1.dp, HiEInkTokens.InkBlack, shape)
                                else -> Modifier.background(cs.secondaryContainer, shape)
                            }
                            Text(
                                label, style = style,
                                modifier = selectedStyle.padding(vertical = 5.dp, horizontal = 8.dp),
                                color = if (ink) HiEInkTokens.InkBlack else if (active) cs.onSecondaryContainer else cs.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            state.failedOrder?.let { failed ->
                Text(stringResource(R.string.reading_retry_mode), color = cs.error,
                    modifier = Modifier.clickable { onSelect(failed) }.heightIn(min = 48.dp).padding(vertical = 12.dp))
            }
            if (selected == ReadingOrder.Author && state.lastPage == 1 && state.floors.size == 1) {
                Text(stringResource(R.string.reading_none_op), color = cs.onSurfaceVariant)
            }
        }
    }
}
