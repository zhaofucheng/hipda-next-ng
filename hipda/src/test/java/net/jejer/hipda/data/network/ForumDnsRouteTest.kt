package net.jejer.hipda.data.network

import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import kotlinx.coroutines.flow.MutableStateFlow
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.DirectConnectMode
import net.jejer.hipda.data.settings.DohServer
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test

class ForumDnsRouteTest {
    private val forum = "www.4d4y.com"
    private val images = "img02.4d4y.com"
    private val settings = AppSettings()
    private val config = ForumNetworkConfig(settings.copy(doh = settings.doh.select(DohServer.presets.first())))
    private val state = MutableStateFlow(DohStatus())
    private val system = InetAddress.getByName("1.1.1.1")
    private val selected = InetAddress.getByName("8.8.8.8")
    private var now = 0L
    private var checks = 0
    private val local = Dns { checks++; listOf(system) }

    private fun route(resolve: (String) -> List<InetAddress>) =
        ForumDnsRoute(config, 0, state, local, nowMs = { now }, resolve = resolve)

    private fun smart(route: ForumDnsRoute) = SmartDohDns(
        isDirectConnectEnabled = { true }, forumRoute = { route }, systemLookup = local::lookup,
        dohResolver = { error("Unexpected emergency resolver") },
    )

    @Test fun exactTargetsAndNoExtraWorkForDefaults() {
        assertEquals(listOf(forum, images), ForumDoh.targets(settings.forumServer))
        assertEquals(listOf("new.example.com"), ForumDoh.targets("https://new.example.com:8443/bbs"))
        for (invalid in listOf("http://$forum", "https://192.168.0.1", "https://localhost", "https://box.local")) {
            assertTrue(ForumDoh.targets(invalid).isEmpty())
        }
        val dns = smart(ForumDnsRoute(ForumNetworkConfig(settings), 0, state, local))
        assertEquals(listOf(system), dns.lookup(forum))
        assertEquals(1, checks)
        val custom = smart(route { listOf(selected) })
        assertEquals(listOf(system), custom.lookup("$forum.other.com"))
        assertEquals(listOf(system), custom.lookup("other.4d4y.com"))
        repeat(3) { assertEquals(listOf(selected), custom.lookup(forum)) }
        assertEquals(4, checks)
        assertEquals(listOf(selected), custom.lookup(images))
        assertEquals(5, checks)
    }

    @Test fun unrelatedImageHostsDoNotUseForumDnsEvenDuringOutagesOrRetries() {
        for (mode in listOf(config, config.copy(selected = null))) {
            val current = ForumDnsRoute(mode, 0, state, local, resolve = { error("Unexpected selected service") })
            val external = "cdn.example.org"
            val dns = SmartDohDns(
                isDirectConnectEnabled = { true }, forumRoute = { current },
                systemLookup = { throw UnknownHostException(it) },
                isVpnOrProxyActive = { error("No extra network checks for external images") },
                dohResolver = { error("Unexpected emergency service") },
            )
            repeat(3) {
                dns.recordConnection(external, system, false)
                assertThrows(UnknownHostException::class.java) { dns.lookup(external) }
            }
            assertFalse(current.canTest(external))
            assertEquals(0, checks)
            assertEquals(DohStatus(), state.value)
        }
    }

    @Test fun onlyRealTransportFailuresFallBackAndCooldownIsPerHost() {
        var attempts = 0
        val dns = smart(route {
            if (it == images && attempts++ == 0) throw SocketTimeoutException()
            listOf(selected)
        })
        repeat(2) { assertEquals(listOf(system), dns.lookup(images)) }
        assertEquals(listOf(selected), dns.lookup(forum))
        assertEquals(setOf(images), state.value.fallbackHosts)
        assertEquals(1, attempts)
        now += 30_001
        assertEquals(listOf(selected), dns.lookup(images))
        assertTrue(state.value.fallbackHosts.isEmpty())
        val mixed = ConnectException().apply { addSuppressed(SSLHandshakeException("tls")) }
        for (failure in listOf(mixed, SSLHandshakeException("tls"), UnknownHostException(), InterruptedIOException(), IOException())) {
            assertThrows(IOException::class.java) { smart(route { throw failure }).lookup(forum) }
            assertTrue(state.value.fallbackHosts.isEmpty())
        }
    }

    @Test fun pausedNetworksReachableFakeIpAndSystemModeNeverUseSelection() {
        val route = route { error("should not resolve") }
        for (pause in DohPause.entries) {
            state.value = DohStatus(paused = pause)
            assertEquals(listOf(system), smart(route).lookup(forum))
            assertFalse(route.canTest(forum))
        }
        state.value = DohStatus()
        val fake = InetAddress.getByName("198.18.1.2")
        val simulated = ForumDnsRoute(config, 0, state, Dns { listOf(fake) }, reachable = { true })
        assertEquals(listOf(fake), smart(simulated).lookup(images))
        assertEquals(DohPause.FAKE_IP, state.value.paused)
        val systemRoute = ForumDnsRoute(config.copy(mode = DirectConnectMode.SYSTEM), 0, state, local)
        assertFalse(systemRoute.handles(forum))
        assertFalse(systemRoute.canTest(forum))
    }

    @Test fun nameOnlyChangesDoNotInvalidateConnectionsAndFailuresClearOnSuccess() {
        val first = requireNotNull(settings.doh.save(DohServer("first", "https://dns.example.com/a")))
        val selectedServer = first.custom.single()
        val enabled = first.select(selectedServer)
        val renamed = requireNotNull(enabled.save(selectedServer.copy(name = "renamed"), selectedServer))
        assertEquals(ForumNetworkConfig(settings.copy(doh = enabled)), ForumNetworkConfig(settings.copy(doh = renamed)))
        var successful = false
        val dns = smart(route { if (!successful) throw UnknownHostException() else listOf(selected) })
        assertThrows(UnknownHostException::class.java) { dns.lookup(forum) }
        assertEquals(setOf(forum), state.value.failedHosts)
        successful = true
        assertEquals(listOf(selected), dns.lookup(forum))
        assertTrue(state.value.failedHosts.isEmpty())
    }

    @Test fun oldLookupCannotAlterNewGeneration() {
        val dns = smart(route {
            state.value = DohStatus(generation = 1)
            throw SocketTimeoutException()
        })
        assertThrows(SocketTimeoutException::class.java) { dns.lookup(forum) }
        assertEquals(DohStatus(generation = 1), state.value)
    }

    @Test fun redirectFailureIsAttributedToFinalHostOnlyAfterAllAddressesFail() {
        val route = route { listOf(selected) }
        val dns = smart(route)
        val call = OkHttpClient().newCall(Request.Builder().url("https://$forum").build())
        val listener = dns.connectionListener()
        fun fail(ip: InetAddress) {
            listener.connectFailed(call, InetSocketAddress(ip, 443), Proxy.NO_PROXY, null, ConnectException())
        }
        listener.dnsStart(call, forum)
        listener.dnsEnd(call, forum, listOf(selected))
        listener.dnsStart(call, images)
        listener.dnsEnd(call, images, listOf(system, selected))
        fail(system)
        listener.callFailed(call, ConnectException())
        assertTrue(state.value.fallbackHosts.isEmpty())
        fail(selected)
        listener.callFailed(call, ConnectException())
        assertEquals(setOf(images), state.value.fallbackHosts)
    }
}
