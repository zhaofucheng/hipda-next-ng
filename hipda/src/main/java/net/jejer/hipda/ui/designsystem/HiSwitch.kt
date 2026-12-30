package net.jejer.hipda.ui.designsystem

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

/** 开关与分段共用实色、文字对比和浅色边界，不改写 Material 全局色阶。 */
internal data class HiSelectionColors(val fill: Color, val content: Color, val boundary: Color)

internal fun hiSelectionColors(accent: Color, track: Color): HiSelectionColors {
    val content = accent.contrastingContent()
    val boundary = if (track.contrastingContent() == content) content.copy(alpha = 0.48f) else Color.Transparent
    return HiSelectionColors(accent, content, boundary)
}

/** 整行已支持切换时传 null，保持单一读屏节点、一次写入。 */
@Composable
internal fun HiSwitch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, enabled: Boolean = true) {
    val cs = MaterialTheme.colorScheme
    val ink = HiTheme.state.eInkMode
    val selection = hiSelectionColors(cs.hiAccent(), cs.surfaceContainer)
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        thumbContent = if (checked) {
            { Icon(Icons.Rounded.Check, null, Modifier.size(SwitchDefaults.IconSize)) }
        } else null,
        colors = SwitchDefaults.colors(
            checkedThumbColor = selection.content,
            checkedIconColor = selection.fill,
            checkedTrackColor = selection.fill,
            checkedBorderColor = selection.boundary,
            uncheckedTrackColor = cs.surfaceContainerHighest,
            uncheckedBorderColor = if (ink) HiEInkTokens.InkBlack else cs.outline,
            uncheckedThumbColor = if (ink) HiEInkTokens.InkBlack else cs.onSurfaceVariant,
        ),
    )
}
