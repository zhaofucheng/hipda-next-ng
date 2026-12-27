package net.jejer.hipda.data.network

import coil3.intercept.Interceptor as CoilInterceptor
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import okhttp3.Call
import okhttp3.Interceptor
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer

internal data class ImageBytes(val read: Long, val total: Long?) {
    val fraction: Float? get() = total?.takeIf { it > 0 }?.let { (read.toDouble() / it).coerceIn(0.0, 1.0).toFloat() }
}

/** 只在观察或传输期间保留 URL。复用请求的组件可中途加入，不会额外读取或复制响应。 */
internal object ImageTransfers : Interceptor {
    private class Entry {
        val state = MutableStateFlow<ImageBytes?>(null)
        var users = 0
        var owners = 0
        val calls = mutableSetOf<Call>()
    }
    private val entries = mutableMapOf<String, Entry>()

    private fun acquire(url: String) = synchronized(entries) { entries.getOrPut(url) { Entry() }.also { it.users++ } }
    private fun release(url: String, entry: Entry) = synchronized(entries) {
        if (--entry.users == 0) entries.remove(url)
    }

    // 读取响应体是阻塞操作。用无子任务的 Job 在取消时立即通知 OkHttp，不能等读取结束后才取消。
    val trackOwners = CoilInterceptor { chain ->
        val url = chain.request.data as? String
        if (url == null || !(url.startsWith("https://") || url.startsWith("http://"))) return@CoilInterceptor chain.proceed()
        val entry = acquire(url)
        synchronized(entries) { entry.owners++ }
        val owner = Job(currentCoroutineContext()[Job])
        owner.invokeOnCompletion { cause ->
            val abandoned = synchronized(entries) {
                entry.owners--
                if (entry.owners == 0 && cause != null) entry.calls.toList() else emptyList()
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
        val entry = acquire(url)
        try {
            emitAll(entry.state)
        } finally {
            release(url, entry)
        }
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val response = chain.proceed(request)
        if (response.code != 200 || request.method != "GET") return response
        val url = request.url.toString()
        val body = response.body
        val total = body.contentLength().takeIf { it > 0 }
        val entry = acquire(url)
        val call = chain.call()
        synchronized(entries) { entry.calls.add(call) }
        entry.state.value = ImageBytes(0, total)
        val source = object : ForwardingSource(body.source()) {
            private var bytes = 0L
            private var lastUpdate = System.nanoTime()
            private var finished = false

            override fun read(sink: Buffer, byteCount: Long): Long {
                val count = super.read(sink, byteCount)
                if (count > 0) bytes += count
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
        return response.newBuilder().body(object : ResponseBody() {
            override fun contentType() = body.contentType()
            override fun contentLength() = body.contentLength()
            override fun source() = source
        }).build()
    }
}
