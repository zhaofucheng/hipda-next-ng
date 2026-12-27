@file:OptIn(coil3.annotation.ExperimentalCoilApi::class)

package net.jejer.hipda.feature.imageviewer

import android.content.Context
import androidx.compose.runtime.Immutable
import coil3.ImageLoader
import coil3.decode.BlackholeDecoder
import coil3.decode.Decoder
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import net.jejer.hipda.data.network.ImageTransfers

@Immutable
sealed interface OriginalDownloadState {
    data object Idle : OriginalDownloadState
    data class Downloading(val bytesRead: Long, val totalBytes: Long?, val progress: Float?) : OriginalDownloadState
    data class Completed(val file: File, val mimeType: String, val bytes: Long = 0L, val temporary: Boolean = false) : OriginalDownloadState
    data object Failed : OriginalDownloadState
}

interface OriginalImageDownloader {
    fun download(url: String): Flow<OriginalDownloadState>
}

/** 从同一个 Coil 加载器取编码文件，共享在途传输、重定向和缓存策略，不为下载额外解码位图。 */
@Singleton
class CoilOriginalImageDownloader @Inject constructor(
    @ApplicationContext private val context: Context,
    private val imageLoader: ImageLoader,
) : OriginalImageDownloader {
    override fun download(url: String): Flow<OriginalDownloadState> = channelFlow {
        val safeUrl = sanitizeViewerImageUrl(url) ?: run { send(OriginalDownloadState.Failed); return@channelFlow }
        val progress = launch(start = CoroutineStart.UNDISPATCHED) {
            ImageTransfers.observe(safeUrl).filterNotNull().collect {
                send(OriginalDownloadState.Downloading(it.read, it.total, it.fraction))
            }
        }
        var temp: File? = null
        var original: OriginalDownloadState.Completed? = null
        try {
            val request = ImageRequest.Builder(context)
                .data(safeUrl)
                .memoryCachePolicy(CachePolicy.DISABLED)
                .decoderFactory(Decoder.Factory { result, options, loader ->
                    val source = result.source
                    val type = result.mimeType?.substringBefore(';')?.lowercase()
                    if (type?.startsWith("text/") == true || type == "application/json" || type == "application/xhtml+xml") {
                        throw IOException("Unexpected image content type")
                    }
                    val file = source.fileOrNull()?.toFile() ?: run {
                        // 禁止缓存的响应只交给本次显式操作，在保存、分享或看图结束后释放。
                        val dir = File(context.cacheDir, ORIGINAL_TEMP_DIR).apply { mkdirs() }
                        File.createTempFile("view_", ".tmp", dir).also { out ->
                            temp = out
                            out.outputStream().use { source.source().inputStream().copyTo(it) }
                        }
                    }
                    val bytes = file.length()
                    if (bytes <= 0) throw IOException("Empty image")
                    original = OriginalDownloadState.Completed(file, imageFileMime(file, safeUrl, type), bytes, temp != null)
                    BlackholeDecoder.Factory().create(result, options, loader)
                })
                .build()
            val loaded = imageLoader.execute(request) is SuccessResult
            progress.cancelAndJoin()
            val completed = original.takeIf { loaded }
            send(completed ?: OriginalDownloadState.Failed)
            if (completed != null) temp = null
        } finally {
            progress.cancel()
            temp?.delete()
        }
    }.flowOn(Dispatchers.IO)
}

/** 离开看图页后绑定界面的协程会被取消，临时文件清理独立交给 IO 线程。 */
internal fun OriginalDownloadState.Completed.discardTemporary() {
    if (temporary) Dispatchers.IO.dispatch(EmptyCoroutineContext) { file.delete() }
}

internal const val ORIGINAL_TEMP_DIR = "image_viewer_originals"

internal fun imageFileMime(file: File, url: String, type: String? = null): String {
    val header = ByteArray(12)
    val len = file.inputStream().use { it.read(header) }.coerceAtLeast(0)
    return detectImageMimeType(type, header, len, url)
}

private val MAGIC_PREFIXES = listOf(
    "GIF87a".encodeToByteArray() to "image/gif",
    "GIF89a".encodeToByteArray() to "image/gif",
    byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47) to "image/png",
    byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()) to "image/jpeg",
)
private val RIFF_BYTES = "RIFF".encodeToByteArray()
private val WEBP_BYTES = "WEBP".encodeToByteArray()

private fun ByteArray.matchesAt(len: Int, offset: Int, sig: ByteArray): Boolean =
    len >= offset + sig.size && sig.indices.all { this[offset + it] == sig[it] }

internal fun detectImageMimeType(contentType: String?, header: ByteArray, len: Int, url: String): String {
    contentType?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it.startsWith("image/") }?.let { return it }
    MAGIC_PREFIXES.firstOrNull { (sig, _) -> header.matchesAt(len, 0, sig) }?.let { return it.second }
    if (header.matchesAt(len, 0, RIFF_BYTES) && header.matchesAt(len, 8, WEBP_BYTES)) return "image/webp"
    val cleanPath = url.substringBefore('?')
    return when {
        isGifUrl(url) -> "image/gif"
        cleanPath.endsWith(".png", true) -> "image/png"
        cleanPath.endsWith(".webp", true) -> "image/webp"
        else -> "image/jpeg"
    }
}

internal fun extensionForMime(mimeType: String): String = when (mimeType.lowercase()) {
    "image/gif" -> "gif"
    "image/png" -> "png"
    "image/webp" -> "webp"
    else -> "jpg"
}
