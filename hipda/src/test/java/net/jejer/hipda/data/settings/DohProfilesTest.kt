package net.jejer.hipda.data.settings

import org.junit.Assert.*
import org.junit.Test

class DohProfilesTest {
    private val mine = DohServer("mochuan", "https://example.org/private/path", listOf("1.1.1.1"), post = true)
    private val current = DohSettings(custom = listOf(mine)).select(mine)

    @Test fun roundTripOnlyExportsProfilesAndPreservesAdvancedOptions() {
        val data = DohProfiles.encode(current)
        assertFalse(data.decodeToString().contains("selected"))
        val records = DohProfiles.read(data.inputStream())
        assertEquals(listOf(mine), records)
        val restored = DohProfiles.merge(DohSettings(), records)
        assertEquals(listOf(mine), restored.custom)
        assertNull(restored.selected)
        assertEquals(current, DohProfiles.merge(current, records))
    }

    @Test fun mergeValidatesAndDeduplicatesWithoutOverwritingOrActivating() {
        val records = DohProfiles.read(
            """[
                {"name":"conflict","url":"https://EXAMPLE.org:443/private/path"},
                {"url":"https://1.1.1.1/dns-query"},
                {"url":"http://example.org/query"},
                {"url":"https://127.0.0.1/query"},
                {"url":"https://example.org/query","bootstrapIps":["192.168.0.1"]},
                {"url":"https://example.org/query","name":"other"},
                {"url":"https://example.org/query","name":"duplicate"}
            ]""".byteInputStream(),
        )
        val merged = DohProfiles.merge(current, records)
        assertEquals(listOf(mine, DohServer("other", "https://example.org/query")), merged.custom)
        assertEquals(mine, merged.selected)
        val extra = (1..25).map { mine.copy(url = "https://example.org/$it") }
        assertEquals(MAX_CUSTOM, DohProfiles.merge(merged, extra).custom.size)
    }

    @Test fun invalidOrOversizeFilesCannotChangeSettings() {
        for (content in listOf("{", "{}", "[null]", "[{\"url\":false}]", "[]" + " ".repeat(131072))) {
            assertThrows(IllegalArgumentException::class.java) { DohProfiles.read(content.byteInputStream()) }
        }
    }
}
