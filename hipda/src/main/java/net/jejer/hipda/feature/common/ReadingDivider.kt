package net.jejer.hipda.feature.common

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import net.jejer.hipda.R
import net.jejer.hipda.data.settings.ReadingDividerStyle
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.feedback.rememberHiHaptics
import net.jejer.hipda.ui.designsystem.hiListDividerColor
import net.jejer.hipda.ui.designsystem.hiListDividerThickness

@Composable
internal fun ReadingDividerControl(style: ReadingDividerStyle, onChange: (ReadingDividerStyle) -> Unit) {
    // 只预览样线，松手才更新帖子列表和楼层。
    var preview by remember(style) { mutableStateOf(style) }
    val styles = ReadingDividerStyle.entries
    val haptics = rememberHiHaptics()
    val label = when (preview) {
        ReadingDividerStyle.LIGHT -> R.string.reader_divider_light
        ReadingDividerStyle.STANDARD -> R.string.reader_divider_standard
        ReadingDividerStyle.STRONG -> R.string.reader_divider_strong
    }
    ReaderStepSlider(
        label = stringResource(R.string.reader_divider),
        value = preview.ordinal,
        range = styles.indices,
        step = 1,
        display = stringResource(label),
        sample = { ReadingDivider(Modifier.padding(end = 8.dp).width(40.dp), style = preview) },
        change = { preview = styles[it] },
        commit = {
            if (preview != style) {
                haptics.tap()
                onChange(preview)
            }
        },
    )
}

/** 帖子列表、楼层与 Aa 的样线共用。选中行相邻的线留出同样的高度，避免列表跳动。 */
@Composable
internal fun ReadingDivider(
    modifier: Modifier = Modifier,
    visible: Boolean = true,
    style: ReadingDividerStyle = LocalReadingTypographyController.current?.readingDividerStyle ?: ReadingDividerStyle.STANDARD,
) {
    val theme = HiTheme.state
    val cs = MaterialTheme.colorScheme
    val base = if (theme.eInkMode) HiEInkTokens.ReadingDivider else hiListDividerColor(cs, theme)
    val color = when (style) {
        ReadingDividerStyle.LIGHT -> if (theme.eInkMode) lerp(base, cs.surface, 0.35f) else base.copy(alpha = base.alpha * 0.64f)
        ReadingDividerStyle.STANDARD -> base
        ReadingDividerStyle.STRONG -> lerp(base, cs.onSurface, 0.32f)
    }
    val thickness = when (style) {
        ReadingDividerStyle.LIGHT -> with(LocalDensity.current) { 1.toDp() }
        ReadingDividerStyle.STANDARD -> if (theme.eInkMode) 0.5.dp else hiListDividerThickness(theme).coerceAtMost(0.75.dp)
        ReadingDividerStyle.STRONG -> 1.dp
    }
    HorizontalDivider(modifier, thickness, if (visible) color else Color.Transparent)
}
