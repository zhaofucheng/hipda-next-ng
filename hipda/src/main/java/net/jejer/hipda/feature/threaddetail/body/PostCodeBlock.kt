package net.jejer.hipda.feature.threaddetail.body

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import net.jejer.hipda.R
import net.jejer.hipda.feature.common.LocalPaneSnackbarController
import net.jejer.hipda.feature.common.PaneSnackbarTarget
import net.jejer.hipda.ui.designsystem.copyPlainTextToClipboard
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme

@Composable
internal fun PostCodeBlock(text: String) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbar = LocalPaneSnackbarController.current
    val scope = rememberCoroutineScope()
    val label = stringResource(R.string.thread_detail_code)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = HiShapeTokens.Small,
        color = cs.surfaceContainerHigh,
        border = if (HiTheme.state.eInkMode) BorderStroke(1.dp, HiEInkTokens.InkBlack) else null,
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                TextButton(onClick = {
                    val copied = copyPlainTextToClipboard(context, label, text)
                    val message = resources.getString(
                        if (copied) R.string.thread_detail_snackbar_copied else R.string.thread_detail_copy_failed,
                    )
                    scope.launch { snackbar.show(message, target = PaneSnackbarTarget.DetailPane) }
                }) { Text(stringResource(R.string.thread_detail_menu_copy)) }
            }
            Text(
                text = text,
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                    .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                style = HiTheme.typography.postBody,
                fontFamily = FontFamily.Monospace,
                softWrap = false,
                color = cs.onSurface,
            )
        }
    }
}
