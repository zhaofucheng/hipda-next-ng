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
        assertEquals("dns.example.com", server.host)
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
    }

    @Test fun publicProvidersUseDistinctEndpointsWithAlibabaFirst() {
        assertEquals(
            listOf(
                "Alibaba" to "https://dns.alidns.com/dns-query",
                "DNSPod" to "https://doh.pub/dns-query",
                "Cloudflare" to "https://1.1.1.1/dns-query",
                "Quad9" to "https://dns.quad9.net/dns-query",
                "Canadian Shield" to "https://private.canadianshield.cira.ca/dns-query",
                "Google" to "https://dns.google/dns-query",
            ),
            DohServer.presets.map { it.name to it.url },
        )
        for (preset in DohServer.presets) {
            assertEquals(preset, DohServer.create(preset.name, preset.url))
        }
    }

    @Test fun newlyBuiltInEndpointRetainsAnExistingAliasAndDoesNotReviveDanglingSelections() {
        val preset = DohServer.presets.single { it.host == "doh.pub" }
        val mine = preset.copy(name = "mochuan")
        val saved = DohSettings(listOf(mine), mine.url).normalized()
        assertEquals(mine, saved.selected)
        assertEquals(listOf(mine), saved.providers.filter { it.url == mine.url })
        val renamed = mine.copy(name = "work")
        assertEquals(renamed, saved.save(renamed, mine)?.normalized()?.selected)
        assertTrue(preset in saved.remove(mine).providers)
        assertNull(DohSettings(selectedUrl = preset.url).normalized().selected)
        assertEquals(preset, DohSettings().select(preset).normalized().selected)
    }

    @Test fun upgradesNeverSilentlySwitchAnEnabledProviderOrMethod() {
        val custom = DohServer("Home", "https://dns.example.org/profile")
        for (old in listOf("cloudflare-dns.com", "dns.quad9.net", "doh.pub", "doh.360.cn")) {
            val legacy = DohSettings(listOf(custom), "https://$old/dns-query")
            assertEquals(DohSettings(listOf(custom)), legacy.normalized())
        }
        val same = DohServer.cloudflare.copy(name = "My DNS")
        val migrated = DohSettings(listOf(same, custom), same.url).normalized()
        assertEquals(listOf(custom), migrated.custom)
        assertEquals(DohServer.cloudflare, migrated.selected)
        val post = same.copy(post = true)
        val legacy = DohSettings(listOf(post), same.url).normalized()
        assertEquals(post, legacy.selected)
        assertEquals(listOf(post), legacy.custom)
        val presetActive = legacy.select(DohServer.cloudflare).normalized()
        assertEquals(DohServer.cloudflare, presetActive.selected)
        assertEquals(post, presetActive.select(post).normalized().selected)
        assertEquals(DohServer.cloudflare, presetActive.remove(post).selected)
        assertEquals(DohSettings(), legacy.remove(post))
        assertNull(legacy.save(DohServer.cloudflare, post))
        assertEquals(custom, DohSettings(listOf(custom), custom.url).normalized().selected)
    }
}
