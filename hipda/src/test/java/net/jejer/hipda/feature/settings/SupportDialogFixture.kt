package net.jejer.hipda.feature.settings

import android.app.Application
import android.content.pm.Signature
import androidx.test.core.app.ApplicationProvider
import net.jejer.hipda.data.update.createTestSigningInfo
import org.robolectric.Shadows.shadowOf

internal const val ORIGINAL_SUPPORT_SHA256 = "a1fe7bc82cf06de7ad88c5e6f833e603f30cb4d508df92cb046c22ef9a7c73e4"

// 模拟已安装的正式包。测试资源只包含已发布 APK 的公开证书。
internal fun useReleaseSigner() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val cert = requireNotNull(Thread.currentThread().contextClassLoader?.getResourceAsStream("release-signer.der"))
        .use { it.readBytes() }
    shadowOf(app.packageManager).getInternalMutablePackageInfo(app.packageName).signingInfo =
        createTestSigningInfo(Signature(cert))
}
