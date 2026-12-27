package net.jejer.hipda.data.settings

import org.junit.Assert.*
import org.junit.Test

class DohSettingsTest {
    @Test fun validatesCustomEndpointsWithoutAcceptingPrivateOrAmbiguousHosts() {
        val bad = listOf(
            "http://dns.example.com", "https:///dns.example.com", "https://dns.local",
            "https://127.1", "https://0177.0.0.1", "https://[::1]", "https://192.168.0.1",
            "https://user:pass@host.com", "https://host.com/q?a=1", "https://host.com/#key",
            "https://198.18.0.1", "https://[fc00::1]", "https://10.0.0.2", "https://0x7f.0.0.1",
        )
        bad.forEach { assertNull(it, DohServer.create("", it)) }
        val url = "https://DNS.Example.com:8443/custom/personal"
        val server = requireNotNull(DohServer.create("", url, "1.1.1.1， 8.8.8.8 1.1.1.1", true))
        assertEquals("dns.example.com", server.displayName)
        assertEquals("https://dns.example.com:8443/custom/personal", server.url)
        assertEquals(listOf("1.1.1.1", "8.8.8.8"), server.bootstrapIps)
        assertFalse(server.toString().contains("personal"))
        assertFalse(DohSettings(listOf(server), server.url).toString().contains("personal"))
        listOf("dns.example.com", "0.0.0.0", "1.1.1.1,::1", "100.64.1.2").forEach {
            assertNull(it, DohServer.create("", url, it))
        }
        assertNotNull(DohServer.create("", url, "2606:4700:4700::1111"))
    }

    @Test fun serviceEditsDoNotSilentlyChangeActiveResolver() {
        val server = requireNotNull(DohServer.create("Mine", "https://example.com/path"))
        val saved = requireNotNull(DohSettings().save(server))
        assertNull(saved.selected)
        assertNull(saved.save(server))
        assertNull(saved.save(DohServer.presets.first()))
        val active = saved.select(server)
        val renamed = server.copy(name = "Other")
        assertEquals(renamed, active.save(renamed, server)?.selected)
        assertNull(requireNotNull(active.save(server.copy(post = true), server)).selected)
        assertEquals(DohSettings(), active.remove(server))
        assertNull(active.select(server.copy(url = "https://unknown.com/")).normalized().selected)
        assertEquals(6, DohServer.presets.distinctBy { it.url }.size)
    }
}
