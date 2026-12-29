package net.jejer.hipda.feature.settings

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.jejer.hipda.R
import net.jejer.hipda.feature.common.contentAccentOn
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.state.HiLoadingSpinner

/** 设置帮助、关于页与版本升级首启提示共用的本地文档。 */
enum class AboutAssetDocument(
    val assetFileName: String,
    @param:StringRes val titleRes: Int,
) {
    ReleaseNotes("release-notes.txt", R.string.settings_about_release_notes),
    License("license.txt", R.string.settings_about_license),
    Help("usage-help.txt", R.string.settings_help_title),
}

private sealed interface AssetDocumentLoadState {
    data object Loading : AssetDocumentLoadState
    data class Loaded(val text: String) : AssetDocumentLoadState
    data object Failed : AssetDocumentLoadState
}

/** 在 [Dispatchers.IO] 异步读取 `assets/` 文本；读取失败或为空时安全返回 `null`，绝不崩溃。 */
suspend fun loadAboutAssetText(
    context: Context,
    assetFileName: String,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
): String? = withContext(ioDispatcher) {
    runCatching {
        context.assets.open(assetFileName).bufferedReader(Charsets.UTF_8).use { it.readText() }
    }.getOrNull()?.takeIf { it.isNotBlank() }
}

/** 可滚动的本地文档弹窗。 */
@Composable
fun AboutAssetDocumentDialog(
    document: AboutAssetDocument,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    topNoticeTitle: String? = null,
    topNoticeMessage: String? = null,
    assetLoader: (suspend (Context, String) -> String?)? = null,
) {
    val context = LocalContext.current
    var loadState by remember(document) { mutableStateOf<AssetDocumentLoadState>(AssetDocumentLoadState.Loading) }

    LaunchedEffect(document, context, assetLoader) {
        loadState = AssetDocumentLoadState.Loading
        val text = try {
            if (assetLoader != null) {
                assetLoader(context, document.assetFileName)
            } else {
                loadAboutAssetText(context, document.assetFileName)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        loadState = if (text.isNullOrBlank()) AssetDocumentLoadState.Failed else AssetDocumentLoadState.Loaded(text)
    }

    val colors = MaterialTheme.colorScheme
    val eInkMode = HiTheme.state.eInkMode
    val accent = colors.contentAccentOn(colors.surfaceContainerHigh)
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = HiShapeTokens.Large,
        containerColor = if (eInkMode) HiEInkTokens.PaperWhite else AlertDialogDefaults.containerColor,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = modifier.padding(horizontal = 24.dp).widthIn(min = 280.dp, max = 520.dp),
        title = { Text(stringResource(document.titleRes)) },
        text = {
            Box(Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 380.dp)) {
                when (val cur = loadState) {
                    AssetDocumentLoadState.Loading -> HiLoadingSpinner(Modifier.align(Alignment.Center).size(24.dp))
                    AssetDocumentLoadState.Failed -> Text(
                        text = stringResource(R.string.common_error_load_failed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.Center),
                    )
                    is AssetDocumentLoadState.Loaded -> {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (!topNoticeTitle.isNullOrBlank() || !topNoticeMessage.isNullOrBlank()) {
                                Surface(
                                    shape = HiShapeTokens.Medium,
                                    color = if (eInkMode) HiEInkTokens.PaperWhite else colors.primaryContainer.copy(alpha = 0.6f),
                                    border = if (eInkMode) BorderStroke(1.25.dp, HiEInkTokens.WireframeBorder) else null,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        if (!topNoticeTitle.isNullOrBlank()) {
                                            Text(
                                                text = topNoticeTitle,
                                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                                color = if (eInkMode) HiEInkTokens.InkBlack else colors.onPrimaryContainer,
                                            )
                                        }
                                        if (!topNoticeMessage.isNullOrBlank()) {
                                            Text(
                                                text = topNoticeMessage,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = if (eInkMode) HiEInkTokens.InkBlack else colors.onPrimaryContainer,
                                            )
                                        }
                                    }
                                }
                            }
                            Text(
                                text = if (document == AboutAssetDocument.Help) helpText(cur.text, accent) else AnnotatedString(cur.text),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.defaultMinSize(48.dp, 48.dp)) {
                Text(stringResource(R.string.settings_action_close), color = accent)
            }
        },
    )
}

/** 帮助各节以空行分隔，每节首行为小标题。 */
@Composable
private fun helpText(text: String, accent: Color): AnnotatedString {
    val heading = MaterialTheme.typography.titleSmall.toSpanStyle().copy(color = accent, fontWeight = FontWeight.SemiBold)
    return remember(text, heading) {
        buildAnnotatedString {
            var sectionStart = true
            text.trimEnd().lineSequence().forEachIndexed { index, line ->
                if (index > 0) append('\n')
                if (sectionStart) withStyle(heading) { append(line) } else append(line)
                sectionStart = line.isBlank()
            }
        }
    }
}
