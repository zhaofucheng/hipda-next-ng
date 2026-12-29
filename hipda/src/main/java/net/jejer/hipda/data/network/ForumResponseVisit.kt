package net.jejer.hipda.data.network

import java.io.IOException
import java.io.InterruptedIOException
import java.net.Proxy
import java.net.SocketTimeoutException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import net.jejer.hipda.data.network.access.AccessPriority
import net.jejer.hipda.parser.common.DiscuzUrlHelper
import net.jejer.hipda.ui.HiNextApplication
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response

/** One tag per logical page read, shared across GET retries, clearance and silent login. */
internal class ForumResponseVisit private constructor(
    private val metrics: ForumResponseMetrics,
    private val generation: Long,
    private val target: HttpUrl,
    private val visible: () -> Boolean,
) {
    private data class Attempt(val atMs: Long, val durationMs: Long? = null, val error: IOException? = null)

    private var pending: Attempt? = null

    // This runs inside manual redirects, just outside either OkHttp or Cronet. Only the last
    // exchange can be accepted. Neither the dispatcher queue nor cookie writes are timed.
    private fun measure(chain: Interceptor.Chain): Response {
        pending = null
        val request = chain.request()
        if (request.method != "GET" || request.url != target || !visible() ||
            request.tag(AccessPriority::class.java) == AccessPriority.BackgroundSilent
        ) return chain.proceed(request)
        val start = metrics.nowMs()
        val response = try {
            chain.proceed(request)
        } catch (e: IOException) {
            if (!chain.call().isCanceled() && (e !is InterruptedIOException || e is SocketTimeoutException || e.message == "timeout")) {
                pending = Attempt(metrics.nowMs(), error = e)
            }
            throw e
        }
        val end = metrics.nowMs()
        if (chain.call().isCanceled() || response.request.url != target || response.cacheResponse != null ||
            response.priorResponse != null || response.headers("cf-mitigated").any { it.contains("challenge", true) }
        ) return response
        val subtype = response.body.contentType()?.subtype
        pending = when {
            response.code == 200 && (subtype == null || subtype == "html" || subtype == "xhtml+xml") ->
                Attempt(end, (end - start).coerceAtLeast(1L))
            response.code == 408 || response.code in 500..599 -> Attempt(end)
            else -> null
        }
        return response
    }

    /** Only the final transport exception or a response accepted by the gateway/client counts. */
    suspend fun finish(error: IOException? = null) {
        val result = pending ?: return
        pending = null
        if (result.error === error && currentCoroutineContext().isActive && visible()) {
            metrics.record(generation, result.atMs, result.durationMs)
        }
    }

    companion object {
        fun begin(
            relativePath: String,
            priority: AccessPriority,
            metrics: ForumResponseMetrics = forumResponses,
            visible: () -> Boolean = { HiNextApplication.isAppVisible() },
            server: () -> String? = { ForumDoh.route?.config?.server },
        ): ForumResponseVisit? {
            if (priority == AccessPriority.BackgroundSilent) return null
            val path = relativePath.trimStart('/')
            val id = when (path.substringBefore('?')) {
                "viewthread.php" -> "tid"
                "forumdisplay.php" -> "fid"
                else -> return null
            }
            val route = metrics.network.value
            if (route.paused == DohPause.PROXY || !visible()) return null
            val base = DiscuzUrlHelper.forumBaseUrl(server() ?: return null) ?: return null
            val url = (base + path).toHttpUrlOrNull() ?: return null
            val pageId = url.queryParameter(id)?.toLongOrNull() ?: return null
            if (pageId <= 0 || "inajax" in url.queryParameterNames) return null
            return ForumResponseVisit(metrics, route.generation, url, visible)
        }

        /** Retain the existing dispatcher, connection pool, DNS listener and transport. */
        fun observing(client: OkHttpClient): OkHttpClient {
            if (client.proxy != null && client.proxy != Proxy.NO_PROXY) return client
            val timing = Interceptor { chain ->
                val visit = chain.request().tag(ForumResponseVisit::class.java)
                visit?.measure(chain) ?: chain.proceed(chain.request())
            }
            val transport = client.interceptors.indexOfFirst { it is TransportInterceptor }
            return client.newBuilder().apply {
                interceptors().add(if (transport >= 0) transport else interceptors().size, timing)
            }.build()
        }
    }
}
