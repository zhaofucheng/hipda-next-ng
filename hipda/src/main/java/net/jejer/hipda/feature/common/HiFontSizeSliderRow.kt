package net.jejer.hipda.feature.common

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import net.jejer.hipda.R
import net.jejer.hipda.ui.designsystem.HiFontSizeStep
import net.jejer.hipda.ui.designsystem.feedback.hiPressScale

private val FontSizeDecreaseVectorIcon: ImageVector by lazy {
    ImageVector.Builder("Common.FontSizeDecrease", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(18f, 13f); horizontalLineTo(6f)
            curveToRelative(-0.55f, 0f, -1f, -0.45f, -1f, -1f)
            reflectiveCurveToRelative(0.45f, -1f, 1f, -1f)
            horizontalLineToRelative(12f)
            curveToRelative(0.55f, 0f, 1f, 0.45f, 1f, 1f)
            reflectiveCurveToRelative(-0.45f, 1f, -1f, 1f); close()
        }
    }.build()
}

fun resolveHiFontStepFromSliderValue(rawValue: Float): Int =
    rawValue.roundToInt().coerceIn(0, HiFontSizeStep.entries.lastIndex)

/** 共享字号档位调节行（`-` 步进钮 + 9 档滑块 + `+` 步进钮），供设置页与帖内快捷排版面板复用。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HiFontSizeSliderRow(
    stepEnum: HiFontSizeStep,
    onSelectStep: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val maxStep = HiFontSizeStep.entries.lastIndex
    val stepLabel = "${stepEnum.baseSp.toInt()}sp"
    val targetValue = stepEnum.ordinal.toFloat()
    val sliderState = remember(maxStep) {
        SliderState(
            value = targetValue,
            steps = HiFontSizeStep.entries.size - 2,
            trackRange = 0f..maxStep.toFloat(),
        )
    }
    if (sliderState.value != targetValue) sliderState.value = targetValue

    val stepButtonColors = IconButtonDefaults.iconButtonColors(
        contentColor = cs.onSurface,
        disabledContentColor = cs.onSurface.copy(alpha = 0.38f),
    )
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val decInt = remember { MutableInteractionSource() }
        IconButton(
            onClick = { onSelectStep((stepEnum.ordinal - 1).coerceAtLeast(0)) },
            enabled = stepEnum.ordinal > 0,
            colors = stepButtonColors,
            interactionSource = decInt,
            modifier = Modifier.size(48.dp).hiPressScale(decInt),
        ) {
            Icon(FontSizeDecreaseVectorIcon, stringResource(R.string.settings_font_size_decrease))
        }
        val sliderInteraction = remember { MutableInteractionSource() }
        Box(Modifier.weight(1f).heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
            Slider(
                state = sliderState,
                onValueChange = { onSelectStep(resolveHiFontStepFromSliderValue(it)) },
                colors = SliderDefaults.colors(inactiveTrackColor = cs.surfaceContainerHighest),
                interactionSource = sliderInteraction,
                thumb = {
                    Box(Modifier.height(48.dp), contentAlignment = Alignment.Center) {
                        SliderDefaults.Thumb(interactionSource = sliderInteraction)
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp)
                    .heightIn(min = 48.dp)
                    .semantics { stateDescription = stepLabel },
            )
        }
        val incInt = remember { MutableInteractionSource() }
        IconButton(
            onClick = { onSelectStep((stepEnum.ordinal + 1).coerceAtMost(maxStep)) },
            enabled = stepEnum.ordinal < maxStep,
            colors = stepButtonColors,
            interactionSource = incInt,
            modifier = Modifier.size(48.dp).hiPressScale(incInt),
        ) {
            Icon(Icons.Rounded.Add, stringResource(R.string.settings_font_size_increase))
        }
    }
}
