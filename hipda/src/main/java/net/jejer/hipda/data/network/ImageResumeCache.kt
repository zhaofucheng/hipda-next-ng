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

    private class Generation

    private val parts = LinkedHashMap<HttpUrl, Part>(16, 0.75f, true)
    private var used = 0L
    @Volatile private var generation = Generation()

    fun open(chain: Interceptor.Chain): Download {
        val request = chain.request()
        // 此时 Coil 已检查过本地缓存。带 Cookie 或查询串时，站点拦截器会改写当前跳的 Cache-Control。
        val policy = chain.call().request().cacheControl
        if (policy.onlyIfCached) throw IOException("Image cache miss")
        val eligible = !policy.noStore && !policy.noCache &&
            request.header("Authorization") == null && request.header("If-Range") == null &&
            request.header("If-None-Match") == null && request.header("If-Modified-Since") == null
        // 手动重定向逐跳重入拦截器，同一个 Call 必须沿用清理前的代次。
        val startedIn = chain.call().tag(Generation::class) { generation }
        val saved = if (eligible) lookup(request, startedIn) else null
        val response = if (saved == null) {
            chain.proceed(request)
        } else {
            val (part, offset) = saved
            val ranged = request.newBuilder()
                .header("Range", "bytes=$offset-")
                .header("If-Range", part.tag)
                .header("Accept-Encoding", "identity")
                .build()
            val result = chain.proceed(ranged).normalizeFullRange()
            if (result.matches(part, offset)) {
                val prefix = synchronized(this) {
                    if (parts[part.url] === part && part.data.size == offset) part.data.clone() else null
                }
                if (prefix != null) return Download(result, part, prefix)
            }
            // 正常 200 直接使用。范围错误只回退一次，鉴权、限流等错误留给原请求处理。
            discard(part)
            if (result.isPartial() || result.code == 416) {
                result.close()
                if (chain.call().isCanceled()) throw IOException("Canceled")
                chain.proceed(request)
            } else result
        }
        val complete = response.normalizeFullRange()
        if (complete.isPartial()) {
            response.close()
            throw ProtocolException("Unexpected partial image response")
        }
        val part = if (eligible && complete.code == 200) start(request, complete, startedIn) else null
        return Download(complete, part)
    }

    // 有些图床对普通 GET 也会标注整图范围。仅移除与完整、未编码的实体长度严格一致的标头。
    private fun Response.normalizeFullRange(): Response {
        if (code != 200 || header("Content-Range") == null) return this
        val size = body.contentLength()
        if (size <= 0 || !hasIdentityEncoding() || headers.values("Content-Length").singleOrNull()?.toLongOrNull() != size ||
            !headers.values("Content-Range").singleOrNull().equals("bytes 0-${size - 1}/$size", ignoreCase = true)
        ) return this
        return newBuilder().removeHeader("Content-Range").build()
    }

    private fun Response.isPartial() = code == 206 || (code == 200 && header("Content-Range") != null)

    private fun start(request: Request, response: Response, startedIn: Generation): Part? {
        val size = response.body.contentLength()
        if (size < MIN_IMAGE_BYTES || response.request.url != request.url ||
            response.header("Accept-Ranges").equals("none", true)
        ) return null
        val tag = response.strongETag() ?: return null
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
        request.url == part.url && matchesHttpRange(offset, part.total, part.tag) && resumableType() == part.type

    private fun Response.resumableType(): String? {
        if (!allowsImageStorage(header("Set-Cookie"), headers.values("Cache-Control"), headers.values("Vary")) ||
            !hasIdentityEncoding()
        ) return null
        val type = body.contentType() ?: return null
        return "${type.type}/${type.subtype}".takeIf { type.type == "image" || it == "application/octet-stream" }
    }

    private fun Request.cookieKey() = header("Cookie")?.encodeUtf8()?.sha256()

    @Synchronized
    private fun lookup(request: Request, startedIn: Generation): Pair<Part, Long>? {
        if (startedIn != generation || parts.isEmpty()) return null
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
        generation = Generation()
        parts.values.forEach { it.data.clear() }
        parts.clear()
        used = 0L
    }

    private companion object {
        const val MIN_IMAGE_BYTES = 64L * 1024
        const val MAX_ENTRIES = 24
        const val MAX_AGE_NANOS = 5L * 60 * 1_000_000_000
    }
}
