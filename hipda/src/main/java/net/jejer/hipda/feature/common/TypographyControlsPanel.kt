package net.jejer.hipda.feature.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.jejer.hipda.R
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.ui.designsystem.CustomFontEntry
import net.jejer.hipda.ui.designsystem.FontDownloadState
import net.jejer.hipda.ui.designsystem.HiCappedFontScale
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiLocalFontStore
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiSwitch
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.LocalOnlineFontManager
import net.jejer.hipda.ui.designsystem.OnlineFontItem
import net.jejer.hipda.ui.designsystem.OnlineFontManager
import net.jejer.hipda.ui.designsystem.contrastingContent
import net.jejer.hipda.ui.designsystem.feedback.hiPressScale
import net.jejer.hipda.ui.designsystem.feedback.rememberHiHaptics
import net.jejer.hipda.ui.designsystem.hiAccent
import net.jejer.hipda.ui.designsystem.hiFloatingSurface
import net.jejer.hipda.ui.designsystem.hiListDividerColor
import net.jejer.hipda.ui.designsystem.hiListDividerThickness
import net.jejer.hipda.ui.designsystem.resolveOnlineFontManager
import net.jejer.hipda.ui.designsystem.state.displayDownloadProgress

private val DownloadArrowVectorIcon: ImageVector by lazy {
    ImageVector.Builder("Typography.Download", 24.dp, 24.dp, 24f, 24f).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(12f, 4f); verticalLineTo(15f)
            moveTo(7.5f, 11f); lineTo(12f, 15.5f); lineTo(16.5f, 11f)
            moveTo(5f, 19.5f); horizontalLineTo(19f)
        }
    }.build()
}

private data class LineHeightPresetChip(
    val labelRes: Int,
    val multiplier: Float,
)

private val LINE_HEIGHT_PRESET_CHIPS = listOf(
    LineHeightPresetChip(R.string.typography_line_preset_tight, 1.20f),
    LineHeightPresetChip(R.string.typography_line_preset_medium, 1.60f),
    LineHeightPresetChip(R.string.typography_line_preset_loose, 1.85f),
    LineHeightPresetChip(R.string.typography_line_preset_wide, 2.10f),
)

private sealed interface SpecimenCardModel {
    val key: String
    val fontId: String
    val displayName: String
    val compactSub: String
    val isBuiltIn: Boolean
    val specimenAssetPath: String?

    data class BuiltIn(
        override val fontId: String,
        override val displayName: String,
        override val compactSub: String,
    ) : SpecimenCardModel {
        override val key: String get() = "builtin_$fontId"
        override val isBuiltIn: Boolean get() = true
        override val specimenAssetPath: String? get() = null
    }

    data class Online(
        val item: OnlineFontItem,
        val installed: Boolean,
    ) : SpecimenCardModel {
        override val key: String get() = "online_${item.fontId}"
        override val fontId: String get() = item.fontId
        override val displayName: String get() = item.displayName
        override val compactSub: String
            get() = if (installed) {
                "${item.familyTag} · 已下"
            } else {
                "${item.familyTag} ${OnlineFontManager.formatFileSizeMb(item.sizeBytes, compact = true)}"
            }
        override val isBuiltIn: Boolean get() = false
        override val specimenAssetPath: String? get() = item.specimenAssetPath
    }

    data class LocalCustom(
        val entry: CustomFontEntry,
        val displayLabel: String = entry.displayName,
        val familyTag: String = "本地",
    ) : SpecimenCardModel {
        override val key: String get() = "local_${entry.id}"
        override val fontId: String get() = entry.id
        override val displayName: String get() = displayLabel
        override val compactSub: String get() = "$familyTag · ${OnlineFontManager.formatFileSizeMb(entry.sizeBytes, compact = true)}"
        override val isBuiltIn: Boolean get() = false
        override val specimenAssetPath: String? get() = null
    }
}

/**
 * 字体安全删除共用 helper：若删除的是当前生效字体，先切回系统默认并等待两帧脱离旧 `Font(file)`，防止 API 26+ 崩溃。
 */
internal suspend fun safeDeleteInstalledFont(
    context: android.content.Context,
    fontId: String,
    isActive: Boolean,
    onResetToDefault: () -> Unit,
): Boolean {
    if (isActive) {
        onResetToDefault()
        withFrameNanos {}
        withFrameNanos {}
    }
    return withContext(Dispatchers.IO) { HiLocalFontStore.deleteCustomFont(context, fontId) }
}

/**
 * 纯函数排序字样卡片 ID：
 * 1. `系统默认` 固定首位；
 * 2. 若 `系统衬线` 当前生效则紧随其后；随后放全部用户已下载/本地导入字体（当前选用优先，其余按安装时间倒序）；
 * 3. 再放 `系统衬线`（若未在前列）及尚未下载的精选字体。
 */
internal fun sortSpecimenFontIds(
    activeFontId: String,
    installedFontLastModified: Map<String, Long>,
    displayNamesById: Map<String, String>,
    curatedFontIds: List<String>,
): List<String> {
    val result = ArrayList<String>(2 + installedFontLastModified.size + curatedFontIds.size)
    result.add(AppSettings.READING_FONT_SYSTEM_DEFAULT)
    val serifActive = activeFontId == AppSettings.READING_FONT_SYSTEM_SERIF
    if (serifActive) result.add(AppSettings.READING_FONT_SYSTEM_SERIF)

    val sortedInstalled = installedFontLastModified.keys.sortedWith(
        compareByDescending<String> { it == activeFontId }
            .thenByDescending { installedFontLastModified[it] ?: 0L }
            .thenBy { displayNamesById[it]?.lowercase(Locale.ROOT) ?: it.lowercase(Locale.ROOT) },
    )
    result.addAll(sortedInstalled)

    if (!serifActive) result.add(AppSettings.READING_FONT_SYSTEM_SERIF)
    val placed = result.toHashSet()
    curatedFontIds.filterNot { it in placed }.forEach { result.add(it) }
    return result
}

/** 设置页和 Aa 共用排版控件。拖动只改本地预览，松手才更新阅读界面。 */
@Composable
fun TypographyControlsPanel(
    controller: ReadingTypographyController,
    showPreviewCanvas: Boolean,
    modifier: Modifier = Modifier,
    compactMode: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
) {
    val cs = MaterialTheme.colorScheme
    val themeState = HiTheme.state
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = LocalPaneSnackbarController.current
    val haptics = rememberHiHaptics()
    val fontManager = LocalOnlineFontManager.current ?: remember(context) { resolveOnlineFontManager(context) }

    val downloadStates by fontManager.downloadStates.collectAsStateWithLifecycle()
    val catalogItems by fontManager.catalogItems.collectAsStateWithLifecycle()
    val fontVersion by HiLocalFontStore.fontVersion.collectAsStateWithLifecycle()
    val localFonts by produceState<List<CustomFontEntry>>(initialValue = emptyList(), context, fontVersion) {
        value = withContext(Dispatchers.IO) { HiLocalFontStore.listCustomFonts(context) }
    }

    var showOnlineLibrarySheet by remember { mutableStateOf(false) }
    var pendingDeleteFont by remember { mutableStateOf<Pair<String, String>?>(null) }

    val deletedFmt = stringResource(R.string.settings_font_deleted)
    val deleteFailed = stringResource(R.string.online_font_delete_failed)
    val resetDoneMsg = stringResource(R.string.typography_reset_done_snackbar)
    val undoLabel = stringResource(R.string.settings_action_undo)
    val sysDefaultLabel = stringResource(R.string.settings_font_system_default)
    val sysSerifLabel = stringResource(R.string.settings_font_system_serif)

    val curatedById = remember { OnlineFontManager.CuratedFonts.associateBy { it.fontId } }
    val catalogById = remember(catalogItems) { catalogItems.associateBy { it.fontId } }

    val cards = remember(localFonts, catalogById, controller.readingFontId, fontVersion, sysDefaultLabel, sysSerifLabel) {
        val localById = localFonts.associateBy { it.id }
        val installedTimestamps = localFonts.associate { it.id to it.lastModifiedMs }
        val displayNames = localFonts.associate { entry ->
            entry.id to (catalogById[entry.id]?.displayName ?: entry.displayName)
        }
        val orderedIds = sortSpecimenFontIds(
            activeFontId = controller.readingFontId,
            installedFontLastModified = installedTimestamps,
            displayNamesById = displayNames,
            curatedFontIds = OnlineFontManager.CuratedFonts.map { it.fontId },
        )
        orderedIds.mapNotNull { fontId ->
            when {
                fontId == AppSettings.READING_FONT_SYSTEM_DEFAULT ->
                    SpecimenCardModel.BuiltIn(fontId, sysDefaultLabel, "清晰均衡")
                fontId == AppSettings.READING_FONT_SYSTEM_SERIF ->
                    SpecimenCardModel.BuiltIn(fontId, sysSerifLabel, "适合长文")
                curatedById.containsKey(fontId) -> {
                    val item = curatedById.getValue(fontId)
                    val local = localById[fontId]
                    SpecimenCardModel.Online(
                        item = item,
                        installed = local != null,
                    )
                }
                localById.containsKey(fontId) -> {
                    val entry = localById.getValue(fontId)
                    val catalogMeta = catalogById[fontId]
                    SpecimenCardModel.LocalCustom(
                        entry = entry,
                        displayLabel = catalogMeta?.displayName ?: entry.displayName,
                        familyTag = catalogMeta?.familyTag ?: "本地",
                    )
                }
                else -> null
            }
        }
    }

    val sectionGap = if (compactMode) 12.dp else 16.dp
    Column(
        modifier = modifier.fillMaxWidth().padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(sectionGap),
    ) {
        if (showPreviewCanvas) {
            LiveTypographyPreviewCanvas()
        }

        Column(
            Modifier.fillMaxWidth().readerControlGroup(compactMode),
            verticalArrangement = Arrangement.spacedBy(if (compactMode) 4.dp else 10.dp),
        ) {
            HiCappedFontScale {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        Modifier.toggleable(
                            value = controller.linkTitleBodyFontSize,
                            role = Role.Switch,
                            onValueChange = { linked ->
                                haptics.tap()
                                if (linked) controller.onSetLinkedFontSizeSp(controller.bodyFontSizeSp)
                                else controller.onSetLinkTitleBodyFontSize(false)
                            },
                        ).heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(stringResource(R.string.typography_link_title_body), style = MaterialTheme.typography.bodyMedium)
                        HiSwitch(checked = controller.linkTitleBodyFontSize, onCheckedChange = null)
                    }
                    TextButton(
                        onClick = {
                            haptics.tap()
                            val prevTitleSp = controller.titleFontSizeSp
                            val prevBodySp = controller.bodyFontSizeSp
                            val prevLinked = controller.linkTitleBodyFontSize
                            val prevLineHeight = controller.lineHeightMultiplier
                            val prevDivider = controller.readingDividerStyle
                            val prevFontId = controller.readingFontId
                            fontManager.clearPendingSelection()
                            controller.onResetDefaults()
                            scope.launch {
                                snackbar.show(
                                    message = resetDoneMsg,
                                    target = PaneSnackbarTarget.ContentArea,
                                    actionLabel = undoLabel,
                                    onAction = {
                                        if (prevLinked) {
                                            controller.onSetLinkedFontSizeSp(prevBodySp)
                                        } else {
                                            controller.onSetLinkTitleBodyFontSize(false)
                                            controller.onSetTitleFontSizeSp(prevTitleSp)
                                            controller.onSetBodyFontSizeSp(prevBodySp)
                                        }
                                        controller.onSetLineHeightMultiplier(prevLineHeight)
                                        controller.onSetReadingDividerStyle(prevDivider)
                                        fontManager.clearPendingSelection()
                                        controller.onSelectReadingFont(prevFontId)
                                    },
                                )
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 4.dp),
                    ) {
                        Text(stringResource(R.string.typography_reset_defaults), color = cs.onSurfaceVariant, maxLines = 1)
                    }
                }
            }

            if (controller.linkTitleBodyFontSize) {
                FontSizeSpStepperRow(
                    label = stringResource(R.string.typography_unified_size_label),
                    accessibleLabel = stringResource(R.string.settings_font_size_title),
                    valueSp = controller.bodyFontSizeSp,
                    minSp = AppSettings.MIN_TITLE_FONT_SIZE_SP,
                    maxSp = AppSettings.MAX_TITLE_FONT_SIZE_SP,
                    onValueChange = controller.onSetLinkedFontSizeSp,
                )
            } else {
                FontSizeSpStepperRow(
                    label = stringResource(R.string.typography_title_size_label),
                    valueSp = controller.titleFontSizeSp,
                    minSp = AppSettings.MIN_TITLE_FONT_SIZE_SP,
                    maxSp = AppSettings.MAX_TITLE_FONT_SIZE_SP,
                    onValueChange = controller.onSetTitleFontSizeSp,
                )
                FontSizeSpStepperRow(
                    label = stringResource(R.string.typography_body_size_label),
                    valueSp = controller.bodyFontSizeSp,
                    minSp = AppSettings.MIN_BODY_FONT_SIZE_SP,
                    maxSp = AppSettings.MAX_BODY_FONT_SIZE_SP,
                    onValueChange = controller.onSetBodyFontSizeSp,
                )
            }
            HiCappedFontScale {
                LineHeightControl(controller.lineHeightMultiplier, controller.onSetLineHeightMultiplier)
                ReadingDividerControl(controller.readingDividerStyle, controller.onSetReadingDividerStyle)
            }
        }

        if (!compactMode || themeState.eInkMode) {
            HorizontalDivider(color = hiListDividerColor(cs, themeState), thickness = hiListDividerThickness(themeState))
        }

        HiCappedFontScale {
            val fontActions = ButtonDefaults.textButtonColors(
                contentColor = cs.textAccentOn(cs.hiFloatingSurface()),
            )
            Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.settings_font_family_title),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = {
                            haptics.tap()
                            showOnlineLibrarySheet = true
                        },
                        colors = fontActions,
                        contentPadding = PaddingValues(horizontal = 4.dp),
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(stringResource(R.string.typography_more_fonts))
                    }
                }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    // 收起时只加载前两行字样，系统默认、当前选用和最近安装的字体已排在前面。
                    val minCardWidth = with(LocalDensity.current) { 75.sp.toDp() } + 20.dp
                    val cols = if (maxWidth >= minCardWidth * 3 + 16.dp) 3 else 2
                    var expanded by rememberSaveable { mutableStateOf(false) }
                    val limit = cols * 2
                    val visible = if (expanded) cards.size else minOf(cards.size, limit)
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        for (start in 0 until visible step cols) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                repeat(cols) { offset ->
                                    val card = cards.getOrNull(start + offset)
                                    if (card == null) {
                                        Spacer(Modifier.weight(1f))
                                    } else key(card.key) {
                                        FontSpecimenCard(
                                            card = card,
                                            isActive = controller.readingFontId == card.fontId,
                                            downloadState = downloadStates[card.fontId],
                                            onClick = {
                                                haptics.tap()
                                                when {
                                                    fontManager.downloadStates.value[card.fontId] is FontDownloadState.Downloading ->
                                                        fontManager.cancelDownload(card.fontId)
                                                    card is SpecimenCardModel.Online && !card.installed ->
                                                        fontManager.startDownload(context, card.item, controller.onSelectReadingFont)
                                                    else -> {
                                                        fontManager.clearPendingSelection()
                                                        controller.onSelectReadingFont(card.fontId)
                                                    }
                                                }
                                            },
                                            onLongClick = if (
                                                (card is SpecimenCardModel.Online && card.installed) ||
                                                card is SpecimenCardModel.LocalCustom
                                            ) {
                                                {
                                                    haptics.tap()
                                                    pendingDeleteFont = card.fontId to card.displayName
                                                }
                                            } else null,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                            }
                        }
                        if (cards.size > limit) {
                            TextButton(onClick = { expanded = !expanded }, colors = fontActions) {
                                Text(
                                    if (expanded) stringResource(R.string.reader_fonts_collapse)
                                    else stringResource(R.string.reader_fonts_expand, cards.size - limit),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    pendingDeleteFont?.let { (fontId, displayName) ->
        AlertDialog(
            onDismissRequest = { pendingDeleteFont = null },
            title = { Text(stringResource(R.string.typography_delete_font_title)) },
            text = { Text(stringResource(R.string.typography_delete_font_message, displayName)) },
            dismissButton = {
                TextButton(onClick = { pendingDeleteFont = null }) {
                    Text(stringResource(R.string.settings_action_cancel))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteFont = null
                        scope.launch {
                            val deleted = safeDeleteInstalledFont(
                                context = context,
                                fontId = fontId,
                                isActive = controller.readingFontId == fontId,
                                onResetToDefault = {
                                    fontManager.clearPendingSelection()
                                    controller.onSelectReadingFont(AppSettings.READING_FONT_SYSTEM_DEFAULT)
                                },
                            )
                            snackbar.show(if (deleted) String.format(deletedFmt, displayName) else deleteFailed, PaneSnackbarTarget.ContentArea)
                        }
                    },
                ) {
                    Text(stringResource(R.string.typography_delete_font_confirm), color = cs.error)
                }
            },
        )
    }

    if (showOnlineLibrarySheet) {
        OnlineFontLibrarySheet(
            selectedFontId = controller.readingFontId,
            fontManager = fontManager,
            onSelectFont = { fontId -> controller.onSelectReadingFont(fontId) },
            onDismiss = { showOnlineLibrarySheet = false },
        )
    }
}

@Composable
private fun TypographyPreset(
    label: String,
    active: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val ink = HiTheme.state.eInkMode
    val accent = cs.hiAccent()
    val foreground = if (active) accent.contrastingContent() else cs.onSurfaceVariant
    Surface(
        selected = active,
        onClick = onClick,
        modifier = modifier,
        shape = HiShapeTokens.Small,
        color = if (active) accent else cs.surface,
        border = BorderStroke(
            if (active) 1.dp else 0.75.dp,
            when {
                ink -> HiEInkTokens.InkBlack
                active -> foreground.copy(alpha = 0.4f)
                else -> cs.outlineVariant
            },
        ),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally),
        ) {
            if (active) Icon(Icons.Rounded.Check, null, Modifier.size(13.dp), tint = foreground)
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (active || ink && HiTheme.state.eInkBoldText) FontWeight.SemiBold else FontWeight.Normal,
                color = foreground,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
internal fun LiveTypographyPreviewCanvas() {
    val cs = MaterialTheme.colorScheme
    val themeState = HiTheme.state
    Surface(
        shape = HiShapeTokens.Medium,
        color = if (themeState.eInkMode) HiEInkTokens.PaperWhite else cs.surfaceContainerLow,
        border = if (themeState.eInkMode) BorderStroke(1.dp, HiEInkTokens.WireframeBorder) else BorderStroke(0.5.dp, cs.outlineVariant.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.settings_font_preview_unread_title),
                style = HiTheme.typography.threadTitle,
                color = cs.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(R.string.settings_font_preview_read_title),
                style = HiTheme.typography.threadTitleRead,
                color = if (themeState.eInkMode) HiEInkTokens.visitedText(themeState.eInkBoldText) else cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            ReadingDivider()
            Text(
                text = stringResource(R.string.settings_font_preview_body),
                style = HiTheme.typography.postBody,
                color = cs.onSurface,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun FontSizeSpStepperRow(
    label: String,
    valueSp: Int,
    minSp: Int,
    maxSp: Int,
    accessibleLabel: String = label,
    onValueChange: (Int) -> Unit,
) {
    val haptics = rememberHiHaptics()
    val size = valueSp.coerceIn(minSp, maxSp)
    var preview by remember(size) { mutableIntStateOf(size) }
    HiCappedFontScale {
        Column {
            ReaderStepSlider(
                label, preview, minSp..maxSp, step = 1, display = "${preview}sp",
                accessibleLabel = accessibleLabel, fontSize = true,
                change = { preview = it },
                commit = {
                    if (preview != size) {
                        haptics.tap()
                        onValueChange(preview)
                    }
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LineHeightControl(value: Float, onValueChange: (Float) -> Unit) {
    val range = AppSettings.MIN_LINE_HEIGHT_MULTIPLIER..AppSettings.MAX_LINE_HEIGHT_MULTIPLIER
    val slider = remember(value) { SliderState(value.coerceIn(range), steps = 0, trackRange = range) }
    val preview by remember(slider) { derivedStateOf { AppSettings.snapLineHeightMultiplier(slider.value) } }
    val haptics = rememberHiHaptics()
    val label = stringResource(R.string.settings_line_spacing_title)
    val display = String.format(Locale.US, "%.2f×", preview)
    fun commit(next: Float) {
        slider.value = next
        if (abs(next - value) > 0.001f) {
            haptics.tap()
            onValueChange(next)
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ReaderControlLabel(label, display)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            LINE_HEIGHT_PRESET_CHIPS.forEach { preset ->
                TypographyPreset(
                    label = stringResource(preset.labelRes),
                    active = abs(preview - preset.multiplier) < 0.025f,
                    modifier = Modifier.weight(1f).height(34.dp),
                    onClick = { commit(preset.multiplier) },
                )
            }
        }
        ReaderSlider(slider, label, display, Modifier.fillMaxWidth()) {
            commit(AppSettings.snapLineHeightMultiplier(slider.value))
        }
    }
}

@Composable
private fun FontSpecimenCard(
    card: SpecimenCardModel,
    isActive: Boolean,
    downloadState: FontDownloadState?,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val themeState = HiTheme.state
    val context = LocalContext.current
    val interaction = remember { MutableInteractionSource() }
    val isInstalled = card.isBuiltIn || card is SpecimenCardModel.LocalCustom || (card is SpecimenCardModel.Online && card.installed)
    val previewFamily by produceState<FontFamily>(
        initialValue = FontFamily.Default,
        context,
        card.fontId,
        isInstalled,
        card.specimenAssetPath,
    ) {
        value = withContext(Dispatchers.IO) {
            if (isInstalled) {
                HiLocalFontStore.resolveFontFamily(context, card.fontId)
            } else {
                HiLocalFontStore.resolveSpecimenFontFamily(context, card.specimenAssetPath) ?: FontFamily.Default
            }
        }
    }
    val bgColor = when {
        themeState.eInkMode -> HiEInkTokens.PaperWhite
        isActive -> cs.primaryContainer.copy(alpha = 0.45f)
        else -> cs.surfaceContainerLow
    }
    val border = when {
        themeState.eInkMode -> BorderStroke(if (isActive) 1.5.dp else 0.75.dp, if (isActive) HiEInkTokens.InkBlack else HiEInkTokens.SubtleDivider)
        isActive -> BorderStroke(1.5.dp, cs.hiAccent())
        else -> BorderStroke(0.5.dp, cs.outlineVariant.copy(alpha = 0.5f))
    }

    Surface(
        shape = HiShapeTokens.Medium,
        color = bgColor,
        border = border,
        modifier = modifier
            .heightIn(min = 72.dp)
            .clip(HiShapeTokens.Medium)
            .hiPressScale(interaction)
            .combinedClickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .semantics { selected = isActive },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = card.displayName,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontFamily = previewFamily,
                    fontSize = 15.sp,
                ),
                color = if (isActive) cs.onPrimaryContainer else cs.onSurface,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )

            if (downloadState is FontDownloadState.Downloading) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    val progress = displayDownloadProgress(downloadState.progress)
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth().height(3.dp).clip(HiShapeTokens.Full),
                    )
                    Text(
                        text = "${(progress * 100).roundToInt()}% · 取消",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                        color = cs.textAccentOn(bgColor),
                        maxLines = 1,
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = if (downloadState is FontDownloadState.Failed) "重试" else card.compactSub,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                        color = if (downloadState is FontDownloadState.Failed) cs.error else cs.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    when {
                        isActive -> Box(
                            modifier = Modifier.size(16.dp).clip(CircleShape).background(cs.hiAccent()),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.Check, contentDescription = null, tint = cs.hiAccent().contrastingContent(), modifier = Modifier.size(11.dp))
                        }
                        !isInstalled -> Icon(
                            imageVector = DownloadArrowVectorIcon,
                            contentDescription = null,
                            tint = cs.onSurfaceVariant,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
        }
    }
}
