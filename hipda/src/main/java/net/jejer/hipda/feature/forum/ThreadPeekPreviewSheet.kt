package net.jejer.hipda.feature.forum

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import net.jejer.hipda.R
import net.jejer.hipda.data.threaddetail.ThreadDetailError
import net.jejer.hipda.data.threaddetail.ThreadDetailLoadResult
import net.jejer.hipda.data.threaddetail.extractDigestThumbImages
import net.jejer.hipda.data.threaddetail.extractPlainTextFromSpans
import net.jejer.hipda.feature.common.ImageViewerLaunchArgs
import net.jejer.hipda.feature.common.ThreadNavArgs
import net.jejer.hipda.feature.threaddetail.media.ImageLoadMode
import net.jejer.hipda.feature.threaddetail.media.ImageLoadingPolicy
import net.jejer.hipda.feature.threaddetail.media.LocalPostImageQuality
import net.jejer.hipda.parser.threaddetail.ContentBlock
import net.jejer.hipda.parser.threaddetail.PostFloor
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.hiListDividerColor
import net.jejer.hipda.ui.designsystem.hiListDividerThickness
import net.jejer.hipda.ui.designsystem.state.HiSkeletonBlock

private sealed interface PeekLoadState {
    data object Loading : PeekLoadState
    data class Ready(val floor: PostFloor?, val lastPage: Int) : PeekLoadState
    data class Error(val message: String) : PeekLoadState
}

@Immutable
private sealed interface PeekBodyBlock {
    data class Plain(val text: String) : PeekBodyBlock
    data class Quote(val text: String) : PeekBodyBlock
}

/**
 * 帖子列表长按速览浮层（Peek Preview）：
 * - 命中内存 `prefetchCache` 时 0ms 瞬出 1 楼正文与前 3 张缩略图，不污染已读状态；
 * - 底部提供「只看楼主 | 直达末页 | 进入帖子」三大快捷按钮，完美兼容老用户长按去末页习惯。
 */
@Composable
internal fun ThreadPeekPreviewDialog(
    navArgs: ThreadNavArgs,
    initialCached: ThreadDetailLoadResult.Success?,
    loadPreview: suspend (tid: String, forumName: String?, listFingerprint: String?) -> ThreadDetailLoadResult?,
    onDismiss: () -> Unit,
    onOpenThread: (ThreadNavArgs) -> Unit,
    onOpenImageViewer: ((ImageViewerLaunchArgs) -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val themeState = HiTheme.state
    val eInkMode = themeState.eInkMode
    val defaultErr = stringResource(R.string.common_error_load_failed)

    var loadState by remember(navArgs.tid) {
        mutableStateOf<PeekLoadState>(
            if (initialCached != null) {
                PeekLoadState.Ready(
                    floor = initialCached.page.floors.firstOrNull(),
                    lastPage = initialCached.page.lastPage,
                )
            } else {
                PeekLoadState.Loading
            },
        )
    }

    LaunchedEffect(navArgs.tid, initialCached) {
        if (initialCached != null) return@LaunchedEffect
        val res = loadPreview(navArgs.tid, navArgs.forumName, navArgs.listFingerprint)
        loadState = when (res) {
            is ThreadDetailLoadResult.Success -> PeekLoadState.Ready(
                floor = res.page.floors.firstOrNull(),
                lastPage = res.page.lastPage,
            )
            is ThreadDetailError.SiteError -> PeekLoadState.Error(res.message.ifBlank { defaultErr })
            is ThreadDetailError.AuthRequired -> PeekLoadState.Error(res.message.ifBlank { defaultErr })
            else -> PeekLoadState.Error(defaultErr)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = HiShapeTokens.Large,
            color = if (eInkMode) HiEInkTokens.PaperWhite else cs.surfaceContainerHigh,
            border = if (eInkMode) BorderStroke(1.25.dp, HiEInkTokens.WireframeBorder) else null,
            tonalElevation = if (eInkMode) 0.dp else 6.dp,
            shadowElevation = if (eInkMode) 0.dp else 10.dp,
            modifier = Modifier
                .padding(horizontal = 18.dp, vertical = 28.dp)
                .widthIn(min = 280.dp, max = 560.dp)
                .fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // 头部：标题 + 作者/页数
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = navArgs.title,
                        style = HiTheme.typography.threadTitle.copy(fontWeight = FontWeight.SemiBold),
                        color = cs.onSurface,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val ready = loadState as? PeekLoadState.Ready
                    val metaParts = buildList {
                        navArgs.author?.takeIf { it.isNotBlank() }?.let(::add)
                        ready?.floor?.timePost?.takeIf { it.isNotBlank() }?.let(::add)
                        if (ready != null && ready.lastPage > 1) {
                            add(stringResource(R.string.forum_peek_pages_count, ready.lastPage))
                        }
                    }
                    if (metaParts.isNotEmpty()) {
                        Text(
                            text = metaParts.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                HorizontalDivider(
                    color = hiListDividerColor(cs, themeState),
                    thickness = hiListDividerThickness(themeState),
                )

                // 中间可滚正文区
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp, max = 360.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    when (val state = loadState) {
                        PeekLoadState.Loading -> {
                            HiSkeletonBlock(width = 240.dp, height = 16.dp)
                            HiSkeletonBlock(width = 300.dp, height = 16.dp)
                            HiSkeletonBlock(width = 190.dp, height = 16.dp)
                        }
                        is PeekLoadState.Error -> {
                            Text(
                                text = state.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = cs.onSurfaceVariant,
                            )
                        }
                        is PeekLoadState.Ready -> {
                            val floor = state.floor
                            if (floor == null) {
                                Text(
                                    text = stringResource(R.string.common_empty_floors),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = cs.onSurfaceVariant,
                                )
                            } else {
                                PeekFloorBodySummary(
                                    floor = floor,
                                    onOpenImageViewer = onOpenImageViewer?.let { opener ->
                                        { launchArgs ->
                                            onDismiss()
                                            opener(launchArgs)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(
                    color = hiListDividerColor(cs, themeState),
                    thickness = hiListDividerThickness(themeState),
                )

                // 底部三键动作栏：只看楼主 | 直达末页 | 进入帖子
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = {
                            onDismiss()
                            onOpenThread(navArgs.copy(authorOnly = true))
                        },
                        shape = HiShapeTokens.Small,
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 40.dp),
                    ) {
                        Text(stringResource(R.string.forum_peek_author_only), maxLines = 1, softWrap = false)
                    }
                    FilledTonalButton(
                        onClick = {
                            onDismiss()
                            onOpenThread(navArgs.copy(openLastPage = true))
                        },
                        shape = HiShapeTokens.Small,
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 40.dp),
                    ) {
                        Text(stringResource(R.string.forum_peek_open_last_page), maxLines = 1, softWrap = false)
                    }
                    Button(
                        onClick = {
                            onDismiss()
                            onOpenThread(navArgs)
                        },
                        shape = HiShapeTokens.Small,
                        modifier = Modifier.weight(1.1f).defaultMinSize(minHeight = 40.dp),
                    ) {
                        Text(stringResource(R.string.forum_peek_open_thread), maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

@Composable
private fun PeekFloorBodySummary(
    floor: PostFloor,
    onOpenImageViewer: ((ImageViewerLaunchArgs) -> Unit)?,
) {
    val cs = MaterialTheme.colorScheme
    val eInkMode = HiTheme.state.eInkMode
    val imageQuality = LocalPostImageQuality.current
    val context = LocalContext.current
    val allowAutoImages = remember(context, imageQuality) {
        ImageLoadingPolicy.resolveForContext(context, imageQuality) == ImageLoadMode.AutoLoad
    }

    val bodyBlocks = remember(floor.blocks) {
        buildList(8) {
            for (block in floor.blocks) {
                if (size >= 8) break
                when (block) {
                    is ContentBlock.Text -> {
                        val text = extractPlainTextFromSpans(block.spans)
                        if (text.isNotBlank()) add(PeekBodyBlock.Plain(text))
                    }
                    is ContentBlock.Quote -> {
                        val text = block.contentText.trim()
                        if (text.isNotBlank()) add(PeekBodyBlock.Quote(text))
                    }
                    else -> Unit
                }
            }
        }
    }

    bodyBlocks.forEachIndexed { index, block ->
        key(index) {
            when (block) {
                is PeekBodyBlock.Plain -> {
                    Text(
                        text = block.text,
                        style = HiTheme.typography.postBody,
                        color = cs.onSurface,
                    )
                }
                is PeekBodyBlock.Quote -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(HiShapeTokens.Small)
                            .background(if (eInkMode) HiEInkTokens.PaperWhite else cs.surfaceContainer)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .heightIn(min = 18.dp)
                                .background(if (eInkMode) HiEInkTokens.InkBlack else cs.primary.copy(alpha = 0.55f)),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = block.text,
                            style = HiTheme.typography.postBody,
                            color = cs.onSurface.copy(alpha = 0.86f),
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }

    val allThumbImages = remember(floor.blocks) {
        extractDigestThumbImages(floor.blocks, maxCount = Int.MAX_VALUE)
    }
    val previewImages = remember(allThumbImages, allowAutoImages) {
        if (allowAutoImages) allThumbImages.take(3) else emptyList()
    }
    val viewerUrls = remember(allThumbImages) {
        allThumbImages.map { it.viewerUrl }
    }
    val viewerThumbUrls = remember(allThumbImages) {
        allThumbImages.map { it.thumbUrl }
    }

    if (!allowAutoImages && allThumbImages.isNotEmpty()) {
        val openFirstImage: (() -> Unit)? = if (onOpenImageViewer != null && viewerUrls.isNotEmpty()) {
            {
                onOpenImageViewer(
                    ImageViewerLaunchArgs(
                        urls = viewerUrls,
                        initialIndex = 0,
                        thumbnailUrls = viewerThumbUrls,
                    ),
                )
            }
        } else null
        Surface(
            onClick = { openFirstImage?.invoke() },
            enabled = openFirstImage != null,
            shape = HiShapeTokens.Small,
            color = if (eInkMode) HiEInkTokens.PaperWhite else cs.surfaceContainer,
            border = if (eInkMode) BorderStroke(0.75.dp, HiEInkTokens.WireframeBorder) else null,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = stringResource(R.string.forum_peek_images_click_to_view, allThumbImages.size),
                style = MaterialTheme.typography.bodySmall,
                color = if (eInkMode) HiEInkTokens.InkBlack else cs.primary,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            )
        }
    } else if (previewImages.isNotEmpty()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            previewImages.forEach { img ->
                key(img.thumbUrl) {
                    ThreadPreviewThumb(
                        image = img,
                        modifier = Modifier.weight(1f).height(88.dp),
                        onClick = if (onOpenImageViewer != null && viewerUrls.isNotEmpty()) {
                            {
                                val idx = viewerUrls.indexOf(img.viewerUrl).coerceAtLeast(0)
                                onOpenImageViewer(
                                    ImageViewerLaunchArgs(
                                        urls = viewerUrls,
                                        initialIndex = idx,
                                        thumbnailUrls = viewerThumbUrls,
                                    ),
                                )
                            }
                        } else null,
                    )
                }
            }
        }
    }
}
