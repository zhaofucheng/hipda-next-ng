package net.jejer.hipda.feature.common

import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.jejer.hipda.R
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.ui.designsystem.CustomFontImportResult
import net.jejer.hipda.ui.designsystem.FontCategory
import net.jejer.hipda.ui.designsystem.FontDownloadState
import net.jejer.hipda.ui.designsystem.HiCappedFontScale
import net.jejer.hipda.ui.designsystem.HiLocalFontStore
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.OnlineFontItem
import net.jejer.hipda.ui.designsystem.OnlineFontManager
import net.jejer.hipda.ui.designsystem.feedback.rememberHiHaptics
import net.jejer.hipda.ui.designsystem.state.HiLoadingSpinner

/**
 * 完整在线中文字体库底部弹层（支持搜索、分类筛选、刷新、下载/取消、删除与 SAF 导入本地字体）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnlineFontLibrarySheet(
    selectedFontId: String,
    fontManager: OnlineFontManager,
    onSelectFont: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = LocalPaneSnackbarController.current
    val haptics = rememberHiHaptics()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val catalog by fontManager.catalogItems.collectAsStateWithLifecycle()
    val isLoading by fontManager.isLoadingCatalog.collectAsStateWithLifecycle()
    val catalogError by fontManager.catalogError.collectAsStateWithLifecycle()
    val downloadStates by fontManager.downloadStates.collectAsStateWithLifecycle()
    val fontVersion by HiLocalFontStore.fontVersion.collectAsStateWithLifecycle()

    var query by remember { mutableStateOf("") }
    var activeCategory by remember { mutableStateOf(FontCategory.ALL) }
    var isImporting by remember { mutableStateOf(false) }

    val importSuccessFmt = stringResource(R.string.settings_font_import_success)
    val importInvalidMsg = stringResource(R.string.settings_font_import_invalid)
    val importFailedMsg = stringResource(R.string.settings_font_import_failed)
    val deletedFmt = stringResource(R.string.settings_font_deleted)

    val installedIds by produceState<Set<String>>(initialValue = emptySet(), context, fontVersion) {
        value = withContext(Dispatchers.IO) {
            HiLocalFontStore.listCustomFonts(context).mapTo(HashSet()) { it.id }
        }
    }

    LaunchedEffect(fontManager, context) {
        fontManager.loadFullCatalog(context, forceRefresh = false)
    }

    val fontPickerLauncher = if (LocalActivityResultRegistryOwner.current != null) {
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null || isImporting) return@rememberLauncherForActivityResult
            isImporting = true
            scope.launch {
                val result = withContext(Dispatchers.IO) { HiLocalFontStore.importFont(context, uri) }
                isImporting = false
                when (result) {
                    is CustomFontImportResult.Success -> {
                        onSelectFont(result.entry.id)
                        snackbar.show(String.format(importSuccessFmt, result.entry.displayName), PaneSnackbarTarget.ContentArea)
                    }
                    CustomFontImportResult.InvalidFormat ->
                        snackbar.show(importInvalidMsg, PaneSnackbarTarget.ContentArea)
                    CustomFontImportResult.Failed ->
                        snackbar.show(importFailedMsg, PaneSnackbarTarget.ContentArea)
                }
            }
        }
    } else {
        null
    }

    val filtered = remember(catalog, query, activeCategory, selectedFontId, installedIds) {
        val kw = query.trim().lowercase()
        catalog.filter { item ->
            val catOk = activeCategory == FontCategory.ALL || item.category == activeCategory
            val kwOk = kw.isEmpty() || item.displayName.lowercase().contains(kw) || item.familyTag.lowercase().contains(kw)
            catOk && kwOk
        }.sortedWith(
            compareByDescending<OnlineFontItem> { it.fontId == selectedFontId }
                .thenByDescending { it.fontId in installedIds },
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = HiShapeTokens.Large,
        containerColor = cs.surfaceContainerHigh,
    ) {
        HiCappedFontScale {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.82f)
                    .navigationBarsPadding(),
            ) {
                // 标题栏 + 导入本地 + 刷新
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.typography_online_library_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = cs.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(
                        onClick = {
                            if (!isImporting) {
                                haptics.tap()
                                fontPickerLauncher?.launch(arrayOf("*/*"))
                            }
                        },
                        enabled = !isImporting && fontPickerLauncher != null,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.height(36.dp),
                    ) {
                        if (isImporting) {
                            HiLoadingSpinner(Modifier.size(14.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(stringResource(R.string.typography_import_local_short), maxLines = 1)
                    }
                    IconButton(
                        onClick = {
                            haptics.tap()
                            scope.launch { fontManager.loadFullCatalog(context, forceRefresh = true) }
                        },
                        enabled = !isLoading,
                        modifier = Modifier.size(40.dp),
                    ) {
                        if (isLoading) {
                            HiLoadingSpinner(Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.Refresh, contentDescription = stringResource(R.string.common_action_refresh), tint = cs.onSurfaceVariant)
                        }
                    }
                }

                // 搜索框
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(stringResource(R.string.typography_search_fonts_hint), maxLines = 1) },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    trailingIcon = if (query.isNotEmpty()) {
                        {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        }
                    } else null,
                    singleLine = true,
                    shape = HiShapeTokens.Medium,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                )

                // 分类筛选行
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FontCategory.entries.forEach { category ->
                        FilterChip(
                            selected = activeCategory == category,
                            onClick = {
                                haptics.tap()
                                activeCategory = category
                            },
                            label = { Text(category.label, maxLines = 1) },
                        )
                    }
                }

                if (!catalogError.isNullOrBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = catalogError.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = {
                                haptics.tap()
                                scope.launch { fontManager.loadFullCatalog(context, forceRefresh = true) }
                            },
                            enabled = !isLoading,
                        ) {
                            Text(stringResource(R.string.typography_retry_catalog))
                        }
                    }
                }

                HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f), thickness = 0.5.dp)

                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = 8.dp),
                ) {
                    items(filtered, key = { it.fontId }) { item ->
                        OnlineFontLibraryRow(
                            item = item,
                            installed = item.fontId in installedIds,
                            isActive = selectedFontId == item.fontId,
                            downloadState = downloadStates[item.fontId],
                            onClick = {
                                haptics.tap()
                                val dl = downloadStates[item.fontId]
                                when {
                                    dl is FontDownloadState.Downloading -> fontManager.cancelDownload(item.fontId)
                                    item.fontId in installedIds -> onSelectFont(item.fontId)
                                    else -> {
                                        fontManager.clearFailure(item.fontId)
                                        fontManager.startDownload(context, item) { installedId ->
                                            onSelectFont(installedId)
                                        }
                                    }
                                }
                            },
                            onDelete = if (item.fontId in installedIds) {
                                {
                                    haptics.tap()
                                    scope.launch {
                                        safeDeleteInstalledFont(
                                            context = context,
                                            fontId = item.fontId,
                                            isActive = selectedFontId == item.fontId,
                                            onResetToDefault = { onSelectFont(AppSettings.READING_FONT_SYSTEM_DEFAULT) },
                                        )
                                        snackbar.show(String.format(deletedFmt, item.displayName), PaneSnackbarTarget.ContentArea)
                                    }
                                }
                            } else null,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OnlineFontLibraryRow(
    item: OnlineFontItem,
    installed: Boolean,
    isActive: Boolean,
    downloadState: FontDownloadState?,
    onClick: () -> Unit,
    onDelete: (() -> Unit)?,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 58.dp)
            .clickable(onClick = onClick)
            .padding(start = 18.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = item.displayName,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (isActive) cs.primary else cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Box(
                    modifier = Modifier
                        .clip(HiShapeTokens.Small)
                        .background(cs.surfaceContainerHighest)
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                ) {
                    Text(item.familyTag, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                }
            }
            when (downloadState) {
                is FontDownloadState.Downloading -> {
                    LinearProgressIndicator(
                        progress = { downloadState.progress },
                        modifier = Modifier.fillMaxWidth().height(3.dp).clip(HiShapeTokens.Full),
                    )
                    Text(
                        text = "下载中 ${(downloadState.progress * 100).roundToInt()}% · 点击取消",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.primary,
                    )
                }
                is FontDownloadState.Failed -> {
                    Text(downloadState.message, style = MaterialTheme.typography.bodySmall, color = cs.error)
                }
                else -> {
                    val statusText = when {
                        isActive -> "当前使用"
                        installed -> "已下载 · 点击启用"
                        else -> OnlineFontManager.formatFileSizeMb(item.sizeBytes)
                    }
                    Text(statusText, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
            }
        }

        when {
            isActive -> Icon(Icons.Rounded.Check, contentDescription = null, tint = cs.primary, modifier = Modifier.padding(end = 8.dp).size(20.dp))
            downloadState is FontDownloadState.Downloading -> Icon(Icons.Rounded.Close, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.padding(end = 8.dp).size(20.dp))
            !installed -> Text(
                text = stringResource(R.string.typography_download_action),
                style = MaterialTheme.typography.labelLarge,
                color = cs.primary,
                modifier = Modifier.padding(end = 10.dp),
            )
        }

        if (onDelete != null) {
            IconButton(onClick = onDelete, modifier = Modifier.size(40.dp)) {
                Icon(
                    Icons.Rounded.Delete,
                    contentDescription = stringResource(R.string.settings_font_delete_cd, item.displayName),
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
