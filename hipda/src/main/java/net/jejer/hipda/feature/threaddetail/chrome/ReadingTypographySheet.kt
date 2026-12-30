package net.jejer.hipda.feature.threaddetail.chrome

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import net.jejer.hipda.R
import net.jejer.hipda.feature.app.MultiPaneSnackbarController
import net.jejer.hipda.feature.common.LocalPaneSnackbarController
import net.jejer.hipda.feature.common.ReaderButtonPanel
import net.jejer.hipda.feature.common.ReadingTypographyController
import net.jejer.hipda.feature.common.TypographyControlsPanel
import net.jejer.hipda.ui.designsystem.HiCappedFontScale
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiSegmentedControl
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.feedback.HiSnackbarHost
import net.jejer.hipda.ui.designsystem.hiFloatingSurface

/** 列表与帖子共用的 Aa 浮窗。两页独立保存滚动位置和字体展开状态。 */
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
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(10.dp),
            contentAlignment = Alignment.Center,
        ) {
            val maxCardHeight = minOf(624.dp, maxHeight)
            val feedback = remember { MultiPaneSnackbarController(SnackbarHostState()) }
            var buttons by rememberSaveable { mutableStateOf(startWithButtons) }
            val pages = rememberSaveableStateHolder()
            HiCappedFontScale {
                Surface(
                    shape = HiShapeTokens.Large,
                    color = cs.hiFloatingSurface(),
                    contentColor = cs.onSurface,
                    border = if (eInkMode) {
                        BorderStroke(1.25.dp, HiEInkTokens.WireframeBorder)
                    } else {
                        BorderStroke(0.5.dp, cs.outlineVariant.copy(alpha = 0.55f))
                    },
                    shadowElevation = if (eInkMode) 0.dp else 10.dp,
                    modifier = Modifier
                        .widthIn(max = 488.dp)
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
                        HiSegmentedControl(
                            labels = listOf(stringResource(R.string.reader_typeset), stringResource(R.string.reader_buttons)),
                            selectedIndex = if (buttons) 1 else 0,
                            modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 4.dp),
                        ) { buttons = it == 1 }
                        pages.SaveableStateProvider(buttons) {
                            val content = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                            if (buttons) {
                                ReaderButtonPanel(controller, compact = true, modifier = content, short = maxCardHeight < 400.dp)
                            } else {
                                CompositionLocalProvider(LocalPaneSnackbarController provides feedback) {
                                    TypographyControlsPanel(
                                        controller, showPreviewCanvas = false, compactMode = true,
                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                                        modifier = content,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            HiSnackbarHost(
                feedback.hostState,
                bottomClearance = 8.dp,
                modifier = Modifier.align(Alignment.BottomCenter).wrapContentHeight(),
            )
        }
    }
}
