package net.jejer.hipda.feature.forum

import net.jejer.hipda.feature.common.accentBacking
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.dialog
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.jejer.hipda.R
import net.jejer.hipda.data.favorite.FavoriteKind
import net.jejer.hipda.data.readlater.ReadLaterEntry
import net.jejer.hipda.data.readlater.ReadLaterStore
import net.jejer.hipda.data.settings.HapticAction
import net.jejer.hipda.data.threaddetail.ThreadDetailError
import net.jejer.hipda.data.threaddetail.ThreadDetailFilter
import net.jejer.hipda.data.threaddetail.ThreadDetailLoadResult
import net.jejer.hipda.data.threaddetail.extractDigestThumbImages
import net.jejer.hipda.data.threaddetail.extractPlainTextFromSpans
import net.jejer.hipda.feature.app.LocalReadLater
import net.jejer.hipda.feature.common.HiTopBarIcons
import net.jejer.hipda.feature.common.LocalThreadRelations
import net.jejer.hipda.feature.common.ImageViewerLaunchArgs
import net.jejer.hipda.feature.common.ImageViewerPageMeta
import net.jejer.hipda.feature.common.ProfileBadge
import net.jejer.hipda.feature.common.RemarkBadge
import net.jejer.hipda.feature.common.ThreadNavArgs
import net.jejer.hipda.feature.common.identityAccentOn
import net.jejer.hipda.feature.common.rememberThreadDetailTitleColor
import net.jejer.hipda.feature.common.textAccentOn
import net.jejer.hipda.feature.imageviewer.LocalImageViewerVisible
import net.jejer.hipda.feature.threaddetail.replyDelta
import net.jejer.hipda.parser.common.DiscuzUrlHelper
import net.jejer.hipda.parser.threaddetail.ContentBlock
import net.jejer.hipda.parser.threaddetail.PostFloor
import net.jejer.hipda.parser.threaddetail.ThreadAuthorStats
import net.jejer.hipda.ui.designsystem.HiCappedFontScale
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.feedback.rememberHiHaptics
import net.jejer.hipda.ui.designsystem.hiFloatingSurface
import net.jejer.hipda.ui.designsystem.hiFullscreenOverlaySafePadding
import net.jejer.hipda.ui.designsystem.hiListDividerColor
import net.jejer.hipda.ui.designsystem.hiListDividerThickness
import net.jejer.hipda.ui.designsystem.hiTonalButtonBorder
import net.jejer.hipda.ui.designsystem.state.HiSkeletonBlock
import net.jejer.hipda.ui.shell.ForumMetadataRegistry

private fun ThreadDetailLoadResult.Success.asPeek(): PeekLoadState.Ready {
    val first = page.floors.firstOrNull { page.page == 1 && it.page == 1 && it.floor == 1 }
    val uid = first?.uid?.trim()?.takeIf(DiscuzUrlHelper::isValidId)
    val stats = page.authorStats.takeIf { uid != null && (threadAuthorId == null || threadAuthorId.trim() == uid) }
    val onlyFirst = first != null && filter == ThreadDetailFilter.All && page.hasPostList &&
        page.lastPage == 1 && page.floors.size == 1
    return PeekLoadState.Ready(first, page.lastPage, stats, onlyFirst)
}

private sealed interface PeekLoadState {
    data object Loading : PeekLoadState
    data class Ready(
        val floor: PostFloor?,
        val lastPage: Int,
        val stats: ThreadAuthorStats?,
        val onlyFirst: Boolean,
    ) : PeekLoadState
    data class Error(val message: String) : PeekLoadState
}

@Immutable
private sealed interface PeekBodyBlock {
    data class Plain(val text: String) : PeekBodyBlock
    data class Quote(val text: String) : PeekBodyBlock
}

@Composable
private fun peekBackground() = MaterialTheme.colorScheme.hiFloatingSurface()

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
    blockedUsernames: Set<String> = emptySet(),
    hideBlockedAuthors: Boolean = false,
    onToggleRelation: ((FavoriteKind) -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val themeState = HiTheme.state
    val eInkMode = themeState.eInkMode
    val background = peekBackground()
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
    val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val shortWindow = windowHeight < 400.dp
    val ready = loadState as? PeekLoadState.Ready
    val first = ready?.floor
    val author = first?.author?.trim()?.takeIf { it.isNotEmpty() } ?: navArgs.author.orEmpty().trim()
    val blocked = author in blockedUsernames
    if (blocked && hideBlockedAuthors) {
        LaunchedEffect(navArgs.tid) { onDismiss() }
        return
    }
    val onlyFirst = ready?.onlyFirst == true && (navArgs.replyCountAtOpen ?: 0) <= 0
    val open: (ThreadNavArgs) -> Unit = { target ->
        haptics.tap()
        onDismiss()
        onOpenThread(target)
    }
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
            color = background,
            border = if (eInkMode) BorderStroke(1.25.dp, HiEInkTokens.WireframeBorder) else null,
            shadowElevation = if (eInkMode) 0.dp else 10.dp,
            modifier = Modifier
                .hiFullscreenOverlaySafePadding()
                .padding(horizontal = 18.dp, vertical = if (shortWindow) 12.dp else 28.dp)
                .widthIn(min = 280.dp, max = 560.dp)
                .fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = if (shortWindow) 8.dp else 16.dp),
                ) {
                    Text(
                        text = navArgs.title,
                        style = HiTheme.typography.threadTitle.copy(fontWeight = FontWeight.SemiBold),
                        color = rememberThreadDetailTitleColor(navArgs.titleColor, background, fallback = cs.onSurface),
                        maxLines = if (shortWindow) 1 else 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    HiCappedFontScale {
                        PeekMetadata(navArgs, ready, onlyFirst, open)
                        if (author.isNotEmpty() || !onlyFirst) {
                            val listId = listAuthorId?.trim()?.takeIf(DiscuzUrlHelper::isValidId)
                            val uid = if (first == null) listId else first.uid.trim().takeIf(DiscuzUrlHelper::isValidId)
                            PeekAuthor(
                                author = author,
                                uid = uid,
                                avatar = first?.avatarUrl ?: listAvatarUrl.takeIf { uid != null && uid == listId },
                                stats = ready?.stats,
                                blocked = blocked,
                                onProfile = onOpenUserProfile,
                                onAuthorOnly = if (onlyFirst) null else { { open(navArgs.copy(authorOnly = true)) } },
                            )
                        }
                    }
                }

                // 先为操作栏留出空间，长正文在剩余区域内滚动。
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(
                            min = if (ready == null) 120.dp else 0.dp,
                            max = (windowHeight * 0.5f).coerceIn(360.dp, 540.dp),
                        )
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

                PeekActions(navArgs, author, onlyFirst, onToggleRelation, open)
            }
        }
    }
}

@Composable
private fun PeekMetadata(
    args: ThreadNavArgs,
    ready: PeekLoadState.Ready?,
    onlyFirst: Boolean,
    onOpen: (ThreadNavArgs) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val time = remember(ready?.floor?.timePost) { ready?.floor?.timePost?.let { formatRelativePostTime(it) }.orEmpty() }
    val count = args.replyCountAtOpen ?: 0
    val replies = when {
        onlyFirst -> stringResource(R.string.forum_peek_no_replies)
        count > 0 -> stringResource(R.string.forum_peek_replies, count)
        else -> ""
    }
    val pages = ready?.lastPage?.takeIf { it > 1 }?.let { stringResource(R.string.forum_peek_pages_count, it) }
    val delta = args.replyDelta()
    val style = MaterialTheme.typography.bodySmall
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val prefix = if (time.isNotEmpty() && replies.isNotEmpty()) "$time  ·  " else time
        val extra = if (delta > 0) "  +$delta" else ""
        val suffix = if (pages == null) "" else if (prefix.isEmpty() && replies.isEmpty()) pages else "  ·  $pages"
        val showPages = suffix.isNotEmpty() && measurer.measure("$prefix$replies$extra$suffix", style).size.width +
            (if (delta > 0) with(LocalDensity.current) { 16.dp.roundToPx() } else 0) <= constraints.maxWidth
        Row(Modifier.heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
            if (time.isNotEmpty()) {
                Text(
                    prefix, Modifier.weight(1f, fill = false), style = style, color = cs.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (replies.isNotEmpty()) {
                val follow = if (delta > 0) Modifier.heightIn(min = 48.dp).clip(HiShapeTokens.Small).clickable(
                    role = Role.Button, onClickLabel = stringResource(R.string.reading_new_count, delta),
                ) { onOpen(args.copy(openNewReplies = true)) } else Modifier
                Row(follow, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(replies, style = style, color = cs.onSurfaceVariant, maxLines = 1)
                    if (delta > 0) {
                        val ink = HiTheme.state.eInkMode
                        val bg = if (ink) HiEInkTokens.InkBlack else cs.primary.copy(alpha = 0.12f).compositeOver(peekBackground())
                        Text(
                            "+$delta",
                            Modifier.background(bg, HiShapeTokens.Small).padding(horizontal = 6.dp, vertical = 2.dp),
                            style = style, fontWeight = FontWeight.Bold, maxLines = 1,
                            color = if (ink) HiEInkTokens.PaperWhite else cs.textAccentOn(bg),
                        )
                    }
                }
            }
            if (showPages) Text(suffix, style = style, color = cs.onSurfaceVariant, maxLines = 1)
        }
    }
}

@Composable
private fun PeekAuthor(
    author: String,
    uid: String?,
    avatar: String?,
    stats: ThreadAuthorStats?,
    blocked: Boolean,
    onProfile: ((String, String) -> Unit)?,
    onAuthorOnly: (() -> Unit)?,
) {
    val cs = MaterialTheme.colorScheme
    val ink = HiTheme.state.eInkMode
    val bg = if (ink) HiEInkTokens.PaperWhite else cs.surfaceContainer
    val accent = if (ink) HiEInkTokens.InkBlack else cs.textAccentOn(bg)
    val profile = if (uid != null && author.isNotEmpty() && onProfile != null) {
        Modifier.clip(HiShapeTokens.Small).clickable(
            role = Role.Button, onClickLabel = stringResource(R.string.forum_peek_author_profile),
        ) { onProfile(uid, author) }
    } else null
    Surface(
        shape = HiShapeTokens.Small,
        color = bg,
        border = if (ink) BorderStroke(1.dp, HiEInkTokens.WireframeBorder) else null,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).then(profile ?: Modifier).heightIn(min = 48.dp).padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (HiTheme.state.showAvatars && author.isNotEmpty()) ThreadAuthorAvatar(avatar, author, 34.dp, bg)
                Column(Modifier.weight(1f)) {
                    // 姓名和备注共用按钮前的可用宽度。仅随手指滚动，头像和资料入口留在原位。
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        key(uid, author) {
                            Row(
                                Modifier.weight(1f, fill = false).horizontalScroll(rememberScrollState()),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    author, style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold, color = cs.identityAccentOn(bg),
                                    maxLines = 1, softWrap = false,
                                )
                                RemarkBadge(uid, author, Dp.Unspecified)
                            }
                        }
                        if (profile != null) {
                            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(16.dp), tint = cs.onSurfaceVariant)
                        }
                    }
                    if (blocked) {
                        ThreadBlacklistBadge()
                    } else if (stats != null) {
                        val summary = listOfNotNull(
                            stats.registrationYear?.let { stringResource(R.string.forum_peek_registration_year, it) },
                            stats.postCount?.let { stringResource(R.string.forum_peek_post_count, it) },
                        ).joinToString(" · ")
                        key(uid, stats) {
                            Row(
                                Modifier.horizontalScroll(rememberScrollState()),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                stats.isOnline?.let { online ->
                                    ProfileBadge(
                                        stringResource(if (online) R.string.profile_status_online else R.string.profile_status_offline),
                                        online = online,
                                    )
                                }
                                if (summary.isNotEmpty()) Text(
                                    summary, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                                    maxLines = 1, softWrap = false,
                                )
                            }
                        }
                    }
                }
            }
            if (onAuthorOnly != null) {
                TextButton(
                    onClick = onAuthorOnly, modifier = Modifier.heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) {
                    Text(stringResource(R.string.forum_peek_author_only), color = accent, maxLines = 1)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PeekActions(
    args: ThreadNavArgs,
    author: String,
    onlyFirst: Boolean,
    onToggleRelation: ((FavoriteKind) -> Unit)?,
    onOpen: (ThreadNavArgs) -> Unit,
) {
    HiCappedFontScale {
        FlowRow(
            Modifier.fillMaxWidth().padding(8.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row {
                if (onToggleRelation != null) {
                    val relations = LocalThreadRelations.current
                    val isAttention = args.tid in relations?.attentionTids.orEmpty()
                    val isFavorite = args.tid in relations?.favoriteTids.orEmpty()
                    val haptics = rememberHiHaptics(HapticAction.OPEN_THREAD)
                    PeekTool(
                        active = isAttention,
                        icon = if (isAttention) HiTopBarIcons.AttentionFilled else HiTopBarIcons.Attention,
                        label = stringResource(if (isAttention) R.string.thread_mark_attention else R.string.thread_detail_more_attention),
                        description = stringResource(if (isAttention) R.string.forum_peek_unfollow else R.string.forum_peek_follow),
                        onClick = { haptics.tap(); onToggleRelation(FavoriteKind.ATTENTION) },
                    )
                    PeekTool(
                        active = isFavorite,
                        icon = if (isFavorite) Icons.Rounded.Star else HiTopBarIcons.FavoriteOutline,
                        label = stringResource(if (isFavorite) R.string.thread_mark_favorite else R.string.thread_detail_toolbar_favorite),
                        description = stringResource(if (isFavorite) R.string.thread_detail_toolbar_unfavorite else R.string.thread_detail_toolbar_favorite),
                        onClick = { haptics.tap(); onToggleRelation(FavoriteKind.FAVORITE) },
                    )
                }
                LocalReadLater.current?.let { actions ->
                    val entries by ReadLaterStore.entries.collectAsStateWithLifecycle()
                    val saved = entries.any { it.tid == args.tid }
                    PeekTool(
                        active = saved,
                        icon = if (saved) HiTopBarIcons.ReadLaterFilled else HiTopBarIcons.ReadLater,
                        label = stringResource(if (saved) R.string.forum_peek_later_saved else R.string.forum_peek_later),
                        description = stringResource(if (saved) R.string.later_remove else R.string.later_add),
                    ) {
                        val forum = args.forumName?.takeIf { it.isNotBlank() }
                            ?: args.fid.takeIf { it > 0 }?.let { ForumMetadataRegistry.resolve(it).fullName }
                        actions.toggle(ReadLaterEntry(args.tid, args.title, args.fid, forum, author.takeIf { it.isNotEmpty() }))
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val padding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)
                if (!onlyFirst) {
                    FilledTonalButton(
                        onClick = { onOpen(args.copy(openLastPage = true)) },
                        modifier = Modifier.widthIn(min = 64.dp).heightIn(min = 48.dp),
                        contentPadding = padding,
                        shape = HiShapeTokens.Small,
                        border = hiTonalButtonBorder(HiTheme.state.eInkMode),
                    ) {
                        Text(stringResource(R.string.forum_peek_last_floor), maxLines = 1, softWrap = false)
                    }
                }
                Button(
                    onClick = { onOpen(args) },
                    modifier = Modifier.widthIn(min = 80.dp).heightIn(min = 48.dp),
                    contentPadding = padding,
                    shape = HiShapeTokens.Small,
                ) {
                    Text(stringResource(R.string.forum_action_open_thread), maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
private fun PeekTool(active: Boolean, icon: ImageVector, label: String, description: String, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val colored = active && !HiTheme.state.eInkMode
    Column(
        modifier = Modifier.widthIn(min = 48.dp).heightIn(min = 48.dp).clip(HiShapeTokens.Small)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description; selected = active },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        val background = peekBackground()
        Icon(
            icon, null, Modifier.size(20.dp).accentBacking(colored, background),
            tint = if (colored) cs.identityAccentOn(background, icon = true) else cs.onSurface,
        )
        Text(
            label, Modifier.clearAndSetSemantics { }, style = MaterialTheme.typography.labelSmall,
            color = if (colored) cs.textAccentOn(background) else cs.onSurface, maxLines = 1,
        )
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
        buildList(9) {
            for (block in floor.blocks) {
                if (size > 8) break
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

    bodyBlocks.take(8).forEachIndexed { index, block ->
        key(index) {
            when (block) {
                is PeekBodyBlock.Plain -> {
                    Text(
                        text = block.text,
                        style = HiTheme.typography.postBody,
                        color = cs.onSurface,
                        maxLines = 32,
                        overflow = TextOverflow.Ellipsis,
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

    if (bodyBlocks.size > 8) {
        Text(stringResource(R.string.forum_peek_truncated), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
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
                color = if (eInkMode) HiEInkTokens.InkBlack else cs.textAccentOn(cs.surfaceContainer),
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            )
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val remaining = allThumbImages.size - previewImages.size
            previewImages.forEachIndexed { previewIndex, img ->
                key(img.thumbUrl) {
                    // 省流模式会过滤无缩略图的图片，序号要对应看图器的完整列表。
                    val index = allThumbImages.indexOfFirst { it.thumbUrl == img.thumbUrl }.coerceAtLeast(0)
                    Box(Modifier.weight(1f).height(88.dp)) {
                        ThreadPreviewThumb(
                            image = img,
                            modifier = Modifier.fillMaxSize(),
                            contentDescription = stringResource(R.string.forum_peek_image_position, index + 1, allThumbImages.size),
                            onClick = onOpenImageViewer?.let { open -> { open(viewer.copy(initialIndex = index)) } },
                        )
                        if (remaining > 0 && previewIndex == previewImages.lastIndex) {
                            Text(
                                "+$remaining",
                                Modifier.align(Alignment.BottomEnd).padding(5.dp)
                                    .background(Color.Black.copy(alpha = if (eInkMode) 1f else 0.75f), HiShapeTokens.Small)
                                    .padding(horizontal = 6.dp, vertical = 2.dp).clearAndSetSemantics { },
                                style = MaterialTheme.typography.labelMedium, color = Color.White,
                            )
                        }
                    }
                }
            }
        }
    }
}
