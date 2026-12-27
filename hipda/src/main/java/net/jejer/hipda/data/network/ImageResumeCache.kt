package net.jejer.hipda.data.network

import java.io.IOException
import java.net.ProtocolException
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8

/** 仅保留可验证的连续前缀。半张图永远不进入 Coil，完成或清理后立即释放共享的 Okio 段。 */
internal class ImageResumeCache(
    private val maxBytes: Long = 8L * 1024 * 1024,
    private val now: () -> Long = System::nanoTime,
) {
    class Part(val url: HttpUrl, val cookie: ByteString?, val tag: String, val total: Long, val type: String) {
        val data = Buffer()
        var cost = 0L
        var updated = 0L
    }

    data class Download(val response: Response, val part: Part? = null, val prefix: Buffer? = null)

    private val parts = LinkedHashMap<HttpUrl, Part>(16, 0.75f, true)
    private var used = 0L
    @Volatile private var generation = 0L

    fun open(chain: Interceptor.Chain): Download {
        val request = chain.request()
        // 此时 Coil 已检查过本地缓存。带 Cookie 或查询串时，站点拦截器会改写当前跳的 Cache-Control。
        val policy = chain.call().request().cacheControl
        if (policy.onlyIfCached) throw IOException("Image cache miss")
        val eligible = !policy.noStore && !policy.noCache &&
            request.header("Authorization") == null && request.header("If-Range") == null &&
            request.header("If-None-Match") == null && request.header("If-Modified-Since") == null
        val startedIn = generation
        val saved = if (eligible) lookup(request) else null
        val response = if (saved == null) {
            chain.proceed(request)
        } else {
            val (part, offset) = saved
            val ranged = request.newBuilder()
                .header("Range", "bytes=$offset-")
                .header("If-Range", part.tag)
                .header("Accept-Encoding", "identity")
                .build()
            val result = chain.proceed(ranged)
            if (result.code == 206 && result.matches(part, offset)) {
                val prefix = synchronized(this) {
                    if (parts[part.url] === part && part.data.size == offset) part.data.clone() else null
                }
                if (prefix != null) return Download(result, part, prefix)
            }
            // 200 已经是完整的新实体。范围错误只回退一次，鉴权、限流等错误留给原请求处理。
            discard(part)
            if (result.code == 206 || result.code == 416) {
                result.close()
                chain.proceed(request)
            } else result
        }
        if (response.code == 206 || (response.code == 200 && response.header("Content-Range") != null)) {
            response.close()
            throw ProtocolException("Unexpected partial image response")
        }
        val part = if (eligible && response.code == 200) start(request, response, startedIn) else null
        return Download(response, part)
    }

    private fun start(request: Request, response: Response, startedIn: Long): Part? {
        val size = response.body.contentLength()
        if (size < MIN_IMAGE_BYTES || response.request.url != request.url ||
            response.header("Accept-Ranges").equals("none", true)
        ) return null
        val tag = response.headers.values("ETag").singleOrNull()?.takeIf { STRONG_TAG.matches(it) } ?: return null
        val type = response.resumableType() ?: return null
        val part = Part(request.url, request.cookieKey(), tag, size, type)
        synchronized(this) {
            // 清理时也可能仍在等响应头，旧请求不能在清理后重新建立断点。
            if (startedIn != generation) return null
            parts[part.url]?.let(::discard)
            if (parts.size >= MAX_ENTRIES) discard(parts.values.first())
            part.updated = now()
            parts[part.url] = part
        }
        return part
    }

    private fun Response.matches(part: Part, offset: Long): Boolean =
        request.url == part.url && headers.values("ETag").singleOrNull() == part.tag &&
            headers.values("Content-Range").singleOrNull().equals("bytes $offset-${part.total - 1}/${part.total}", true) &&
            body.contentLength() == part.total - offset && resumableType() == part.type

    private fun Response.resumableType(): String? {
        if (!allowsImageStorage(header("Set-Cookie"), headers.values("Cache-Control")) ||
            header("Vary") == "*" || !header("Content-Encoding", "identity").equals("identity", true)
        ) return null
        val type = body.contentType() ?: return null
        return "${type.type}/${type.subtype}".takeIf { type.type == "image" || it == "application/octet-stream" }
    }

    private fun Request.cookieKey() = header("Cookie")?.encodeUtf8()?.sha256()

    @Synchronized
    private fun lookup(request: Request): Pair<Part, Long>? {
        if (parts.isEmpty()) return null
        val time = now()
        while (parts.isNotEmpty()) {
            val oldest = parts.values.first()
            if (time - oldest.updated < MAX_AGE_NANOS) break
            discard(oldest)
        }
        val part = parts[request.url] ?: return null
        if (time - part.updated >= MAX_AGE_NANOS || request.cookieKey() != part.cookie) {
            discard(part)
            return null
        }
        return if (part.data.size > 0) part to part.data.size else null
    }

    @Synchronized
    fun record(part: Part, offset: Long, sink: Buffer, count: Long) {
        if (parts[part.url] !== part) return
        if (offset + count >= part.total) {
            discard(part)
            return
        }
        if (part.data.size != offset) return
        // copyTo 仅共享数据段。小块读取也按整段计费，防止碎片占用超出预算。
        val cost = count.coerceAtLeast(8192L)
        if (part.cost + cost > maxBytes) return
        while (used + cost > maxBytes) discard(parts.values.first())
        sink.copyTo(part.data, sink.size - count, count)
        used += cost
        part.cost += cost
        part.updated = now()
    }

    @Synchronized
    private fun discard(part: Part) {
        if (parts[part.url] !== part) return
        parts.remove(part.url)
        used -= part.cost
        part.data.clear()
    }

    @Synchronized
    fun clear() {
        generation++
        parts.values.forEach { it.data.clear() }
        parts.clear()
        used = 0L
    }

    private companion object {
        const val MIN_IMAGE_BYTES = 64L * 1024
        const val MAX_ENTRIES = 24
        const val MAX_AGE_NANOS = 5L * 60 * 1_000_000_000
        val STRONG_TAG = Regex("\"[!#-~]*\"")
    }
}
