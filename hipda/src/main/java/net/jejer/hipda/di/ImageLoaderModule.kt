package net.jejer.hipda.di

import android.content.Context
import android.os.Build
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton
import net.jejer.hipda.data.network.AppCookieInterceptor
import net.jejer.hipda.data.network.cookie.SiteCookieStore
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.StartupSettingsSnapshotStore
import okhttp3.Dispatcher
import okhttp3.OkHttpClient

/** 极薄 Coil 3 DI：绑既有 `@Singleton OkHttpClient`、GIF 解码与静态默认 500MB 缓存（零 `runBlocking`）。 */
@Module
@InstallIn(SingletonComponent::class)
object ImageLoaderModule {
    const val IMAGE_CACHE_DIR_NAME: String = "image_cache"
    const val DEFAULT_DISK_CACHE_MAX_BYTES: Long = AppSettings.DEFAULT_IMAGE_CACHE_LIMIT_MB.toLong() * 1024L * 1024L

    private const val IMAGE_MAX_CONCURRENT_REQUESTS = 64
    private const val IMAGE_MAX_REQUESTS_PER_HOST = 8

    @Provides
    @Singleton
    fun provideImageLoader(
        @ApplicationContext context: Context,
        okHttpClient: OkHttpClient,
        siteCookieStore: SiteCookieStore,
    ): ImageLoader {
        // 与论坛 HTML 主客户端共享连接池、DNS（含 IPv4 智能直连）与只读 Cookie，但隔离独立调度队列，
        // 避免头像与帖内大图占满同主机并发槽位而阻塞用户点开帖子的 HTML 请求，同时防止第三方图床 Cookie 污染 Store。
        val imageClient = okHttpClient.newBuilder()
            .apply {
                val readOnlyCookieInterceptor = AppCookieInterceptor(siteCookieStore, persistResponseCookies = false)
                val updated = interceptors().map { interceptor ->
                    if (interceptor is AppCookieInterceptor) readOnlyCookieInterceptor else interceptor
                }
                interceptors().clear()
                interceptors().addAll(updated)
            }
            .dispatcher(
                Dispatcher().apply {
                    maxRequests = IMAGE_MAX_CONCURRENT_REQUESTS
                    maxRequestsPerHost = IMAGE_MAX_REQUESTS_PER_HOST
                },
            )
            .build()
        val configuredCacheLimitMb = StartupSettingsSnapshotStore.peekActiveOrNull()
            ?.read()
            ?.imageCacheLimitMb
            ?.takeIf { it > 0 }
            ?: AppSettings.DEFAULT_IMAGE_CACHE_LIMIT_MB
        val maxDiskCacheBytes = configuredCacheLimitMb.toLong() * 1024L * 1024L
        return ImageLoader.Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { imageClient }))
                add(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) AnimatedImageDecoder.Factory() else GifDecoder.Factory())
            }
            .diskCache {
                DiskCache.Builder().directory(File(context.cacheDir, IMAGE_CACHE_DIR_NAME)).maxSizeBytes(maxDiskCacheBytes).build()
            }
            .build()
    }
}
