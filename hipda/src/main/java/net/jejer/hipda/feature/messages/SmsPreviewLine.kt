package net.jejer.hipda.feature.messages

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import net.jejer.hipda.R
import net.jejer.hipda.data.message.SmsLastMessagePreview
import net.jejer.hipda.parser.message.SmsConversationItem
import net.jejer.hipda.parser.message.SmsParser
import net.jejer.hipda.ui.designsystem.state.HiSkeletonBlock

/** Shared by the message list and read-only quick sheet. No network work during composition. */
@Composable
internal fun SmsPreviewLine(
    item: SmsConversationItem,
    cached: SmsLastMessagePreview?,
    compact: Boolean = false,
    loading: Boolean = false,
) {
    val style = MaterialTheme.typography.bodyMedium
    val summary = item.summary.trim()
    val preview = cached?.takeIf { it.peerUid == item.uid && it.snippet.isNotBlank() }
    val current = preview?.lastMessageTime == item.time
    val text = when {
        summary.isNotEmpty() && current && preview.isMine && SmsParser.plainPreview(summary) == preview.snippet ->
            stringResource(R.string.sms_preview_mine, summary)
        summary.isNotEmpty() -> summary
        preview != null && (current || item.isNew || remember(item.time, preview) { preview.isNewerOutgoing(item.time) }) -> {
            val snippet = if (preview.isMine) stringResource(R.string.sms_preview_mine, preview.snippet) else preview.snippet
            if (!current && item.isNew) stringResource(R.string.sms_preview_previous, snippet) else snippet
        }
        item.isNew -> stringResource(R.string.sms_preview_unread)
        loading -> {
            val lineHeight = with(LocalDensity.current) { style.lineHeight.toDp() }
            Box(Modifier.fillMaxWidth().height(lineHeight), contentAlignment = Alignment.CenterStart) {
                HiSkeletonBlock(Dp.Unspecified, 12.dp, modifier = Modifier.fillMaxWidth(0.65f))
            }
            return
        }
        else -> stringResource(R.string.sms_preview_empty)
    }
    Text(
        text = text,
        style = style,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = if (compact) 1 else 2,
        overflow = TextOverflow.Ellipsis,
    )
}
