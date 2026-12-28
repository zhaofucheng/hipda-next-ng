package net.jejer.hipda.feature.threaddetail.media

import java.io.IOException
import java.util.concurrent.TimeUnit
import net.jejer.hipda.data.network.useResponse
import net.jejer.hipda.feature.common.SafeLinkPolicy
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** Resolve only on tap. No forum DNS, cookie jar, tracking query, or automatic follow to a third party. */
internal object BilibiliShortLink {
    private val client by lazy {
        OkHttpClient.Builder()
            .followRedirects(false)
            .retryOnConnectionFailure(false)
            .callTimeout(5, TimeUnit.SECONDS)
            .build()
    }
    private val videoHosts = setOf("www.bilibili.com", "m.bilibili.com", "bilibili.com", "player.bilibili.com")

    suspend fun resolve(video: ParsedVideoLink, http: OkHttpClient = client): ParsedVideoLink? {
        val code = video.shortCode ?: return null
        val url = HttpUrl.Builder().scheme("https").host("b23.tv").addPathSegment(code).build()
        val request = Request.Builder().url(url).build()
        val redirect = try {
            http.useResponse(request) { response ->
                if (response.isRedirect) response.headers.values("Location").singleOrNull() else null
            }
        } catch (_: IOException) {
            return null
        }
        val target = SafeLinkPolicy.sanitizeHttpUrl(redirect)?.toHttpUrl() ?: return null
        if (!target.isHttps || target.port != 443 || target.host !in videoHosts) return null
        val source = video.originalUrl.toHttpUrl()
        val resolved = target.newBuilder().apply {
            for (key in listOf("p", "t")) {
                if (target.queryParameter(key) == null) source.queryParameter(key)?.let { addQueryParameter(key, it) }
            }
        }.build()
        return VideoLinkParser.parse(resolved.toString())
            ?.takeIf { it.platform == VideoPlatform.BILIBILI && it.embedUrl != null }
    }
}
