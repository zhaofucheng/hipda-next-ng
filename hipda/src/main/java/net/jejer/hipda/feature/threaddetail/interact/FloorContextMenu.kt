package net.jejer.hipda.feature.threaddetail.interact

import androidx.compose.ui.graphics.Color
import net.jejer.hipda.feature.common.LocalRemarks
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.jejer.hipda.R
import net.jejer.hipda.emoji.EmojiMap
import net.jejer.hipda.parser.common.DiscuzUrlHelper
import net.jejer.hipda.parser.threaddetail.ContentBlock
import net.jejer.hipda.parser.threaddetail.InlineSpan
import net.jejer.hipda.parser.threaddetail.PostFloor
import net.jejer.hipda.ui.designsystem.copyPlainTextToClipboard
import net.jejer.hipda.ui.designsystem.HiEInkTokens
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.hiTonalButtonBorder
import net.jejer.hipda.ui.designsystem.hiListDividerColor
import net.jejer.hipda.ui.designsystem.hiListDividerThickness
import net.jejer.hipda.ui.designsystem.feedback.hiListItemPressIndication
import net.jejer.hipda.ui.designsystem.feedback.hiPressScale
import net.jejer.hipda.ui.designsystem.motion.*

private const val MENU_SCRIM_ALPHA = 0.36f

/** 从楼层结构化内容块提取纯文本（零 HTML 标签），供复制与预览使用。 */
fun extractFloorPlainText(floor: PostFloor): String = buildList {
    for (block in floor.blocks) {
        when (block) {
            is ContentBlock.Text -> buildString {
                for (span in block.spans) {
                    when (span) {
                        is InlineSpan.Plain -> append(span.text)
                        is InlineSpan.Link -> append(span.label)
                        is InlineSpan.Email -> append(span.email)
                        is InlineSpan.Emoji -> append(EmojiMap.codeForImageSrc(span.normalizedKey) ?: "[${span.normalizedKey}]")
                        is InlineSpan.SmallImage -> Unit
                        InlineSpan.LineBreak -> append('\n')
                    }
                }
            }.trim().takeIf { it.isNotEmpty() }?.let(::add)
            is ContentBlock.Quote -> listOfNotNull(block.authorAndTime.trim().takeIf { it.isNotEmpty() }, block.contentText.trim().takeIf { it.isNotEmpty() })
                .joinToString("\n").takeIf { it.isNotEmpty() }?.let(::add)
            is ContentBlock.Code -> add(block.text)
            is ContentBlock.GoToFloor -> block.label.trim().takeIf { it.isNotEmpty() }?.let(::add)
            is ContentBlock.Attachment -> block.title.trim().takeIf { it.isNotEmpty() }?.let(::add)
            is ContentBlock.Notice -> block.message.trim().takeIf { it.isNotEmpty() }?.let(::add)
            is ContentBlock.Image -> Unit
        }
    }
}.joinToString("\n")

/** 将楼层正文严格以 `ClipData.newPlainText` 写入系统剪贴板（闭合 `R-E2a R2-S2`）。 */
fun copyFloorPlainTextToClipboard(context: Context, label: String, floor: PostFloor): Boolean =
    copyPlainTextToClipboard(context, label, extractFloorPlainText(floor))

/**
 * 楼号点按与正文长按共用的菜单浮层。
 * 按楼层内容和作者身份显示可用操作，未登录时在回复入口就近提示。
 */
@Composable
fun FloorContextMenuOverlay(
    floor: PostFloor?,
    isLoggedIn: Boolean,
    currentUserUid: String?,
    onQuoteReply: (PostFloor) -> Unit,
    onReply: (PostFloor) -> Unit,
    onFilterByUser: ((PostFloor) -> Unit)?,
    onCopy: (PostFloor) -> Unit,
    onOpenLogin: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onSelectText: (PostFloor) -> Unit = {},
    onShare: (PostFloor) -> Unit = {},
    onEdit: (PostFloor) -> Unit = {},
    onDelete: (PostFloor) -> Unit = {},
    onViewWarning: ((PostFloor) -> Unit)? = null,
) {
    val visible = floor != null
    val displayedFloor = remember { mutableStateOf<PostFloor?>(null) }.apply { if (floor != null) value = floor }.value
    var showLoginPrompt by remember { mutableStateOf(false) }

    LaunchedEffect(floor?.postId, isLoggedIn) { if (floor == null || isLoggedIn) showLoginPrompt = false }

    BackHandler(enabled = visible, onBack = onDismiss)
    val transition = updateTransition(targetState = visible, label = "FloorContextMenu")
    if (!visible && !transition.currentState && !transition.isRunning) return

    Box(modifier = modifier.fillMaxSize()) {
        transition.AnimatedVisibility(
            visible = { it },
            enter = hiFadeIn(HiMotion.effectsSlow()),
            exit = hiFadeOut(HiMotion.exit(HiMotion.effectsSlow())),
        ) {
            Box(
                Modifier.fillMaxSize().background(if (HiTheme.state.eInkMode) Color.Transparent else MaterialTheme.colorScheme.scrim.copy(alpha = MENU_SCRIM_ALPHA))
                    .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
            )
        }

        transition.AnimatedVisibility(
            visible = { it },
            modifier = Modifier.align(Alignment.BottomCenter).widthIn(max = 520.dp).fillMaxWidth(),
            enter = hiSlideInVertically(HiMotion.spatialDefault()) { it },
            exit = hiSlideOutVertically(HiMotion.exit(HiMotion.spatialDefault())) { it },
        ) {
            val activeFloor = displayedFloor ?: return@AnimatedVisibility
            val cs = MaterialTheme.colorScheme
            val themeState = HiTheme.state
            val dividerColor = hiListDividerColor(cs, themeState)
            val dividerThickness = hiListDividerThickness(themeState)
            val title = stringResource(R.string.thread_detail_floor_title, activeFloor.floor, activeFloor.author)
            val hasProfile = DiscuzUrlHelper.isValidId(activeFloor.uid)
            val isOwnFloor = isLoggedIn && hasProfile && currentUserUid == activeFloor.uid
            val hasText = remember(activeFloor) { extractFloorPlainText(activeFloor).isNotBlank() }

            Surface(
                modifier = Modifier.fillMaxWidth().semantics { paneTitle = title; isTraversalGroup = true },
                shape = HiShapeTokens.Sheet,
                color = cs.surfaceContainerHigh,
                border = if (themeState.eInkMode) BorderStroke(1.dp, HiEInkTokens.WireframeBorder) else null,
                shadowElevation = if (themeState.eInkMode) 0.dp else 6.dp,
            ) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 8.dp)) {
                    Text(
                        text = title, style = MaterialTheme.typography.titleSmall, color = cs.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                    )
                    HorizontalDivider(thickness = dividerThickness, color = dividerColor)

                    FloorMenuActionRow(stringResource(R.string.thread_detail_menu_quote_reply)) {
                        if (isLoggedIn) { onDismiss(); onQuoteReply(activeFloor) } else showLoginPrompt = true
                    }
                    FloorMenuActionRow(stringResource(R.string.thread_detail_menu_reply)) {
                        if (isLoggedIn) { onDismiss(); onReply(activeFloor) } else showLoginPrompt = true
                    }
                    AnimatedVisibility(
                        visible = showLoginPrompt && !isLoggedIn,
                        enter = hiExpandVertically(expandFrom = Alignment.Top) + hiFadeIn(),
                        exit = hiShrinkVertically(shrinkTowards = Alignment.Top) + hiFadeOut(),
                    ) {
                        val loginInteraction = remember { MutableInteractionSource() }
                        Surface(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                            shape = HiShapeTokens.Small, color = cs.secondaryContainer, contentColor = cs.onSecondaryContainer,
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(stringResource(R.string.thread_detail_login_to_operate), style = MaterialTheme.typography.bodyMedium, color = cs.onSecondaryContainer, modifier = Modifier.weight(1f).padding(end = 12.dp))
                                FilledTonalButton(
                                    onClick = { onDismiss(); onOpenLogin() },
                                    interactionSource = loginInteraction,
                                    shape = HiShapeTokens.Small,
                                    border = hiTonalButtonBorder(HiTheme.state.eInkMode),
                                    modifier = Modifier.defaultMinSize(minWidth = 64.dp, minHeight = 48.dp).hiPressScale(loginInteraction),
                                ) { Text(stringResource(R.string.common_action_login)) }
                            }
                        }
                    }
                    if (hasProfile) {
                        LocalRemarks.current?.let { remarks ->
                            val label = if (activeFloor.uid in remarks.items) R.string.remark_change else R.string.remark_set
                            FloorMenuActionRow(stringResource(label)) { onDismiss(); remarks.edit(activeFloor.uid, activeFloor.author) }
                        }
                        if (onFilterByUser != null) {
                            FloorMenuActionRow(stringResource(R.string.thread_detail_menu_user_only)) { onDismiss(); onFilterByUser(activeFloor) }
                        }
                        if (activeFloor.isWarned && onViewWarning != null) {
                            FloorMenuActionRow(stringResource(R.string.thread_detail_menu_view_warning)) {
                                onDismiss()
                                onViewWarning(activeFloor)
                            }
                        }
                    }
                    if (hasText) {
                        FloorMenuActionRow(stringResource(R.string.thread_detail_menu_copy)) { onDismiss(); onCopy(activeFloor) }
                        FloorMenuActionRow(stringResource(R.string.thread_detail_menu_select_text)) { onDismiss(); onSelectText(activeFloor) }
                    }
                    FloorMenuActionRow(stringResource(R.string.thread_detail_menu_share)) { onDismiss(); onShare(activeFloor) }
                    if (isOwnFloor) {
                        HorizontalDivider(thickness = dividerThickness, color = dividerColor)
                        FloorMenuActionRow(stringResource(R.string.thread_detail_menu_edit)) { onDismiss(); onEdit(activeFloor) }
                        FloorMenuActionRow(stringResource(R.string.thread_detail_menu_delete), isDestructive = true) { onDismiss(); onDelete(activeFloor) }
                    }
                }
            }
        }
    }
}

@Composable
private fun FloorMenuActionRow(label: String, isDestructive: Boolean = false, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(remember { MutableInteractionSource() }, hiListItemPressIndication(), role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = if (isDestructive) cs.error else cs.onSurface)
    }
}
