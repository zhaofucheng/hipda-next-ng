package net.jejer.hipda.ui.designsystem

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.Typeface
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import net.jejer.hipda.data.settings.AppSettings

@Immutable
data class CustomFontEntry(
    val id: String,
    val displayName: String,
    val sizeBytes: Long,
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
    private val ALLOWED_EXTENSIONS = setOf("ttf", "otf", "ttc")
    private val UNSAFE_NAME_CHARS = Regex("[^\\p{L}\\p{N}._\\- ]+")
    private val cache = ConcurrentHashMap<String, FontFamily>()

    fun fontsDir(context: Context): File =
        File(context.applicationContext.filesDir, FONTS_DIR_NAME)

    fun listCustomFonts(context: Context): List<CustomFontEntry> {
        val dir = fontsDir(context)
        if (!dir.isDirectory) return emptyList()
        return dir.listFiles()
            ?.asSequence()
            ?.filter { it.isFile && it.extension.lowercase() in ALLOWED_EXTENSIONS && it.length() > 0L }
            ?.sortedBy { it.name.lowercase() }
            ?.map { file ->
                CustomFontEntry(
                    id = file.name,
                    displayName = formatDisplayName(file.name),
                    sizeBytes = file.length(),
                )
            }
            ?.toList()
            .orEmpty()
    }

    fun resolveFontFamily(context: Context, fontId: String): FontFamily = when (fontId.trim()) {
        "", AppSettings.READING_FONT_SYSTEM_DEFAULT -> FontFamily.Default
        AppSettings.READING_FONT_SYSTEM_SERIF -> FontFamily.Serif
        else -> loadCustomFontFamily(context, fontId.trim()) ?: FontFamily.Default
    }

    fun resolveDisplayName(
        context: Context,
        fontId: String,
        systemDefaultLabel: String,
        systemSerifLabel: String,
    ): String = when (fontId.trim()) {
        "", AppSettings.READING_FONT_SYSTEM_DEFAULT -> systemDefaultLabel
        AppSettings.READING_FONT_SYSTEM_SERIF -> systemSerifLabel
        else -> {
            val file = resolveSafeFontFile(context, fontId.trim())
            if (file != null && file.isFile) formatDisplayName(file.name) else systemDefaultLabel
        }
    }

    fun importFont(context: Context, uri: Uri): CustomFontImportResult {
        val appContext = context.applicationContext
        val dir = fontsDir(appContext)
        if (!dir.exists() && !dir.mkdirs()) return CustomFontImportResult.Failed

        val rawName = queryDisplayName(appContext, uri)
        val ext = rawName?.substringAfterLast('.', "")?.lowercase()
            ?.takeIf { it in ALLOWED_EXTENSIONS }
            ?: "ttf"
        val baseName = rawName?.substringBeforeLast('.')
            ?.let { sanitizeBaseName(it) }
            ?.takeIf { it.isNotEmpty() }
            ?: "custom_font"

        val target = allocateUniqueFile(dir, baseName, ext)
        val partFile = File(dir, "${target.name}.part")
        return try {
            val input = appContext.contentResolver.openInputStream(uri)
                ?: return CustomFontImportResult.Failed
            var totalBytes = 0L
            val header = ByteArray(4)
            var headerRead = 0
            input.use { stream ->
                partFile.outputStream().use { out ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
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
                    }
                }
            }
            if (headerRead < 4 || !isValidFontHeader(header)) {
                return CustomFontImportResult.InvalidFormat
            }
            if (!partFile.renameTo(target)) {
                partFile.copyTo(target, overwrite = true)
                partFile.delete()
            }
            val parsed = runCatching { android.graphics.Typeface.createFromFile(target) }.getOrNull()
            if (parsed == null) {
                target.delete()
                return CustomFontImportResult.InvalidFormat
            }
            val family = FontFamily(Typeface(parsed))
            cache[cacheKey(target)] = family
            CustomFontImportResult.Success(
                CustomFontEntry(
                    id = target.name,
                    displayName = formatDisplayName(target.name),
                    sizeBytes = target.length(),
                ),
            )
        } catch (_: IOException) {
            target.delete()
            CustomFontImportResult.Failed
        } catch (_: SecurityException) {
            target.delete()
            CustomFontImportResult.Failed
        } catch (_: RuntimeException) {
            target.delete()
            CustomFontImportResult.InvalidFormat
        } finally {
            if (partFile.exists()) partFile.delete()
        }
    }

    fun deleteCustomFont(context: Context, fontId: String): Boolean {
        val file = resolveSafeFontFile(context, fontId.trim()) ?: return false
        cache.keys.removeAll { it.startsWith("${file.absolutePath}#") }
        return !file.exists() || file.delete()
    }

    private fun loadCustomFontFamily(context: Context, fontId: String): FontFamily? {
        val file = resolveSafeFontFile(context, fontId) ?: return null
        if (!file.isFile || file.length() <= 0L) return null
        val key = cacheKey(file)
        cache[key]?.let { return it }
        val nativeTypeface = runCatching { android.graphics.Typeface.createFromFile(file) }.getOrNull() ?: return null
        val family = FontFamily(Typeface(nativeTypeface))
        cache[key] = family
        return family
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
