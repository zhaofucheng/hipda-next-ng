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
    fun lookup_whenEnabled_sortsIpv4FirstWithoutCallingDoh() {
        val v6 = InetAddress.getByName("2606:4700:3036::6815:5ca1")
        val v4 = InetAddress.getByName("104.21.92.161")
        val dohCalls = AtomicInteger(0)
        val dns = SmartDohDns(
            isDirectConnectEnabled = { true },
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
    fun parseDohJson_parsesAliyun4d4yResponse() {
        val payload = """
            {"Status":0,"Answer":[{"name":"www.4d4y.com.","type":1,"TTL":1,"data":"172.67.195.175"},{"name":"www.4d4y.com.","type":1,"TTL":1,"data":"104.21.92.161"}]}
        """.trimIndent()
        val parsed = SmartDohDns.parseDohJson(payload)
        assertEquals(2, parsed?.addresses?.size)
        assertEquals(1L, parsed?.ttlSeconds)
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
}
