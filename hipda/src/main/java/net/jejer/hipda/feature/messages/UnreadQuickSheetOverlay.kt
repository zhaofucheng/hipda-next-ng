package net.jejer.hipda.feature.messages

import net.jejer.hipda.ui.designsystem.hiSheetBorder
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.jejer.hipda.feature.common.RemarkBadge
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import net.jejer.hipda.R
import net.jejer.hipda.data.message.MessageResult
import net.jejer.hipda.data.message.NotifyEntry
import net.jejer.hipda.data.message.NotificationReadBatch
import net.jejer.hipda.data.message.NotifyRepository
import net.jejer.hipda.data.message.SmsLastMessagePreview
import net.jejer.hipda.data.message.SmsRepository
import net.jejer.hipda.data.network.access.AccessPriority
import net.jejer.hipda.feature.common.SmsConversationArgs
import net.jejer.hipda.feature.common.ThreadNavArgs
import net.jejer.hipda.feature.forum.formatThreadTime
import net.jejer.hipda.parser.message.SmsConversationItem
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.hiListDividerColor
import net.jejer.hipda.ui.designsystem.hiListDividerThickness
import net.jejer.hipda.ui.designsystem.feedback.hiListItemPressIndication
import net.jejer.hipda.ui.designsystem.state.HiLoadingSpinner

/**
 * 底部呼吸提醒胶囊点击后原地弹出的未读速览抽屉：
 * - 不跳离当前版块或丢失滚动进度；
 * - 仅展示成功的分区收起本批胶囊。打开速览不标记已读，点击单条直达对话/帖子楼层；
 * - 加载失败时给出明确重试入口（绝不误报“暂无未读”）；右上角提供「提醒已读」与「查看全部」。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun UnreadQuickSheetOverlay(
    accountUid: String?,
    smsRepository: SmsRepository,
    notifyRepository: NotifyRepository,
    onDismiss: () -> Unit,
    onOpenConversation: (SmsConversationArgs) -> Unit,
    onOpenThread: (ThreadNavArgs) -> Unit,
    onOpenUserProfile: (uid: String, username: String, openThreadsTab: Boolean) -> Unit,
    onOpenAllMessages: () -> Unit,
    visible: Boolean = true,
    referenceDate: LocalDate = LocalDate.now(),
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val previews by remember(smsRepository, accountUid) {
        smsRepository.observePreviews(accountUid.orEmpty())
    }.collectAsStateWithLifecycle(initialValue = emptyMap())
    val smsUnreadCount by notifyRepository.smsUnreadCount.collectAsStateWithLifecycle()
    val notifyUnreadCount by notifyRepository.notifyUnreadCount.collectAsStateWithLifecycle()
    val allNotifications by notifyRepository.notifications.collectAsStateWithLifecycle()
    var expandedNotice by remember(accountUid) { mutableStateOf<ExpandedNotice?>(null) }
    val visibleNotifications = remember(allNotifications, expandedNotice) {
        allNotifications.filter { !it.isRead || expandedNotice?.matches(it) == true }.distinctBy { it.key }
    }
    val batch = notifyRepository.unreadPillBatch?.collectAsStateWithLifecycle()?.value?.takeIf { it.accountUid == accountUid }
    val peers = notifyRepository.unreadSmsPeers?.collectAsStateWithLifecycle()?.value?.takeIf { it.ownerUid == accountUid }
    val smsRevision = batch?.takeIf { it.smsUnreadCount > 0 }?.smsRevision
    val notifyRevision = batch?.takeIf { it.notifyUnreadCount > 0 }?.notifyRevision
    val sms = remember { QuickSection(accountUid != null && smsUnreadCount > 0, smsRevision) }
    val notify = remember { QuickSection(accountUid != null && notifyUnreadCount > 0, notifyRevision) }
    var smsRows by remember { mutableStateOf<List<SmsConversationItem>>(emptyList()) }
    val unreadSmsItems = remember(smsRows, peers, smsUnreadCount) {
        if (smsUnreadCount == 0) emptyList() else smsRows.filter { peers == null || it.uid in peers.summaries }
    }
    val notifyShown = remember(visibleNotifications) { visibleNotifications.unreadKeys().size }
    var isMarkingAll by remember { mutableStateOf(false) }
    var markIncomplete by remember { mutableStateOf(false) }

    // 详情打开时也观察已读确认，避免返回时闪现空窗。加载中页头可能暂时归零，展开中的公告仍需可读。
    if (!sms.pending && !notify.pending && !isMarkingAll &&
        smsUnreadCount == 0 && notifyUnreadCount == 0 && visibleNotifications.isEmpty()
    ) {
        LaunchedEffect(notifyRepository) {
            // 两个分区分别推送，关闭前以仓库当前值为准，避免错过同时到达的新消息。
            if (notifyRepository.smsUnreadCount.value == 0 && notifyRepository.notifyUnreadCount.value == 0) onDismiss()
        }
        return
    }

    // Keep the data and scroll position, but remove the entire modal in detail.
    if (!visible) return
    val sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    LaunchedEffect(smsRevision, notifyRevision) {
        sms.arrival(smsRevision)
        notify.arrival(notifyRevision)
    }
    LaunchedEffect(smsRepository, sms.revision, sms.attempt) {
        sms.load { priority ->
            val result = smsRepository.getConversations(unreadOnly = true, priority = priority)
            if (result !is MessageResult.Success) return@load false
            val known = notifyRepository.unreadSmsPeers?.value?.summaries
            val fresh = result.data.items.filter { it.uid.isNotBlank() }.map { if (it.isNew) it else it.copy(isNew = true) }
            smsRows = (fresh + smsRows.filter { known?.containsKey(it.uid) == true }).distinctBy { it.uid }
            true
        }
    }
    LaunchedEffect(notifyRepository, notify.revision, notify.attempt) {
        notify.load { priority -> notifyRepository.getUnreadNotifications(priority) is MessageResult.Success }
    }

    val cs = MaterialTheme.colorScheme
    val themeState = HiTheme.state
    val dividerColor = hiListDividerColor(cs, themeState)
    val dividerThickness = hiListDividerThickness(themeState)
    val canMarkNotify = !isMarkingAll && !notify.pending && notifyShown in 1..notifyUnreadCount &&
        (notifyRevision == null || notify.revision == notifyRevision)
    val yesterdayLabel = stringResource(R.string.forum_time_yesterday)
    val dayBeforeYesterdayLabel = stringResource(R.string.forum_time_day_before_yesterday)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.hiSheetBorder(),
        shape = HiShapeTokens.Sheet,
        scrimColor = if (HiTheme.state.eInkMode) Color.Transparent else BottomSheetDefaults.ScrimColor,
        containerColor = cs.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.messages_unread_sheet_title),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = cs.onSurface,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (canMarkNotify) {
                    TextButton(
                        onClick = {
                            if (isMarkingAll) return@TextButton
                            val confirmed = notifyRepository.visibleBatch(visibleNotifications, allowPartial = true) ?: return@TextButton
                            expandedNotice = null
                            isMarkingAll = true
                            markIncomplete = false
                            scope.launch {
                                markIncomplete = try {
                                    !notifyRepository.markNotificationsRead(confirmed)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    true
                                } finally {
                                    isMarkingAll = false
                                }
                            }
                        },
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Text(markReadLabel(notifyShown, notifyUnreadCount, R.string.messages_action_mark_notifications_read), maxLines = 1)
                    }
                }
                TextButton(
                    onClick = {
                        onDismiss()
                        onOpenAllMessages()
                    },
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Text(stringResource(R.string.messages_unread_sheet_view_all))
                }
            }
            HorizontalDivider(color = dividerColor, thickness = dividerThickness)

            // Acknowledge only after the successful section is composed. Closing during a GET does nothing.
            val shownSms = sms.complete(unreadSmsItems.size, smsUnreadCount) && sms.revision == smsRevision
            val shownNotify = notify.complete(notifyShown, notifyUnreadCount) && notify.revision == notifyRevision
            LaunchedEffect(batch?.id, shownSms, shownNotify) {
                if (batch != null && (shownSms || shownNotify)) {
                    notifyRepository.onUnreadBatchOpened(batch.id, sms = shownSms, notify = shownNotify)
                }
            }
            if (markIncomplete) {
                Text(stringResource(R.string.messages_mark_all_incomplete),
                    modifier = Modifier.padding(horizontal = 16.dp), color = cs.error, style = MaterialTheme.typography.bodySmall)
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                contentPadding = PaddingValues(vertical = 6.dp),
            ) {
                if (sms.pending || smsUnreadCount > 0) {
                    item(key = "section_sms") {
                        QuickSheetSectionHeader(stringResource(R.string.messages_unread_sheet_section_sms, smsUnreadCount))
                        QuickSectionStatus(sms, stringResource(R.string.messages_unread_sheet_sms_failed), unreadSmsItems.size, smsUnreadCount)
                    }
                }
                items(unreadSmsItems, key = { "sms:" + it.uid }) { sms ->
                    QuickSheetSmsRow(sms, previews[sms.uid], referenceDate, yesterdayLabel, dayBeforeYesterdayLabel) {
                        expandedNotice = null
                        onOpenConversation(SmsConversationArgs(sms.uid, sms.author))
                    }
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 60.dp),
                        color = dividerColor,
                        thickness = dividerThickness,
                    )
                }
                if (notify.pending || notifyUnreadCount > 0 || visibleNotifications.isNotEmpty()) {
                    item(key = "section_notify") {
                        QuickSheetSectionHeader(stringResource(R.string.messages_unread_sheet_section_notify, notifyUnreadCount))
                        QuickSectionStatus(notify, stringResource(R.string.messages_unread_sheet_notify_failed), notifyShown, notifyUnreadCount)
                    }
                }
                items(visibleNotifications, key = { "notify:${it.key}" }) { entry ->
                    val notice = expandedNotice?.takeIf { it.matches(entry) }
                    val expanded = notice != null
                    if (notice != null && !entry.isRead) LaunchedEffect(notice) { notice.confirm?.invoke() }
                    QuickSheetNotifyRow(entry, referenceDate, yesterdayLabel, dayBeforeYesterdayLabel, expanded,
                        onOpenUserProfile = onOpenUserProfile) {
                        val open = notifyRepository.notificationTarget(entry, onOpenThread)
                        if (open == null) {
                            expandedNotice = if (expanded) null else ExpandedNotice(entry, notifyRepository.readConfirmation(entry))
                            return@QuickSheetNotifyRow
                        }
                        expandedNotice = null
                        open()
                    }
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 60.dp),
                        color = dividerColor,
                        thickness = dividerThickness,
                    )
                }
            }
            Spacer(Modifier.size(8.dp))
        }
    }
}

private enum class SectionStatus { Skipped, Loading, Loaded, Failed }

internal fun List<NotifyEntry>.unreadKeys(): Set<String> =
    asSequence().filter { !it.isRead && it.key.isNotBlank() }.map { it.key }.toSet()

internal fun List<SmsConversationItem>.unreadPeers(): Set<String> =
    asSequence().filter { it.isNew && it.uid.isNotBlank() }.map { it.uid }.toSet()

@Composable
internal fun markReadLabel(shown: Int, expected: Int, allLabel: Int): String =
    if (shown < expected) stringResource(R.string.messages_action_mark_shown_read, shown) else stringResource(allLabel)

// 只有主动点已读才可处理部分明细。仅展示列表时，仍须核对完整批次才能收起本轮提示。
internal fun NotifyRepository.visibleBatch(
    entries: List<NotifyEntry>,
    allowPartial: Boolean = false,
): NotificationReadBatch? {
    val batch = unreadBatchForMarking()
    val shown = entries.unreadKeys()
    if (shown.isEmpty() || !batch.keys.containsAll(shown) ||
        entries.any { !it.isRead && it.eventVersion != batch.versions[it.key] }
    ) return null
    return when {
        shown.size == batch.expected && shown.size == batch.keys.size -> batch
        allowPartial && shown.size < batch.expected -> batch.copy(keys = shown, partial = true)
        else -> null
    }
}

private class QuickSection(required: Boolean, initialRevision: Long?) {
    var revision by mutableStateOf(initialRevision)
        private set
    var status by mutableStateOf(if (required) SectionStatus.Loading else SectionStatus.Skipped)
        private set
    var attempt by mutableIntStateOf(0)
        private set
    val pending get() = status == SectionStatus.Loading

    fun complete(shown: Int, expected: Int) = status == SectionStatus.Loaded && expected > 0 && shown == expected

    fun arrival(next: Long?) {
        if (next == null || next == revision) return
        revision = next
        status = SectionStatus.Loading
        attempt = 0
    }

    fun retry() {
        if (pending) return
        status = SectionStatus.Loading
        attempt++
    }

    suspend fun load(request: suspend (AccessPriority) -> Boolean) {
        if (status != SectionStatus.Loading) return
        val success = try {
            request(if (attempt == 0) AccessPriority.UserBlocking else AccessPriority.UserExplicit)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        status = if (success) SectionStatus.Loaded else SectionStatus.Failed
    }
}

@Composable
private fun QuickSectionStatus(section: QuickSection, failure: String, shown: Int, expected: Int) {
    if (section.pending && section.attempt == 0) {
        Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
            HiLoadingSpinner(Modifier.size(24.dp), strokeWidth = 2.5.dp)
        }
    } else if (expected > shown) {
        UnreadRetryRow(shown, expected, section::retry, section.pending, failure.takeIf { section.status == SectionStatus.Failed && shown == 0 })
    }
}

@Composable
internal fun UnreadRetryRow(shown: Int, expected: Int, retry: () -> Unit, pending: Boolean, failure: String? = null) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(failure ?: stringResource(R.string.messages_partial_unread, shown, expected - shown),
            modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = retry, enabled = !pending) {
            // 保留原按钮的触控区和文字尺寸，避免等待中下方消息移到手指下。
            Box(contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.common_action_retry), color = if (pending) Color.Transparent else Color.Unspecified)
                if (pending) HiLoadingSpinner(Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun QuickSheetSectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
    )
}

@Composable
private fun QuickSheetSmsRow(
    item: SmsConversationItem,
    preview: SmsLastMessagePreview?,
    referenceDate: LocalDate,
    yesterdayLabel: String,
    dayBeforeYesterdayLabel: String,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val bodySmall = MaterialTheme.typography.bodySmall
    val metaNumericStyle = remember(bodySmall) { bodySmall.copy(fontFeatureSettings = "tnum") }
    val timeText = remember(item.time, referenceDate, yesterdayLabel, dayBeforeYesterdayLabel) {
        formatThreadTime(item.time, referenceDate, yesterdayLabel, dayBeforeYesterdayLabel)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(interaction, hiListItemPressIndication(), onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (HiTheme.state.showAvatars) {
            MessageAvatar(item.avatarUrl, item.author, 36.dp)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = item.author,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                RemarkBadge(item.uid, item.author, 56.dp)
                Spacer(Modifier.weight(1f))
                if (timeText.isNotEmpty()) {
                    Text(
                        text = timeText,
                        style = metaNumericStyle,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
            SmsPreviewLine(item, preview)
        }
    }
}

@Composable
private fun QuickSheetNotifyRow(
    entry: NotifyEntry,
    referenceDate: LocalDate,
    yesterdayLabel: String,
    dayBeforeYesterdayLabel: String,
    expanded: Boolean,
    onOpenUserProfile: (String, String, Boolean) -> Unit,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val item = entry.item
    val interaction = remember { MutableInteractionSource() }
    val bodySmall = MaterialTheme.typography.bodySmall
    val metaNumericStyle = remember(bodySmall) { bodySmall.copy(fontFeatureSettings = "tnum") }
    val subtitle = item.quoteReply?.trim()?.takeIf { it.isNotEmpty() }
        ?: item.info.trim()
    val timeText = remember(item.time, referenceDate, yesterdayLabel, dayBeforeYesterdayLabel) {
        formatThreadTime(item.time.orEmpty(), referenceDate, yesterdayLabel, dayBeforeYesterdayLabel)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(interaction, hiListItemPressIndication(), onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        if (HiTheme.state.showAvatars) {
            if (item.author != null || item.avatarUrl != null) {
                MessageAvatar(item.avatarUrl, item.author.orEmpty(), 36.dp, onClick = item.authorUid?.takeIf { it.isNotBlank() }?.let { uid ->
                    { onOpenUserProfile(uid, item.author.orEmpty(), true) }
                })
            } else {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(HiShapeTokens.Full),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Notifications, null, tint = cs.primary, modifier = Modifier.size(20.dp))
                }
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = item.title.ifBlank { item.author.orEmpty() },
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = cs.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotEmpty()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    maxLines = if (expanded) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val authorTrimmed = item.author?.trim().orEmpty()
            val meta = listOfNotNull(
                authorTrimmed.takeIf { it.isNotEmpty() },
                timeText.takeIf { it.isNotEmpty() },
            ).joinToString(" · ")
            if (meta.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = meta,
                        style = metaNumericStyle,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (authorTrimmed.isNotEmpty()) RemarkBadge(item.authorUid, authorTrimmed, 56.dp)
                }
            }
        }
    }
}
