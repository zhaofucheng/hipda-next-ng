package net.jejer.hipda.data.network

import java.io.IOException
import java.io.InterruptedIOException
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.resume
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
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

internal const val DOH_ROUNDS = 2

internal data class DohMeasurement(val millis: List<Long> = emptyList(), val error: DohError? = null) {
    val interrupted: Boolean get() = error == DohError.CHANGED || error == DohError.CANCELLED
    val passed: Boolean get() = !interrupted && millis.isNotEmpty()
    val averageMs: Double? get() = if (passed) millis.average() else null
}

// Null represents the normal connection policy. Sample it only once per batch, like each provider.
private const val MAX_CONCURRENT_ROUTES = 4

internal suspend fun compareDohRoutes(
    routes: List<DohServer?>,
    active: () -> Boolean,
    measure: suspend (DohServer?) -> DohMeasurement,
    onResult: (DohServer?, DohMeasurement) -> Unit,
) = coroutineScope {
    val slots = Semaphore(MAX_CONCURRENT_ROUTES)
    for (route in routes.distinct()) launch {
        slots.withPermit {
            val times = mutableListOf<Long>()
            var error: DohError? = null
            repeat(DOH_ROUNDS) {
                ensureActive()
                if (!active()) return@withPermit
                val attempt = try {
                    measure(route)
                } catch (_: CancellationException) {
                    ensureActive()
                    DohMeasurement(error = DohError.CANCELLED)
                } catch (_: Exception) {
                    DohMeasurement(error = DohError.CONNECTION)
                }
                times += attempt.millis
                error = attempt.error ?: error
                if (attempt.interrupted) {
                    ensureActive()
                    if (active()) onResult(route, DohMeasurement(error = error))
                    return@withPermit
                }
            }
            ensureActive()
            if (active()) onResult(route, DohMeasurement(times, error))
        }
    }
}

internal suspend fun measureConnection(
    config: ForumNetworkConfig,
    endpoint: DohServer?,
    host: String,
): DohMeasurement = withContext(Dispatchers.IO) {
    val forum = config.server.toHttpUrl()
    val target = HttpUrl.Builder().scheme("https").host(host)
        .port(if (host == forum.host) forum.port else 443).build()
    val ipv4 = config.mode == DirectConnectMode.IPV4_ONLY
    // Cold app caches for each attempt. Android's own DNS and TLS caches remain in effect.
    val resolver = endpoint?.let { DohResolver(it, ipv4) }
    val dns = if (resolver == null) {
        SmartDohDns(isDirectConnectEnabled = { true }, ipv4Only = { ipv4 })
    } else Dns { resolver.lookup(it) }
    try {
        measureHandshake(target, dns)
    } finally {
        resolver?.close()
    }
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
