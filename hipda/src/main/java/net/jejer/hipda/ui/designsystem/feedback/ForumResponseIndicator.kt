package net.jejer.hipda.ui.designsystem.feedback

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.jejer.hipda.R
import net.jejer.hipda.data.network.ForumResponseState
import net.jejer.hipda.data.network.forumResponses
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme

@Composable
fun ForumResponseIndicator(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val state by forumResponses.changes.collectAsStateWithLifecycle(initialValue = forumResponses.current)
    ForumResponseContent(state, modifier, onClick)
}

@Composable
internal fun ForumResponseContent(state: ForumResponseState, modifier: Modifier, onClick: (() -> Unit)?) {
    val colors = MaterialTheme.colorScheme
    val ink = HiTheme.state.eInkMode
    val tint = when {
        ink -> colors.onSurface
        state == ForumResponseState.Failed -> colors.error
        state is ForumResponseState.Measured -> colors.onSurface
        else -> colors.onSurfaceVariant
    }
    val grade = if (state is ForumResponseState.Measured) {
        stringResource(when {
            state.medianMs <= 500 -> R.string.forum_response_good
            state.medianMs <= 1_000 -> R.string.forum_response_fair
            else -> R.string.forum_response_slow
        })
    } else null
    val value = when (state) {
        ForumResponseState.Idle -> stringResource(R.string.forum_response_idle)
        ForumResponseState.Proxy -> stringResource(R.string.forum_response_proxy)
        ForumResponseState.Failed -> stringResource(R.string.forum_response_failed)
        is ForumResponseState.Measured -> stringResource(
            R.string.forum_response_graded, stringResource(R.string.forum_response_value, state.medianMs), grade.orEmpty(),
        )
    }
    if (onClick == null) {
        val summary = when (state) {
            ForumResponseState.Idle -> stringResource(R.string.forum_response_idle_hint)
            ForumResponseState.Proxy -> stringResource(R.string.forum_response_proxy_hint)
            ForumResponseState.Failed -> stringResource(R.string.forum_response_failed_hint)
            is ForumResponseState.Measured -> stringResource(R.string.forum_response_summary, state.count)
        }
        Column(
            modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.forum_response_title), style = MaterialTheme.typography.bodyLarge)
                Text(value, style = MaterialTheme.typography.labelLarge, color = tint)
            }
            Text(summary, style = MaterialTheme.typography.bodySmall, color = if (ink) colors.onSurface else colors.onSurfaceVariant)
        }
        return
    }

    val short = when (state) {
        ForumResponseState.Idle, ForumResponseState.Proxy -> stringResource(R.string.forum_response_idle_short)
        ForumResponseState.Failed -> value
        is ForumResponseState.Measured -> if (state.medianMs < 1_000) {
            stringResource(R.string.forum_response_ms, state.medianMs)
        } else {
            stringResource(R.string.forum_response_seconds, state.medianMs / 1_000.0)
        }
    }
    val full = if (grade == null) short else stringResource(R.string.forum_response_graded, short, grade)
    val description = stringResource(R.string.forum_response_description, value)
    val style = MaterialTheme.typography.labelMedium
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(
        modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(HiShapeTokens.Full)
            .clickable(
                interactionSource = null,
                indication = if (ink || HiTheme.isReducedMotion) null else hiListItemPressIndication(),
                role = Role.Button,
                onClickLabel = stringResource(R.string.forum_response_open),
                onClick = onClick,
            )
            .semantics { contentDescription = description }
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        // Keep the full value and grade in accessibility even when only the icon fits.
        val fullSize = measurer.measure(full, style).size
        val label = when {
            fullSize.height > constraints.maxHeight -> null
            fullSize.width <= constraints.maxWidth -> full
            short != full && measurer.measure(short, style).size.width <= constraints.maxWidth -> short
            else -> null
        }
        val withIcon = fullSize.width + with(LocalDensity.current) { 22.dp.roundToPx() } <= constraints.maxWidth
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (label == null || withIcon) {
                if (state == ForumResponseState.Failed) {
                    Icon(Icons.Rounded.Warning, null, Modifier.size(18.dp), tint)
                } else {
                    Icon(painterResource(R.drawable.ic_connection_speed), null, Modifier.size(18.dp), tint)
                }
            }
            if (label != null) Text(label, color = tint, style = style, maxLines = 1)
        }
    }
}
