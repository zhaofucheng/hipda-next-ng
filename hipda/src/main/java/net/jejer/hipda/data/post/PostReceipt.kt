package net.jejer.hipda.data.post

import net.jejer.hipda.data.auth.AuthRequiredReason
import net.jejer.hipda.data.auth.ForumHtmlResponse
import net.jejer.hipda.parser.common.DiscuzUrlHelper
import okhttp3.HttpUrl
import org.jsoup.nodes.Element

/** A 302/303 from post.php is the write receipt. Loading the destination is a separate read. */
internal fun evaluatePostRedirect(source: HttpUrl, code: Int, location: String?, deletion: Boolean = false): PostSubmitResult {
    if (code != 302 && code != 303) return PostSubmitResult.Unconfirmed
    val target = source.forumTarget(location) ?: return PostSubmitResult.Unconfirmed
    if (deletion && target.pathSegments.last() == "forumdisplay.php" &&
        target.queryParameter("fid") == source.queryParameter("fid")
    ) return PostSubmitResult.Success(source.queryParameter("tid") ?: return PostSubmitResult.Unconfirmed, threadDeleted = true)
    return when (target.pathSegments.last()) {
        "logging.php" -> PostSubmitResult.AuthRequired(AuthRequiredReason.SESSION_STILL_UNAUTHENTICATED)
        "memcp.php" -> if (target.queryParameter("action") == "bind") PostSubmitResult.RealNameBindRequired
            else PostSubmitResult.Unconfirmed
        else -> source.threadReceipt(target) ?: PostSubmitResult.Unconfirmed
    }
}

internal fun HttpUrl.forumTarget(location: String?): HttpUrl? {
    val target = resolve(location?.takeIf { it.isNotBlank() } ?: return null) ?: return null
    return target.takeIf {
        it.scheme == scheme && it.host == host && it.port == port && it.username.isEmpty() && it.password.isEmpty() &&
            it.encodedPath.substringBeforeLast('/') == encodedPath.substringBeforeLast('/')
    }
}

private fun HttpUrl.threadReceipt(target: HttpUrl): PostSubmitResult.Success? {
    val tid = (target.queryParameterValues("tid") + target.queryParameterValues("ptid")).singleOrNull()
        ?.takeIf(DiscuzUrlHelper::isValidId) ?: return null
    if (queryParameter("action") in listOf("reply", "edit") && tid != queryParameter("tid")) return null
    val pid = when (target.pathSegments.last()) {
        "viewthread.php" -> {
            if (target.queryParameter("tid") != tid) return null
            target.fragment?.takeIf { it.startsWith("pid") }?.removePrefix("pid")?.takeIf(DiscuzUrlHelper::isValidId)
        }
        "redirect.php" -> when (target.queryParameter("goto")) {
            "findpost" -> target.queryParameterValues("pid").singleOrNull()?.takeIf(DiscuzUrlHelper::isValidId) ?: return null
            "lastpost" -> null
            else -> return null
        }
        else -> return null
    }
    val page = if (pid != null && target.pathSegments.last() == "viewthread.php") {
        target.queryParameterValues("page").singleOrNull()?.toIntOrNull()?.takeIf { it > 0 }
    } else null
    return PostSubmitResult.Success(tid, submittedPid = pid, submittedPage = page)
}

/** Discuz can return a small message page without the usual logged-in header. */
internal suspend fun evaluatePostHtml(source: HttpUrl, response: ForumHtmlResponse): PostSubmitResult {
    if (response.isLoginRedirectOrFormPage()) {
        return PostSubmitResult.AuthRequired(AuthRequiredReason.SESSION_STILL_UNAUTHENTICATED)
    }
    return response.parseDocument { doc, meta ->
        if (!meta.session.isLoggedIn && doc.selectFirst("#umenu a[href*=logging.php?action=login]") != null) {
            return@parseDocument PostSubmitResult.AuthRequired(AuthRequiredReason.SESSION_STILL_UNAUTHENTICATED)
        }
        val error = meta.errorMessage?.trim()?.takeIf { it.isNotEmpty() }
        if (error != null) return@parseDocument PostSubmitResult.SiteError(DefaultPostRepository.decodeNumericEntitiesForEditor(error))
        val alert = doc.selectFirst("div.alert_right, div.alert_info") ?: return@parseDocument PostSubmitResult.Unconfirmed
        val message = alert.alertText()
        val isEdit = source.queryParameter("action") == "edit"
        if (isEdit && message != null && editConfirmation.containsMatchIn(message)) {
            val tid = source.queryParameter("tid") ?: return@parseDocument PostSubmitResult.Unconfirmed
            return@parseDocument PostSubmitResult.Success(tid)
        }
        if (!alert.hasClass("alert_right") && (message == null || !publishedMessage.containsMatchIn(message))) {
            return@parseDocument if (message == null) PostSubmitResult.Unconfirmed else PostSubmitResult.SiteError(message)
        }
        for (link in alert.select("a[href]")) {
            val target = source.forumTarget(link.attr("href")) ?: continue
            source.threadReceipt(target)?.let { return@parseDocument it }
        }
        PostSubmitResult.Unconfirmed
    }
}

// A success message alone cannot establish the new thread ID or the reply target.
private val editConfirmation = Regex("^(?:您的?)?(?:回复|主题|帖子)?(?:已)?(?:编辑|修改)成功")
private val publishedMessage = Regex("^(?:您的?)?(?:回复|主题|帖子|发帖)(?:已)?(?:发布|发表|发送)?成功")

internal suspend fun ForumHtmlResponse.siteAlertMessage(): String? = parseDocument { doc, meta ->
    meta.errorMessage?.trim()?.takeIf { it.isNotEmpty() }?.let(DefaultPostRepository::decodeNumericEntitiesForEditor)
        ?: doc.selectFirst("div.alert_info")?.alertText()
}

private fun Element.alertText(): String? {
    val copy = clone()
    copy.select("a").remove()
    return copy.text().trim().ifEmpty { text().trim() }.takeIf { it.isNotEmpty() }
        ?.let(DefaultPostRepository::decodeNumericEntitiesForEditor)
}
