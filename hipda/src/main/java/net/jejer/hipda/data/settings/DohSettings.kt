package net.jejer.hipda.data.settings

import java.net.InetAddress
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Serializable
data class DohServer(
    val name: String = "",
    val url: String,
    val bootstrapIps: List<String> = emptyList(),
    val post: Boolean = false,
) {
    val host: String get() = url.toHttpUrl().host
    internal fun sameEndpoint(other: DohServer): Boolean =
        url == other.url && post == other.post && bootstrapIps == other.bootstrapIps

    // A custom endpoint path may contain a personal identifier.
    override fun toString() = "DohServer(host=" + url.toHttpUrlOrNull()?.host + ")"

    companion object {
        internal val cloudflare = DohServer("Cloudflare", "https://1.1.1.1/dns-query")
        internal val ali = DohServer("Alibaba", "https://dns.alidns.com/dns-query")
        internal val dnspod = DohServer("DNSPod", "https://doh.pub/dns-query")
        private val google = DohServer("Google", "https://dns.google/dns-query")
        // Only these endpoints existed before selections explicitly distinguished presets from custom profiles.
        internal val legacyPresets = listOf(ali, cloudflare, google)
        val presets = listOf(
            ali,
            dnspod,
            cloudflare,
            DohServer("Quad9", "https://dns.quad9.net/dns-query"),
            DohServer("Canadian Shield", "https://private.canadianshield.cira.ca/dns-query"),
            google,
        )

        fun create(name: String, url: String, bootstrapIps: String = "", post: Boolean = false): DohServer? {
            val label = name.trim()
            val raw = url.trim()
            if (label.length > 48 || label.any { it.isISOControl() || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' } ||
                raw.length > 2048 || bootstrapIps.length > 512
            ) return null
            if (!raw.startsWith("https://", ignoreCase = true) || raw.getOrNull(8) == '/' ||
                raw.any { it.isISOControl() || it.isWhitespace() || it == '\\' } ||
                '@' in raw.substring(8).substringBefore('/')
            ) return null
            val parsed = raw.toHttpUrlOrNull() ?: return null
            if (parsed.query != null || parsed.fragment != null || parsed.username.isNotEmpty() ||
                parsed.password.isNotEmpty() || parsed.toString().length > 2048
            ) return null
            val literal = numericAddress(parsed.host)
            if (literal != null) {
                if (!literal.isPublicDohAddress() || bootstrapIps.isNotBlank()) return null
            } else if (!isDohDomain(parsed.host)) return null
            val ips = bootstrapIps.split(Regex("[,，\\s]+")).filter { it.isNotEmpty() }.distinct()
            if (ips.size > 8 || ips.any { numericAddress(it)?.isPublicDohAddress() != true }) return null
            return DohServer(label, parsed.toString(), ips, post)
        }
    }
}

@Serializable
data class DohSettings(
    val custom: List<DohServer> = emptyList(),
    val selectedUrl: String? = null,
    // Older versions stored only the URL. A custom POST/bootstrapped endpoint can share a preset URL.
    private val selectedPreset: Boolean = false,
) {
    val selected: DohServer? get() = selectedUrl?.let { url ->
        if (selectedPreset) DohServer.presets.firstOrNull { it.url == url }
        else custom.firstOrNull { it.url == url } ?: DohServer.legacyPresets.firstOrNull { it.url == url }
    }

    // A newly introduced preset may already be saved with a personal label. Keep that profile editable.
    val providers: List<DohServer> get() = DohServer.presets.filterNot { preset ->
        custom.any(preset::sameEndpoint)
    } + custom

    override fun toString() = "DohSettings(count=" + custom.size + ", selected=" + selected + ")"

    fun normalized(): DohSettings {
        val valid = custom.take(MAX_CUSTOM).mapNotNull { server ->
            DohServer.create(server.name, server.url, server.bootstrapIps.joinToString(","), server.post)
        }.filterNot { server -> DohServer.legacyPresets.any(server::sameEndpoint) }.distinctBy { it.url }
        val active = selected?.let { server ->
            valid.firstOrNull(server::sameEndpoint) ?: DohServer.presets.firstOrNull(server::sameEndpoint)
        }
        return DohSettings(custom = valid).select(active)
    }

    fun select(server: DohServer?) = copy(
        selectedUrl = server?.url,
        selectedPreset = server != null && server !in custom && server in DohServer.presets,
    )

    fun save(server: DohServer, replacing: DohServer? = null): DohSettings? {
        if (custom.any { it != replacing && it.url == server.url }) return null
        if (replacing?.sameEndpoint(server) != true && DohServer.presets.any(server::sameEndpoint)) return null
        if (replacing == null) return if (custom.size < MAX_CUSTOM) copy(custom = custom + server) else null
        if (replacing !in custom) return null
        val changed = replacing == selected && !replacing.sameEndpoint(server)
        val updated = copy(custom = custom.map { if (it == replacing) server else it })
        return if (changed) updated.select(null) else updated
    }

    fun remove(server: DohServer): DohSettings {
        val updated = copy(custom = custom - server)
        return if (server == selected) updated.select(null) else updated
    }
}

internal const val MAX_CUSTOM = 16

internal fun isDohDomain(host: String): Boolean =
    host.length <= 253 && '.' in host && host.substringAfterLast('.').any { it in 'a'..'z' } &&
        host.split('.').all { label ->
            label.length in 1..63 && !label.startsWith('-') && !label.endsWith('-') &&
                label.all { it in 'a'..'z' || it in '0'..'9' || it == '-' }
        } && !host.substringAfterLast('.').startsWith("0x") &&
        listOf(".local", ".lan", ".localhost", ".internal", ".home.arpa", ".onion").none { host.endsWith(it) }

// Never pass an unvalidated hostname to getByName from a settings screen.
private fun numericAddress(raw: String): InetAddress? {
    if (':' in raw) {
        if (raw.any { it !in "0123456789abcdefABCDEF:." } || "https://[$raw]/".toHttpUrlOrNull() == null) return null
    } else {
        val parts = raw.split('.')
        if (parts.size != 4 || parts.any { it.toIntOrNull() !in 0..255 || it.toInt().toString() != it }) return null
    }
    return runCatching { InetAddress.getByName(raw) }.getOrNull()
}

internal fun InetAddress.isPublicDohAddress(): Boolean {
    if (isAnyLocalAddress || isLoopbackAddress || isLinkLocalAddress || isSiteLocalAddress || isMulticastAddress) return false
    val bytes = address
    val a = bytes[0].toInt() and 255
    val b = bytes[1].toInt() and 255
    val c = bytes[2].toInt() and 255
    if (bytes.size == 16) {
        return a in 0x20..0x3f && !(a == 0x20 && b == 1 && c == 0x0d && bytes[3] == 0xb8.toByte())
    }
    return a in 1..223 && !(a == 100 && b in 64..127) &&
        !(a == 198 && (b in 18..19 || b == 51 && c == 100)) &&
        !(a == 192 && b == 0 && (c == 0 || c == 2)) && !(a == 203 && b == 0 && c == 113)
}
