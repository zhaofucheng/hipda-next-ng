package net.jejer.hipda.feature.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.net.SocketTimeoutException
import kotlinx.coroutines.launch
import net.jejer.hipda.R
import net.jejer.hipda.data.post.PostSubmitRequest
import net.jejer.hipda.data.post.PostSubmitResult
import net.jejer.hipda.feature.common.PaneSnackbarController
import net.jejer.hipda.feature.common.PaneSnackbarTarget
import net.jejer.hipda.feature.common.ThreadNavArgs
import net.jejer.hipda.ui.designsystem.HiShapeTokens
import net.jejer.hipda.ui.designsystem.hiFullscreenOverlaySafePadding
import net.jejer.hipda.ui.shell.ForumMetadataRegistry

/** A single consumer above the panes. Navigation, rotation and closing a sheet do not restart a send. */
@Composable
internal fun PostSendFeedback(
    queue: PostSendQueue,
    snackbar: PaneSnackbarController,
    selectedTid: String?,
    onRefreshForum: () -> Unit,
    onOpenThread: (ThreadNavArgs) -> Unit,
    onReply: (FullEditorReplySubmitted) -> Unit,
    onEdit: (FullEditorRequest) -> Unit,
) {
    val attempts by queue.attempts.collectAsStateWithLifecycle()
    val account by queue.account.collectAsStateWithLifecycle()
    val resources = LocalResources.current
    val uid = account?.uid ?: return
    val scope = key(queue, uid) { rememberCoroutineScope() }
    val openThread by rememberUpdatedState(onOpenThread)
    val edit by rememberUpdatedState(onEdit)

    // Claim every success before displaying feedback. A suspended snackbar never gates refreshes.
    LaunchedEffect(queue, uid, attempts) {
        for (attempt in attempts) {
            val result = attempt.result as? PostSubmitResult.Success ?: continue
            if (attempt.uid != uid || !queue.consume(attempt) || !queue.isCurrent(attempt)) continue
            val request = attempt.post.request
            val message: Int
            val destination: ThreadNavArgs?
            if (request is PostSubmitRequest.NewThread) {
                onRefreshForum()
                message = R.string.compose_snackbar_thread_sent
                destination = ThreadNavArgs(result.tid, request.subject, request.fid, ForumMetadataRegistry.resolve(request.fid).fullName)
            } else {
                val page = result.redirectedPage?.takeIf { it.tid == result.tid }
                val pid = page?.floors?.lastOrNull { it.uid == uid }?.postId
                message = R.string.compose_snackbar_reply_sent
                destination = if (selectedTid == result.tid) {
                    onReply(FullEditorReplySubmitted(result.tid, page, targetPid = pid))
                    null
                } else {
                    ThreadNavArgs(result.tid, targetPid = pid, openLastPage = pid == null)
                }
            }
            scope.launch {
                if (!queue.isCurrent(attempt)) return@launch
                if (destination == null) {
                    snackbar.show(resources.getString(message), PaneSnackbarTarget.DetailPane)
                } else {
                    snackbar.show(resources.getString(message), PaneSnackbarTarget.ContentArea, resources.getString(R.string.compose_action_view)) {
                        if (queue.isCurrent(attempt)) openThread(destination)
                    }
                }
            }
        }
    }

    if (attempts.any { it.uid == uid && it.result == null }) SendingIndicator()

    val attempt = attempts.firstOrNull { it.uid == uid && it.failed } ?: return
    val result = requireNotNull(attempt.result)
    val target = if (attempt.post.request is PostSubmitRequest.NewThread) PaneSnackbarTarget.ContentArea else PaneSnackbarTarget.DetailPane
    val timeout = (result as? PostSubmitResult.NetworkError)?.cause is SocketTimeoutException
    var showActions by remember(queue, attempt.id) { mutableStateOf(false) }

    LaunchedEffect(queue, attempt.id) {
        if (queue.account.value?.uid != uid) return@LaunchedEffect
        val message = resources.getString(if (timeout) R.string.post_send_timeout else R.string.post_send_failed)
        snackbar.show(message, target, resources.getString(R.string.post_send_actions)) { showActions = true }
        if (!showActions) queue.consume(attempt)
    }
    if (!showActions) return

    fun recover(retry: Boolean) {
        showActions = false
        scope.launch {
            val handled = if (retry) {
                queue.retry(attempt)
            } else if (queue.canRecover(attempt) && queue.consume(attempt)) {
                edit(attempt.post.editor)
                true
            } else false
            if (!handled) {
                queue.consume(attempt)
                snackbar.show(resources.getString(R.string.post_send_stale), target)
            }
        }
    }
    val reason = when (result) {
        is PostSubmitResult.NetworkError -> stringResource(R.string.post_send_check_before_retry)
        is PostSubmitResult.CooldownActive -> stringResource(R.string.compose_error_cooldown, result.remainingSeconds)
        is PostSubmitResult.SiteError -> result.message
        else -> stringResource(mapPostSubmitFailureUiError(result).messageRes)
    }
    AlertDialog(
        onDismissRequest = { queue.consume(attempt) },
        title = { Text(stringResource(if (timeout) R.string.post_send_timeout else R.string.post_send_failed)) },
        text = { Text(reason) },
        confirmButton = { TextButton(onClick = { recover(true) }) { Text(stringResource(R.string.common_action_retry)) } },
        dismissButton = { TextButton(onClick = { recover(false) }) { Text(stringResource(R.string.post_send_edit)) } },
    )
}

/** The host precedes the shell at the root. Float above it, away from titles and bottom snackbars. */
@Composable
private fun SendingIndicator() {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxSize().zIndex(1f)
            .hiFullscreenOverlaySafePadding(includeIme = true)
            .padding(end = 16.dp),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Text(
            text = stringResource(R.string.compose_status_sending),
            color = colors.inverseOnSurface,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.background(colors.inverseSurface, HiShapeTokens.Full)
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}
