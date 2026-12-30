package net.jejer.hipda.feature.threaddetail

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.stateDescription
import kotlinx.coroutines.delay
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.contrastingContent
import net.jejer.hipda.ui.designsystem.hiAccent
import net.jejer.hipda.ui.designsystem.feedback.hiListItemPress
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.compositeOver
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
import net.jejer.hipda.feature.threaddetail.body.TextColorContrastAdjuster
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiTheme

internal val ThreadDetailUiState.latestOrderLabel: Int
    get() = if (filter is ThreadDetailFilterUi.AuthorOnly) R.string.thread_detail_latest_all else R.string.reading_order_latest

internal val ThreadDetailUiState.canOpenNewReplies: Boolean
    get() = replyDelta > 0 && !modeLoading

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
    BoxWithConstraints(modifier.padding(horizontal = PostHorizontalPadding)) {
        val style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 18.sp)
        val labels = listOf(
            ReadingOrder.Default to stringResource(R.string.reading_default),
            ReadingOrder.Latest to stringResource(R.string.reading_latest),
            ReadingOrder.Author to stringResource(R.string.reading_op),
        )
        val delta = state.replyDelta
        val actionable = state.canOpenNewReplies
        val selectedStyle = style.copy(fontWeight = FontWeight.SemiBold)
        val track = cs.onSurface.copy(alpha = 0.055f).compositeOver(cs.background)
        val fill = cs.hiAccent()
        val accent = if (ink) HiEInkTokens.InkBlack else remember(cs.primary, cs.background) {
            TextColorContrastAdjuster.adjustForBackground(cs.primary, cs.background)
        }
        val activeText = fill.contrastingContent()
        val loadingOrder = state.switchingTo
        val showLoading by produceState(false, loadingOrder) {
            value = false
            if (loadingOrder != null) {
                delay(180)
                value = true
            }
        }
        fun countLabel(text: String) = buildAnnotatedString {
            append(text)
            if (delta > 0) withStyle(SpanStyle(color = accent, fontWeight = FontWeight.Bold)) {
                append("  +$delta")
            }
        }
        val count = state.replyTotal
        val text = when {
            count == null -> countLabel(stringResource(R.string.reading_no_count))
            else -> {
                // 先按实际字体和数字长度收起总数；短标签仍放不下时才让分段换行。
                val measurer = rememberTextMeasurer()
                val full = countLabel(stringResource(R.string.reading_count, count))
                val required = with(LocalDensity.current) {
                    val tabs = labels.fold(0.dp) { width, (_, label) ->
                        width + maxOf(48.dp, measurer.measure(label, selectedStyle, maxLines = 1).size.width.toDp() + 16.dp)
                    }
                    tabs + 8.dp + maxOf(48.dp, measurer.measure(full, style, maxLines = 1).size.width.toDp())
                }
                if (required <= maxWidth) full else countLabel(stringResource(R.string.reading_no_count))
            }
        }
        Column {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                val action = if (delta > 0) Modifier.clip(HiShapeTokens.Small).clickable(
                    enabled = actionable,
                    onClickLabel = stringResource(R.string.reading_new_count, delta), onClick = onNewReplies,
                ) else Modifier
                Box(action.sizeIn(minWidth = 48.dp, minHeight = 48.dp), contentAlignment = Alignment.CenterStart) {
                    Text(text, style = style, color = if (ink) HiEInkTokens.InkBlack else cs.onSurfaceVariant)
                }
                // 保留整行 48dp 触摸高度，仅在中间绘制一条紧凑的分段底色。
                val rail = if (ink) Modifier else Modifier.drawBehind {
                    val inset = 6.dp.toPx()
                    drawRoundRect(track, Offset(0f, inset), Size(size.width, size.height - 2 * inset), CornerRadius(12.dp.toPx()))
                }
                FlowRow(rail.selectableGroup()) {
                    for ((order, label) in labels) {
                        val active = selected == order
                        val description = when (order) {
                            ReadingOrder.Default -> if (selected == ReadingOrder.Author) R.string.thread_detail_action_view_all else R.string.reading_order_default
                            ReadingOrder.Latest -> state.latestOrderLabel
                            ReadingOrder.Author -> R.string.reading_order_op
                        }
                        val hint = stringResource(description)
                        val interaction = remember { MutableInteractionSource() }
                        val focused by interaction.collectIsFocusedAsState()
                        val loading = loadingOrder == order && showLoading
                        val loadingHint = if (loading) stringResource(R.string.state_loading) else null
                        Box(
                            Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                .selectable(active, interaction, indication = null, role = Role.Tab) { onSelect(order) }
                                .semantics {
                                    contentDescription = hint
                                    if (loadingHint != null) stateDescription = loadingHint
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            val shape = RoundedCornerShape(9.dp)
                            val chip = Modifier.clip(shape)
                                .then(if (active) Modifier.background(fill) else Modifier)
                                .then(if (focused) Modifier.border(1.dp, if (active) activeText else cs.onSurface, shape) else Modifier)
                                .hiListItemPress(interaction, if (active) activeText else cs.onSurface)
                                .then(if (loading) Modifier.drawBehind {
                                    val y = size.height - 2.dp.toPx()
                                    drawLine(accent, Offset(size.width * .3f, y), Offset(size.width * .7f, y), 2.dp.toPx())
                                } else Modifier)
                            Text(
                                label, style = if (active) selectedStyle else style,
                                modifier = chip.padding(vertical = 5.dp, horizontal = 8.dp),
                                color = if (active) activeText else if (ink) HiEInkTokens.InkBlack else cs.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            if (selected == ReadingOrder.Author && state.lastPage == 1 && state.floors.size == 1) {
                Text(stringResource(R.string.reading_none_op), color = cs.onSurfaceVariant)
            }
        }
    }
}
