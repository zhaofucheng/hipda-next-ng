package net.jejer.hipda.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * 参照 `lucaslus/LinDo` `SmartDohDns` 并针对 `www.4d4y.com` 实测增强的零配置防污染直连 DNS：
 * 1. 当「自动直连」关闭时 100% 透传 [Dns.SYSTEM]；
 * 2. 当处于系统 VPN 或显式代理环境时透传系统 DNS（完整保留 Clash/Mihomo `198.18.0.0/15` Fake-IP）；
 * 3. 直连环境下优先尝试系统 DNS，自动识别旁路由可达 Fake-IP 并过滤抢答污染 IP（`0.0.0.0`、`127.x`、`240+` 等）；
 * 4. 当系统 DNS 失败、全为污染 IP 或缺少 IPv4 记录时，自动切换纯 IP HTTPS DoH（阿里 `223.5.5.5` / DNSPod `1.12.12.12`），
 *    带最低 60s TTL 缓存保护（应对 `4d4y.com` DoH 返回 `TTL=1`）并严格执行 **IPv4 优先排序**。
 */
class SmartDohDns internal constructor(
    private val isDirectConnectEnabled: () -> Boolean = { DirectConnectConfig.enabled },
    private val isVpnOrProxyActive: () -> Boolean = { false },
    private val systemLookup: (String) -> List<InetAddress> = { Dns.SYSTEM.lookup(it) },
    private val fakeIpReachabilityProber: (InetAddress) -> Boolean = ::probeTcp443Reachable,
    private val dohResolver: (String) -> DohResult? = ::queryDefaultDohEndpoints,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : Dns {

    internal data class DohResult(
        val addresses: List<InetAddress>,
        val ttlSeconds: Long,
    )

    private data class CachedEntry(
        val addresses: List<InetAddress>,
        val expiresAtMs: Long,
    )

    private data class CachedProbeResult(
        val reachable: Boolean,
        val expiresAtMs: Long,
    )

    private val cacheLock = Any()
    private val dohCache = object : LinkedHashMap<String, CachedEntry>(MAX_CACHE_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedEntry>?): Boolean =
            size > MAX_CACHE_ENTRIES
    }
    private val fakeIpProbeCache = object : LinkedHashMap<String, CachedProbeResult>(MAX_FAKE_IP_PROBE_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedProbeResult>?): Boolean =
            size > MAX_FAKE_IP_PROBE_ENTRIES
    }
    private val inFlightDohLocks = ConcurrentHashMap<String, Any>()

    override fun lookup(hostname: String): List<InetAddress> {
        val host = hostname.trim()
        if (host.isEmpty()) throw UnknownHostException("Empty hostname")

        if (!isDirectConnectEnabled()) {
            return systemLookup(host)
        }

        // Literal IP address: skip DoH and let system parse immediately.
        if (isIpLiteral(host)) {
            return systemLookup(host)
        }

        // Active VPN / proxy: preserve Fake-IP routing and upstream DNS.
        if (runCatching { isVpnOrProxyActive() }.getOrDefault(false)) {
            return sortIpv4First(systemLookup(host))
        }

        val systemAddresses = runCatching { systemLookup(host) }.getOrNull().orEmpty()

        // Transparent soft-router (旁路由) Fake-IP check: short-cached TCP 443 reachability probe.
        val fakeIp = systemAddresses.firstOrNull(::isFakeIpV4)
        if (fakeIp != null && isFakeIpReachableCached(fakeIp)) {
            return systemAddresses
        }

        val cleanSystem = systemAddresses.filterNot(::isPoisonedDirectIp)
        val cleanSystemV4 = cleanSystem.filterIsInstance<Inet4Address>()
        if (cleanSystemV4.isNotEmpty()) {
            return sortIpv4First(cleanSystem)
        }

        // System DNS failed, was poisoned, or returned IPv6-only: consult cached or single-flight DoH.
        readDohCache(host, nowMs())?.let { cached ->
            if (cached.addresses.isNotEmpty()) {
                return sortIpv4First(cached.addresses + cleanSystem).distinct()
            }
            if (cleanSystem.isNotEmpty()) {
                return sortIpv4First(cleanSystem)
            }
            throw UnknownHostException("SmartDohDns negative-cached $host")
        }

        val hostLock = inFlightDohLocks.computeIfAbsent(host) { Any() }
        val resolvedDoh = try {
            synchronized(hostLock) {
                val now = nowMs()
                readDohCache(host, now)?.let { return@synchronized it.addresses }
                val dohResult = runCatching { dohResolver(host) }.getOrNull()
                val cleanDoh = dohResult?.addresses?.filterNot(::isPoisonedDirectIp).orEmpty()
                if (cleanDoh.isNotEmpty()) {
                    val ttlSec = (dohResult?.ttlSeconds ?: MIN_CACHE_TTL_SECONDS)
                        .coerceIn(MIN_CACHE_TTL_SECONDS, MAX_CACHE_TTL_SECONDS)
                    synchronized(cacheLock) {
                        dohCache[host] = CachedEntry(cleanDoh, now + ttlSec * 1_000L)
                    }
                } else {
                    synchronized(cacheLock) {
                        dohCache[host] = CachedEntry(emptyList(), now + NEGATIVE_CACHE_TTL_MS)
                    }
                }
                cleanDoh
            }
        } finally {
            inFlightDohLocks.remove(host, hostLock)
        }

        if (resolvedDoh.isNotEmpty()) {
            return sortIpv4First(resolvedDoh + cleanSystem).distinct()
        }

        if (cleanSystem.isNotEmpty()) {
            return sortIpv4First(cleanSystem)
        }
        throw UnknownHostException("SmartDohDns failed to resolve $host")
    }

    fun clearCache() {
        synchronized(cacheLock) {
            dohCache.clear()
            fakeIpProbeCache.clear()
        }
        inFlightDohLocks.clear()
    }

    private fun readDohCache(host: String, now: Long): CachedEntry? = synchronized(cacheLock) {
        val entry = dohCache[host] ?: return@synchronized null
        if (entry.expiresAtMs <= now) {
            dohCache.remove(host)
            null
        } else {
            entry
        }
    }

    private fun isFakeIpReachableCached(addr: InetAddress): Boolean {
        val key = addr.hostAddress ?: return false
        val now = nowMs()
        synchronized(cacheLock) {
            val cached = fakeIpProbeCache[key]
            if (cached != null && cached.expiresAtMs > now) {
                return cached.reachable
            }
        }
        val reachable = runCatching { fakeIpReachabilityProber(addr) }.getOrDefault(false)
        synchronized(cacheLock) {
            fakeIpProbeCache[key] = CachedProbeResult(reachable, now + FAKE_IP_PROBE_TTL_MS)
        }
        return reachable
    }

    companion object {
        internal const val MIN_CACHE_TTL_SECONDS: Long = 60L
        internal const val MAX_CACHE_TTL_SECONDS: Long = 300L
        internal const val NEGATIVE_CACHE_TTL_MS: Long = 10_000L
        internal const val FAKE_IP_PROBE_TTL_MS: Long = 30_000L
        internal const val MAX_CACHE_ENTRIES: Int = 128
        private const val MAX_FAKE_IP_PROBE_ENTRIES: Int = 32
        private const val FAKE_IP_PROBE_TIMEOUT_MS: Int = 500

        private val DOH_ENDPOINTS = listOf(
            "https://223.5.5.5/resolve",
            "https://1.12.12.12/resolve",
        )

        private val json = Json { ignoreUnknownKeys = true }

        private val bootstrapClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .dns(Dns.SYSTEM)
                .connectTimeout(2500, TimeUnit.MILLISECONDS)
                .readTimeout(2500, TimeUnit.MILLISECONDS)
                .callTimeout(3500, TimeUnit.MILLISECONDS)
                .retryOnConnectionFailure(false)
                .build()
        }

        fun create(context: Context): SmartDohDns {
            val appContext = context.applicationContext ?: context
            return SmartDohDns(
                isDirectConnectEnabled = { DirectConnectConfig.enabled },
                isVpnOrProxyActive = { detectAndroidVpnOrProxy(appContext) },
            )
        }

        internal fun sortIpv4First(addresses: List<InetAddress>): List<InetAddress> {
            if (addresses.size <= 1) return addresses
            val v4 = ArrayList<InetAddress>(addresses.size)
            val others = ArrayList<InetAddress>(addresses.size)
            for (addr in addresses) {
                if (addr is Inet4Address) v4.add(addr) else others.add(addr)
            }
            return v4 + others
        }

        internal fun isFakeIpV4(addr: InetAddress): Boolean {
            if (addr !is Inet4Address) return false
            val b = addr.address
            val o0 = b[0].toInt() and 0xFF
            val o1 = b[1].toInt() and 0xFF
            return o0 == 198 && (o1 == 18 || o1 == 19)
        }

        internal fun isPoisonedDirectIp(addr: InetAddress): Boolean {
            if (addr.isAnyLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress || addr.isMulticastAddress) {
                return true
            }
            if (addr is Inet4Address) {
                val b = addr.address
                val o0 = b[0].toInt() and 0xFF
                if (isFakeIpV4(addr)) return true
                if (o0 == 0 || o0 >= 240) return true
            }
            return false
        }

        private fun isIpLiteral(host: String): Boolean {
            if (host.contains(':')) return true
            return host.all { it in '0'..'9' || it == '.' }
        }

        private fun detectAndroidVpnOrProxy(context: Context): Boolean {
            if (!System.getProperty("http.proxyHost").isNullOrBlank() ||
                !System.getProperty("https.proxyHost").isNullOrBlank() ||
                !System.getProperty("socksProxyHost").isNullOrBlank()
            ) {
                return true
            }
            return runCatching {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                    ?: return@runCatching false
                if (cm.defaultProxy != null) return@runCatching true
                val active = cm.activeNetwork ?: return@runCatching false
                val caps = cm.getNetworkCapabilities(active) ?: return@runCatching false
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            }.getOrDefault(false)
        }

        private fun probeTcp443Reachable(addr: InetAddress): Boolean = runCatching {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(addr, 443), FAKE_IP_PROBE_TIMEOUT_MS)
            }
            true
        }.getOrDefault(false)

        private fun queryDefaultDohEndpoints(hostname: String): DohResult? {
            for (endpoint in DOH_ENDPOINTS) {
                val res = runCatching { querySingleDohEndpoint(endpoint, hostname) }.getOrNull()
                if (res != null && res.addresses.isNotEmpty()) return res
            }
            return null
        }

        internal fun querySingleDohEndpoint(endpoint: String, hostname: String): DohResult? {
            val url = endpoint.toHttpUrl().newBuilder()
                .addQueryParameter("name", hostname)
                .addQueryParameter("type", "A")
                .build()
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/dns-json")
                .get()
                .build()
            bootstrapClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body.string()
                return parseDohJson(body)
            }
        }

        internal fun parseDohJson(rawJson: String): DohResult? {
            val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return null
            val answers = root["Answer"]?.jsonArray ?: return null
            val addresses = mutableListOf<InetAddress>()
            var minTtl = Long.MAX_VALUE
            for (item in answers) {
                val obj = item.jsonObject
                val type = obj["type"]?.jsonPrimitive?.intOrNull ?: continue
                if (type != 1 && type != 28) continue // A or AAAA
                val data = obj["data"]?.jsonPrimitive?.content?.trim().orEmpty()
                if (data.isEmpty()) continue
                val parsed = runCatching { InetAddress.getByName(data) }.getOrNull() ?: continue
                addresses.add(parsed)
                val ttl = obj["TTL"]?.jsonPrimitive?.intOrNull?.toLong()
                if (ttl != null && ttl > 0 && ttl < minTtl) minTtl = ttl
            }
            if (addresses.isEmpty()) return null
            val effectiveTtl = if (minTtl == Long.MAX_VALUE) MIN_CACHE_TTL_SECONDS else minTtl
            return DohResult(addresses = addresses, ttlSeconds = effectiveTtl)
        }
    }
}
