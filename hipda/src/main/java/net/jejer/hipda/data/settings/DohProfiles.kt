package net.jejer.hipda.data.settings

import java.io.InputStream
import kotlinx.serialization.json.Json
import okio.buffer
import okio.source

/** Only custom endpoints travel in this file. The active route always stays on the device. */
internal object DohProfiles {
    private const val MAX_BYTES = 128 * 1024L
    private val json = Json { prettyPrint = true }

    fun encode(settings: DohSettings): ByteArray = json.encodeToString(settings.custom).encodeToByteArray()

    fun read(input: InputStream): List<DohServer> = input.source().buffer().use { source ->
        require(!source.request(MAX_BYTES + 1))
        val text = source.readByteArray().decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF")
        json.decodeFromString<List<DohServer>>(text)
    }

    /** Preview and confirm against the same settings. Keep existing profiles on URL conflicts. */
    fun merge(current: DohSettings, records: List<DohServer>): DohSettings {
        var merged = current
        for (record in records) {
            if (merged.custom.size == MAX_CUSTOM) break
            val server = DohServer.create(
                record.name, record.url, record.bootstrapIps.joinToString(","), record.post,
            ) ?: continue
            merged = merged.save(server) ?: merged
        }
        return merged
    }
}
