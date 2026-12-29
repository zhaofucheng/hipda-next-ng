package net.jejer.hipda.data.network

import android.content.Context
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import com.google.android.gms.net.CronetProviderInstaller
import com.google.android.gms.tasks.Tasks
import com.google.net.cronet.okhttptransport.CronetInterceptor
import com.google.net.cronet.okhttptransport.RedirectStrategy
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import okhttp3.Interceptor
import okhttp3.Response
import org.chromium.net.CronetEngine
import org.chromium.net.CronetProvider
import org.chromium.net.NetworkException

/** Returns true when a transport failure reflects DNS/offline/timeout/TLS and should not trip breaker or retry. */
internal fun isNonRetryableTransportError(e: IOException): Boolean {
    if (e is SocketTimeoutException || e is UnknownHostException) return true
    if (e is NetworkException) {
        return when (e.errorCode) {
            NetworkException.ERROR_HOSTNAME_NOT_RESOLVED,
            NetworkException.ERROR_INTERNET_DISCONNECTED,
            NetworkException.ERROR_NETWORK_CHANGED,
            NetworkException.ERROR_TIMED_OUT,
            NetworkException.ERROR_CONNECTION_TIMED_OUT,
            NetworkException.ERROR_ADDRESS_UNREACHABLE,
            NetworkException.ERROR_CONNECTION_REFUSED,
            -> true
            else -> e.message?.contains("ERR_CERT", ignoreCase = true) == true ||
                e.message?.contains("ERR_SSL", ignoreCase = true) == true
        }
    }
    return false
}

/**
 * Terminal application interceptor that lazily initializes a Chrome-compatible Cronet transport
 * (Android 14+ system HttpEngine, then Google Play Services Cronet) on an OkHttp worker thread.
 *
 * Caches both available and unavailable outcomes so initialization runs at most once. Falls back
 * to OkHttp's own transport via `chain.proceed` when unavailable or invoked on the main thread
 * before initialization.
 */
class TransportInterceptor internal constructor(
    private val delegateFactory: () -> Interceptor?,
    private val isMainThread: () -> Boolean = ::isAndroidMainThread,
    private val isDirectConnectEnabled: () -> Boolean = { false },
    internal val smartDohDns: SmartDohDns = SmartDohDns(isDirectConnectEnabled = { false }),
    private val nowMs: () -> Long = SystemClock::elapsedRealtime,
    private val isForumHost: (String) -> Boolean = { true },
) : Interceptor {

    private val initLock = Any()
    private val healthLock = Any()

    @Volatile
    private var initialized: Boolean = false

    @Volatile
    private var delegate: Interceptor? = null

    private var consecutiveCronetFailures: Int = 0
    private var lastCronetFailureMs: Long = Long.MIN_VALUE
    private var cronetBypassUntilMs: Long = Long.MIN_VALUE

    fun resetTransportHealth() {
        synchronized(healthLock) {
            consecutiveCronetFailures = 0
            lastCronetFailureMs = Long.MIN_VALUE
            cronetBypassUntilMs = Long.MIN_VALUE
        }
    }

    internal fun isCronetBypassed(): Boolean = synchronized(healthLock) {
        cronetBypassUntilMs > nowMs()
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        if (chain.call().isCanceled()) throw IOException("Canceled")
        val request = chain.request()
        // 智能和仅 IPv4 通过 OkHttp 应用 DNS 策略。跟随系统时优先沿用设备可用的 Cronet，失败熔断时自动回退 OkHttp。
        // Keep single-use writes on OkHttp so the body guard runs at the actual socket write.
        if (isDirectConnectEnabled() || request.body?.isOneShot() == true || isCronetBypassed()) {
            return chain.proceed(request)
        }
        val transport = resolveDelegate() ?: return chain.proceed(request)
        val affectsBreaker = isForumHost(request.url.host)
        return try {
            val response = transport.intercept(chain)
            if (affectsBreaker) {
                synchronized(healthLock) { consecutiveCronetFailures = 0 }
            }
            response
        } catch (e: IOException) {
            if (chain.call().isCanceled() || isNonRetryableTransportError(e) || !affectsBreaker) throw e
            val tripped = recordCronetFailure()
            if (tripped && request.method == "GET" && request.body == null && !chain.call().isCanceled()) {
                chain.proceed(request)
            } else {
                throw e
            }
        }
    }

    private fun recordCronetFailure(): Boolean = synchronized(healthLock) {
        val now = nowMs()
        val withinWindow = lastCronetFailureMs != Long.MIN_VALUE && (now - lastCronetFailureMs) <= CRONET_FAILURE_WINDOW_MS
        consecutiveCronetFailures = if (withinWindow) consecutiveCronetFailures + 1 else 1
        lastCronetFailureMs = now
        if (consecutiveCronetFailures >= CRONET_FAILURE_THRESHOLD) {
            consecutiveCronetFailures = 0
            cronetBypassUntilMs = now + CRONET_CIRCUIT_OPEN_MS
            true
        } else {
            false
        }
    }

    private fun resolveDelegate(): Interceptor? {
        if (initialized) return delegate
        if (isMainThread()) return null
        return synchronized(initLock) {
            if (initialized) return delegate
            val created = safeCall(delegateFactory)
            delegate = created
            initialized = true
            created
        }
    }

    companion object {
        const val PLAY_SERVICES_INSTALL_TIMEOUT_MS: Long = 2_000L
        internal const val CRONET_FAILURE_WINDOW_MS: Long = 60_000L
        internal const val CRONET_FAILURE_THRESHOLD: Int = 2
        internal const val CRONET_CIRCUIT_OPEN_MS: Long = 5 * 60_000L

        fun create(context: Context): TransportInterceptor {
            val appContext = context.applicationContext ?: context
            val dohDns = SmartDohDns.create(appContext)
            return TransportInterceptor(
                delegateFactory = { createCronetEngine(appContext)?.let(::buildCronetInterceptor) },
                isDirectConnectEnabled = { DirectConnectConfig.enabled },
                smartDohDns = dohDns,
                isForumHost = { host ->
                    val route = ForumDoh.route
                    if (route != null) route.isForumHost(host)
                    else host.equals("www.4d4y.com", ignoreCase = true) ||
                        host.endsWith(".4d4y.com", ignoreCase = true) ||
                        host.endsWith(".hi-pda.com", ignoreCase = true)
                },
            )
        }
    }
}

internal fun buildCronetInterceptor(engine: CronetEngine): CronetInterceptor =
    CronetInterceptor.newBuilder(engine)
        .setRedirectStrategy(RedirectStrategy.withoutRedirects())
        .build()

internal fun createCronetEngine(
    context: Context,
    sdkInt: Int = Build.VERSION.SDK_INT,
    installPlayServicesProvider: (Context) -> Boolean = ::installPlayServicesCronet,
    providersLoader: (Context) -> List<CronetProvider> = CronetProvider::getAllProviders,
): CronetEngine? {
    val providers = safeCall { providersLoader(context) }.orEmpty()
    if (providers.isEmpty()) return null

    // Check non-Play-Services providers first (HttpEngine on API 34+) to avoid triggering
    // PlayServicesCronetProvider.isEnabled() before bounded installProvider().
    val directEnabled = providers.filter {
        it.name != PROVIDER_NAME_PLAY_SERVICES && safeCall { it.isEnabled } == true
    }
    selectProvider(directEnabled.map { ProviderInfo(it.name, isEnabled = true) }, sdkInt)
        ?.let { selected -> directEnabled.firstOrNull { it.name == selected.name } }
        ?.let(::buildEngine)
        ?.let { return it }

    val playProviders = providers.filter { it.name == PROVIDER_NAME_PLAY_SERVICES }
    if (playProviders.isEmpty() || !installPlayServicesProvider(context)) return null
    val enabledPlay = playProviders.firstOrNull { safeCall { it.isEnabled } == true } ?: return null
    return buildEngine(enabledPlay)
}

internal fun installPlayServicesCronet(context: Context): Boolean = try {
    Tasks.await(
        CronetProviderInstaller.installProvider(context),
        TransportInterceptor.PLAY_SERVICES_INSTALL_TIMEOUT_MS,
        TimeUnit.MILLISECONDS,
    )
    true
} catch (_: InterruptedException) {
    Thread.currentThread().interrupt()
    false
} catch (_: Exception) {
    false
} catch (_: LinkageError) {
    false
}

private fun buildEngine(provider: CronetProvider): CronetEngine? = safeCall {
    provider.createBuilder()
        .enableHttp2(true)
        .enableQuic(true)
        .enableBrotli(true)
        .build()
}

internal fun isAndroidMainThread(): Boolean = try {
    Looper.getMainLooper()?.let { Looper.myLooper() === it } == true
} catch (_: Throwable) {
    false
}

private inline fun <T> safeCall(block: () -> T): T? = try {
    block()
} catch (_: Exception) {
    null
} catch (_: LinkageError) {
    null
}
