package net.jejer.hipda.data.update

import android.content.Context
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import net.jejer.hipda.BuildConfig
import net.jejer.hipda.data.security.packageInfoWithSignatures
import net.jejer.hipda.data.security.updateSignerDigests

internal fun verifyApkArchive(context: Context, apkFile: File, manifest: UpdateManifest): Boolean {
    val archiveInfo = packageInfoWithSignatures(context, apkFile) ?: return false
    val installedInfo = packageInfoWithSignatures(context) ?: return false
    if (archiveInfo.packageName != context.packageName) return false
    val versionCode = PackageInfoCompat.getLongVersionCode(archiveInfo)
    if (versionCode != manifest.versionCode.toLong() || versionCode <= BuildConfig.VERSION_CODE.toLong()) return false
    val archiveSigners = archiveInfo.updateSignerDigests()
    return archiveSigners.isNotEmpty() && archiveSigners == installedInfo.updateSignerDigests()
}
