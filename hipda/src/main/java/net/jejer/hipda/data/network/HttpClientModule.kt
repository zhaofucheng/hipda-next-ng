package net.jejer.hipda.data.network

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.util.Locale
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import net.jejer.hipda.data.network.cookie.SiteCookieStore
import net.jejer.hipda.data.settings.SettingsRepository
import okhttp3.ConnectionPool
import okhttp3.CookieJar
import okhttp3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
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

    private const val CONNECT_TIMEOUT_SECONDS = 15L
    private const val READ_TIMEOUT_SECONDS = 30L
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
    ): OkHttpClient {
        val activeBaseDomain = AtomicReference<String?>(null)
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            settingsRepository.settings
                .map { extractCookieBaseDomain(it.forumServer) }
                .distinctUntilChanged()
                .collect { activeBaseDomain.set(it) }
        }
        return buildOkHttpClient(
            siteCookieStore = siteCookieStore,
            userAgentProvider = userAgentProvider,
            transportInterceptor = transportInterceptor,
            shouldPersistCookiesForUrl = { url ->
                val base = activeBaseDomain.get() ?: return@buildOkHttpClient true
                matchesBaseDomain(url.host, base)
            },
        )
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
            .addInterceptor(IdempotentGetRetryInterceptor())
            .addInterceptor(transportInterceptor)
            .build()

    private fun extractCookieBaseDomain(rawServer: String): String? {
        val candidate = rawServer.trim().takeIf { it.isNotEmpty() } ?: return null
        val withScheme = if ("://" in candidate) candidate else "https://$candidate"
        val url = runCatching { withScheme.toHttpUrl() }.getOrNull() ?: return null
        return url.topPrivateDomain()?.lowercase(Locale.ROOT) ?: url.host.lowercase(Locale.ROOT)
    }

    private fun matchesBaseDomain(host: String, baseDomain: String): Boolean {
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
