package net.jejer.hipda.feature.messages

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
import androidx.compose.foundation.lazy.itemsIndexed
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
 * - 加载失败时给出明确重试入口（绝不误报“暂无未读”）；右上角提供「全部已读」与「查看全部」。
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
    onAllNotificationsMarkedRead: () -> Unit = {},
    referenceDate: LocalDate = LocalDate.now(),
) {
    val sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    val scope = rememberCoroutineScope()
    val previews by remember(smsRepository, accountUid) {
        smsRepository.observePreviews(accountUid.orEmpty())
    }.collectAsStateWithLifecycle(initialValue = emptyMap())
    val smsUnreadCount by notifyRepository.smsUnreadCount.collectAsStateWithLifecycle()
    val notifyUnreadCount by notifyRepository.notifyUnreadCount.collectAsStateWithLifecycle()
    val allNotifications by notifyRepository.notifications.collectAsStateWithLifecycle()
    val unreadNotifications = remember(allNotifications) { allNotifications.filterNot { it.isRead }.distinctBy { it.key } }
    val batch = remember { notifyRepository.unreadPillBatch?.value?.takeIf { it.accountUid == accountUid } }
    val sms = remember { QuickSection(accountUid != null && smsUnreadCount > 0) }
    val notify = remember { QuickSection(accountUid != null && notifyUnreadCount > 0) }
    var unreadSmsItems by remember { mutableStateOf<List<SmsConversationItem>>(emptyList()) }
    var isMarkingAll by remember { mutableStateOf(false) }
    var markIncomplete by remember { mutableStateOf(false) }
    var isNavigating by remember { mutableStateOf(false) }

    LaunchedEffect(smsRepository, sms.attempt) {
        sms.load { priority ->
            val result = smsRepository.getConversations(unreadOnly = true, priority = priority)
            if (result !is MessageResult.Success) return@load false
            unreadSmsItems = result.data.items.distinctBy { it.uid }.map { if (it.isNew) it else it.copy(isNew = true) }
            unreadSmsItems.isNotEmpty() || notifyRepository.smsUnreadCount.value == 0
        }
    }
    LaunchedEffect(notifyRepository, notify.attempt) {
        notify.load { priority ->
            val result = notifyRepository.getUnreadNotifications(priority)
            result is MessageResult.Success && (result.data.entries.any { !it.isRead } || notifyRepository.notifyUnreadCount.value == 0)
        }
    }

    val cs = MaterialTheme.colorScheme
    val themeState = HiTheme.state
    val dividerColor = hiListDividerColor(cs, themeState)
    val dividerThickness = hiListDividerThickness(themeState)
    val canMarkAllNotify = !isMarkingAll && (notifyUnreadCount > 0 || unreadNotifications.isNotEmpty())
    val yesterdayLabel = stringResource(R.string.forum_time_yesterday)
    val dayBeforeYesterdayLabel = stringResource(R.string.forum_time_day_before_yesterday)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = HiShapeTokens.Large,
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
                if (canMarkAllNotify) {
                    TextButton(
                        onClick = {
                            if (isMarkingAll) return@TextButton
                            val confirmed = notifyRepository.unreadBatchForMarking()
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
                                if (markIncomplete) return@launch
                                onAllNotificationsMarkedRead()
                                if (smsUnreadCount <= 0 && unreadSmsItems.isEmpty()) {
                                    onDismiss()
                                }
                            }
                        },
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Text(stringResource(R.string.messages_action_mark_all_read))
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
            val shownSms = sms.status == SectionStatus.Loaded && unreadSmsItems.isNotEmpty()
            val shownNotify = notify.status == SectionStatus.Loaded && unreadNotifications.isNotEmpty()
            LaunchedEffect(shownSms, shownNotify) {
                if (batch != null && (shownSms || shownNotify)) {
                    notifyRepository.onUnreadBatchOpened(batch.id, sms = shownSms, notify = shownNotify)
                }
            }
            if (markIncomplete) {
                Text(stringResource(R.string.messages_mark_all_incomplete),
                    modifier = Modifier.padding(horizontal = 16.dp), color = cs.error, style = MaterialTheme.typography.bodySmall)
            }
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                contentPadding = PaddingValues(vertical = 6.dp),
            ) {
                if (sms.pending || unreadSmsItems.isNotEmpty()) {
                    item(key = "section_sms") {
                        QuickSheetSectionHeader(stringResource(R.string.messages_unread_sheet_section_sms))
                        QuickSectionStatus(sms, stringResource(R.string.messages_unread_sheet_sms_failed))
                    }
                }
                itemsIndexed(unreadSmsItems, key = { idx, sms -> "sms:${sms.uid}:${sms.time}:$idx" }) { _, sms ->
                    QuickSheetSmsRow(sms, previews[sms.uid], referenceDate, yesterdayLabel, dayBeforeYesterdayLabel) {
                        if (isNavigating) return@QuickSheetSmsRow
                        isNavigating = true
                        onDismiss()
                        onOpenConversation(SmsConversationArgs(sms.uid, sms.author))
                    }
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 60.dp),
                        color = dividerColor,
                        thickness = dividerThickness,
                    )
                }
                if (notify.pending || unreadNotifications.isNotEmpty()) {
                    item(key = "section_notify") {
                        QuickSheetSectionHeader(stringResource(R.string.messages_unread_sheet_section_notify))
                        QuickSectionStatus(notify, stringResource(R.string.messages_unread_sheet_notify_failed))
                    }
                }
                items(unreadNotifications, key = { "notify:${it.key}" }) { entry ->
                    QuickSheetNotifyRow(entry, referenceDate, yesterdayLabel, dayBeforeYesterdayLabel) {
                        if (isNavigating) return@QuickSheetNotifyRow
                        isNavigating = true
                        scope.launch {
                            notifyRepository.markNotificationRead(entry.key)
                            onDismiss()
                            dispatchNotificationTarget(entry, onOpenThread, onOpenUserProfile)
                        }
                    }
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 60.dp),
                        color = dividerColor,
                        thickness = dividerThickness,
                    )
                }
                if (!sms.pending && !notify.pending && unreadSmsItems.isEmpty() && unreadNotifications.isEmpty()) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                            Text(stringResource(R.string.messages_unread_sheet_empty), color = cs.onSurfaceVariant)
                        }
                    }
                }
            }
            Spacer(Modifier.size(8.dp))
        }
    }
}

private enum class SectionStatus { Skipped, Loading, Loaded, Failed }

private class QuickSection(required: Boolean) {
    var status by mutableStateOf(if (required) SectionStatus.Loading else SectionStatus.Skipped)
        private set
    var attempt by mutableIntStateOf(0)
        private set
    val pending get() = status == SectionStatus.Loading || status == SectionStatus.Failed

    fun retry() {
        if (status != SectionStatus.Failed) return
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
private fun QuickSectionStatus(section: QuickSection, failure: String) {
    when (section.status) {
        SectionStatus.Loading -> Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
            HiLoadingSpinner(Modifier.size(24.dp), strokeWidth = 2.5.dp)
        }
        SectionStatus.Failed -> Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(failure, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = section::retry) { Text(stringResource(R.string.common_action_retry)) }
        }
        else -> Unit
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
                MessageAvatar(item.avatarUrl, item.author.orEmpty(), 36.dp)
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
                    maxLines = 2,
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
