package net.jejer.hipda.data.update

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.jejer.hipda.BuildConfig
import net.jejer.hipda.data.network.hasIdentityEncoding
import net.jejer.hipda.data.network.isStrongETag
import net.jejer.hipda.data.network.matchesHttpRange
import net.jejer.hipda.data.network.strongETag
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Response
import okio.ByteString.Companion.encodeUtf8

internal class UpdateStorageException(cause: Throwable) : IOException("Cannot store APK", cause)

private inline fun <T> storage(action: () -> T): T = try {
    action()
} catch (e: IOException) {
    throw UpdateStorageException(e)
} catch (e: SecurityException) {
    throw UpdateStorageException(e)
}

// GitHub 每次跳转可生成不同的临时签名。只保存资源主机和路径的摘要，不落盘签名参数。
private fun HttpUrl.resourceKey(): String = newBuilder().query(null).fragment(null).build().toString().encodeUtf8().sha256().hex()

internal class ApkRange(val offset: Long, val tag: String, private val resource: String) {
    fun matches(url: HttpUrl): Boolean = url.resourceKey() == resource
}

@Serializable
private data class ApkPrefix(
    val versionCode: Int,
    val size: Long,
    val sha256: String,
    val urlHash: String,
    val resource: String,
    val tag: String,
) {
    fun matches(manifest: UpdateManifest): Boolean = versionCode == manifest.versionCode && size == manifest.size &&
        sha256.equals(manifest.sha256, ignoreCase = true) && urlHash == manifest.apkUrl.encodeUtf8().sha256().hex()
}

private class InvalidRangeException : IOException("Invalid APK range")

/** 一个任务独占一份临时文件。取消后即使旧任务仍在退出，新任务也不会复用或删除它的文件。 */
internal class ApkDownloads(private val directory: File, private val clockMs: () -> Long) {
    private val active = mutableSetOf<File>()
    private val File.metadata: File get() = File(parentFile, "$name.meta")

    private fun File.discard() {
        metadata.delete()
        delete()
    }

    private fun File.prefix(): ApkPrefix? {
        if (!isFile || metadata.length() !in 1L..4096L) return null
        val info = try {
            Json.decodeFromString(ApkPrefix.serializer(), metadata.readText())
        } catch (_: IOException) {
            return null
        } catch (_: IllegalArgumentException) {
            return null
        }
        return info.takeIf {
            it.versionCode > BuildConfig.VERSION_CODE && it.size in 1L..UpdateNetwork.MAX_APK_BYTES &&
                length() in 1L until it.size && it.tag.isStrongETag() &&
                clockMs() - lastModified() in 0L until MAX_AGE_MS
        }
    }

    @Synchronized
    fun prune(manifest: UpdateManifest? = null) {
        directory.listFiles().orEmpty().forEach { file ->
            if (file in active) return@forEach
            when {
                file.name.endsWith(".part.meta") -> if (!File(directory, file.name.removeSuffix(".meta")).exists()) file.delete()
                file.name.endsWith(".part") -> {
                    val info = file.prefix()
                    if (info == null || (manifest != null && !info.matches(manifest))) file.discard()
                }
                file.name.endsWith(".apk") -> {
                    val version = file.name.removeSuffix(".apk").toIntOrNull() ?: return@forEach
                    if (version <= BuildConfig.VERSION_CODE || (manifest != null && version != manifest.versionCode)) file.delete()
                }
            }
        }
    }

    @Synchronized
    private fun acquire(manifest: UpdateManifest): Pair<File, ApkPrefix?> = storage {
        directory.mkdirs()
        // 用户可在失败弹窗停留很久，点重试时也要复核时效，不依赖上次检查的清理结果。
        val saved = directory.listFiles().orEmpty().firstNotNullOfOrNull { file ->
            if (file in active || !file.name.endsWith(".part")) return@firstNotNullOfOrNull null
            val prefix = file.prefix()
            if (prefix != null && prefix.matches(manifest)) file to prefix else {
                file.discard()
                null
            }
        }
        val part = saved ?: (File.createTempFile("apk-${manifest.versionCode}-", ".apk.part", directory) to null)
        active += part.first
        part
    }

    suspend fun download(
        client: OkHttpClient,
        manifest: UpdateManifest,
        onProgress: (UpdateState.Downloading) -> Unit,
    ): File {
        val ctx = currentCoroutineContext()
        val (file, saved) = acquire(manifest)
        var initialLength = file.length()
        var keepPrefix = false
        var complete = false
        try {
            var prefix = saved
            var retries = 0
            while (true) {
                ctx.ensureActive()
                val offsetBeforeRequest = file.length()
                val range = prefix?.takeIf { offsetBeforeRequest in 1L until manifest.size }
                    ?.let { ApkRange(offsetBeforeRequest, it.tag, it.resource) }
                if (range != null) onProgress(UpdateState.Downloading(manifest, range.offset, manifest.size, resumed = true))
                try {
                    UpdateNetwork.executeAllowedGet(client, manifest.apkUrl, range, apk = true) { call, response ->
                        val request = call.request()
                        val ranged = request.header("Range") != null && range != null
                        val offset = when {
                            response.code == 206 && ranged && response.matchesHttpRange(range.offset, manifest.size, range.tag) -> range.offset
                            response.code == 200 && response.header("Content-Range") == null && response.hasIdentityEncoding() -> 0L
                            ranged -> throw InvalidRangeException()
                            else -> throw UpdateProtocolException("Unexpected partial or encoded APK")
                        }
                        if (offset == 0L) {
                            val length = response.body.contentLength()
                            if (length >= 0L && length != manifest.size) {
                                call.cancel()
                                throw UpdateVerificationException("APK size differs from manifest")
                            }
                            initialLength = 0L
                            val tag = response.strongETag()
                            prefix = if (tag != null && !response.header("Accept-Ranges").equals("none", true)) {
                                ApkPrefix(manifest.versionCode, manifest.size, manifest.sha256,
                                    manifest.apkUrl.encodeUtf8().sha256().hex(), request.url.resourceKey(), tag)
                            } else null
                            storage {
                                file.metadata.delete()
                                FileOutputStream(file).close()
                                prefix?.let { file.metadata.writeText(Json.encodeToString(ApkPrefix.serializer(), it)) }
                            }
                        }
                        onProgress(UpdateState.Downloading(manifest, offset, manifest.size, resumed = offset > 0))
                        writeResponse(call, response, file, offset, manifest, onProgress) { ctx.ensureActive() }
                    }
                    break
                } catch (e: IOException) {
                    ctx.ensureActive()
                    if (!e.retryable()) throw e
                    if (e is InvalidRangeException || prefix == null || file.length() !in 1L until manifest.size) {
                        prefix = null
                        file.discard()
                    }
                    if (retries >= MAX_RETRIES) {
                        keepPrefix = prefix != null
                        throw e
                    }
                    retries++
                    onProgress(UpdateState.Downloading(manifest, file.length(), manifest.size, retry = retries))
                    delay(300L * retries)
                }
            }
            ctx.ensureActive()
            if (!storage { UpdateNetwork.verifyFileSizeAndSha256(file, manifest) }) {
                throw UpdateVerificationException("APK integrity mismatch")
            }
            ctx.ensureActive()
            complete = true
            return file
        } finally {
            when {
                complete -> file.metadata.delete()
                // 仅有新字节写入时才刷新有效期，连续断网不能将旧断点无限续期。
                keepPrefix && ctx.isActive -> if (file.length() > initialLength) file.setLastModified(clockMs())
                else -> file.discard()
            }
            synchronized(this) { active -= file }
        }
    }

    private fun writeResponse(
        call: Call,
        response: Response,
        file: File,
        offset: Long,
        manifest: UpdateManifest,
        onProgress: (UpdateState.Downloading) -> Unit,
        ensureActive: () -> Unit,
    ) {
        val minStep = (manifest.size / 100L).coerceIn(1L, 256L * 1024L)
        var written = offset
        var reported = offset
        val buf = ByteArray(32 * 1024)
        if (file.length() != offset) throw UpdateVerificationException("APK prefix changed")
        response.body.byteStream().use { input ->
            storage { FileOutputStream(file, true) }.use { output ->
                while (true) {
                    ensureActive()
                    val read = input.read(buf)
                    if (read < 0) break
                    if (written + read > manifest.size) {
                        call.cancel()
                        throw UpdateVerificationException("APK exceeds manifest size")
                    }
                    storage { output.write(buf, 0, read) }
                    written += read
                    if (written - reported >= minStep || written == manifest.size) {
                        reported = written
                        onProgress(UpdateState.Downloading(manifest, written, manifest.size, resumed = offset > 0))
                    }
                }
                if (written != manifest.size) throw IOException("Truncated APK stream")
                storage { output.fd.sync() }
            }
        }
    }

    private fun IOException.retryable(): Boolean = when (this) {
        is UpdateStorageException, is UpdateVerificationException, is UpdateProtocolException,
        is SSLHandshakeException, is SSLPeerUnverifiedException -> false
        is UpdateHttpException -> code == 408 || code in 500..599
        else -> true
    }

    companion object {
        const val MAX_RETRIES = 2
        const val MAX_AGE_MS = 24L * 60L * 60L * 1000L
    }
}
