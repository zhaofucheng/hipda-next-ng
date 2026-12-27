package net.jejer.hipda.data.network

import java.io.IOException
import java.io.InterruptedIOException
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.resume
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import net.jejer.hipda.data.settings.DirectConnectMode
import net.jejer.hipda.data.settings.DohServer
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

internal enum class DohError { DNS, TLS, TIMEOUT, CONNECTION, CHANGED, CANCELLED }

internal const val DOH_ROUNDS = 3

internal data class DohMeasurement(val millis: List<Long> = emptyList(), val error: DohError? = null) {
    val passed: Boolean get() = millis.size == DOH_ROUNDS && error == null
}

internal data class DohComparison(val baseline: DohMeasurement, val candidate: DohMeasurement) {
    companion object {
        fun changed(): DohComparison {
            val failed = DohMeasurement(error = DohError.CHANGED)
            return DohComparison(failed, failed)
        }
    }
}

internal suspend fun compareConnections(
    config: ForumNetworkConfig,
    candidate: DohServer,
    host: String,
    active: () -> Boolean,
): DohComparison = withContext(Dispatchers.IO) {
    val forum = config.server.toHttpUrl()
    val target = HttpUrl.Builder().scheme("https").host(host)
        .port(if (host == forum.host) forum.port else 443).build()
    val ipv4 = config.mode == DirectConnectMode.IPV4_ONLY
    val baseline = config.selected?.takeUnless { it == candidate.copy(name = "") }
    val results = arrayOf(DohMeasurement(), DohMeasurement())
    repeat(DOH_ROUNDS) { round ->
        for (index in listOf(round % 2, 1 - round % 2)) {
            if (!active()) return@withContext DohComparison.changed()
            val endpoint = if (index == 0) baseline else candidate
            // Cold app caches for each attempt. Android's own DNS and TLS caches remain in effect.
            val resolver = endpoint?.let { DohResolver(it, ipv4) }
            val dns = if (resolver == null) {
                SmartDohDns(isDirectConnectEnabled = { true }, ipv4Only = { ipv4 })
            } else Dns { resolver.lookup(it) }
            val attempt = try {
                measureHandshake(target, dns)
            } finally {
                resolver?.close()
            }
            val previous = results[index]
            results[index] = DohMeasurement(previous.millis + attempt.millis, attempt.error ?: previous.error)
        }
    }
    if (active()) DohComparison(results[0], results[1]) else DohComparison.changed()
}

// A network interceptor runs after certificate and hostname checks, before CallServerInterceptor.
// Abort the exchange here so even a HEAD request never reaches the forum.
private class HandshakeComplete : IOException()

internal suspend fun measureHandshake(
    target: HttpUrl,
    dns: Dns,
    builder: OkHttpClient.Builder = OkHttpClient.Builder(),
): DohMeasurement {
    require(target.isHttps)
    val client = builder.dns(dns).proxy(Proxy.NO_PROXY)
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .fastFallback(true)
        .connectTimeout(4, TimeUnit.SECONDS)
        .addNetworkInterceptor { chain ->
            if (chain.request().url != target || chain.connection()?.handshake() == null) throw SSLException("No TLS")
            throw HandshakeComplete()
        }.build()
    val call = client.newCall(Request.Builder().url(target).build())
    val start = TimeSource.Monotonic.markNow()
    return try {
        withTimeoutOrNull(5_000) {
            suspendCancellableCoroutine { continuation ->
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        val error = when {
                            call.isCanceled() -> DohError.CANCELLED
                            e is HandshakeComplete -> null
                            e is SSLException -> DohError.TLS
                            e is InterruptedIOException -> DohError.TIMEOUT
                            e is UnknownHostException -> DohError.DNS
                            else -> DohError.CONNECTION
                        }
                        val times = if (error == null) listOf(start.elapsedNow().inWholeMilliseconds) else emptyList()
                        continuation.resume(DohMeasurement(times, error))
                    }

                    override fun onResponse(call: Call, response: Response) {
                        response.close()
                        continuation.resume(DohMeasurement(error = DohError.CONNECTION))
                    }
                })
            }
        } ?: DohMeasurement(error = DohError.TIMEOUT)
    } finally {
        client.connectionPool.evictAll()
    }
}
