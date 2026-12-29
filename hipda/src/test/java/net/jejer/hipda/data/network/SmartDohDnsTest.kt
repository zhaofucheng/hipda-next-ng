package net.jejer.hipda.data.network

import java.net.Inet4Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartDohDnsTest {
    @Test
    fun defaultModeRestrictsDualStackWithoutBreakingV6OnlyAndExplicitSmart() {
        val saved = DirectConnectConfig.mode
        val v6 = InetAddress.getByName("2001:db8::2")
        val v4 = InetAddress.getByName("192.0.2.1")
        try {
            DirectConnectConfig.mode = net.jejer.hipda.data.settings.AppSettings().directConnectMode
            val dns = SmartDohDns(systemLookup = { if (it == "v6.test") listOf(v6) else listOf(v6, v4) },
                dohResolver = { error("unexpected DoH") })
            assertEquals(net.jejer.hipda.data.settings.DirectConnectMode.SYSTEM, DirectConnectConfig.mode)
            assertEquals(listOf(v6, v4), dns.lookup("dual.test"))
            DirectConnectConfig.mode = net.jejer.hipda.data.settings.DirectConnectMode.IPV4_ONLY
            assertEquals(listOf(v4), dns.lookup("dual.test"))
            assertEquals(listOf(v6), dns.lookup("v6.test"))
            DirectConnectConfig.mode = net.jejer.hipda.data.settings.DirectConnectMode.SMART
            assertEquals(listOf(v4, v6), dns.lookup("dual.test"))
        } finally {
            DirectConnectConfig.mode = saved
        }
    }


    @Test
    fun lookup_whenDisabled_passesThroughSystemDnsVerbatim() {
        val v6 = InetAddress.getByName("2606:4700:3036::6815:5ca1")
        val v4 = InetAddress.getByName("104.21.92.161")
        val dohCalls = AtomicInteger(0)
        val dns = SmartDohDns(
            isDirectConnectEnabled = { false },
            systemLookup = { listOf(v6, v4) },
            dohResolver = { dohCalls.incrementAndGet(); null },
        )

        val result = dns.lookup("www.4d4y.com")
        assertEquals(listOf(v6, v4), result)
        assertEquals(0, dohCalls.get())
    }

    @Test
    fun lookup_whenSmart_sortsIpv4FirstWithoutCallingDoh() {
        val v6 = InetAddress.getByName("2606:4700:3036::6815:5ca1")
        val v4 = InetAddress.getByName("104.21.92.161")
        val dohCalls = AtomicInteger(0)
        val dns = SmartDohDns(
            isDirectConnectEnabled = { true }, ipv4Only = { false },
            systemLookup = { listOf(v6, v4) },
            dohResolver = { dohCalls.incrementAndGet(); null },
        )

        val result = dns.lookup("www.4d4y.com")
        assertEquals(listOf(v4, v6), result)
        assertTrue(result.first() is Inet4Address)
        assertEquals(0, dohCalls.get())
    }

    @Test
    fun lookup_whenSystemDnsPoisonedOrMissingIpv4_fallsBackToDohAndEnforcesMinTtl() {
        val poisoned = InetAddress.getByName("127.0.0.1")
        val dohV4 = InetAddress.getByName("172.67.195.175")
        val dohCalls = AtomicInteger(0)
        var clockMs = 1_000L
        val dns = SmartDohDns(
            isDirectConnectEnabled = { true },
            systemLookup = { listOf(poisoned) },
            dohResolver = {
                dohCalls.incrementAndGet()
                SmartDohDns.DohResult(addresses = listOf(dohV4), ttlSeconds = 1L)
            },
            nowMs = { clockMs },
        )

        val first = dns.lookup("www.4d4y.com")
        assertEquals(listOf(dohV4), first)
        assertEquals(1, dohCalls.get())

        // 10s later (even though DoH returned TTL=1s), min 60s cache must still hold.
        clockMs += 10_000L
        val second = dns.lookup("www.4d4y.com")
        assertEquals(listOf(dohV4), second)
        assertEquals(1, dohCalls.get())

        // After 61s, cache expires and DoH is queried again.
        clockMs += 51_000L
        val third = dns.lookup("www.4d4y.com")
        assertEquals(listOf(dohV4), third)
        assertEquals(2, dohCalls.get())
    }

    @Test
    fun lookup_whenReachableFakeIpSoftRouter_preservesFakeIp() {
        val fakeIp = InetAddress.getByName("198.18.0.42")
        val dohCalls = AtomicInteger(0)
        val dns = SmartDohDns(
            isDirectConnectEnabled = { true },
            systemLookup = { listOf(fakeIp) },
            fakeIpReachabilityProber = { true },
            dohResolver = { dohCalls.incrementAndGet(); null },
        )

        assertEquals(listOf(fakeIp), dns.lookup("www.4d4y.com"))
        assertEquals(0, dohCalls.get())
    }

    @Test
    fun interleavesDualStackAndPreservesSystemOnlyNetworks() {
        val a = InetAddress.getByName("192.0.2.1")
        val b = InetAddress.getByName("192.0.2.2")
        val c = InetAddress.getByName("2001:db8::1")
        val d = InetAddress.getByName("2001:db8::2")
        val system = listOf(c, d, a, b)
        fun dns(pass: Boolean = false, only: Boolean = false, addresses: List<InetAddress> = system) = SmartDohDns(
            isDirectConnectEnabled = { true }, isVpnOrProxyActive = { pass }, ipv4Only = { only },
            systemLookup = { addresses }, dohResolver = { error("unexpected DoH") },
        )
        assertEquals(listOf(a, c, b, d), dns().lookup("forum.test"))
        assertEquals(system, dns(pass = true).lookup("forum.test"))
        assertEquals(listOf(a, b), dns(only = true).lookup("forum.test"))
        assertEquals(listOf(c), dns(only = true, addresses = listOf(c)).lookup("forum.test"))
    }

    @Test
    fun consecutiveFailuresTriggerOneRecoveryAndNetworkChangeClearsIt() {
        val v4 = InetAddress.getByName("192.0.2.1")
        val v6 = InetAddress.getByName("2001:db8::2")
        var calls = 0
        val dns = SmartDohDns(isDirectConnectEnabled = { true }, ipv4Only = { false }, systemLookup = { listOf(v4) },
            dohResolver = { calls++; SmartDohDns.DohResult(listOf(v6), 60L) })
        repeat(2) { dns.recordConnection("forum.test", v4, false) }
        repeat(2) { assertEquals(listOf(v6, v4), dns.lookup("forum.test")) }
        assertEquals(1, calls)
        dns.clearCache()
        assertEquals(listOf(v4), dns.lookup("forum.test"))
        repeat(2) { dns.recordConnection("forum.test", v4, false) }
        dns.lookup("forum.test")
        assertEquals(2, calls)
    }

    @Test
    fun invalidatedInFlightResultCannotPoisonTheNewNetwork() {
        val started = java.util.concurrent.CountDownLatch(1)
        val resume = java.util.concurrent.CountDownLatch(1)
        val calls = AtomicInteger()
        val dns = SmartDohDns(isDirectConnectEnabled = { true }, systemLookup = { emptyList() }, dohResolver = {
            val id = calls.incrementAndGet()
            if (id == 1) {
                started.countDown()
                check(resume.await(5, java.util.concurrent.TimeUnit.SECONDS))
            }
            SmartDohDns.DohResult(listOf(InetAddress.getByName("192.0.2.$id")), 60)
        })
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            val old = executor.submit<List<InetAddress>> { dns.lookup("forum.test") }
            assertTrue(started.await(5, java.util.concurrent.TimeUnit.SECONDS))
            dns.clearCache()
            val current = dns.lookup("forum.test")
            resume.countDown()
            old.get(5, java.util.concurrent.TimeUnit.SECONDS)
            assertEquals(current, dns.lookup("forum.test"))
            assertEquals(2, calls.get())
        } finally {
            resume.countDown()
            executor.shutdownNow()
        }
    }

    @Test(expected = UnknownHostException::class)
    fun lookup_whenBothSystemAndDohFail_throwsUnknownHost() {
        val dns = SmartDohDns(
            isDirectConnectEnabled = { true },
            systemLookup = { throw UnknownHostException("fail") },
            dohResolver = { null },
        )
        dns.lookup("nonexistent.invalid")
    }

    @Test
    fun p2_20_negativeCacheAndFakeIpProbeCache_preventRepeatedLookups() {
        var now = 1_000_000L
        val dohCalls = AtomicInteger(0)
        val probeCalls = AtomicInteger(0)
        val fakeIp = InetAddress.getByName("198.18.0.42")
        val dns = SmartDohDns(
            isDirectConnectEnabled = { true },
            systemLookup = { host -> if (host == "fake.test") listOf(fakeIp) else throw UnknownHostException("fail") },
            fakeIpReachabilityProber = { probeCalls.incrementAndGet(); true },
            dohResolver = { dohCalls.incrementAndGet(); null },
            nowMs = { now },
        )

        // Negative cache hit suppresses second DoH query within 10s.
        runCatching { dns.lookup("dead.invalid") }
        runCatching { dns.lookup("dead.invalid") }
        assertEquals(1, dohCalls.get())
        now += SmartDohDns.NEGATIVE_CACHE_TTL_MS + 1L
        runCatching { dns.lookup("dead.invalid") }
        assertEquals(2, dohCalls.get())

        // Fake-IP reachability probe is cached within 30s.
        assertEquals(listOf(fakeIp), dns.lookup("fake.test"))
        assertEquals(listOf(fakeIp), dns.lookup("fake.test"))
        assertEquals(1, probeCalls.get())
    }

    @Test
    fun lookup_whenPrivateDnsActive_stillFiltersIpv4WhenIpv4OnlyEnabled() {
        val v6 = InetAddress.getByName("2001:db8::2")
        val v4 = InetAddress.getByName("192.0.2.1")
        val dohCalls = AtomicInteger(0)

        val privateDnsIpv4 = SmartDohDns(
            isDirectConnectEnabled = { true },
            ipv4Only = { true },
            isVpnOrProxyActive = { true },
            allowIpv4FilterWhenPaused = { true },
            systemLookup = { if (it == "v6.test") listOf(v6) else listOf(v6, v4) },
            dohResolver = { dohCalls.incrementAndGet(); null },
        )
        assertEquals(listOf(v4), privateDnsIpv4.lookup("dual.test"))
        assertEquals(listOf(v6), privateDnsIpv4.lookup("v6.test"))
        assertEquals(0, dohCalls.get())

        val proxyPaused = SmartDohDns(
            isDirectConnectEnabled = { true },
            ipv4Only = { true },
            isVpnOrProxyActive = { true },
            allowIpv4FilterWhenPaused = { false },
            systemLookup = { listOf(v6, v4) },
            dohResolver = { dohCalls.incrementAndGet(); null },
        )
        assertEquals(listOf(v6, v4), proxyPaused.lookup("dual.test"))
        assertEquals(0, dohCalls.get())
    }
}
