package net.jejer.hipda.feature.compose

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.net.SocketTimeoutException
import kotlinx.coroutines.launch
import net.jejer.hipda.R
import net.jejer.hipda.data.post.PostSubmitRequest
import net.jejer.hipda.data.post.PostSubmitResult
import net.jejer.hipda.feature.common.PaneSnackbarController
import net.jejer.hipda.feature.common.PaneSnackbarTarget
import net.jejer.hipda.feature.common.ThreadNavArgs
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
    val scope = rememberCoroutineScope()
    val currentTid by rememberUpdatedState(selectedTid)
    val openThread by rememberUpdatedState(onOpenThread)
    val edit by rememberUpdatedState(onEdit)
    val attempt = attempts.firstOrNull { it.uid == account?.uid } ?: return
    val result = attempt.result
    val isThread = attempt.post.request is PostSubmitRequest.NewThread
    val target = if (isThread) PaneSnackbarTarget.ContentArea else PaneSnackbarTarget.DetailPane
    val timeout = (result as? PostSubmitResult.NetworkError)?.cause is SocketTimeoutException
    var showActions by remember(attempt.id) { mutableStateOf(false) }

    LaunchedEffect(queue, attempt.id, result) {
        if (queue.account.value?.uid != attempt.uid) return@LaunchedEffect
        when (result) {
            null -> snackbar.show(resources.getString(R.string.compose_status_sending), target)
            is PostSubmitResult.Success -> {
                if (!queue.consume(attempt)) return@LaunchedEffect
                val request = attempt.post.request
                val view = resources.getString(R.string.compose_action_view)
                if (request is PostSubmitRequest.NewThread) {
                    onRefreshForum()
                    val forumName = ForumMetadataRegistry.resolve(request.fid).fullName
                    scope.launch {
                        snackbar.show(resources.getString(R.string.compose_snackbar_thread_sent), target, view) {
                            if (queue.account.value?.uid == attempt.uid) {
                                openThread(ThreadNavArgs(result.tid, request.subject, request.fid, forumName))
                            }
                        }
                    }
                } else {
                    val page = result.redirectedPage?.takeIf { it.tid == result.tid }
                    val pid = page?.floors?.lastOrNull { it.uid == attempt.uid }?.postId
                    val message = resources.getString(R.string.compose_snackbar_reply_sent)
                    if (currentTid == result.tid) {
                        onReply(FullEditorReplySubmitted(result.tid, page, targetPid = pid))
                        scope.launch { snackbar.show(message, target) }
                    } else {
                        scope.launch {
                            snackbar.show(message, PaneSnackbarTarget.ContentArea, view) {
                                if (queue.account.value?.uid == attempt.uid) {
                                    openThread(ThreadNavArgs(result.tid, targetPid = pid, openLastPage = pid == null))
                                }
                            }
                        }
                    }
                }
            }
            else -> {
                val message = resources.getString(if (timeout) R.string.post_send_timeout else R.string.post_send_failed)
                snackbar.show(message, target, resources.getString(R.string.post_send_actions)) { showActions = true }
                if (!showActions) queue.consume(attempt)
            }
        }
    }
    if (!showActions || result == null) return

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
