package net.jejer.hipda.feature.threaddetail.export

import net.jejer.hipda.ui.designsystem.hiSheetBorder
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.ui.graphics.Color
import android.content.ClipData
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.jejer.hipda.R
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.hiTonalButtonBorder
import net.jejer.hipda.parser.threaddetail.PostFloor
import net.jejer.hipda.ui.designsystem.HiCappedFontScale
import net.jejer.hipda.ui.designsystem.HiSegmentedControl
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.findComponentActivity
import net.jejer.hipda.ui.designsystem.state.HiLoadingSpinner

private enum class ExportScope { LOADED_ONLY, ALL_PAGES }
private enum class ExportFormat { SAVE_MD, SHARE_MD, PRINT_PDF }

/**
 * 帖子导出（Markdown / 原生矢量 PDF）底部面板：
 * - 支持「当前已加载楼层」（0 网络请求秒导出）与「整帖全部楼层（最多 30 页）」；
 * - 多页拉取过程实时展示页码进度并支持随时取消。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ThreadExportSheet(
    tid: String,
    title: String,
    forumServer: String,
    lastPage: Int,
    loadedFloors: List<PostFloor>,
    fetchAllFloors: suspend (maxPages: Int, onProgress: (current: Int, total: Int) -> Unit) -> ThreadExportFetchResult,
    onDismiss: () -> Unit,
    filtered: Boolean = false,
    onSaved: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val failedMsg = stringResource(R.string.thread_export_failed)
    var pending by remember { mutableStateOf<Pair<ExportFormat, ThreadExportFetchResult>?>(null) }
    var failed by remember { mutableStateOf(false) }

    var exportScope by remember { mutableStateOf(ExportScope.LOADED_ONLY) }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var progressCurrent by remember { mutableIntStateOf(0) }
    var progressTotal by remember { mutableIntStateOf(0) }
    var pendingMarkdownToWrite by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose { activeJob?.cancel() }
    }

    val saveMarkdownLauncher = if (LocalActivityResultRegistryOwner.current != null) {
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
            val md = pendingMarkdownToWrite
            pendingMarkdownToWrite = null
            if (uri == null || md == null) return@rememberLauncherForActivityResult
            scope.launch {
                val ok = withContext(NonCancellable + Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(md.toByteArray(Charsets.UTF_8))
                        } != null
                    }.getOrDefault(false)
                }
                if (ok) {
                    onSaved?.invoke()
                    onDismiss()
                } else failed = true
            }
        }
    } else {
        null
    }

    fun startExport(format: ExportFormat, confirmed: ThreadExportFetchResult? = null) {
        if (activeJob?.isActive == true) return
        failed = false
        pending = null
        activeJob = scope.launch {
            try {
                val fetchResult = confirmed ?: if (exportScope == ExportScope.LOADED_ONLY || lastPage <= 1) {
                    ThreadExportFetchResult(loadedFloors)
                } else {
                    val cap = minOf(lastPage, ThreadExporter.MAX_FULL_EXPORT_PAGES)
                    progressCurrent = 1
                    progressTotal = cap
                    fetchAllFloors(ThreadExporter.MAX_FULL_EXPORT_PAGES) { cur, tot ->
                        progressCurrent = cur
                        progressTotal = tot
                    }
                }
                val floors = fetchResult.floors
                progressTotal = 0
                if (floors.isEmpty() || (confirmed == null && fetchResult.failedPages.isNotEmpty())) {
                    pending = format to fetchResult
                    return@launch
                }
                when (format) {
                    ExportFormat.SAVE_MD -> {
                        val md = withContext(Dispatchers.Default) {
                            ThreadExporter.formatMarkdown(title, tid, forumServer, floors)
                        }
                        val fileName = ThreadExporter.buildSafeExportFileName(tid, title, "md")
                        if (saveMarkdownLauncher != null) {
                            pendingMarkdownToWrite = md
                            saveMarkdownLauncher.launch(fileName)
                        }
                    }
                    ExportFormat.SHARE_MD -> {
                        val fileName = ThreadExporter.buildSafeExportFileName(tid, title, "md")
                        val shareUri = withContext(Dispatchers.IO) {
                            val md = ThreadExporter.formatMarkdown(title, tid, forumServer, floors)
                            val file = ThreadExporter.writeShareMarkdownFile(context, fileName, md)
                            runCatching {
                                FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
                            }.getOrNull()
                        }
                        if (shareUri == null) {
                            failed = true
                            return@launch
                        }
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/markdown"
                            putExtra(Intent.EXTRA_SUBJECT, title.ifBlank { "HiPDA #$tid" })
                            putExtra(Intent.EXTRA_STREAM, shareUri)
                            clipData = ClipData.newRawUri(fileName, shareUri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(send, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        onDismiss()
                    }
                    ExportFormat.PRINT_PDF -> {
                        val activity = context.findComponentActivity()
                        val html = withContext(Dispatchers.Default) {
                            ThreadExporter.formatPrintHtml(title, tid, forumServer, floors)
                        }
                        val jobName = ThreadExporter.buildSafeExportFileName(tid, title, "pdf").removeSuffix(".pdf")
                        val ok = activity != null && ThreadExporter.printToSystemPdf(activity, jobName, html, forumServer)
                        if (!ok) {
                            failed = true
                        } else {
                            onDismiss()
                        }
                    }
                }
            } catch (e: CancellationException) {
                progressTotal = 0
                throw e
            } catch (_: Exception) {
                progressTotal = 0
                failed = true
            }
        }
    }

    val isFetching = activeJob?.isActive == true && progressTotal > 0

    ModalBottomSheet(
        onDismissRequest = {
            activeJob?.cancel()
            onDismiss()
        },
        sheetState = sheetState,
        modifier = Modifier.hiSheetBorder(),
        shape = HiShapeTokens.Sheet,
        scrimColor = if (HiTheme.state.eInkMode) Color.Transparent else BottomSheetDefaults.ScrimColor,
        containerColor = cs.surfaceContainerHigh,
    ) {
        HiCappedFontScale {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    text = stringResource(R.string.thread_export_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = cs.onSurface,
                )

                if (filtered) Text(stringResource(R.string.reading_export_filtered))
                if (failed) Text(failedMsg, color = cs.error)
                if (lastPage > 1) {
                    val scopeOptions = listOf(
                        ExportScope.LOADED_ONLY to stringResource(R.string.thread_export_scope_loaded),
                        ExportScope.ALL_PAGES to stringResource(R.string.thread_export_scope_all, ThreadExporter.MAX_FULL_EXPORT_PAGES),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.thread_export_scope_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = cs.onSurfaceVariant,
                        )
                        HiSegmentedControl(
                            labels = scopeOptions.map { it.second },
                            selectedIndex = scopeOptions.indexOfFirst { it.first == exportScope },
                        ) { idx ->
                            if (!isFetching && exportScope != scopeOptions[idx].first) {
                                pending = null
                                exportScope = scopeOptions[idx].first
                            }
                        }
                    }
                }

                val partial = pending
                if (partial != null) {
                    val (format, result) = partial
                    Text(
                        if (result.failedPages.isEmpty()) failedMsg else stringResource(
                            R.string.reading_export_missing, result.failedPages.joinToString("、"),
                        ),
                        color = cs.error,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { startExport(format) }) { Text(stringResource(R.string.common_action_retry)) }
                        if (result.floors.isNotEmpty()) {
                            OutlinedButton(onClick = { startExport(format, result) }) {
                                Text(stringResource(R.string.reading_export_continue))
                            }
                        }
                    }
                } else if (isFetching) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            HiLoadingSpinner(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text(
                                text = stringResource(R.string.thread_export_progress, progressCurrent, progressTotal),
                                style = MaterialTheme.typography.bodyMedium,
                                color = cs.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { activeJob?.cancel(); progressTotal = 0 }) {
                                Text(stringResource(R.string.settings_action_cancel))
                            }
                        }
                        LinearProgressIndicator(
                            progress = { (progressCurrent.toFloat() / progressTotal.coerceAtLeast(1)).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(4.dp),
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = { startExport(ExportFormat.PRINT_PDF) },
                            shape = HiShapeTokens.Medium,
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 46.dp),
                        ) {
                            Text(stringResource(R.string.thread_export_action_pdf))
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            FilledTonalButton(
                                onClick = { startExport(ExportFormat.SAVE_MD) },
                                enabled = saveMarkdownLauncher != null,
                                shape = HiShapeTokens.Medium,
                                border = hiTonalButtonBorder(HiTheme.state.eInkMode),
                                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 46.dp),
                            ) {
                                Text(stringResource(R.string.thread_export_action_md))
                            }
                            OutlinedButton(
                                onClick = { startExport(ExportFormat.SHARE_MD) },
                                shape = HiShapeTokens.Medium,
                                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 46.dp),
                            ) {
                                Text(stringResource(R.string.thread_export_action_share_md))
                            }
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                }
            }
        }
    }
}
