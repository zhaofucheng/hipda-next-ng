package net.jejer.hipda.feature.forum

import net.jejer.hipda.feature.common.RemarkBadge
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Email
import net.jejer.hipda.feature.app.LocalReadLater
import net.jejer.hipda.data.readlater.ReadLaterEntry
import net.jejer.hipda.data.readlater.ReadLaterStore
import net.jejer.hipda.feature.common.HiTopBarIcons
import net.jejer.hipda.ui.shell.ForumMetadataRegistry
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.activity.compose.BackHandler
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.dialog
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.semantics
import net.jejer.hipda.feature.common.contentAccentOn
import net.jejer.hipda.feature.common.rememberThreadDetailTitleColor
import net.jejer.hipda.ui.designsystem.hiFullscreenOverlaySafePadding
import net.jejer.hipda.data.settings.HapticAction
import net.jejer.hipda.R
import net.jejer.hipda.data.threaddetail.ThreadDetailError
import net.jejer.hipda.data.threaddetail.ThreadDetailLoadResult
import net.jejer.hipda.data.threaddetail.extractDigestThumbImages
import net.jejer.hipda.data.threaddetail.extractPlainTextFromSpans
import net.jejer.hipda.feature.common.ImageViewerLaunchArgs
import net.jejer.hipda.feature.common.ImageViewerPageMeta
import net.jejer.hipda.feature.common.ThreadNavArgs
import net.jejer.hipda.feature.imageviewer.LocalImageViewerVisible
import net.jejer.hipda.parser.common.DiscuzUrlHelper
import net.jejer.hipda.parser.threaddetail.ContentBlock
import net.jejer.hipda.parser.threaddetail.PostFloor
import net.jejer.hipda.ui.designsystem.HiCappedFontScale
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.hiTonalButtonBorder
import net.jejer.hipda.ui.designsystem.feedback.rememberHiHaptics
import net.jejer.hipda.ui.designsystem.hiListDividerColor
import net.jejer.hipda.ui.designsystem.hiListDividerThickness
import net.jejer.hipda.ui.designsystem.state.HiSkeletonBlock

private fun ThreadDetailLoadResult.Success.asPeek() =
    PeekLoadState.Ready(page.floors.firstOrNull { it.floor == 1 }, page.lastPage)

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

/** 长按速览优先使用已缓存的首楼，进入帖子前不改变已读状态。 */
@Composable
internal fun ThreadPeekPreviewDialog(
    navArgs: ThreadNavArgs,
    initialCached: ThreadDetailLoadResult.Success?,
    loadPreview: suspend (tid: String, forumName: String?, listFingerprint: String?) -> ThreadDetailLoadResult?,
    onDismiss: () -> Unit,
    onOpenThread: (ThreadNavArgs) -> Unit,
    onOpenImageViewer: ((ImageViewerLaunchArgs) -> Unit)? = null,
    listAuthorId: String? = null,
    listAvatarUrl: String? = null,
    onOpenUserProfile: ((uid: String, username: String) -> Unit)? = null,
    coveredByProfile: Boolean = false,
    viewerUid: String? = null,
    onMessage: ((String, String) -> Unit)? = null,
    isAuthorBlocked: Boolean = false,
    isAttention: Boolean = false,
    onToggleAttention: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val themeState = HiTheme.state
    val eInkMode = themeState.eInkMode
    val defaultErr = stringResource(R.string.common_error_load_failed)
    var retryToken by remember(navArgs.tid) { androidx.compose.runtime.mutableIntStateOf(0) }

    var loadState by remember(navArgs.tid, initialCached) {
        mutableStateOf<PeekLoadState>(initialCached?.asPeek() ?: PeekLoadState.Loading)
    }
    LaunchedEffect(navArgs.tid, initialCached, retryToken) {
        if (initialCached != null && retryToken == 0) return@LaunchedEffect
        loadState = PeekLoadState.Loading
        val res = loadPreview(navArgs.tid, navArgs.forumName, navArgs.listFingerprint)
        loadState = when (res) {
            is ThreadDetailLoadResult.Success -> res.asPeek()
            is ThreadDetailError.SiteError -> PeekLoadState.Error(res.message.ifBlank { defaultErr })
            is ThreadDetailError.AuthRequired -> PeekLoadState.Error(res.message.ifBlank { defaultErr })
            else -> PeekLoadState.Error(defaultErr)
        }
    }

    val scrollState = rememberScrollState()
    val viewingImage = LocalImageViewerVisible.current
    val haptics = rememberHiHaptics(HapticAction.OPEN_THREAD)
    val shortWindow = LocalWindowInfo.current.containerSize.height < with(LocalDensity.current) { 400.dp.roundToPx() }
    BackHandler(enabled = !viewingImage && !coveredByProfile, onBack = onDismiss)
    val semantics = if (viewingImage || coveredByProfile) Modifier.clearAndSetSemantics { } else Modifier.semantics {
        dialog()
        dismiss { onDismiss(); true }
    }
    // 保持同一张卡片及其加载任务。资料页显示期间不放置卡片，不参与绘制和触摸。
    Box(Modifier.fillMaxSize().then(semantics).layout { measurable, constraints ->
        val card = measurable.measure(constraints)
        layout(card.width, card.height) { if (!coveredByProfile) card.place(0, 0) }
    }, contentAlignment = Alignment.Center) {
        // 遮罩与卡片为兄弟节点，点击卡片留白和滚动正文都不会关闭速览。
        Box(
            Modifier.fillMaxSize()
                .background(if (eInkMode) Color.Transparent else cs.scrim.copy(alpha = 0.36f))
                .pointerInput(viewingImage, onDismiss) {
                    detectTapGestures { if (!viewingImage) onDismiss() }
                },
        )
        Surface(
            shape = HiShapeTokens.Large,
            color = if (eInkMode) HiEInkTokens.PaperWhite else cs.surfaceContainerHigh,
            border = if (eInkMode) BorderStroke(1.25.dp, HiEInkTokens.WireframeBorder) else null,
            tonalElevation = if (eInkMode) 0.dp else 6.dp,
            shadowElevation = if (eInkMode) 0.dp else 10.dp,
            modifier = Modifier
                .hiFullscreenOverlaySafePadding()
                .padding(horizontal = 18.dp, vertical = if (shortWindow) 12.dp else 28.dp)
                .widthIn(min = 280.dp, max = 560.dp)
                .fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // 头部：标题 + 作者/页数
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 18.dp, end = 18.dp, top = if (shortWindow) 8.dp else 16.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = navArgs.title,
                        style = HiTheme.typography.threadTitle.copy(fontWeight = FontWeight.SemiBold),
                        color = rememberThreadDetailTitleColor(navArgs.titleColor, cs.surfaceContainerHigh),
                        maxLines = if (shortWindow) 1 else 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val ready = loadState as? PeekLoadState.Ready
                    val floor = ready?.floor
                    val floorId = floor?.uid?.trim()?.takeIf(DiscuzUrlHelper::isValidId)
                    val listId = listAuthorId?.trim()?.takeIf(DiscuzUrlHelper::isValidId)
                    val uid = floorId ?: listId
                    val author = floor?.author?.takeIf { it.isNotBlank() } ?: navArgs.author.orEmpty()
                    val avatar = floor?.avatarUrl ?: listAvatarUrl.takeIf { uid == listId }
                    val meta = buildList {
                        floor?.timePost?.takeIf { it.isNotBlank() }?.let(::add)
                        if (ready != null && ready.lastPage > 1) {
                            add(stringResource(R.string.forum_peek_pages_count, ready.lastPage))
                        }
                    }.joinToString(" · ")
                    val readLaterActions = LocalReadLater.current
                    val showMessageAction = viewerUid != null && uid != null && viewerUid != uid && author.isNotBlank() && onMessage != null
                    if (author.isNotBlank() || meta.isNotBlank() || showMessageAction || onToggleAttention != null || readLaterActions != null) {
                        val openProfile = if (uid != null && author.isNotBlank() && onOpenUserProfile != null) {
                            Modifier.clip(HiShapeTokens.Small).clickable(
                                role = Role.Button, onClickLabel = stringResource(R.string.forum_peek_author_profile),
                            ) {
                                onOpenUserProfile(uid, author)
                            }
                        } else Modifier
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Row(
                                Modifier.weight(1f).heightIn(min = if (shortWindow) 36.dp else 44.dp).then(openProfile),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                if (themeState.showAvatars && author.isNotBlank()) {
                                    ThreadAuthorAvatar(avatar, author, if (shortWindow) 28.dp else 34.dp, cs.surfaceContainerHigh)
                                }
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        if (author.isNotBlank()) Text(
                                            author, modifier = Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelLarge,
                                            color = if (themeState.isNgClassic) cs.contentAccentOn(cs.surfaceContainerHigh) else cs.onSurface,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        )
                                        RemarkBadge(uid, author, 56.dp)
                                        if (isAuthorBlocked) {
                                            net.jejer.hipda.feature.forum.ThreadBlacklistBadge()
                                        }
                                    }
                                    if (meta.isNotBlank()) Text(
                                        meta, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (viewerUid != null && uid != null && viewerUid != uid && author.isNotBlank() && onMessage != null) {
                                IconButton(onClick = { onMessage(uid, author) }) {
                                    Icon(Icons.Outlined.Email, stringResource(R.string.profile_action_sms))
                                }
                            }
                            if (onToggleAttention != null) {
                                IconButton(onClick = {
                                    haptics.tap()
                                    onToggleAttention()
                                }) {
                                    Icon(
                                        imageVector = if (isAttention) HiTopBarIcons.AttentionFilled else HiTopBarIcons.Attention,
                                        contentDescription = stringResource(
                                            if (isAttention) R.string.thread_detail_more_unattention else R.string.thread_detail_more_attention,
                                        ),
                                        tint = if (isAttention && !eInkMode) cs.primary else cs.onSurface,
                                    )
                                }
                            }
                            readLaterActions?.let { actions ->
                                val entries by ReadLaterStore.entries.collectAsStateWithLifecycle()
                                val saved = entries.any { it.tid == navArgs.tid }
                                val resolvedForumName = navArgs.forumName?.takeIf { it.isNotBlank() }
                                    ?: navArgs.fid.takeIf { it > 0 }?.let { ForumMetadataRegistry.resolve(it).fullName }
                                IconButton(onClick = {
                                    actions.toggle(ReadLaterEntry(navArgs.tid, navArgs.title, navArgs.fid, resolvedForumName, author.takeIf { it.isNotBlank() }))
                                }) {
                                    Icon(
                                        if (saved) HiTopBarIcons.ReadLaterFilled else HiTopBarIcons.ReadLater,
                                        stringResource(if (saved) R.string.later_remove else R.string.later_add),
                                        tint = if (saved && !eInkMode) cs.primary else cs.onSurface,
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(
                    color = hiListDividerColor(cs, themeState),
                    thickness = hiListDividerThickness(themeState),
                )

                // 先为操作栏留出空间，长正文在剩余区域内滚动。
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(min = 120.dp, max = 360.dp)
                        .padding(horizontal = 18.dp, vertical = if (shortWindow) 10.dp else 14.dp)
                        .verticalScroll(scrollState),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    when (val state = loadState) {
                        PeekLoadState.Loading -> {
                            HiSkeletonBlock(width = 240.dp, height = 16.dp)
                            HiSkeletonBlock(width = 300.dp, height = 16.dp)
                            HiSkeletonBlock(width = 190.dp, height = 16.dp)
                        }
                        is PeekLoadState.Error -> {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(
                                    text = state.message,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = cs.onSurfaceVariant,
                                )
                                TextButton(onClick = { retryToken++ }) {
                                    Text(stringResource(R.string.common_action_retry))
                                }
                            }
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
                                    onOpenImageViewer = onOpenImageViewer,
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(
                    color = hiListDividerColor(cs, themeState),
                    thickness = hiListDividerThickness(themeState),
                )

                PeekActions(navArgs) { target ->
                    haptics.tap()
                    onDismiss()
                    onOpenThread(target)
                }
            }
        }
    }
}

@Composable
private fun PeekActions(navArgs: ThreadNavArgs, onOpen: (ThreadNavArgs) -> Unit) {
    HiCappedFontScale {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val button = Modifier.weight(1f).heightIn(min = 48.dp)
            val padding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)
            OutlinedButton(
                onClick = { onOpen(navArgs.copy(authorOnly = true)) },
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
                modifier = button,
                contentPadding = padding,
                shape = HiShapeTokens.Small,
            ) {
                Text(stringResource(R.string.forum_peek_author_only), maxLines = 1, softWrap = false)
            }
            FilledTonalButton(
                onClick = { onOpen(navArgs.copy(openLastPage = true)) },
                modifier = button,
                contentPadding = padding,
                shape = HiShapeTokens.Small,
                border = hiTonalButtonBorder(HiTheme.state.eInkMode),
            ) {
                Text(stringResource(R.string.forum_peek_open_last_page), maxLines = 1, softWrap = false)
            }
            Button(
                onClick = { onOpen(navArgs) },
                modifier = button,
                contentPadding = padding,
                shape = HiShapeTokens.Small,
            ) {
                Text(stringResource(R.string.forum_action_open_thread), maxLines = 1, softWrap = false)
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

    val bodyBlocks = remember(floor.blocks) {
        buildList(8) {
            for (block in floor.blocks) {
                if (size >= 8) break
                when (block) {
                    is ContentBlock.Text -> {
                        val text = extractPlainTextFromSpans(block.spans)
                        if (text.isNotBlank()) add(PeekBodyBlock.Plain(text))
                    }
                    is ContentBlock.Notice -> {
                        if (block.message.isNotBlank()) add(PeekBodyBlock.Plain(block.message))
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
    if (allThumbImages.isEmpty()) {
        if (bodyBlocks.isEmpty()) {
            Text(
                text = stringResource(R.string.forum_peek_no_preview),
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
            )
        }
        return
    }
    val previewImages = rememberPreviewImages(allThumbImages)
    val viewer = remember(allThumbImages) {
        ImageViewerLaunchArgs(
            urls = allThumbImages.map { it.viewerUrl },
            thumbnailUrls = allThumbImages.map { it.thumbUrl },
            pageMeta = allThumbImages.map { ImageViewerPageMeta(fileSizeBytes = it.fileSizeBytes) },
        )
    }

    if (previewImages.isEmpty()) {
        val openFirstImage: (() -> Unit)? = onOpenImageViewer?.let { open -> { open(viewer) } }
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
                color = if (eInkMode) HiEInkTokens.InkBlack else cs.contentAccentOn(cs.surfaceContainer),
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            )
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            previewImages.forEach { img ->
                key(img.thumbUrl) {
                    // 省流模式会过滤无缩略图的图片，序号要对应看图器的完整列表。
                    val index = allThumbImages.indexOfFirst { it.thumbUrl == img.thumbUrl }.coerceAtLeast(0)
                    ThreadPreviewThumb(
                        image = img,
                        modifier = Modifier.weight(1f).height(88.dp),
                        contentDescription = stringResource(R.string.forum_peek_image_position, index + 1, allThumbImages.size),
                        onClick = onOpenImageViewer?.let { open -> { open(viewer.copy(initialIndex = index)) } },
                    )
                }
            }
        }
    }
}
