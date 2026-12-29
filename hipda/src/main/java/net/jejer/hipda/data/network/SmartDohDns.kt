package net.jejer.hipda.data.network

import android.content.Context
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.UnknownHostException
import java.util.concurrent.FutureTask
import java.util.concurrent.ExecutionException
import java.net.Proxy
import java.io.IOException
import java.util.concurrent.TimeUnit
import net.jejer.hipda.data.settings.DirectConnectMode
import net.jejer.hipda.data.settings.DohServer
import okhttp3.Call
import okhttp3.Dns
import okhttp3.EventListener
import okhttp3.Protocol
import okhttp3.dnsoverhttps.DnsOverHttps
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

/** Resolve locally first. Never replace VPN, proxy, DNS64 or reachable fake-IP routes. */
class SmartDohDns internal constructor(
    private val isDirectConnectEnabled: () -> Boolean = { DirectConnectConfig.enabled },
    private val isVpnOrProxyActive: () -> Boolean = { false },
    private val ipv4Only: () -> Boolean = { DirectConnectConfig.mode == DirectConnectMode.IPV4_ONLY },
    private val systemLookup: (String) -> List<InetAddress> = { Dns.SYSTEM.lookup(it) },
    private val fakeIpReachabilityProber: (InetAddress) -> Boolean = ::probeTcp443Reachable,
    private val dohResolver: (String) -> DohResult? = ::queryDefaultDohEndpoints,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val forumRoute: () -> ForumDnsRoute? = { null },
    private val allowIpv4FilterWhenPaused: () -> Boolean = { false },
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
    private val inFlight = mutableMapOf<String, FutureTask<CachedEntry>>()
    private data class Failure(val ipv4: Boolean, val count: Int, val until: Long)
    private val failures = object : LinkedHashMap<String, Failure>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Failure>?) = size > MAX_CACHE_ENTRIES
    }
    private var generation = 0L

    override fun lookup(hostname: String): List<InetAddress> {
        val host = hostname.trim().lowercase()
        if (host.isEmpty()) throw UnknownHostException("Empty hostname")
        val route = forumRoute()
        // Coil follows external redirects on this same client. Keep every third-party host on system DNS.
        if (route != null && !route.isForumHost(host)) return systemLookup(host)
        if (!isDirectConnectEnabled() || isIpLiteral(host)) return systemLookup(host)
        if (isVpnOrProxyActive()) {
            val sys = systemLookup(host)
            return if (ipv4Only() && allowIpv4FilterWhenPaused()) sys.forMode(true) else sys
        }
        if (route?.handles(host) == true) return route.lookup(host)

        val system = try { systemLookup(host) } catch (_: UnknownHostException) { emptyList() }
        val fakeIp = system.firstOrNull(::isFakeIpV4)
        if (fakeIp != null && isFakeIpReachableCached(fakeIp)) return system
        val clean = system.filterNot(::isPoisonedDirectIp)
        val failure = synchronized(cacheLock) { failures[host]?.takeIf { it.until > nowMs() && it.count >= 2 } }
        val resolved = if (clean.isEmpty() || failure != null) {
            (resolveDoh(host) + clean).distinct()
        } else clean
        if (resolved.isEmpty()) throw UnknownHostException("SmartDohDns failed to resolve $host")
        if (ipv4Only()) return resolved.forMode(true)
        return interleave(resolved, preferV4 = failure?.ipv4 != true)
    }

    // Dns.lookup is synchronous. The winner runs outside the lock, other calls await the same result.
    private fun resolveDoh(host: String): List<InetAddress> {
        val task = synchronized(cacheLock) {
            dohCache[host]?.takeIf { it.expiresAtMs > nowMs() }?.let { return it.addresses }
            inFlight.getOrPut(host) {
                FutureTask {
                    val result = try { dohResolver(host) } catch (_: IOException) { null }
                    val addresses = result?.addresses.orEmpty().filterNot(::isPoisonedDirectIp)
                    val ttl = if (addresses.isEmpty()) NEGATIVE_CACHE_TTL_MS else
                        (result?.ttlSeconds ?: MIN_CACHE_TTL_SECONDS).coerceIn(MIN_CACHE_TTL_SECONDS, MAX_CACHE_TTL_SECONDS) * 1_000L
                    CachedEntry(addresses, nowMs() + ttl)
                }
            }
        }
        task.run()
        return try {
            val entry = task.get()
            synchronized(cacheLock) {
                // An old network's result must never repopulate a cleared cache.
                if (inFlight.remove(host, task)) dohCache[host] = entry
            }
            entry.addresses
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw UnknownHostException(host).apply { initCause(e) }
        } catch (e: ExecutionException) {
            synchronized(cacheLock) { inFlight.remove(host, task) }
            throw UnknownHostException(host).apply { initCause(e.cause) }
        }
    }

    internal fun recordConnection(host: String, address: InetAddress, success: Boolean) {
        synchronized(cacheLock) {
            if (success) {
                failures.remove(host)
                return
            }
            val now = nowMs()
            val v4 = address is Inet4Address
            val previous = failures[host]?.takeIf { it.until > now && it.ipv4 == v4 }
            failures[host] = Failure(v4, (previous?.count ?: 0) + 1, now + 90_000L)
        }
    }

    // One listener per call. Redirects can change the host and fast fallback can race several IPs.
    internal fun connectionListener(): EventListener = object : EventListener() {
        private var host = ""
        private var route: ForumDnsRoute? = null
        private var remaining = mutableSetOf<InetAddress>()
        private var lastFailed: InetAddress? = null
        private var epoch = -1L

        @Synchronized
        override fun dnsStart(call: Call, domainName: String) {
            host = domainName
            route = forumRoute()
            epoch = synchronized(cacheLock) { generation }
            remaining.clear()
            lastFailed = null
        }

        @Synchronized
        override fun dnsEnd(call: Call, domainName: String, inetAddressList: List<InetAddress>) {
            if (domainName == host && route?.isForumHost(host) != false) remaining.addAll(inetAddressList)
        }

        @Synchronized
        override fun connectFailed(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy, protocol: Protocol?, ioe: IOException) {
            if (proxy == Proxy.NO_PROXY && ioe.isRouteFailure() && remaining.remove(inetSocketAddress.address)) {
                lastFailed = inetSocketAddress.address
            }
        }

        @Synchronized
        override fun connectEnd(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy, protocol: Protocol?) {
            if (proxy != Proxy.NO_PROXY || inetSocketAddress.address !in remaining) return
            remaining.clear()
            lastFailed = null
            synchronized(cacheLock) {
                if (generation == epoch) recordConnection(host, inetSocketAddress.address, true)
            }
        }

        @Synchronized
        override fun callFailed(call: Call, ioe: IOException) {
            val address = lastFailed ?: return
            if (call.isCanceled() || remaining.isNotEmpty() || !isDirectConnectEnabled() || !ioe.isRouteFailure()) return
            synchronized(cacheLock) {
                if (generation != epoch || route !== forumRoute()) return
                val selected = route?.takeIf { it.handles(host) }
                if (selected != null) selected.onUnreachable(host) else recordConnection(host, address, false)
            }
        }
    }

    fun clearCache() {
        synchronized(cacheLock) {
            generation++
            dohCache.clear()
            fakeIpProbeCache.clear()
            inFlight.clear()
            failures.clear()
        }
    }

    private fun isFakeIpReachableCached(addr: InetAddress): Boolean {
        val key = addr.hostAddress ?: return false
        val now = nowMs()
        val start = synchronized(cacheLock) {
            val cached = fakeIpProbeCache[key]
            if (cached != null && cached.expiresAtMs > now) {
                return cached.reachable
            }
            generation
        }
        val reachable = runCatching { fakeIpReachabilityProber(addr) }.getOrDefault(false)
        synchronized(cacheLock) {
            if (start == generation) fakeIpProbeCache[key] = CachedProbeResult(reachable, now + FAKE_IP_PROBE_TTL_MS)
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
                isVpnOrProxyActive = {
                    val pause = networkPause(appContext)
                    pause == DohPause.PROXY || pause == DohPause.PRIVATE_DNS || pause == DohPause.IPV6_ONLY ||
                        (pause != null && ForumDoh.route?.config?.selected != null)
                },
                forumRoute = { ForumDoh.route },
                allowIpv4FilterWhenPaused = {
                    val pause = networkPause(appContext)
                    pause == DohPause.PRIVATE_DNS
                },
            )
        }

        internal fun interleave(addresses: List<InetAddress>, preferV4: Boolean = true): List<InetAddress> {
            val (first, second) = addresses.partition { (it is Inet4Address) == preferV4 }
            if (first.isEmpty() || second.isEmpty()) return addresses
            return buildList(addresses.size) {
                repeat(maxOf(first.size, second.size)) { i ->
                    first.getOrNull(i)?.let(::add)
                    second.getOrNull(i)?.let(::add)
                }
            }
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

        internal fun probeTcp443Reachable(addr: InetAddress): Boolean = runCatching {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(addr, 443), FAKE_IP_PROBE_TIMEOUT_MS)
            }
            true
        }.getOrDefault(false)

        private fun resolver(url: String, vararg bootstrap: String): Dns = DnsOverHttps.Builder()
            .client(bootstrapClient)
            .url(url.toHttpUrl())
            .includeIPv6(true)
            .bootstrapDnsHosts(bootstrap.map(InetAddress::getByName))
            .build()

        private val cachedDohResolvers: List<Dns> by lazy {
            DOH_ENDPOINTS.map { (endpoint, ips) -> resolver(endpoint, *ips) }
        }

        private fun queryDefaultDohEndpoints(hostname: String): DohResult? {
            for (doh in cachedDohResolvers) {
                val addresses = try {
                    doh.lookup(hostname).filterNot(::isPoisonedDirectIp)
                } catch (_: IOException) { continue }
                if (addresses.isNotEmpty()) return DohResult(addresses, MIN_CACHE_TTL_SECONDS)
            }
            return null
        }

        private val DOH_ENDPOINTS = listOf(
            DohServer.ali.url to arrayOf("223.5.5.5", "223.6.6.6"),
            DohServer.dnspod.url to arrayOf("119.29.29.29"),
            DohServer.cloudflare.url to arrayOf("1.1.1.1", "1.0.0.1"),
        )
    }
}
