package net.jejer.hipda.feature.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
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
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.LocalOnlineFontManager
import net.jejer.hipda.ui.designsystem.OnlineFontItem
import net.jejer.hipda.ui.designsystem.OnlineFontManager
import net.jejer.hipda.ui.designsystem.feedback.hiPressScale
import net.jejer.hipda.ui.designsystem.feedback.rememberHiHaptics
import net.jejer.hipda.ui.designsystem.hiListDividerColor
import net.jejer.hipda.ui.designsystem.hiListDividerThickness
import net.jejer.hipda.ui.designsystem.resolveOnlineFontManager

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
        val lastModifiedMs: Long = 0L,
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

/**
 * 阅读 App 风格共用排版面板（由 `SettingsGroup.Typography` 与浮窗 `ReadingTypographySheet` 复用）：
 * - 可选实时阅读预览画布（设置页显示，浮窗卡片隐藏以便大幅露出背后正文）；
 * - 独立标题/正文字号 + 联动开关 + 恢复默认；
 * - 4 档行距预设 + 0.05× 细调滑块（逐档轻触感）；
 * - 紧凑 3 列字样卡片（内置系统字体 + 6 款高区分度精选字体，未下载即用真实子集字形预览 + 「+ 更多字体」）。
 */
@OptIn(ExperimentalMaterial3Api::class)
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
                    SpecimenCardModel.BuiltIn(fontId, sysSerifLabel, "系统衬线")
                curatedById.containsKey(fontId) -> {
                    val item = curatedById.getValue(fontId)
                    val local = localById[fontId]
                    SpecimenCardModel.Online(
                        item = item,
                        installed = local != null,
                        lastModifiedMs = local?.lastModifiedMs ?: 0L,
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

        // 字号调节区块（标题/正文联动或独立）
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (compactMode) 4.dp else 10.dp)) {
            HiCappedFontScale {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.settings_font_size_title),
                        style = if (compactMode) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
                        color = cs.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    FilterChip(
                        selected = controller.linkTitleBodyFontSize,
                        onClick = {
                            haptics.tap()
                            val nextLinked = !controller.linkTitleBodyFontSize
                            controller.onSetLinkTitleBodyFontSize(nextLinked)
                            if (nextLinked) {
                                val synced = controller.bodyFontSizeSp.coerceIn(
                                    AppSettings.MIN_TITLE_FONT_SIZE_SP,
                                    AppSettings.MAX_TITLE_FONT_SIZE_SP,
                                )
                                controller.onSetTitleFontSizeSp(synced)
                                controller.onSetBodyFontSizeSp(synced)
                            }
                        },
                        border = if (HiTheme.state.eInkMode) FilterChipDefaults.filterChipBorder(
                            enabled = true, selected = controller.linkTitleBodyFontSize,
                            borderColor = HiEInkTokens.WireframeBorder,
                            selectedBorderColor = HiEInkTokens.InkBlack,
                            selectedBorderWidth = 1.5.dp,
                        ) else FilterChipDefaults.filterChipBorder(enabled = true, selected = controller.linkTitleBodyFontSize),
                        label = { Text(stringResource(R.string.typography_link_title_body), maxLines = 1) },
                    )
                    TextButton(
                        onClick = {
                            haptics.tap()
                            val prevTitleSp = controller.titleFontSizeSp
                            val prevBodySp = controller.bodyFontSizeSp
                            val prevLinked = controller.linkTitleBodyFontSize
                            val prevLineHeight = controller.lineHeightMultiplier
                            val prevFontId = controller.readingFontId
                            fontManager.clearPendingSelection()
                            controller.onResetDefaults()
                            scope.launch {
                                snackbar.show(
                                    message = resetDoneMsg,
                                    target = PaneSnackbarTarget.ContentArea,
                                    actionLabel = undoLabel,
                                    onAction = {
                                        controller.onSetLinkTitleBodyFontSize(prevLinked)
                                        controller.onSetTitleFontSizeSp(prevTitleSp)
                                        controller.onSetBodyFontSizeSp(prevBodySp)
                                        controller.onSetLineHeightMultiplier(prevLineHeight)
                                        fontManager.clearPendingSelection()
                                        controller.onSelectReadingFont(prevFontId)
                                    },
                                )
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) {
                        Text(stringResource(R.string.typography_reset_defaults), maxLines = 1)
                    }
                }
            }

            if (controller.linkTitleBodyFontSize) {
                val unifiedSp = controller.bodyFontSizeSp.coerceIn(
                    AppSettings.MIN_TITLE_FONT_SIZE_SP,
                    AppSettings.MAX_TITLE_FONT_SIZE_SP,
                )
                FontSizeSpStepperRow(
                    label = stringResource(R.string.typography_unified_size_label),
                    valueSp = unifiedSp,
                    minSp = AppSettings.MIN_TITLE_FONT_SIZE_SP,
                    maxSp = AppSettings.MAX_TITLE_FONT_SIZE_SP,
                    onValueChange = { next ->
                        controller.onSetTitleFontSizeSp(next)
                        controller.onSetBodyFontSizeSp(next)
                    },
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
        }

        HorizontalDivider(
            color = hiListDividerColor(cs, themeState),
            thickness = hiListDividerThickness(themeState),
        )

        // 行距调节区块（4 档预设 + 连续跟手滑块）
        val lineHeightTarget = controller.lineHeightMultiplier.coerceIn(
            AppSettings.MIN_LINE_HEIGHT_MULTIPLIER,
            AppSettings.MAX_LINE_HEIGHT_MULTIPLIER,
        )
        val lineHeightSliderState = remember {
            SliderState(
                value = lineHeightTarget,
                steps = 0,
                trackRange = AppSettings.MIN_LINE_HEIGHT_MULTIPLIER..AppSettings.MAX_LINE_HEIGHT_MULTIPLIER,
            )
        }
        var lastCommittedLineHeight by remember { mutableFloatStateOf(lineHeightTarget) }
        LaunchedEffect(lineHeightTarget, lineHeightSliderState.isDragging) {
            if (!lineHeightSliderState.isDragging) {
                lastCommittedLineHeight = lineHeightTarget
                if (abs(lineHeightSliderState.value - lineHeightTarget) > 0.001f) {
                    lineHeightSliderState.value = lineHeightTarget
                }
            }
        }
        val displayedLineHeight = if (lineHeightSliderState.isDragging) lastCommittedLineHeight else lineHeightTarget
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (compactMode) 4.dp else 8.dp)) {
            HiCappedFontScale {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.settings_line_spacing_title),
                        style = if (compactMode) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
                        color = cs.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = String.format(Locale.US, "%.2f×", displayedLineHeight),
                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                        color = cs.primary,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                LINE_HEIGHT_PRESET_CHIPS.forEach { preset ->
                    val active = abs(displayedLineHeight - preset.multiplier) < 0.025f
                    Surface(
                        onClick = {
                            haptics.tap()
                            lastCommittedLineHeight = preset.multiplier
                            lineHeightSliderState.value = preset.multiplier
                            controller.onSetLineHeightMultiplier(preset.multiplier)
                        },
                        shape = HiShapeTokens.Small,
                        color = when {
                            themeState.eInkMode -> HiEInkTokens.PaperWhite
                            active -> cs.primaryContainer.copy(alpha = 0.85f)
                            else -> cs.surfaceContainerHighest.copy(alpha = 0.55f)
                        },
                        border = when {
                            themeState.eInkMode -> BorderStroke(if (active) 1.25.dp else 0.75.dp, if (active) HiEInkTokens.InkBlack else HiEInkTokens.SubtleDivider)
                            active -> BorderStroke(1.dp, cs.primary.copy(alpha = 0.45f))
                            else -> null
                        },
                        modifier = Modifier.weight(1f).height(if (compactMode) 30.dp else 34.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = stringResource(preset.labelRes),
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                ),
                                color = if (active) cs.primary else cs.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
            val lineHeightInteraction = remember { MutableInteractionSource() }
            Slider(
                state = lineHeightSliderState,
                onValueChange = { raw ->
                    val clamped = raw.coerceIn(
                        AppSettings.MIN_LINE_HEIGHT_MULTIPLIER,
                        AppSettings.MAX_LINE_HEIGHT_MULTIPLIER,
                    )
                    lineHeightSliderState.value = clamped
                    val snapped = AppSettings.snapLineHeightMultiplier(clamped)
                    if (abs(snapped - lastCommittedLineHeight) > 0.001f) {
                        lastCommittedLineHeight = snapped
                        haptics.tap()
                        controller.onSetLineHeightMultiplier(snapped)
                    }
                },
                colors = SliderDefaults.colors(
                    inactiveTrackColor = if (HiTheme.state.eInkMode) HiEInkTokens.SubtleDivider else cs.surfaceContainerHighest,
                ),
                interactionSource = lineHeightInteraction,
                thumb = {
                    Box(Modifier.height(48.dp), contentAlignment = Alignment.Center) {
                        SliderDefaults.Thumb(interactionSource = lineHeightInteraction)
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp)
                    .heightIn(min = 48.dp),
            )
        }

        HorizontalDivider(
            color = hiListDividerColor(cs, themeState),
            thickness = hiListDividerThickness(themeState),
        )

        // 紧凑 3 列字样卡片网格（9 个元素刚好 3×3 整齐排布）
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (compactMode) 6.dp else 8.dp)) {
            if (!compactMode) {
                Text(
                    text = stringResource(R.string.settings_font_family_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = cs.onSurface,
                )
            }

            val cols = 3
            val totalCells = cards.size + 1
            val rows = (totalCells + cols - 1) / cols
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (rowIdx in 0 until rows) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        for (colIdx in 0 until cols) {
                            val cellIdx = rowIdx * cols + colIdx
                            when {
                                cellIdx < cards.size -> {
                                    val card = cards[cellIdx]
                                    val dlState = downloadStates[card.fontId]
                                    FontSpecimenCard(
                                        card = card,
                                        isActive = controller.readingFontId == card.fontId,
                                        downloadState = dlState,
                                        onClick = {
                                            when {
                                                fontManager.downloadStates.value[card.fontId] is FontDownloadState.Downloading -> {
                                                    haptics.tap()
                                                    fontManager.cancelDownload(card.fontId)
                                                }
                                                card is SpecimenCardModel.Online && !card.installed -> {
                                                    haptics.tap()
                                                    fontManager.startDownload(context, card.item) { installedId ->
                                                        controller.onSelectReadingFont(installedId)
                                                    }
                                                }
                                                else -> {
                                                    haptics.tap()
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
                                cellIdx == cards.size -> {
                                    MoreFontsEntryCard(
                                        onClick = {
                                            haptics.tap()
                                            showOnlineLibrarySheet = true
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                else -> Spacer(Modifier.weight(1f))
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
private fun LiveTypographyPreviewCanvas() {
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
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            HorizontalDivider(color = hiListDividerColor(cs, themeState), thickness = hiListDividerThickness(themeState))
            Text(
                text = stringResource(R.string.settings_font_preview_body),
                style = HiTheme.typography.postBody,
                color = cs.onSurface,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FontSizeSpStepperRow(
    label: String,
    valueSp: Int,
    minSp: Int,
    maxSp: Int,
    onValueChange: (Int) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val haptics = rememberHiHaptics()
    val safeVal = valueSp.coerceIn(minSp, maxSp)
    val targetFloat = safeVal.toFloat()
    val sliderState = remember(minSp, maxSp) {
        SliderState(
            value = targetFloat,
            steps = (maxSp - minSp - 1).coerceAtLeast(0),
            trackRange = minSp.toFloat()..maxSp.toFloat(),
        )
    }
    var lastCommittedSp by remember(minSp, maxSp) { mutableIntStateOf(safeVal) }
    LaunchedEffect(targetFloat, sliderState.isDragging) {
        if (!sliderState.isDragging) {
            lastCommittedSp = safeVal
            if (sliderState.value != targetFloat) {
                sliderState.value = targetFloat
            }
        }
    }
    val displaySp = if (sliderState.isDragging) lastCommittedSp else safeVal
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(0.dp)) {
        HiCappedFontScale {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "${displaySp}sp",
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                    color = cs.primary,
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val decCd = stringResource(R.string.settings_font_size_decrease)
            IconButton(
                onClick = {
                    if (safeVal > minSp) {
                        haptics.tap()
                        onValueChange(safeVal - 1)
                    }
                },
                enabled = safeVal > minSp,
                modifier = Modifier.defaultMinSize(48.dp, 48.dp).semantics { contentDescription = decCd },
            ) {
                Text("A-", style = MaterialTheme.typography.titleSmall, color = if (safeVal > minSp) cs.onSurface else cs.onSurfaceVariant.copy(alpha = 0.4f))
            }
            val sliderInteraction = remember { MutableInteractionSource() }
            Box(Modifier.weight(1f).heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                Slider(
                    state = sliderState,
                    onValueChange = { raw ->
                        val clamped = raw.coerceIn(minSp.toFloat(), maxSp.toFloat())
                        sliderState.value = clamped
                        val next = clamped.roundToInt().coerceIn(minSp, maxSp)
                        if (next != lastCommittedSp) {
                            lastCommittedSp = next
                            haptics.tap()
                            onValueChange(next)
                        }
                    },
                    colors = SliderDefaults.colors(
                    inactiveTrackColor = if (HiTheme.state.eInkMode) HiEInkTokens.SubtleDivider else cs.surfaceContainerHighest,
                ),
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
                        .semantics { stateDescription = "${displaySp}sp" },
                )
            }
            val incCd = stringResource(R.string.settings_font_size_increase)
            IconButton(
                onClick = {
                    if (safeVal < maxSp) {
                        haptics.tap()
                        onValueChange(safeVal + 1)
                    }
                },
                enabled = safeVal < maxSp,
                modifier = Modifier.defaultMinSize(48.dp, 48.dp).semantics { contentDescription = incCd },
            ) {
                Text("A+", style = MaterialTheme.typography.titleMedium, color = if (safeVal < maxSp) cs.onSurface else cs.onSurfaceVariant.copy(alpha = 0.4f))
            }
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
        isActive -> BorderStroke(1.5.dp, cs.primary)
        else -> BorderStroke(0.5.dp, cs.outlineVariant.copy(alpha = 0.5f))
    }

    Surface(
        shape = HiShapeTokens.Medium,
        color = bgColor,
        border = border,
        modifier = modifier
            .height(72.dp)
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
                color = if (isActive) cs.primary else cs.onSurface,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )

            if (downloadState is FontDownloadState.Downloading) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    LinearProgressIndicator(
                        progress = { downloadState.progress },
                        modifier = Modifier.fillMaxWidth().height(3.dp).clip(HiShapeTokens.Full),
                    )
                    Text(
                        text = "${(downloadState.progress * 100).roundToInt()}% · 取消",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                        color = cs.primary,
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
                            modifier = Modifier.size(16.dp).clip(CircleShape).background(cs.primary),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.Check, contentDescription = null, tint = cs.onPrimary, modifier = Modifier.size(11.dp))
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

@Composable
private fun MoreFontsEntryCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val themeState = HiTheme.state
    val interaction = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        interactionSource = interaction,
        shape = HiShapeTokens.Medium,
        color = if (themeState.eInkMode) HiEInkTokens.PaperWhite else cs.surfaceContainerLow,
        border = BorderStroke(
            width = if (themeState.eInkMode) 1.dp else 0.75.dp,
            color = if (themeState.eInkMode) HiEInkTokens.WireframeBorder else cs.primary.copy(alpha = 0.45f),
        ),
        modifier = modifier.height(72.dp).hiPressScale(interaction),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(Icons.Rounded.Add, contentDescription = null, tint = cs.primary, modifier = Modifier.size(20.dp))
            Spacer(Modifier.height(2.dp))
            Text(
                text = stringResource(R.string.typography_more_fonts),
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                color = cs.primary,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}
