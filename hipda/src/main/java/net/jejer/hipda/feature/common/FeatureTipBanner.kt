package net.jejer.hipda.feature.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import net.jejer.hipda.R
import net.jejer.hipda.feature.app.FeatureTip
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.feedback.rememberHiHaptics

@Immutable
class FeatureTipController(
    val seenTips: Set<FeatureTip>,
    val onMarkSeen: (FeatureTip) -> Unit,
) {
    fun shouldShow(tip: FeatureTip): Boolean = tip !in seenTips

    fun markSeen(tip: FeatureTip) {
        if (tip !in seenTips) onMarkSeen(tip)
    }
}

val LocalFeatureTipController = compositionLocalOf<FeatureTipController?> { null }

/** 非阻断式内联轻提示条（零毛玻璃、零阴影，支持墨水屏纯白线框与 48dp 关闭热区）。 */
@Composable
fun FeatureTipBanner(
    text: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val eInkMode = HiTheme.state.eInkMode
    val haptics = rememberHiHaptics()
    Surface(
        shape = HiShapeTokens.Medium,
        color = if (eInkMode) HiEInkTokens.PaperWhite else cs.surfaceContainerLow,
        border = if (eInkMode) {
            BorderStroke(1.dp, HiEInkTokens.WireframeBorder)
        } else {
            BorderStroke(0.5.dp, cs.outlineVariant.copy(alpha = 0.65f))
        },
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
        ) {
            Icon(
                imageVector = HiTopBarIcons.Lightbulb,
                contentDescription = null,
                tint = if (eInkMode) HiEInkTokens.InkBlack else cs.primary,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = if (eInkMode) HiEInkTokens.InkBlack else cs.onSurfaceVariant,
                modifier = Modifier.weight(1f).padding(vertical = 4.dp),
            )
            IconButton(
                onClick = {
                    haptics.tap()
                    onDismiss()
                },
                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.feature_tip_dismiss_cd),
                    tint = if (eInkMode) HiEInkTokens.InkBlack else cs.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
