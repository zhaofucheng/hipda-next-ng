package net.jejer.hipda.data.update

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.jejer.hipda.BuildConfig
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.HashingSink
import okio.blackholeSink
import okio.buffer
import okio.source

internal class UpdateVerificationException(message: String) : IOException(message)
internal class UpdateProtocolException(message: String) : IOException(message)
internal class UpdateHttpException(val code: Int) : IOException("HTTP $code")

internal const val UPDATE_USER_AGENT: String = "HiPDA-Next/${BuildConfig.VERSION_NAME}"

internal object UpdateNetwork {
    private const val REPOSITORY = "zhaofucheng/hipda-next-ng"
    private const val RELEASES = "https://github.com/$REPOSITORY/releases"
    private const val API = "https://api.github.com/repos/$REPOSITORY/releases"
    private const val METADATA = "<!-- hipda-update:"
    const val MANIFEST_URL: String = "$RELEASES/latest/download/update.json"
    const val MAX_REDIRECTS: Int = 5
    const val MAX_MANIFEST_BYTES: Long = 64L * 1024L
    const val MAX_APK_BYTES: Long = 200L * 1024L * 1024L
    private const val MAX_RELEASE_BYTES = 256L * 1024L

    private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
    private val SHA256_REGEX = Regex("^[0-9a-fA-F]{64}$")
    private val ALLOWED_HOSTS = setOf("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")
    private val json = Json { ignoreUnknownKeys = true }

    internal fun resolveAndValidateUrl(base: HttpUrl?, raw: String): HttpUrl? {
        if (raw.isEmpty() || '\\' in raw || raw.any { it.isISOControl() || it.isWhitespace() || Character.isSpaceChar(it) || it == '\u200B' || it == '\uFEFF' }) return null
        val head = raw.substringBefore('?').substringBefore('#')
        if (base == null && !head.startsWith("https://", ignoreCase = true)) return null
        val authorityPrefix = when {
            "://" in head -> head.substringAfter("://").takeIf { it.isNotEmpty() && !it.startsWith('/') } ?: return null
            head.startsWith("//") -> head.substring(2)
            else -> null
        }
        if (authorityPrefix != null && authorityPrefix.substringBefore('/').let { it.isEmpty() || '@' in it }) return null
        val resolved = (if (base == null) raw.toHttpUrlOrNull() else base.resolve(raw)) ?: return null
        if (resolved.scheme != "https" || resolved.port != 443 || resolved.host.lowercase(Locale.ROOT) !in ALLOWED_HOSTS) return null
        if (resolved.username.isNotEmpty() || resolved.password.isNotEmpty() || resolved.encodedUsername.isNotEmpty() || resolved.encodedPassword.isNotEmpty() || '@' in resolved.host) return null
        return resolved
    }

    internal suspend fun <T : Any> executeAllowedGet(
        client: OkHttpClient,
        rawUrl: String,
        range: ApkRange? = null,
        apk: Boolean = false,
        onResponse: (Call, Response) -> T,
    ): T {
        val url = resolveAndValidateUrl(null, rawUrl) ?: throw UpdateProtocolException("Disallowed update URL")
        return executeGet(client, url, range, apk, onResponse = onResponse)
    }

    // 仅固定的 API 入口可绕过下载主机列表。所有 Location 仍须通过原下载白名单。
    private suspend fun <T : Any> executeGet(
        client: OkHttpClient,
        url: HttpUrl,
        range: ApkRange? = null,
        apk: Boolean = false,
        apiAccept: String? = null,
        onResponse: (Call, Response) -> T,
    ): T {
        var currentUrl = url
        var redirects = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val request = Request.Builder().url(currentUrl).apply {
                if (redirects == 0 && apiAccept != null) header("Accept", apiAccept)
                if (apk) header("Accept-Encoding", "identity")
                if (range != null && range.matches(currentUrl)) {
                    header("Range", "bytes=${range.offset}-")
                    header("If-Range", range.tag)
                }
            }.build()
            val call = client.newCall(request)
            // 调用方在 IO 调度器上。取消钩子覆盖同步建连、响应头和整个流式读取过程。
            val result = suspendCancellableCoroutine<T?> { continuation ->
                continuation.invokeOnCancellation { call.cancel() }
                continuation.resumeWith(runCatching {
                    call.execute().use { response ->
                        when {
                            response.code in REDIRECT_CODES -> {
                                val location = response.headers.values("Location").singleOrNull()
                                if (location.isNullOrEmpty() || redirects >= MAX_REDIRECTS || apiAccept == API_JSON) {
                                    throw UpdateProtocolException("Invalid or excessive redirects")
                                }
                                currentUrl = resolveAndValidateUrl(currentUrl, location)
                                    ?: throw UpdateProtocolException("Disallowed redirect URL")
                                redirects++
                                null
                            }
                            response.code == 200 || (apk && (response.code == 206 || response.code == 416)) -> onResponse(call, response)
                            else -> throw UpdateHttpException(response.code)
                        }
                    }
                })
            }
            if (result != null) return result
        }
    }

    internal suspend fun fetchManifest(client: OkHttpClient): UpdateManifest {
        val manifest = try {
            // Reserve time for the official API even if the primary asset host stalls.
            withTimeoutOrNull(7_000L) {
                val text = executeAllowedGet(client, MANIFEST_URL) { call, response -> readText(call, response, MAX_MANIFEST_BYTES) }
                json.decodeFromString(UpdateManifest.serializer(), text)
            } ?: throw IOException("Update manifest timed out")
        } catch (e: Exception) {
            // 网络或解析出错时走 API。拒绝的跳转、超限响应和内容校验失败直接终止。
            if (e is UpdateProtocolException || (e !is IOException && e !is IllegalArgumentException)) throw e
            currentCoroutineContext().ensureActive()
            fetchRelease(client)
        }
        if (manifest.versionCode <= 0 || manifest.versionName.isBlank() || manifest.minSdk < 1 ||
            manifest.size !in 1L..MAX_APK_BYTES || !SHA256_REGEX.matches(manifest.sha256) ||
            resolveAndValidateUrl(null, manifest.apkUrl) == null
        ) throw UpdateProtocolException("Invalid update manifest")
        return manifest
    }

    private fun readText(call: Call, response: Response, limit: Long): String {
        fun tooLarge(): Nothing {
            call.cancel()
            throw UpdateProtocolException("Update metadata exceeds limit")
        }
        if (response.body.contentLength() > limit) tooLarge()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8 * 1024)
        response.body.byteStream().use { input ->
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                if (out.size() + read > limit) tooLarge()
                out.write(buf, 0, read)
            }
        }
        return out.toByteArray().decodeToString(throwOnInvalidSequence = true)
    }

    private const val API_JSON = "application/vnd.github+json"

    @Serializable
    private data class Release(
        @SerialName("tag_name") val tag: String,
        val draft: Boolean,
        val prerelease: Boolean,
        val body: String? = null,
        val assets: List<Asset>,
    )

    @Serializable
    private data class Asset(
        val id: Long,
        val name: String,
        val size: Long,
        val digest: String? = null,
        @SerialName("browser_download_url") val downloadUrl: String,
    )

    @Serializable
    private data class Metadata(val versionCode: Int, val minSdk: Int, val sha256: String, val size: Long)

    private suspend fun fetchRelease(client: OkHttpClient): UpdateManifest {
        val text = executeGet(client, "$API/latest".toHttpUrl(), apiAccept = API_JSON) { call, response ->
            readText(call, response, MAX_RELEASE_BYTES)
        }
        val release = json.decodeFromString(Release.serializer(), text)
        require(!release.draft && !release.prerelease && release.tag.matches(Regex("""v[0-9]+(\.[0-9]+)*""")))
        val base = "$RELEASES/download/${release.tag}"
        fun asset(name: String): Asset = requireNotNull(release.assets.singleOrNull { it.name == name }).also {
            require(it.id > 0 && it.downloadUrl == "$base/$name")
        }
        val apk = asset("HiPDA-NG-Plus-${release.tag}.apk")
        val body = release.body.orEmpty().trimEnd()
        val manifest = if (METADATA in body) {
            val metadata = body.substringAfter(METADATA)
            require(metadata.endsWith(" -->") && METADATA !in metadata)
            val info = json.decodeFromString(Metadata.serializer(), metadata.removeSuffix(" -->"))
            UpdateManifest(
                info.versionCode, release.tag.drop(1), apk.downloadUrl, info.sha256, info.size,
                body.substringBefore(METADATA).trimEnd(), info.minSdk,
            )
        } else {
            // 老版本没有隐藏元数据。只使用本仓库的数字附件 ID，不能猜测版本号或最低系统。
            val legacy = asset("update.json")
            require(legacy.size in 1L..MAX_MANIFEST_BYTES)
            val raw = executeGet(client, "$API/assets/${legacy.id}".toHttpUrl(), apiAccept = "application/octet-stream") { call, response ->
                readText(call, response, MAX_MANIFEST_BYTES)
            }
            json.decodeFromString(UpdateManifest.serializer(), raw)
        }
        require("v${manifest.versionName}" == release.tag && apk.downloadUrl == manifest.apkUrl && apk.size == manifest.size)
        require(apk.digest == null || apk.digest.equals("sha256:${manifest.sha256}", ignoreCase = true))
        return manifest
    }

    internal fun verifyFileSizeAndSha256(file: File, manifest: UpdateManifest): Boolean {
        if (!file.isFile || file.length() != manifest.size) return false
        val sink = HashingSink.sha256(blackholeSink())
        file.source().buffer().use { it.readAll(sink) }
        return sink.hash.hex().equals(manifest.sha256, ignoreCase = true)
    }
}
