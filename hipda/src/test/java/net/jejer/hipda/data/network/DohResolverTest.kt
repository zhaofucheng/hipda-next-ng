package net.jejer.hipda.data.network

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import net.jejer.hipda.data.settings.DirectConnectMode
import net.jejer.hipda.data.settings.DohServer
import okhttp3.Dns
import okhttp3.OkHttp
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val HOST = "forum.example.com"

abstract class LocalDnsTlsFixture {
    private val leaf = HeldCertificate.Builder()
        .addSubjectAlternativeName("127.0.0.1")
        .addSubjectAlternativeName(HOST)
        .addSubjectAlternativeName("cdn.example.org")
        .build()
    protected val trusted = HandshakeCertificates.Builder().addTrustedCertificate(leaf.certificate).build()
    protected val localDns = Dns { listOf(InetAddress.getByName("127.0.0.1")) }

    protected fun server(http2: Boolean = true) = MockWebServer().apply {
        if (!http2) protocols = listOf(Protocol.HTTP_1_1)
        useHttps(HandshakeCertificates.Builder().heldCertificate(leaf).build().sslSocketFactory())
        start(InetAddress.getByName("127.0.0.1"), 0)
    }

}

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class DohResolverTest : LocalDnsTlsFixture() {
    @Before fun initializePublicSuffixDatabase() {
        OkHttp.initialize(ApplicationProvider.getApplicationContext())
    }

    private fun MockWebServer.resolver(post: Boolean = false): DohResolver {
        val client = DohResolver.isolatedClient().newBuilder()
            .sslSocketFactory(trusted.sslSocketFactory(), trusted.trustManager).build()
        val endpoint = url("/custom/path").newBuilder().host("127.0.0.1").build()
        return DohResolver(DohServer("Local test", endpoint.toString(), post = post), true, client)
    }

    private fun reply(address: String? = "1.2.3.4", code: Int = 0, type: Int = 1, delay: Long = 0): MockResponse {
        val data = Buffer().writeShort(0).writeShort(0x8180 + code).writeShort(1)
            .writeShort(if (address == null) 0 else 1).writeInt(0)
            .writeByte(5).writeUtf8("forum").writeByte(7).writeUtf8("example")
            .writeByte(3).writeUtf8("com").writeByte(0).writeShort(type).writeShort(1)
        if (address != null) {
            val bytes = InetAddress.getByName(address).address
            data.writeShort(0xc00c).writeShort(type).writeShort(1).writeInt(60).writeShort(bytes.size).write(bytes)
        }
        return MockResponse.Builder().addHeader("Content-Type", "application/dns-message")
            .body(data).bodyDelay(delay, TimeUnit.MILLISECONDS).build()
    }

    @Test fun ipv4UsesOnlyAAndConcurrentReadersShareTtl() = runBlocking {
        server().use { server ->
            server.enqueue(reply(delay = 100))
            server.resolver().use { resolver ->
                val results = List(5) { async(Dispatchers.IO) { resolver.lookup(HOST) } }.awaitAll()
                assertTrue(results.all { it.single().hostAddress == "1.2.3.4" })
                resolver.lookup(HOST)
                assertEquals(1, server.requestCount)
                val request = server.takeRequest()
                assertEquals("GET", request.method)
                assertEquals("/custom/path", request.url.encodedPath)
                assertNotNull(request.url.queryParameter("dns"))
                assertNull(request.headers["Cookie"])
                assertNull(request.headers["Authorization"])
            }
        }
    }

    @Test fun emptyAAnswerAllowsIpv6WithoutRepeatingA() {
        server().use { server ->
            server.enqueue(reply(null))
            server.enqueue(reply("2606:4700:4700::1111", type = 28))
            server.resolver(true).use { resolver ->
                assertEquals(InetAddress.getByName("2606:4700:4700::1111"), resolver.lookup(HOST).single())
                assertEquals(2, server.requestCount)
                for (type in listOf(1, 28)) {
                    val request = server.takeRequest()
                    assertEquals("POST", request.method)
                    assertEquals("application/dns-message", request.headers["Content-Type"])
                    val query = requireNotNull(request.body)
                    assertEquals(type, query[query.size - 3].toInt())
                }
            }
        }
    }

    @Test fun refusalsPrivateAnswersAndRedirectsAreTerminal() {
        server().use { server ->
            val cases = listOf(
                reply(null, code = 3), reply(null, code = 5), reply("127.0.0.1"),
                MockResponse.Builder().code(302).addHeader("Location", "/moved").build(),
                MockResponse.Builder().code(200).body("<html>Portal</html>").build(),
            )
            for (response in cases) {
                server.enqueue(response)
                server.resolver().use { resolver ->
                    val error = assertThrows(IOException::class.java) { resolver.lookup(HOST) }
                    assertFalse(error.isRouteFailure())
                }
            }
            assertEquals(cases.size, server.requestCount)
        }
    }

    @Test fun resolverWaitHasABudget() {
        server().use { server ->
            server.enqueue(reply(delay = 600))
            server.resolver().use { resolver ->
                assertThrows(SocketTimeoutException::class.java) { resolver.lookup(HOST, 100) }
            }
        }
    }

}

class DohHandshakeTest : LocalDnsTlsFixture() {
    @Test fun checksTlsForBothProtocolsAndSendsNoForumRequest() = runBlocking {
        for (http2 in listOf(true, false)) server(http2).use { server ->
            val target = server.url("/").newBuilder().host(HOST).build()
            fun client() = OkHttpClient.Builder().sslSocketFactory(trusted.sslSocketFactory(), trusted.trustManager)
            val result = measureHandshake(target, localDns, client())
            assertNull(result.error)
            assertEquals(1, result.millis.size)
            assertEquals(DohError.TLS, measureHandshake(target, localDns).error)
            val wrong = target.newBuilder().host("different.example.com").build()
            assertEquals(DohError.TLS, measureHandshake(wrong, localDns, client()).error)
            assertEquals(DohError.DNS, measureHandshake(target, Dns { throw UnknownHostException() }, client()).error)
            assertEquals(0, server.requestCount)
        }
    }

    @Test fun forumAttachmentRedirectToExternalCdnUsesSystemDnsOnTheSecondHop() {
        server(http2 = false).use { server ->
            val source = server.url("/attachment").newBuilder().host(HOST).build()
            val image = source.newBuilder().host("cdn.example.org").encodedPath("/image.jpg").build()
            server.enqueue(MockResponse.Builder().code(302).addHeader("Location", image.toString()).build())
            server.enqueue(MockResponse.Builder().body("image").build())
            val customHosts = mutableListOf<String>()
            val systemHosts = mutableListOf<String>()
            val config = ForumNetworkConfig(source.toString(), DirectConnectMode.IPV4_ONLY, DohServer.presets.first())
            val route = ForumDnsRoute(config, 0, MutableStateFlow(DohStatus()), localDns, resolve = { host ->
                customHosts += host
                localDns.lookup(host)
            })
            val dns = SmartDohDns(
                isDirectConnectEnabled = { true }, forumRoute = { route },
                systemLookup = { host -> systemHosts += host; localDns.lookup(host) },
                dohResolver = { error("Unexpected emergency service") },
            )
            val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
                .sslSocketFactory(trusted.sslSocketFactory(), trusted.trustManager)
                .followRedirects(false).addInterceptor(ManualRedirectInterceptor())
                .dns(dns).eventListenerFactory { dns.connectionListener() }.build()
            client.newCall(Request.Builder().url(source).build()).execute().use {
                assertEquals(image, it.request.url)
                assertEquals("image", it.body.string())
            }
            assertEquals(listOf(HOST), customHosts)
            assertEquals(listOf(image.host), systemHosts)
            client.connectionPool.evictAll()
        }
    }

    @Test fun pooledHttp2ConnectionReusesItsRouteUntilIdleConnectionsAreEvicted() {
        server().use { server ->
            repeat(3) { server.enqueue(MockResponse.Builder().body("ok").build()) }
            var lookups = 0
            val client = OkHttpClient.Builder()
                .proxy(Proxy.NO_PROXY)
                .sslSocketFactory(trusted.sslSocketFactory(), trusted.trustManager)
                .dns { host -> lookups++; localDns.lookup(host) }.build()
            val target = server.url("/").newBuilder().host(HOST).build()
            val request = Request.Builder().url(target).build()
            fun fetch() = client.newCall(request).execute().use {
                assertEquals(Protocol.HTTP_2, it.protocol)
                assertEquals("ok", it.body.string())
            }
            fetch()
            fetch()
            assertEquals(1, lookups)
            client.connectionPool.evictAll()
            fetch()
            assertEquals(2, lookups)
            client.connectionPool.evictAll()
        }
    }

}
