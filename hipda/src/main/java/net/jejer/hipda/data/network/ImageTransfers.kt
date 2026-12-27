package net.jejer.hipda.data.network

import coil3.intercept.Interceptor as CoilInterceptor
import java.net.ProtocolException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer

internal data class ImageBytes(val read: Long, val total: Long?) {
    val fraction: Float? get() = total?.takeIf { it > 0 }?.let { (read.toDouble() / it).coerceIn(0.0, 1.0).toFloat() }
}

/** 正文、预取和查看器共用一条传输及进度。观察者可以中途加入。 */
internal object ImageTransfers : Interceptor {
    private val partials = ImageResumeCache()

    fun clearPartialImages() = partials.clear()

    private class Entry {
        val state = MutableStateFlow<ImageBytes?>(null)
        var users = 0
        var owners = 0
        val calls = mutableSetOf<Call>()
    }
    private val entries = mutableMapOf<HttpUrl, Entry>()

    private fun acquire(url: HttpUrl, owner: Boolean = false) = synchronized(entries) {
        entries.getOrPut(url) { Entry() }.also {
            it.users++
            if (owner) it.owners++
        }
    }

    private fun release(url: HttpUrl, entry: Entry) = synchronized(entries) {
        if (--entry.users == 0) entries.remove(url)
    }

    // 读取响应体是阻塞操作。用无子任务的 Job 在取消时立即通知 OkHttp，不能等读取结束后才取消。
    val trackOwners = CoilInterceptor { chain ->
        // 仅查缓存的请求也可能在 Coil 的去重队列中等待，不能因此延长下载。
        if (!chain.request.networkCachePolicy.readEnabled) return@CoilInterceptor chain.proceed()
        val url = (chain.request.data as? String)?.toHttpUrlOrNull() ?: return@CoilInterceptor chain.proceed()
        val entry = acquire(url, owner = true)
        val owner = Job(currentCoroutineContext()[Job])
        owner.invokeOnCompletion {
            val abandoned = synchronized(entries) {
                if (--entry.owners == 0) entry.calls.toList() else emptyList()
            }
            release(url, entry)
            abandoned.forEach(Call::cancel)
        }
        try {
            chain.proceed()
        } finally {
            owner.complete()
        }
    }

    fun observe(url: String): Flow<ImageBytes?> = flow {
        val key = url.toHttpUrlOrNull() ?: return@flow emit(null)
        val entry = acquire(key)
        try {
            emitAll(entry.state)
        } finally {
            release(key, entry)
        }
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.method != "GET" || request.header("Range") != null) return chain.proceed(request)
        val (response, part, prefix) = partials.open(chain)
        if (response.code != 200 && prefix == null) return response
        val call = chain.call()
        val url = call.request().url
        val body = response.body
        val total = part?.total ?: body.contentLength().takeIf { it > 0 }
        val entry = acquire(url)
        synchronized(entries) { entry.calls.add(call) }
        val offset = prefix?.size ?: 0L
        entry.state.value = ImageBytes(offset, total)
        val source = object : ForwardingSource(body.source()) {
            private var bytes = offset
            private var lastUpdate = System.nanoTime()
            private var finished = false

            override fun read(sink: Buffer, byteCount: Long): Long {
                val count = super.read(sink, byteCount)
                if (count > 0) {
                    if (part != null) partials.record(part, bytes, sink, count)
                    bytes += count
                }
                if (total != null && (bytes > total || (count < 0 && bytes != total))) {
                    throw ProtocolException("Incomplete image response")
                }
                val now = System.nanoTime()
                if (count < 0 || bytes == total || now - lastUpdate >= 80_000_000L) {
                    lastUpdate = now
                    entry.state.value = ImageBytes(bytes, total)
                }
                return count
            }

            override fun close() {
                if (finished) return
                finished = true
                try {
                    super.close()
                } finally {
                    synchronized(entries) { entry.calls.remove(call) }
                    release(url, entry)
                }
            }
        }.buffer()
        val result = response.newBuilder()
        if (prefix != null) {
            // 先回放本地前缀，进度只统计新读到的网络数据。Coil 接收一份完整的 200 响应。
            source.buffer.writeAll(prefix)
            result.code(200).message("OK").request(request)
                .removeHeader("Content-Range").header("Content-Length", total.toString())
        }
        return result.body(source.asResponseBody(body.contentType(), total ?: body.contentLength())).build()
    }
}
