package net.jejer.hipda.data.security

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import androidx.test.core.app.ApplicationProvider
import java.security.MessageDigest
import net.jejer.hipda.data.update.createTestPackageInfo
import net.jejer.hipda.data.update.createTestSigningInfo
import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28, 33])
class PackageSignaturesTest {
    private val context = object : ContextWrapper(ApplicationProvider.getApplicationContext<Context>()) {
        override fun getPackageName() = "test.signatures.self"
    }
    private val first = Signature(byteArrayOf(1, 2, 3))
    private val second = Signature(byteArrayOf(4, 5, 6))

    private fun install(info: PackageInfo) {
        info.packageName = context.packageName
        shadowOf(context.packageManager).installPackage(info)
    }

    private fun digest(signature: Signature) =
        MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()).toByteString()

    @Test
    @Config(sdk = [26])
    fun api26_readsLegacySignaturesForContextPackage() {
        install(createTestPackageInfo(legacySignatures = arrayOf(first)))
        assertEquals(setOf(digest(first)), installedSignerDigests(context))
    }

    @Test
    fun multipleSigners_returnDistinctRawSha256Digests() {
        install(createTestPackageInfo(signingInfo = createTestSigningInfo(first, second, first)))
        val digests = installedSignerDigests(context)
        assertEquals(setOf(digest(first), digest(second)), digests)
        assertTrue(digests.all { it.size == 32 })
    }

    @Test
    fun currentSigner_takesPrecedenceOverHistoryAndLegacy() {
        val signingInfo = createTestSigningInfo(second).apply {
            shadowOf(this).setPastSigningCertificates(arrayOf(first))
        }
        install(createTestPackageInfo(signingInfo = signingInfo, legacySignatures = arrayOf(first)))
        assertEquals(setOf(digest(second)), installedSignerDigests(context))
        assertEquals(setOf(digest(second)), packageInfoWithSignatures(context)?.updateSignerDigests())
    }

    @Test
    fun historyOnly_isRejectedForInstalledIdentity_butUpdateKeepsLastSignerFallback() {
        val signingInfo = createTestSigningInfo().apply {
            shadowOf(this).setPastSigningCertificates(arrayOf(first, second))
        }
        install(createTestPackageInfo(signingInfo = signingInfo, legacySignatures = arrayOf(first)))
        assertTrue(installedSignerDigests(context).isEmpty())
        assertEquals(setOf(digest(second)), packageInfoWithSignatures(context)?.updateSignerDigests())
    }

    @Test
    fun missingSigningInfo_neverFallsBackToLegacy() {
        install(createTestPackageInfo(legacySignatures = arrayOf(first)))
        assertTrue(installedSignerDigests(context).isEmpty())
    }

    @Test
    @Config(sdk = [26, 28, 33])
    fun unsignedPackage_returnsEmpty() {
        install(createTestPackageInfo())
        assertTrue(installedSignerDigests(context).isEmpty())
    }

    @Test
    fun unknownPackage_returnsEmpty() {
        assertTrue(installedSignerDigests(context).isEmpty())
    }

    @Test
    fun permissionDenied_returnsEmpty() {
        val denied = object : ContextWrapper(context) {
            override fun getPackageManager(): PackageManager = throw SecurityException()
        }
        assertTrue(installedSignerDigests(denied).isEmpty())
    }
}
