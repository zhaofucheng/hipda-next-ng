package net.jejer.hipda.data.message

import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.PredefinedAeadParameters
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import net.jejer.hipda.data.security.KeysetBackend
import net.jejer.hipda.data.security.TinkAeadProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

internal fun testSmsPreviewStore(folder: File, scope: CoroutineScope): SmsPreviewStore =
    SmsPreviewStore({ File(folder, "hx_sms_previews") }, previewEncryption(), scope)

private fun previewEncryption() = TinkAeadProvider(object : KeysetBackend {
    override fun buildAead(normalizedKeysetName: String): Aead = KeysetHandle.generateNew(
        PredefinedAeadParameters.AES256_GCM, RegistryConfiguration.get(),
    ).getPrimitive(RegistryConfiguration.get(), Aead::class.java)

    override fun clearKeysetEntry(normalizedKeysetName: String) = Unit
    override fun deleteMasterKeyAlias() = Unit
})

class SmsPreviewStoreTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun encryptedRestart_isolatesSamePeerAndRemovesOnlyRequestedAccount() = runBlocking {
        val file = File(temp.root, "hx_sms_previews")
        val encryption = previewEncryption()
        val first = SmsLastMessagePreview("42", "2026-6-1 11:22", "private-one", true, 1L)
        val second = first.copy(snippet = "private-two", isMine = false)
        suspend fun open(block: suspend (SmsPreviewStore) -> Unit) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                block(SmsPreviewStore({ file }, encryption, scope))
            } finally {
                scope.coroutineContext[Job]!!.cancelAndJoin()
            }
        }
        open { store ->
            store.put("1", listOf(first))
            store.put("2", listOf(second))
            store.put("", listOf(first))
            assertTrue(store.observe("").first().isEmpty())
        }
        assertFalse(file.readBytes().decodeToString().contains("private-"))
        open { store ->
            assertEquals(first, store.observe("1").first()["42"])
            assertEquals(second, store.observe("2").first()["42"])
            store.remove("1", "42")
            store.put("1", listOf(first)) { false }
            assertTrue(store.observe("1").first().isEmpty())
            assertEquals(second, store.observe("2").first()["42"])
            store.retainAccounts(setOf("1"))
            assertTrue(store.observe("2").first().isEmpty())
        }
    }
}
