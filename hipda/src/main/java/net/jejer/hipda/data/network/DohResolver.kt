package net.jejer.hipda.data.network

import java.io.IOException
import java.io.InterruptedIOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.TimeSource
import net.jejer.hipda.data.settings.DohServer
import net.jejer.hipda.data.settings.isPublicDohAddress
import okhttp3.Dns
import okhttp3.DnsCache
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps

/** One endpoint per network. The library handles TTL and coalesces A / AAAA requests. */
internal class DohResolver(
    private val server: DohServer,
    private val ipv4Only: Boolean,
    private val client: OkHttpClient = isolatedClient(),
    private val bootstrap: Dns = Dns.SYSTEM,
) : AutoCloseable {
    private val cache = DnsCache(
        minimumTimeToLive = Duration.ZERO,
        revalidateBeforeExpire = Duration.ZERO,
        maxEntryCount = 16,
    )
    private val primary = build(!ipv4Only)
    private val dualStack by lazy { build(true) }

    private fun build(includeIPv6: Boolean): DnsOverHttps {
        val endpoint = server.url.toHttpUrl()
        return DnsOverHttps.Builder()
            .client(client)
            .url(endpoint)
            .post(server.post)
            .includeIPv6(includeIPv6)
            .includeServiceMetadata(false)
            .cache(cache)
            .systemDns { host ->
                if (host != endpoint.host) throw UnknownHostException()
                bootstrap.lookup(host).filter { it.isPublicDohAddress() }
                    .ifEmpty { throw UnknownHostException() }.forMode(ipv4Only)
            }
            .apply {
                if (server.bootstrapIps.isNotEmpty()) {
                    bootstrapDnsHosts(server.bootstrapIps.map(InetAddress::getByName).forMode(ipv4Only))
                }
            }
            .build()
    }

    fun lookup(host: String, timeoutMs: Long = 1_800): List<InetAddress> {
        val start = TimeSource.Monotonic.markNow()
        val first = primary.awaitAddresses(host, timeoutMs)
        // Only NODATA permits a second family. A transport error or negative answer is terminal.
        val all = if (ipv4Only && first.isEmpty()) {
            dualStack.awaitAddresses(host, timeoutMs - start.elapsedNow().inWholeMilliseconds)
        } else first
        return all.distinct().filter { it.isPublicDohAddress() }
            .ifEmpty { throw UnknownHostException(host) }.forMode(ipv4Only)
    }

    override fun close() {
        client.dispatcher.cancelAll()
        client.connectionPool.evictAll()
        cache.evictAll()
    }

    companion object {
        fun isolatedClient(): OkHttpClient = OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .callTimeout(2_000, TimeUnit.MILLISECONDS)
            .addInterceptor { chain ->
                val response = chain.proceed(chain.request())
                val type = response.body.contentType()
                if (response.isSuccessful && (type?.type != "application" || type.subtype != "dns-message")) {
                    response.close()
                    throw IOException("Invalid DoH response")
                }
                response
            }
            .build()
    }
}

internal fun List<InetAddress>.forMode(ipv4Only: Boolean): List<InetAddress> =
    if (ipv4Only) filterIsInstance<Inet4Address>().ifEmpty { this } else SmartDohDns.interleave(this)

/** Bound the caller's wait even if a platform resolver is still blocked. */
internal fun Dns.awaitAddresses(host: String, timeoutMs: Long): List<InetAddress> {
    if (timeoutMs <= 0) throw SocketTimeoutException()
    val done = CountDownLatch(1)
    val addresses = mutableListOf<InetAddress>()
    var failure: IOException? = null
    val query = newCall(Dns.Request(host))
    query.enqueue(object : Dns.Callback {
        override fun onRecords(call: Dns.Call, last: Boolean, records: List<Dns.Record>) {
            synchronized(addresses) {
                records.forEach { if (it is Dns.Record.IpAddress) addresses.add(it.address) }
            }
            if (last) done.countDown()
        }

        override fun onFailure(call: Dns.Call, e: IOException) {
            failure = e
            done.countDown()
        }
    })
    try {
        if (!done.await(timeoutMs, TimeUnit.MILLISECONDS)) {
            query.cancel()
            // A valid result from one family is usable even if the other has not answered in time.
            synchronized(addresses) { if (addresses.isNotEmpty()) return addresses.toList() }
            throw SocketTimeoutException()
        }
    } catch (_: InterruptedException) {
        query.cancel()
        Thread.currentThread().interrupt()
        throw InterruptedIOException()
    }
    if (addresses.isEmpty()) failure?.let { throw it }
    return addresses
}
