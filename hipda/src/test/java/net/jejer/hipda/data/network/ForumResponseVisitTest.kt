package net.jejer.hipda.data.network

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.net.ProtocolException
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import net.jejer.hipda.data.network.ForumResponseState.Failed
import net.jejer.hipda.data.network.ForumResponseState.Idle
import net.jejer.hipda.data.network.ForumResponseState.Measured
import net.jejer.hipda.data.network.access.AccessPriority
import net.jejer.hipda.data.network.access.ChallengeSolver
import net.jejer.hipda.data.network.access.SiteAccessGateway
import net.jejer.hipda.data.network.access.SolveResult
import net.jejer.hipda.data.settings.DirectConnectMode
import okhttp3.Cache
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttp
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ForumResponseVisitTest {
    private val server = "https://forum.test/sub/forum"
    private val path = "viewthread.php?tid=42&page=1"
    private val now = AtomicLong(100)
    private val route = MutableStateFlow(DohStatus(generation = 7))
    private val metrics = ForumResponseMetrics(route, now::get)
    private var visible = true
    private lateinit var client: OkHttpClient
    private lateinit var transport: Interceptor
    private val initialMode = DirectConnectConfig.mode

    @Before
    fun setup() {
        OkHttp.initialize(ApplicationProvider.getApplicationContext())
        DirectConnectConfig.mode = DirectConnectMode.SMART
        client = OkHttpClient.Builder().addInterceptor(ManualRedirectInterceptor())
            .addInterceptor(TransportInterceptor(delegateFactory = { transport }, isMainThread = { false }))
            .build()
    }

    @After
    fun tearDown() {
        DirectConnectConfig.mode = initialMode
        client.dispatcher.executorService.shutdownNow()
        client.connectionPool.evictAll()
        client.cache?.close()
        client.connectionPool.evictAll()
    }

    private fun begin(page: String = path, priority: AccessPriority = AccessPriority.UserBlocking) =
        ForumResponseVisit.begin(page, priority, metrics, { visible }, { server })

    private fun Interceptor.Chain.reply(code: Int = 200) = Response.Builder()
        .request(request()).protocol(Protocol.HTTP_2).code(code).message("test")
        .body("<html>ok</html>".toResponseBody("text/html".toMediaType()))

    private suspend fun read(gateway: SiteAccessGateway) {
        val visit = requireNotNull(begin())
        val request = Request.Builder().url("$server/$path").tag(ForumResponseVisit::class.java, visit).build()
        gateway.execute(request).use {
            if (it.isSuccessful) {
                now.addAndGet(4_000) // body and authentication are outside the response time
                visit.finish()
            }
        }
    }

    @Test
    fun onlyVisiblePageAndListGetsAreEligible() {
        assertNotNull(begin())
        assertNotNull(begin("/forumdisplay.php?fid=2&page=1", AccessPriority.UserExplicit))
        assertNull(begin(priority = AccessPriority.BackgroundSilent))
        listOf(
            "$path&inajax=1", "viewthread.php", "pm.php", "logging.php", "attachment.php?tid=1",
            "https://external.test/$path", "folder/$path", "forumdisplay.php?fid=0",
        ).forEach { assertNull(begin(it)) }
        visible = false
        assertNull(begin())
        visible = true
        route.value = route.value.copy(paused = DohPause.PROXY)
        assertNull(begin())
    }

    @Test
    fun realGetContributesOnceEvenWhenReadAgainFromCache() = runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        client = client.newBuilder().apply { interceptors().clear() }
            .cache(Cache(File(context.cacheDir, "forum-response"), 1024 * 1024L)).build()
        val gateway = SiteAccessGateway(client, ChallengeDetector(), ChallengeSolver { SolveResult.Cancelled })
        MockWebServer().use { site ->
            site.start()
            val page = MockResponse.Builder().addHeader("Cache-Control", "public, max-age=600")
                .addHeader("Content-Type", "text/html").body("<html>page</html>").build()
            site.enqueue(page)
            site.enqueue(page)
            repeat(2) {
                val visit = requireNotNull(ForumResponseVisit.begin(
                    path, AccessPriority.UserBlocking, metrics, { true }, { site.url("/").toString() },
                ))
                val request = Request.Builder().url(site.url("/forum/$path"))
                    .tag(ForumResponseVisit::class.java, visit).build()
                gateway.execute(request).use { response ->
                    assertEquals("<html>page</html>", response.body.string())
                    visit.finish()
                }
            }
            assertEquals(1, site.requestCount)
            assertEquals(Measured(1, 1), metrics.current)
        }
    }

    @Test
    fun retryAndChallengeContributeOnlyTheLastExchange() = runTest {
        var attempts = 0
        transport = Interceptor { chain ->
            when (++attempts) {
                1 -> {
                    now.addAndGet(1_500)
                    throw SocketTimeoutException()
                }
                2 -> chain.reply(503).header("cf-mitigated", "challenge").build()
                else -> {
                    now.addAndGet(186)
                    chain.reply().build()
                }
            }
        }
        val solver = ChallengeSolver {
            now.addAndGet(35_000)
            SolveResult.Cleared
        }
        val gateway = SiteAccessGateway(client, ChallengeDetector(), solver, now::get, backgroundScope, Duration.INFINITE)
        read(gateway)
        assertEquals(3, attempts)
        assertEquals(Measured(186, 1), metrics.current)
    }

    @Test
    fun exhaustedRetriesCountOnceAndHttpErrorsOnlyAfterChallengeInspection() = runTest {
        var attempts = 0
        transport = Interceptor { chain ->
            when (++attempts) {
                in 1..3 -> throw SocketTimeoutException()
                4 -> chain.reply(407).build()
                5 -> chain.reply(403).build()
                6 -> chain.reply(503).build()
                else -> chain.reply().build()
            }
        }
        val gateway = SiteAccessGateway(client, ChallengeDetector(), ChallengeSolver { SolveResult.Cancelled })
        try {
            read(gateway)
            throw AssertionError("Expected transport timeout")
        } catch (_: SocketTimeoutException) {
            assertEquals(3, attempts)
        }
        assertEquals(Idle, metrics.current)
        read(gateway)
        read(gateway)
        assertEquals(Idle, metrics.current)
        read(gateway)
        assertEquals(Failed, metrics.current)
        read(gateway)
        assertEquals(Measured(1, 1), metrics.current)
    }

    @Test
    fun redirectOutsideForumCannotContributeSuccessOrFailure() = runTest {
        var hops = 0
        transport = Interceptor { chain ->
            when (++hops) {
                1, 3 -> chain.reply(302).header("Location", "https://external.test/$path").build()
                2 -> chain.reply().build()
                else -> throw ProtocolException("external redirect failed")
            }
        }
        val gateway = SiteAccessGateway(client, ChallengeDetector(), ChallengeSolver { SolveResult.Cancelled })
        read(gateway)
        try {
            read(gateway)
            throw AssertionError("Expected redirect failure")
        } catch (_: ProtocolException) {
            assertEquals(4, hops)
        }
        metrics.record(7, now.get(), null)
        assertEquals(Idle, metrics.current)
    }

    @Test
    fun cancelledAndStaleOrHiddenResponsesAreIgnored() = runTest {
        val started = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        var attempts = 0
        transport = Interceptor { chain ->
            when (++attempts) {
                1 -> {
                    started.complete(Unit)
                    release.await(5, TimeUnit.SECONDS)
                    throw SocketTimeoutException()
                }
                2 -> visible = false
                3 -> route.value = DohStatus(generation = 8)
            }
            chain.reply().build()
        }
        val gateway = SiteAccessGateway(client, ChallengeDetector(), ChallengeSolver { SolveResult.Cancelled })
        val pending = async { read(gateway) }
        started.await()
        pending.cancelAndJoin()
        release.countDown()
        metrics.record(7, now.get(), null)
        read(gateway)
        assertEquals(Idle, metrics.current)
        visible = true
        read(gateway)
        assertEquals(Idle, metrics.current)
    }
}
