package net.jejer.hipda.data.message

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException
import java.security.ProviderException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import net.jejer.hipda.data.security.AeadProvider
import net.jejer.hipda.di.ApplicationScope

@Serializable
data class SmsLastMessagePreview(
    val peerUid: String,
    val lastMessageTime: String,
    val snippet: String,
    val isMine: Boolean,
    val updatedAtMs: Long,
) {
    override fun toString(): String = "SmsLastMessagePreview(redacted)"

    internal fun isNewerOutgoing(time: String): Boolean {
        if (!isMine) return false
        return try {
            LocalDateTime.parse(lastMessageTime, SMS_TIME) > LocalDateTime.parse(time, SMS_TIME)
        } catch (_: DateTimeParseException) {
            false
        }
    }
}

internal val SMS_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-M-d H:mm", Locale.ROOT)

private typealias PreviewAccounts = Map<String, Map<String, SmsLastMessagePreview>>
private const val STORE_NAME = "sms_previews"
private const val MAX_PEERS_PER_ACCOUNT = 100

/** Only short plain-text snippets live here. Never persist raw HTML or fall back to plaintext. */
@Singleton
class SmsPreviewStore internal constructor(
    produceFile: () -> File,
    encryption: AeadProvider,
    scope: CoroutineScope,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        encryption: AeadProvider,
        @ApplicationScope scope: CoroutineScope,
    ) : this(
        { File(context.noBackupFilesDir, encryption.encryptedFileName(STORE_NAME)) },
        encryption,
        scope,
    )

    private val store = DataStoreFactory.create(
        serializer = encryption.wrapSerializer(STORE_NAME, PreviewSerializer),
        corruptionHandler = ReplaceFileCorruptionHandler { emptyMap() },
        scope = scope,
        produceFile = produceFile,
    )

    internal fun observe(owner: String): Flow<Map<String, SmsLastMessagePreview>> = store.data
        .map { it[owner].orEmpty() }
        .catch { error ->
            if (!error.isCacheFailure()) throw error
            emit(emptyMap())
        }
        .distinctUntilChanged()

    internal suspend fun put(
        owner: String,
        previews: List<SmsLastMessagePreview>,
        fromList: Boolean = false,
        isCurrent: () -> Boolean = { true },
    ) {
        if (owner.isBlank() || previews.isEmpty()) return
        edit { accounts ->
            if (!isCurrent()) return@edit accounts
            val peers = accounts[owner].orEmpty().toMutableMap()
            for (preview in previews) {
                if (preview.peerUid.isBlank() || preview.snippet.isBlank()) continue
                val old = peers[preview.peerUid]
                // List summaries don't identify the sender. Keep a known sender only for the same message.
                val sameOutgoing = fromList && old?.isMine == true &&
                    old.lastMessageTime == preview.lastMessageTime && old.snippet == preview.snippet
                peers[preview.peerUid] = if (sameOutgoing) preview.copy(isMine = true) else preview
            }
            val recent = peers.values.sortedByDescending { it.updatedAtMs }.take(MAX_PEERS_PER_ACCOUNT)
            accounts + (owner to recent.associateBy { it.peerUid })
        }
    }

    internal suspend fun remove(owner: String, peer: String) = edit { accounts ->
        val peers = accounts[owner] ?: return@edit accounts
        accounts + (owner to (peers - peer))
    }

    internal suspend fun retainAccounts(owners: Set<String>) = edit { accounts ->
        accounts.filterKeys { it in owners }
    }

    private suspend fun edit(transform: (PreviewAccounts) -> PreviewAccounts) {
        try {
            store.updateData { transform(it) }
        } catch (error: Exception) {
            // Cache failures must not make a successful send look retryable. Propagate cancellation.
            if (!error.isCacheFailure()) throw error
        }
    }

    private fun Throwable.isCacheFailure(): Boolean =
        this is IOException || this is GeneralSecurityException || this is ProviderException

    private object PreviewSerializer : Serializer<PreviewAccounts> {
        override val defaultValue: PreviewAccounts = emptyMap()

        override suspend fun readFrom(input: InputStream): PreviewAccounts = try {
            Json.decodeFromString<PreviewAccounts>(input.readBytes().decodeToString())
        } catch (e: IllegalArgumentException) {
            throw CorruptionException("Invalid SMS preview cache", e)
        }

        override suspend fun writeTo(t: PreviewAccounts, output: OutputStream) {
            output.write(Json.encodeToString(t).encodeToByteArray())
        }
    }
}
