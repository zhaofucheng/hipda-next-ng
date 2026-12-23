package net.jejer.hipda.feature.threaddetail.chrome

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import net.jejer.hipda.R
import net.jejer.hipda.data.settings.LineSpacing
import net.jejer.hipda.feature.common.HiFontSizeSliderRow
import net.jejer.hipda.feature.common.HiThemeSettingsAdapter
import net.jejer.hipda.feature.common.ReadingTypographyController
import net.jejer.hipda.ui.designsystem.HiCappedFontScale
import net.jejer.hipda.ui.designsystem.HiSegmentedControl
import net.jejer.hipda.ui.designsystem.HiShapeTokens

/** 帖子详情内「字号与排版」快捷调节弹层：半透明轻遮罩，拖动字号与行距时背后正文实时缩放重排。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReadingTypographySheet(
    controller: ReadingTypographyController,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val stepEnum = remember(controller.fontStep) { HiThemeSettingsAdapter.resolveFontSizeStep(controller.fontStep) }
    val stepLabel = "${stepEnum.baseSp.toInt()}sp"
    val lineSpacingOptions = listOf(
        LineSpacing.COMPACT to stringResource(R.string.settings_line_spacing_compact),
        LineSpacing.STANDARD to stringResource(R.string.settings_line_spacing_standard),
        LineSpacing.LOOSE to stringResource(R.string.settings_line_spacing_loose),
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = HiShapeTokens.Large,
        containerColor = cs.surfaceContainerHigh,
        scrimColor = Color.Black.copy(alpha = 0.14f),
    ) {
        HiCappedFontScale {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.thread_detail_more_typography),
                        style = MaterialTheme.typography.titleMedium,
                        color = cs.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = stepLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = cs.primary,
                    )
                }

                HiFontSizeSliderRow(
                    stepEnum = stepEnum,
                    onSelectStep = controller.onSelectFontStep,
                )

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.settings_line_spacing_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = cs.onSurfaceVariant,
                    )
                    HiSegmentedControl(
                        labels = lineSpacingOptions.map { it.second },
                        selectedIndex = lineSpacingOptions.indexOfFirst { it.first == controller.lineSpacing },
                    ) { idx ->
                        controller.onSelectLineSpacing(lineSpacingOptions[idx].first)
                    }
                }
            }
        }
    }
}
