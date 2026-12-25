package net.jejer.hipda.ui.designsystem

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.Typeface
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.jejer.hipda.data.settings.AppSettings

@Immutable
data class CustomFontEntry(
    val id: String,
    val displayName: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long = 0L,
)

sealed interface CustomFontImportResult {
    data class Success(val entry: CustomFontEntry) : CustomFontImportResult
    data object InvalidFormat : CustomFontImportResult
    data object Failed : CustomFontImportResult
}

/**
 * 纯本地阅读字体管理器（零外链、零存储权限、独立于图片缓存目录 `filesDir/fonts/`）：
 * - 内置 `system_default`（系统默认）与 `system_serif`（系统衬线）；
 * - 支持通过 SAF 导入 `.ttf` / `.otf` 字体文件，校验魔数头与 `Typeface.createFromFile` 后落盘；
 * - 内存按文件键缓存 `FontFamily`，文件缺失或损坏时自动安全回退 `FontFamily.Default`。
 */
object HiLocalFontStore {
    private const val FONTS_DIR_NAME: String = "fonts"
    private const val MAX_FONT_FILE_BYTES: Long = 64L * 1024L * 1024L
    private const val MAX_CACHED_FONTS: Int = 8
    private val ALLOWED_EXTENSIONS = setOf("ttf", "otf", "ttc")
    private val UNSAFE_NAME_CHARS = Regex("[^\\p{L}\\p{N}._\\- ]+")
    private val _fontVersion = MutableStateFlow(0)
    val fontVersion: StateFlow<Int> = _fontVersion.asStateFlow()

    private val cacheLock = Any()
    private val cache = object : LinkedHashMap<String, FontFamily>(MAX_CACHED_FONTS, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FontFamily>?): Boolean =
            size > MAX_CACHED_FONTS
    }

    private fun getCached(key: String): FontFamily? = synchronized(cacheLock) { cache[key] }

    private fun putCached(key: String, family: FontFamily) = synchronized(cacheLock) {
        cache[key] = family
    }

    fun fontsDir(context: Context): File =
        File(context.applicationContext.filesDir, FONTS_DIR_NAME)

    fun listCustomFonts(context: Context): List<CustomFontEntry> {
        val dir = fontsDir(context)
        if (!dir.isDirectory) return emptyList()
        return dir.listFiles()
            ?.asSequence()
            ?.filter { it.isFile && it.extension.lowercase() in ALLOWED_EXTENSIONS && it.length() > 0L }
            ?.sortedByDescending { it.lastModified() }
            ?.map { file ->
                CustomFontEntry(
                    id = file.name,
                    displayName = formatDisplayName(file.name),
                    sizeBytes = file.length(),
                    lastModifiedMs = file.lastModified(),
                )
            }
            ?.toList()
            .orEmpty()
    }

    private val specimenCacheLock = Any()
    private val specimenCache = HashMap<String, FontFamily>(8)

    /** 加载 APK 内置极小字样预览子集（API 24+ 安全），供未下载的精选字体卡片实时呈现真实字形。 */
    fun resolveSpecimenFontFamily(context: Context, assetPath: String?): FontFamily? {
        val path = assetPath?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        synchronized(specimenCacheLock) {
            specimenCache[path]?.let { return it }
        }
        val nativeTypeface = runCatching {
            android.graphics.Typeface.createFromAsset(context.applicationContext.assets, path)
        }.getOrNull() ?: return null
        val family = FontFamily(Typeface(nativeTypeface))
        synchronized(specimenCacheLock) {
            specimenCache[path] = family
        }
        return family
    }

    fun resolveFontFamily(context: Context, fontId: String): FontFamily = when (fontId.trim()) {
        "", AppSettings.READING_FONT_SYSTEM_DEFAULT -> FontFamily.Default
        AppSettings.READING_FONT_SYSTEM_SERIF -> FontFamily.Serif
        else -> loadCustomFontFamily(context, fontId.trim()) ?: FontFamily.Default
    }

    /** 主线程零磁盘 IO 快查：内置字体或已预热缓存直接命中返回，未加载的自定义字体返回 `null` 交由后台异步加载。 */
    fun peekCachedFontFamily(context: Context, fontId: String): FontFamily? = when (val trimmed = fontId.trim()) {
        "", AppSettings.READING_FONT_SYSTEM_DEFAULT -> FontFamily.Default
        AppSettings.READING_FONT_SYSTEM_SERIF -> FontFamily.Serif
        else -> {
            val dir = File(context.applicationContext.filesDir, FONTS_DIR_NAME)
            val prefix = "${File(dir, trimmed).absolutePath}#"
            synchronized(cacheLock) {
                cache.entries.firstOrNull { it.key.startsWith(prefix) }?.value
            }
        }
    }

    fun importFont(context: Context, uri: Uri): CustomFontImportResult {
        val appContext = context.applicationContext
        val rawName = queryDisplayName(appContext, uri)
        val ext = rawName?.substringAfterLast('.', "")?.lowercase()
            ?.takeIf { it in ALLOWED_EXTENSIONS }
            ?: "ttf"
        val baseName = rawName?.substringBeforeLast('.')
            ?.let { sanitizeBaseName(it) }
            ?.takeIf { it.isNotEmpty() }
            ?: "custom_font"
        val input = try {
            appContext.contentResolver.openInputStream(uri) ?: return CustomFontImportResult.Failed
        } catch (_: IOException) {
            return CustomFontImportResult.Failed
        } catch (_: SecurityException) {
            return CustomFontImportResult.Failed
        }
        return installValidatedFontStream(
            context = appContext,
            input = input,
            baseName = baseName,
            ext = ext,
            fixedFileName = null,
        )
    }

    /**
     * 共用字体流式校验与原子落盘方法（供本地 SAF 导入与在线字体下载共用）：
     * - 校验 ≤64 MB、4 字节字体魔数头、临时 `.part` 原子重命名及 `Typeface.createFromFile`；
     * - 指定 [fixedFileName] 时（在线目录字体）按确定性文件名覆盖安装。
     */
    fun installValidatedFontStream(
        context: Context,
        input: InputStream,
        baseName: String,
        ext: String,
        fixedFileName: String? = null,
        onBytesRead: ((Long) -> Unit)? = null,
        shouldCancel: (() -> Boolean)? = null,
    ): CustomFontImportResult {
        val appContext = context.applicationContext
        val dir = fontsDir(appContext)
        if (!dir.exists() && !dir.mkdirs()) {
            runCatching { input.close() }
            return CustomFontImportResult.Failed
        }
        val safeExt = ext.lowercase().takeIf { it in ALLOWED_EXTENSIONS } ?: "ttf"
        val target = if (!fixedFileName.isNullOrBlank()) {
            resolveSafeFontFile(appContext, fixedFileName.trim()) ?: run {
                runCatching { input.close() }
                return CustomFontImportResult.InvalidFormat
            }
        } else {
            allocateUniqueFile(dir, sanitizeBaseName(baseName).ifEmpty { "custom_font" }, safeExt)
        }
        val partFile = File(dir, "${target.name}.part")
        val replacingExisting = target.exists()
        return try {
            var totalBytes = 0L
            val header = ByteArray(4)
            var headerRead = 0
            input.use { stream ->
                partFile.outputStream().use { out ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        if (shouldCancel?.invoke() == true) {
                            return CustomFontImportResult.Failed
                        }
                        val read = stream.read(buffer)
                        if (read <= 0) break
                        if (headerRead < 4) {
                            val toCopy = minOf(4 - headerRead, read)
                            System.arraycopy(buffer, 0, header, headerRead, toCopy)
                            headerRead += toCopy
                            if (headerRead == 4 && !isValidFontHeader(header)) {
                                return CustomFontImportResult.InvalidFormat
                            }
                        }
                        totalBytes += read
                        if (totalBytes > MAX_FONT_FILE_BYTES) {
                            return CustomFontImportResult.InvalidFormat
                        }
                        out.write(buffer, 0, read)
                        onBytesRead?.invoke(totalBytes)
                    }
                }
            }
            if (shouldCancel?.invoke() == true) {
                return CustomFontImportResult.Failed
            }
            if (headerRead < 4 || !isValidFontHeader(header)) {
                return CustomFontImportResult.InvalidFormat
            }
            // 先校验临时文件本身，避免覆盖已安装的同名正常字体
            val parsed = runCatching { android.graphics.Typeface.createFromFile(partFile) }.getOrNull()
            if (parsed == null) {
                return CustomFontImportResult.InvalidFormat
            }
            if (replacingExisting) {
                synchronized(cacheLock) {
                    cache.keys.removeAll { it.startsWith("${target.absolutePath}#") }
                }
            }
            if (!partFile.renameTo(target)) {
                partFile.copyTo(target, overwrite = true)
                partFile.delete()
            }
            val family = buildSynthesizableFontFamily(target, parsed)
            putCached(cacheKey(target), family)
            _fontVersion.value += 1
            CustomFontImportResult.Success(
                CustomFontEntry(
                    id = target.name,
                    displayName = formatDisplayName(target.name),
                    sizeBytes = target.length(),
                    lastModifiedMs = target.lastModified(),
                ),
            )
        } catch (_: IOException) {
            if (!replacingExisting && target.exists()) target.delete()
            CustomFontImportResult.Failed
        } catch (_: SecurityException) {
            if (!replacingExisting && target.exists()) target.delete()
            CustomFontImportResult.Failed
        } catch (_: RuntimeException) {
            if (!replacingExisting && target.exists()) target.delete()
            CustomFontImportResult.InvalidFormat
        } finally {
            if (partFile.exists()) partFile.delete()
        }
    }

    fun deleteCustomFont(context: Context, fontId: String): Boolean {
        val file = resolveSafeFontFile(context, fontId.trim()) ?: return false
        synchronized(cacheLock) {
            cache.keys.removeAll { it.startsWith("${file.absolutePath}#") }
        }
        val deleted = !file.exists() || file.delete()
        if (deleted) _fontVersion.value += 1
        return deleted
    }

    private fun loadCustomFontFamily(context: Context, fontId: String): FontFamily? {
        val file = resolveSafeFontFile(context, fontId) ?: return null
        if (!file.isFile || file.length() <= 0L) return null
        val key = cacheKey(file)
        getCached(key)?.let { return it }
        // API 26+ 直接校验 4 字节魔数头后交给 Compose Font(file)，避免双倍 native Typeface 解析
        val family = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val header = ByteArray(4)
            val read = runCatching { file.inputStream().use { it.read(header) } }.getOrDefault(0)
            if (read < 4 || !isValidFontHeader(header)) return null
            Api26FileFontBridge.create(file)
        } else {
            val nativeTypeface = runCatching { android.graphics.Typeface.createFromFile(file) }.getOrNull() ?: return null
            FontFamily(Typeface(nativeTypeface))
        }
        putCached(key, family)
        return family
    }

    private fun buildSynthesizableFontFamily(file: File, fallbackTypeface: android.graphics.Typeface): FontFamily =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Api26FileFontBridge.create(file)
        } else {
            FontFamily(Typeface(fallbackTypeface))
        }

    @RequiresApi(Build.VERSION_CODES.O)
    private object Api26FileFontBridge {
        fun create(file: File): FontFamily = FontFamily(
            Font(file = file, weight = FontWeight.Normal),
        )
    }

    private fun resolveSafeFontFile(context: Context, fontId: String): File? {
        if (fontId.isEmpty() || fontId.contains('/') || fontId.contains('\\') || fontId.contains("..")) {
            return null
        }
        val dir = fontsDir(context)
        val file = File(dir, fontId)
        return file.takeIf { it.parentFile?.absolutePath == dir.absolutePath }
    }

    private fun cacheKey(file: File): String = "${file.absolutePath}#${file.lastModified()}"

    private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0)?.trim()?.takeIf { it.isNotEmpty() } else null
            }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')?.trim()?.takeIf { it.isNotEmpty() }

    private fun sanitizeBaseName(raw: String): String =
        raw.trim()
            .replace(UNSAFE_NAME_CHARS, "_")
            .replace(Regex("\\.{2,}"), ".")
            .trim('_', '.', ' ')
            .take(48)

    private fun allocateUniqueFile(dir: File, baseName: String, ext: String): File {
        var candidate = File(dir, "$baseName.$ext")
        var suffix = 2
        while (candidate.exists() && suffix < 1000) {
            candidate = File(dir, "${baseName}_$suffix.$ext")
            suffix++
        }
        return candidate
    }

    private fun formatDisplayName(fileName: String): String =
        fileName.substringBeforeLast('.').replace('_', ' ').trim().ifEmpty { fileName }

    internal fun isValidFontHeader(header: ByteArray): Boolean {
        if (header.size < 4) return false
        val b0 = header[0].toInt() and 0xFF
        val b1 = header[1].toInt() and 0xFF
        val b2 = header[2].toInt() and 0xFF
        val b3 = header[3].toInt() and 0xFF
        val isTtf = b0 == 0x00 && b1 == 0x01 && b2 == 0x00 && b3 == 0x00
        val isOtf = b0 == 'O'.code && b1 == 'T'.code && b2 == 'T'.code && b3 == 'O'.code
        val isAppleTrueType = b0 == 't'.code && b1 == 'r'.code && b2 == 'u'.code && b3 == 'e'.code
        val isTtc = b0 == 't'.code && b1 == 't'.code && b2 == 'c'.code && b3 == 'f'.code
        return isTtf || isOtf || isAppleTrueType || isTtc
    }
}
