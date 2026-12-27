package net.jejer.hipda.data.network

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import java.util.Locale
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import net.jejer.hipda.data.network.cookie.SiteCookieStore
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.SettingsRepository
import net.jejer.hipda.di.ApplicationScope
import okhttp3.Cache
import okhttp3.Protocol
import okhttp3.brotli.BrotliInterceptor
import okhttp3.ConnectionPool
import okhttp3.CookieJar
import okhttp3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttp
import okhttp3.OkHttpClient

/** Qualifier for the recovery [OkHttpClient] with an independent [Dispatcher] thread pool. */
@Qualifier
@Retention(AnnotationRetention.RUNTIME)
annotation class RecoveryHttpClient

/** Qualifier for the cookie-free [OkHttpClient] used strictly for online font catalog and downloads. */
@Qualifier
@Retention(AnnotationRetention.RUNTIME)
annotation class OnlineFontHttpClient

@Module
@InstallIn(SingletonComponent::class)
object HttpClientModule {

    // 仅约束论坛客户端的 OkHttp 缓存。Coil 使用自己的磁盘缓存和原始响应头。
    internal val publicMediaCachePolicy = Interceptor { chain ->
        val response = chain.proceed(chain.request())
        val type = response.body.contentType()?.type
        if (response.header("Set-Cookie") == null && !response.cacheControl.isPrivate &&
            response.cacheControl.isPublic && (type == "image" || type == "font")
        ) response else response.newBuilder().header("Cache-Control", "no-store").build()
    }

    private const val CONNECT_TIMEOUT_SECONDS = 8L
    private const val READ_TIMEOUT_SECONDS = 20L
    private const val WRITE_TIMEOUT_SECONDS = 30L
    private const val MAX_CONCURRENT_REQUESTS = 64
    private const val MAX_REQUESTS_PER_HOST = 12
    private const val CONNECTION_POOL_MAX_IDLE = 12
    private const val CONNECTION_POOL_KEEP_ALIVE_MINUTES = 5L

    @Provides
    @Singleton
    fun provideTransportInterceptor(
        @ApplicationContext context: Context,
    ): TransportInterceptor = TransportInterceptor.create(context)

    @Provides
    @Singleton
    fun provideOkHttpClient(
        siteCookieStore: SiteCookieStore,
        userAgentProvider: UserAgentProvider,
        transportInterceptor: TransportInterceptor,
        settingsRepository: SettingsRepository,
        @ApplicationScope scope: CoroutineScope,
        @ApplicationContext context: Context,
    ): OkHttpClient {
        // Hilt can request the client before AndroidX Startup has installed OkHttp's asset context.
        OkHttp.initialize(context)
        // WarmSettingsRepository exposes the startup snapshot without another disk read.
        val initial = (settingsRepository.settings as? StateFlow<AppSettings>)?.value
        val activeBaseDomain = AtomicReference(initial?.let { extractCookieBaseDomain(it.forumServer) })
        scope.launch {
            settingsRepository.settings
                .map { extractCookieBaseDomain(it.forumServer) }
                .distinctUntilChanged()
                .collect { activeBaseDomain.set(it) }
        }
        return buildOkHttpClient(
            siteCookieStore = siteCookieStore,
            userAgentProvider = userAgentProvider,
            transportInterceptor = transportInterceptor,
            shouldPersistCookiesForUrl = { url -> matchesBaseDomain(url.host, activeBaseDomain.get()) },
            cache = Cache(File(context.cacheDir, "forum_http_cache"), 40L * 1024 * 1024),
        ).also { client ->
            fun resetRoutes() {
                transportInterceptor.smartDohDns.clearCache()
                client.connectionPool.evictAll()
            }
            observeNetworkChanges(context) { resetRoutes() }
            // 模式切换后复用旧的空闲 HTTP/2 连接会跳过新 DNS 策略。已在传输的请求继续完成。
            scope.launch {
                var previous = initial?.directConnectMode
                settingsRepository.settings.map { it.directConnectMode }.distinctUntilChanged().collect { mode ->
                    if (previous != null && previous != mode) resetRoutes()
                    previous = mode
                }
            }
        }
    }

    internal fun provideOkHttpClient(
        siteCookieStore: SiteCookieStore,
        userAgentProvider: UserAgentProvider,
        transportInterceptor: TransportInterceptor,
    ): OkHttpClient = buildOkHttpClient(
        siteCookieStore = siteCookieStore,
        userAgentProvider = userAgentProvider,
        transportInterceptor = transportInterceptor,
        shouldPersistCookiesForUrl = { true },
    )

    private fun buildOkHttpClient(
        siteCookieStore: SiteCookieStore,
        userAgentProvider: UserAgentProvider,
        transportInterceptor: TransportInterceptor,
        shouldPersistCookiesForUrl: (HttpUrl) -> Boolean,
        cache: Cache? = null,
    ): OkHttpClient =
        OkHttpClient.Builder()
            .dispatcher(
                Dispatcher().apply {
                    maxRequests = MAX_CONCURRENT_REQUESTS
                    maxRequestsPerHost = MAX_REQUESTS_PER_HOST
                },
            )
            .connectionPool(
                ConnectionPool(
                    CONNECTION_POOL_MAX_IDLE,
                    CONNECTION_POOL_KEEP_ALIVE_MINUTES,
                    TimeUnit.MINUTES,
                ),
            )
            .dns(transportInterceptor.smartDohDns)
            .eventListener(transportInterceptor.smartDohDns.connectionListener())
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
            .fastFallback(true)
            .cache(cache)
            .apply {
                if (cache != null) addNetworkInterceptor(publicMediaCachePolicy)
            }
            .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .addInterceptor(ManualRedirectInterceptor())
            .addInterceptor(BrowserHeaderInterceptor(userAgentProvider))
            .addInterceptor(
                AppCookieInterceptor(
                    siteCookieStore = siteCookieStore,
                    persistResponseCookies = true,
                    shouldPersistCookiesForUrl = shouldPersistCookiesForUrl,
                ),
            )
            .addInterceptor(transportInterceptor)
            .addInterceptor(BrotliInterceptor)
            .build()

    private fun extractCookieBaseDomain(rawServer: String): String? {
        val candidate = rawServer.trim().takeIf { it.isNotEmpty() } ?: return null
        val withScheme = if ("://" in candidate) candidate else "https://$candidate"
        val url = runCatching { withScheme.toHttpUrl() }.getOrNull() ?: return null
        return url.topPrivateDomain()?.lowercase(Locale.ROOT) ?: url.host.lowercase(Locale.ROOT)
    }

    internal fun matchesBaseDomain(host: String, baseDomain: String?): Boolean {
        if (baseDomain.isNullOrBlank()) return false
        val canonical = host.lowercase(Locale.ROOT)
        return canonical == baseDomain || canonical.endsWith(".$baseDomain")
    }

    @Provides
    @Singleton
    @RecoveryHttpClient
    fun provideRecoveryOkHttpClient(primaryClient: OkHttpClient): OkHttpClient {
        val threadId = AtomicInteger(1)
        val executor = ThreadPoolExecutor(0, Int.MAX_VALUE, 60L, TimeUnit.SECONDS, SynchronousQueue()) { runnable ->
            Thread(runnable, "OkHttp Recovery Dispatcher-${threadId.getAndIncrement()}").apply { isDaemon = true }
        }
        return primaryClient.newBuilder().dispatcher(Dispatcher(executor)).build()
    }

    @Provides
    @Singleton
    @OnlineFontHttpClient
    fun provideOnlineFontOkHttpClient(
        transportInterceptor: TransportInterceptor,
    ): OkHttpClient = OkHttpClient.Builder()
        .dns(transportInterceptor.smartDohDns)
        .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(60L, TimeUnit.SECONDS)
        .writeTimeout(WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .cookieJar(CookieJar.NO_COOKIES)
        .addInterceptor { chain ->
            chain.proceed(
                chain.request().newBuilder()
                    .header("User-Agent", "HiPDA-NG-Next/FontFetcher")
                    .removeHeader("Cookie")
                    .build(),
            )
        }
        .build()
}
