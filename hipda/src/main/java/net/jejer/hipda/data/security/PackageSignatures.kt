package net.jejer.hipda.data.security

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import okio.ByteString
import okio.ByteString.Companion.toByteString

/** 只返回本应用当前签名的 SHA-256 原始摘要，历史签名不能证明当前身份。 */
internal fun installedSignerDigests(context: Context): Set<ByteString> =
    packageInfoWithSignatures(context)?.signerDigests(allowHistoryFallback = false).orEmpty()

@Suppress("DEPRECATION")
internal fun packageInfoWithSignatures(context: Context, archive: File? = null): PackageInfo? = try {
    val pm = context.packageManager
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val flags = PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
        if (archive == null) pm.getPackageInfo(context.packageName, flags)
        else pm.getPackageArchiveInfo(archive.absolutePath, flags)
    } else {
        // API 28–29 解析 APK 时可能需要同时传旧标志，28–32 沿用双标志兼容策略。
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        } else {
            PackageManager.GET_SIGNATURES
        }
        if (archive == null) pm.getPackageInfo(context.packageName, flags)
        else pm.getPackageArchiveInfo(archive.absolutePath, flags)
    }
} catch (_: PackageManager.NameNotFoundException) {
    null
} catch (_: SecurityException) {
    null
}

/** 仅更新校验保留单签名缺失时取历史末项的兼容行为。 */
internal fun PackageInfo.updateSignerDigests(): Set<ByteString> = signerDigests(allowHistoryFallback = true)

private fun PackageInfo.signerDigests(allowHistoryFallback: Boolean): Set<ByteString> {
    val signers = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val info = signingInfo ?: return emptySet()
        val current = info.apkContentsSigners
        if (current.isNullOrEmpty() && allowHistoryFallback && !info.hasMultipleSigners()) {
            info.signingCertificateHistory?.lastOrNull()?.let { arrayOf(it) }
        } else {
            current
        }
    } else {
        @Suppress("DEPRECATION") signatures
    }
    if (signers.isNullOrEmpty()) return emptySet()
    return signers.mapTo(HashSet(signers.size)) { it.toByteArray().toByteString().sha256() }
}
