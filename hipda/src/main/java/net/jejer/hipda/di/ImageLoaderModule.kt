@file:OptIn(coil3.annotation.ExperimentalCoilApi::class)

package net.jejer.hipda.di

import android.content.Context
import android.os.Build
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.memory.MemoryCache
import coil3.network.CacheStrategy
import coil3.network.DeDupeConcurrentRequestStrategy
import coil3.network.NetworkRequest
import coil3.network.NetworkResponse
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.Options
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import net.jejer.hipda.data.network.AppCookieInterceptor
import net.jejer.hipda.data.network.HttpClientModule
import net.jejer.hipda.data.network.ImageTransfers
import net.jejer.hipda.data.network.cookie.SiteCookieStore
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.StartupSettingsSnapshotStore
import net.jejer.hipda.feature.threaddetail.media.ImageAspectRatioCache
import okhttp3.Dispatcher
import okhttp3.OkHttpClient

/** 复用论坛连接池，单独调度图片请求与磁盘缓存。 */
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
        @ApplicationScope applicationScope: CoroutineScope? = null,
    ): ImageLoader {
        applicationScope?.launch(Dispatchers.IO) {
            ImageAspectRatioCache.Default.persist(context.getSharedPreferences("post_image_ratios", Context.MODE_PRIVATE))
        }
        // 与论坛 HTML 主客户端共享连接池、DNS（含 IPv4 智能直连）与只读 Cookie，但隔离独立调度队列，
        // 避免头像与帖内大图占满同主机并发槽位而阻塞用户点开帖子的 HTML 请求，同时防止第三方图床 Cookie 污染 Store。
        val imageClient = okHttpClient.newBuilder()
            .cache(null)
            .apply {
                networkInterceptors().remove(HttpClientModule.publicMediaCachePolicy)
                val readOnlyCookieInterceptor = AppCookieInterceptor(siteCookieStore, persistResponseCookies = false)
                val updated = interceptors().map { interceptor ->
                    if (interceptor is AppCookieInterceptor) readOnlyCookieInterceptor else interceptor
                }
                interceptors().clear()
                interceptors().add(ImageTransfers)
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
                add(ImageTransfers.trackOwners)
                add(
                    OkHttpNetworkFetcherFactory(
                        callFactory = { imageClient },
                        cacheStrategy = { ForumImageCacheStrategy },
                        concurrentRequestStrategy = { DeDupeConcurrentRequestStrategy() },
                    ),
                )
                add(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) AnimatedImageDecoder.Factory() else GifDecoder.Factory())
            }
            .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.20).build() }
            .diskCache {
                DiskCache.Builder().directory(File(context.cacheDir, IMAGE_CACHE_DIR_NAME)).maxSizeBytes(maxDiskCacheBytes).build()
            }
            .build()
    }
}

/** 旧的错误页会被当成图片一直读取。读写时都过滤它们，保留 CDN 的正常 JPEG 和二进制附件。 */
private object ForumImageCacheStrategy : CacheStrategy {
    private fun NetworkResponse.canCache(): Boolean {
        if (code != 200 || headers["Set-Cookie"] != null) return false
        val type = headers["Content-Type"]?.substringBefore(';')?.trim()?.lowercase()
        if (type?.startsWith("text/") == true || type == "application/json" || type == "application/xhtml+xml") return false
        return headers.getAll("Cache-Control").none { value ->
            value.split(',').any {
                val directive = it.substringBefore('=').trim()
                directive.equals("no-store", ignoreCase = true) || directive.equals("private", ignoreCase = true)
            }
        }
    }

    override suspend fun read(
        cacheResponse: NetworkResponse,
        networkRequest: NetworkRequest,
        options: Options,
    ): CacheStrategy.ReadResult = if (cacheResponse.canCache()) {
        CacheStrategy.DEFAULT.read(cacheResponse, networkRequest, options)
    } else {
        CacheStrategy.ReadResult(networkRequest)
    }

    override suspend fun write(
        cacheResponse: NetworkResponse?,
        networkRequest: NetworkRequest,
        networkResponse: NetworkResponse,
        options: Options,
    ): CacheStrategy.WriteResult = if (networkResponse.canCache()) {
        CacheStrategy.DEFAULT.write(cacheResponse, networkRequest, networkResponse, options)
    } else {
        CacheStrategy.WriteResult.DISABLED
    }
}
