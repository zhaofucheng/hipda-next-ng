package net.jejer.hipda.data.settings

import java.net.InetAddress
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Serializable
data class DohServer(
    val name: String,
    val url: String,
    val bootstrapIps: List<String> = emptyList(),
    val post: Boolean = false,
) {
    val host: String get() = url.toHttpUrl().host
    val displayName: String get() = name.ifBlank { host }
    val isPreset: Boolean get() = presets.any { it.url == url }

    // A custom endpoint path may contain a personal identifier.
    override fun toString() = "DohServer(host=" + url.toHttpUrlOrNull()?.host + ")"

    companion object {
        internal val ali = DohServer("阿里公共 DNS", "https://dns.alidns.com/dns-query")
        internal val dnsPod = DohServer("腾讯 DNSPod", "https://doh.pub/dns-query")
        val presets = listOf(
            ali,
            dnsPod,
            DohServer("360 安全 DNS", "https://doh.360.cn/dns-query"),
            DohServer("Cloudflare", "https://cloudflare-dns.com/dns-query"),
            DohServer("Google Public DNS", "https://dns.google/dns-query"),
            DohServer("Quad9", "https://dns.quad9.net/dns-query"),
        )

        fun create(name: String, url: String, bootstrapIps: String = "", post: Boolean = false): DohServer? {
            val label = name.trim()
            val raw = url.trim()
            if (label.length > 48 || label.any { it.isISOControl() } || raw.length > 2048 || bootstrapIps.length > 512) return null
            if (!raw.startsWith("https://", ignoreCase = true) || raw.getOrNull(8) == '/' ||
                raw.any { it.isISOControl() || it.isWhitespace() || it == '\\' } ||
                '@' in raw.substring(8).substringBefore('/')
            ) return null
            val parsed = raw.toHttpUrlOrNull() ?: return null
            if (parsed.query != null || parsed.fragment != null || parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return null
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
) {
    val selected: DohServer? get() = selectedUrl?.let { url ->
        DohServer.presets.firstOrNull { it.url == url } ?: custom.firstOrNull { it.url == url }
    }

    override fun toString() = "DohSettings(count=" + custom.size + ", selected=" + selected + ")"

    fun normalized(): DohSettings {
        val valid = custom.take(MAX_CUSTOM).mapNotNull { server ->
            DohServer.create(server.name, server.url, server.bootstrapIps.joinToString(","), server.post)
        }.filterNot { it.isPreset }.distinctBy { it.url }
        val cleaned = copy(custom = valid)
        return cleaned.select(cleaned.selected)
    }

    fun select(server: DohServer?) = copy(selectedUrl = server?.url)

    fun save(server: DohServer, replacing: DohServer? = null): DohSettings? {
        if (server.isPreset || custom.any { it != replacing && it.url == server.url }) return null
        if (replacing == null) return if (custom.size < MAX_CUSTOM) copy(custom = custom + server) else null
        if (replacing !in custom) return null
        val changed = replacing.url == selectedUrl && replacing.copy(name = server.name) != server
        return copy(
            custom = custom.map { if (it == replacing) server else it },
            selectedUrl = if (changed) null else selectedUrl,
        )
    }

    fun remove(server: DohServer) = copy(
        custom = custom - server,
        selectedUrl = selectedUrl?.takeUnless { it == server.url },
    )

}

private const val MAX_CUSTOM = 16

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
