package net.jejer.hipda.data.network

import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runInterruptible
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.DirectConnectMode
import net.jejer.hipda.data.settings.DohServer
import net.jejer.hipda.data.settings.isDohDomain
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal enum class DohPause { OFFLINE, PROXY, PRIVATE_DNS, IPV6_ONLY, UNKNOWN, FAKE_IP }

internal data class DohStatus(
    val generation: Long = 0,
    val paused: DohPause? = null,
    val fallbackHosts: Set<String> = emptySet(),
    val failedHosts: Set<String> = emptySet(),
    // Selecting an endpoint changes the live route, but completed tests still describe this network.
    val environmentGeneration: Long = generation,
) {
    fun nextRoute(paused: DohPause?, environmentChanged: Boolean) = DohStatus(
        generation = generation + 1,
        paused = paused,
        environmentGeneration = if (environmentChanged || this.paused != paused) generation + 1 else environmentGeneration,
    )
}

internal data class ForumNetworkConfig(
    val server: String,
    val mode: DirectConnectMode,
    val selected: DohServer?,
) {
    constructor(settings: AppSettings) : this(
        settings.forumServer,
        settings.directConnectMode,
        settings.doh.selected?.copy(name = ""),
    )
}

internal object ForumDoh {
    private val state = MutableStateFlow(DohStatus(paused = DohPause.UNKNOWN))
    val status = state.asStateFlow()

    @Volatile
    var route: ForumDnsRoute? = null
        private set

    fun targets(forumServer: String): List<String> {
        val url = forumServer.toHttpUrlOrNull() ?: return emptyList()
        if (!url.isHttps || !isDohDomain(url.host) || url.username.isNotEmpty() || url.password.isNotEmpty() ||
            url.query != null || url.fragment != null
        ) return emptyList()
        return if (url == AppSettings.DEFAULT_FORUM_SERVER.toHttpUrl()) {
            listOf(url.host, "img02.4d4y.com")
        } else listOf(url.host)
    }

    @Synchronized
    fun reset(config: ForumNetworkConfig, paused: DohPause?, networkChanged: Boolean = true) {
        val old = route
        val environmentChanged = networkChanged || old == null || old.config.server != config.server ||
            old.config.mode != config.mode
        val next = state.value.nextRoute(paused, environmentChanged)
        route = ForumDnsRoute(config, next.generation, state)
        state.value = next
        old?.close()
    }

    suspend fun measure(settings: AppSettings, endpoint: DohServer?, host: String): DohMeasurement {
        val current = route
        if (current == null || current.config != ForumNetworkConfig(settings) ||
            endpoint != null && endpoint !in DohServer.presets && endpoint !in settings.doh.custom ||
            !runInterruptible(Dispatchers.IO) { current.canTest(host) }
        ) return DohMeasurement(error = DohError.CHANGED)
        val result = measureConnection(current.config, endpoint, host)
        return if (current.isActive()) result else DohMeasurement(error = DohError.CHANGED)
    }
}

/** A route and all of its mutable DNS state are scoped to one network and one effective selection. */
internal class ForumDnsRoute(
    val config: ForumNetworkConfig,
    private val generation: Long,
    private val state: MutableStateFlow<DohStatus>,
    private val system: Dns = Dns.SYSTEM,
    private val reachable: (InetAddress) -> Boolean = SmartDohDns.Companion::probeTcp443Reachable,
    private val nowMs: () -> Long = { TimeUnit.NANOSECONDS.toMillis(System.nanoTime()) },
    private val resolve: ((String) -> List<InetAddress>)? = null,
) : AutoCloseable {
    private val hosts = ForumDoh.targets(config.server)
    private val ipv4Only = config.mode == DirectConnectMode.IPV4_ONLY
    private val resolver = lazy { DohResolver(requireNotNull(config.selected), ipv4Only) }
    private val cooldown = ConcurrentHashMap<String, Long>()
    private val routerChecks = hosts.associateWith { host ->
        lazy {
            val addresses = try {
                system.awaitAddresses(host, 250)
            } catch (_: IOException) {
                emptyList()
            }
            if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
            if (addresses.firstOrNull(SmartDohDns::isFakeIpV4)?.let(reachable) == true) {
                state.update { if (it.generation == generation) it.copy(paused = DohPause.FAKE_IP) else it }
            }
        }
    }

    fun isActive(): Boolean = state.value.let {
        it.generation == generation && it.paused == null && config.mode != DirectConnectMode.SYSTEM
    }

    fun isForumHost(host: String) = host in hosts

    fun handles(host: String) = config.selected != null && isForumHost(host) && config.mode != DirectConnectMode.SYSTEM

    // Check for a soft router once per target, without blocking every lookup on slow system DNS.
    fun canTest(host: String): Boolean {
        if (!isActive()) return false
        routerChecks[host]?.value ?: return false
        return isActive() && !Thread.currentThread().isInterrupted
    }

    fun lookup(host: String): List<InetAddress> {
        if (!canTest(host)) {
            if (state.value.generation != generation || Thread.currentThread().isInterrupted) throw InterruptedIOException()
            return system.lookup(host)
        }
        if ((cooldown[host] ?: Long.MIN_VALUE) <= nowMs()) {
            try {
                val addresses = resolve?.invoke(host) ?: resolver.value.lookup(host)
                if (!isActive()) throw InterruptedIOException()
                cooldown.remove(host)
                updateResult(host)
                return addresses
            } catch (e: IOException) {
                if (!isActive() || e is InterruptedIOException && e !is SocketTimeoutException) throw e
                if (!e.isRouteFailure()) {
                    updateResult(host, failed = true)
                    throw e
                }
                onUnreachable(host)
            }
        }
        val clean = system.lookup(host).filterNot(SmartDohDns::isPoisonedDirectIp)
        return clean.ifEmpty { throw UnknownHostException(host) }.forMode(ipv4Only)
    }

    fun onUnreachable(host: String) {
        if (!handles(host) || !isActive()) return
        cooldown[host] = nowMs() + 30_000
        updateResult(host, fallback = true)
    }

    private fun updateResult(host: String, fallback: Boolean = false, failed: Boolean = false) {
        state.update {
            if (it.generation != generation ||
                (host in it.fallbackHosts) == fallback && (host in it.failedHosts) == failed
            ) it else it.copy(
                fallbackHosts = if (fallback) it.fallbackHosts + host else it.fallbackHosts - host,
                failedHosts = if (failed) it.failedHosts + host else it.failedHosts - host,
            )
        }
    }

    override fun close() {
        if (resolver.isInitialized()) resolver.value.close()
    }
}

internal fun IOException.isRouteFailure(): Boolean =
    (this is SocketTimeoutException || this is ConnectException || this is NoRouteToHostException) &&
        suppressed.all { it is IOException && it.isRouteFailure() }
