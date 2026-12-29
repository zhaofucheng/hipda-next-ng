package net.jejer.hipda.data.auth

import java.io.IOException
import kotlin.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import net.jejer.hipda.data.network.AuthCookieWriteGuard
import net.jejer.hipda.data.network.ForumDoh
import net.jejer.hipda.data.network.ForumResponseVisit
import net.jejer.hipda.data.network.ReturnRedirect
import net.jejer.hipda.data.network.access.AccessPriority
import net.jejer.hipda.data.network.access.ChallengeAbandonedException
import net.jejer.hipda.data.network.access.ChallengeIncompleteException
import net.jejer.hipda.data.network.access.ChallengeRejectedException
import net.jejer.hipda.data.network.access.SiteAccessGateway
import net.jejer.hipda.data.network.decodeBody
import net.jejer.hipda.data.network.gbkFormBody
import net.jejer.hipda.data.network.networkHealthAdvisor
import net.jejer.hipda.data.settings.SettingsRepository
import net.jejer.hipda.parser.common.DiscuzCommonParser
import okhttp3.HttpUrl
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import org.jsoup.Jsoup

/**
 * Unified forum HTTP executor shared across D-line repositories (`D4`–`D9`).
 *
 * Dynamically resolves `{forumServer}/forum/{relativePath}` from [SettingsRepository], executes
 * requests via [SiteAccessGateway], decodes bodies with [decodeBody], parses [DiscuzPageMeta] via
 * [DiscuzCommonParser], and when `requireAuth == true` and [isUnauthenticated] returns `true`
 * (by default `!response.meta.session.isLoggedIn`), triggers at most one single-flight silent
 * re-login and retries the request once.
 */
class ForumHttpClient(
    private val siteAccessGateway: SiteAccessGateway,
    private val settingsRepository: SettingsRepository,
    private val authRepository: AuthRepository,
) {

    /**
     * Performs a GET request to `{forumServer}/forum/{relativePath}`.
     *
     * Callers hitting `inajax=1` XML endpoints without `#umenu` may pass a custom
     * [isUnauthenticated] predicate while keeping `requireAuth = true` to reuse the single
     * silent re-login + retry flow.
     */
    suspend fun getHtml(
        relativePath: String,
        priority: AccessPriority = AccessPriority.UserBlocking,
        requireAuth: Boolean = false,
        isUnauthenticated: (ForumHtmlResponse) -> Boolean = DEFAULT_UNAUTHENTICATED_PREDICATE,
    ): ForumHtmlResponse {
        val visit = ForumResponseVisit.begin(relativePath, priority)
        val response = executeWithAuthRetry(
            relativePath = relativePath,
            priority = priority,
            requireAuth = requireAuth,
            isUnauthenticated = isUnauthenticated,
            buildRequest = { url ->
                Request.Builder()
                    .url(url)
                    .tag(AccessPriority::class.java, priority)
                    .tag(ForumResponseVisit::class.java, visit)
                    .get()
                    .build()
            },
        )
        if (visit != null && response.meta.errorMessage == null && response.html.isNotBlank() &&
            (response.meta.session.isLoggedIn || !response.isLoginRedirectOrFormPage())
        ) visit.finish()
        return response
    }

    /**
     * Performs a GBK-encoded form POST request to `{forumServer}/forum/{relativePath}`.
     *
     * Callers hitting `inajax=1` XML endpoints without `#umenu` may pass a custom
     * [isUnauthenticated] predicate while keeping `requireAuth = true` to reuse the single
     * silent re-login + replayable GBK form retry flow.
     */
    suspend fun postGbkForm(
        relativePath: String,
        fields: List<Pair<String, String>>,
        priority: AccessPriority = AccessPriority.UserBlocking,
        requireAuth: Boolean = true,
        isUnauthenticated: (ForumHtmlResponse) -> Boolean = DEFAULT_UNAUTHENTICATED_PREDICATE,
    ): ForumHtmlResponse = executeWithAuthRetry(
        relativePath = relativePath,
        priority = priority,
        requireAuth = requireAuth,
        isUnauthenticated = isUnauthenticated,
        buildRequest = { url ->
            Request.Builder()
                .url(url)
                .post(gbkFormBody(fields))
                .build()
        },
    )

    /** The caller owns the response, including the original redirect before any follow-up GET. */
    internal suspend fun postFormOnce(
        relativePath: String,
        body: RequestBody,
        priority: AccessPriority,
        timeout: Duration,
    ): Response {
        require(body.isOneShot()) { "A single-attempt form requires a one-shot request body" }
        return executeRequest(relativePath, priority, timeout) { url ->
            Request.Builder().url(url).post(body).tag(ReturnRedirect::class.java, ReturnRedirect).build()
        }
    }

    private suspend fun executeWithAuthRetry(
        relativePath: String,
        priority: AccessPriority,
        requireAuth: Boolean,
        isUnauthenticated: (ForumHtmlResponse) -> Boolean,
        buildRequest: (HttpUrl) -> Request,
    ): ForumHtmlResponse {
        val epochBeforeFirstAttempt = authRepository.sessionEpoch
        val firstResponse = executeSingleAttempt(relativePath, priority, buildRequest)
        if (!requireAuth || !isUnauthenticated(firstResponse)) {
            return firstResponse
        }

        return when (
            val relogin = authRepository.trySilentRelogin(
                failedEpoch = epochBeforeFirstAttempt,
                priority = priority,
            )
        ) {
            is SilentReloginResult.Recovered -> {
                val retriedResponse = executeSingleAttempt(relativePath, priority, buildRequest)
                if (!isUnauthenticated(retriedResponse)) {
                    retriedResponse
                } else {
                    throw AuthRequiredException(
                        reason = AuthRequiredReason.SESSION_STILL_UNAUTHENTICATED,
                        reloginResult = relogin,
                    )
                }
            }

            SilentReloginResult.Suppressed -> throw AuthRequiredException(
                reason = AuthRequiredReason.MANUALLY_LOGGED_OUT,
                reloginResult = relogin,
            )

            SilentReloginResult.NotLoggedIn -> throw AuthRequiredException(
                reason = AuthRequiredReason.NOT_LOGGED_IN,
                reloginResult = relogin,
            )

            is SilentReloginResult.Failed -> throw AuthRequiredException(
                reason = AuthRequiredReason.RELOGIN_FAILED,
                reloginResult = relogin,
                cause = relogin.cause,
            )
        }
    }

    private suspend fun executeSingleAttempt(
        relativePath: String,
        priority: AccessPriority,
        buildRequest: (HttpUrl) -> Request,
    ): ForumHtmlResponse {
        val foreground = priority != AccessPriority.BackgroundSilent
        return try {
            executeRequest(relativePath, priority, SiteAccessGateway.DEFAULT_TIMEOUT, buildRequest)
                .use { response ->
                    val parsed = response.readForumHtml()
                    if (foreground) networkHealthAdvisor.recordForegroundSuccess()
                    parsed
                }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            val isNonNetworkError = e is ForumHttpException ||
                e is AuthRequiredException ||
                e is ChallengeIncompleteException ||
                e is ChallengeRejectedException ||
                e is ChallengeAbandonedException ||
                !currentCoroutineContext().isActive ||
                e.message == "Canceled"
            if (foreground && !isNonNetworkError) {
                networkHealthAdvisor.recordForegroundNetworkError(ForumDoh.status.value.paused)
            }
            throw e
        }
    }

    private suspend fun executeRequest(
        relativePath: String,
        priority: AccessPriority,
        timeout: Duration,
        buildRequest: (HttpUrl) -> Request,
    ): Response {
        val forumServer = settingsRepository.settings.first().forumServer
        val url = buildForumUrl(forumServer, relativePath)
        val rawRequest = buildRequest(url)
        val guard = (authRepository as? DefaultAuthRepository)?.captureCookieWriteGuard()
        val request = if (guard != null) {
            rawRequest.newBuilder()
                .tag(AuthCookieWriteGuard::class.java, guard)
                .build()
        } else {
            rawRequest
        }
        return siteAccessGateway.execute(request = request, priority = priority, timeout = timeout)
    }

    companion object {
        val DEFAULT_UNAUTHENTICATED_PREDICATE: (ForumHtmlResponse) -> Boolean = { response ->
            !response.meta.session.isLoggedIn
        }
    }
}

internal suspend fun Response.readForumHtml(): ForumHtmlResponse {
    val finalUrl = request.url.toString()
    if (!isSuccessful) throw ForumHttpException(code, finalUrl)
    val contentType = header("Content-Type") ?: body.contentType()?.toString()
    return withContext(Dispatchers.IO) {
        val html = decodeBody(body.bytes(), contentType)
        val doc = Jsoup.parse(html)
        ForumHtmlResponse(finalUrl, code, html, DiscuzCommonParser.parsePageMeta(doc)).attachParsedDocument(doc)
    }
}
