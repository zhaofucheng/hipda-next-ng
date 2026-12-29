package net.jejer.hipda.feature.threaddetail.chrome

import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.ui.res.stringResource
import net.jejer.hipda.R
import net.jejer.hipda.feature.common.ReaderButtonPanel
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import net.jejer.hipda.feature.common.ReadingTypographyController
import net.jejer.hipda.feature.common.TypographyControlsPanel
import net.jejer.hipda.ui.designsystem.HiCappedFontScale
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme

/**
 * 论坛列表与帖子详情共用的居中浮窗卡片排版面板：
 * - 屏幕居中圆角卡片（非全屏、不占满底边），无冗余标题行，四周透出实时阅读界面；
 * - 轻遮罩点击即关，调节字号/行距/字体时背后实时生效。
 */
@Composable
fun ReadingTypographySheet(
    controller: ReadingTypographyController,
    onDismiss: () -> Unit,
    startWithButtons: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val themeState = HiTheme.state
    val eInkMode = themeState.eInkMode

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(if (eInkMode) Color.Transparent else Color.Black.copy(alpha = 0.24f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                )
                .windowInsetsPadding(WindowInsets.safeDrawing),
            contentAlignment = Alignment.Center,
        ) {
            val maxCardHeight = minOf(580.dp, maxHeight * 0.84f)
            var buttons by remember { mutableStateOf(startWithButtons) }
            val typeScroll = rememberScrollState()
            val buttonScroll = rememberScrollState()
            HiCappedFontScale {
                Surface(
                    shape = HiShapeTokens.Large,
                    color = if (eInkMode) HiEInkTokens.PaperWhite else cs.surfaceContainerHigh,
                    border = if (eInkMode) {
                        BorderStroke(1.25.dp, HiEInkTokens.WireframeBorder)
                    } else {
                        BorderStroke(0.5.dp, cs.outlineVariant.copy(alpha = 0.55f))
                    },
                    shadowElevation = if (eInkMode) 0.dp else 10.dp,
                    modifier = Modifier
                        .padding(horizontal = 18.dp)
                        .widthIn(max = 460.dp)
                        .fillMaxWidth()
                        .heightIn(max = maxCardHeight)
                        .testTag("reader_controls_card")
                        // 拦截卡片内部点击，避免透传给外层遮罩误关闭
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        ),
                ) {
                    Column {
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
                            listOf(R.string.reader_typeset, R.string.reader_buttons).forEachIndexed { index, label ->
                                SegmentedButton(
                                    selected = buttons == (index == 1),
                                    onClick = { buttons = index == 1 },
                                    shape = SegmentedButtonDefaults.itemShape(index, 2),
                                    icon = { if (eInkMode && buttons == (index == 1)) Text("✓") },
                                ) { Text(stringResource(label), maxLines = 1) }
                            }
                        }
                        if (buttons) {
                            ReaderButtonPanel(controller, true, Modifier.verticalScroll(buttonScroll), maxCardHeight < 400.dp)
                        } else {
                            TypographyControlsPanel(
                                controller, showPreviewCanvas = false, compactMode = true,
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                                modifier = Modifier.fillMaxWidth().verticalScroll(typeScroll),
                            )
                        }
                    }
                }
            }
        }
    }
}
