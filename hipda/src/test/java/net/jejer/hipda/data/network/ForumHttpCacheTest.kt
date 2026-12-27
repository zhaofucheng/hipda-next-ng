package net.jejer.hipda.data.network

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import net.jejer.hipda.data.settings.FakeSettingsRepository
import okhttp3.Cookie
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ForumHttpCacheTest {
    @Test
    fun onlyPublicMediaCanBeReusedAndAuthenticatedRequestsBypassExistingEntries() = runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val cookies = InMemorySiteCookieStore()
        val client = HttpClientModule.provideOkHttpClient(
            cookies, DefaultUserAgentProvider(), TransportInterceptor(delegateFactory = { null }),
            FakeSettingsRepository(), backgroundScope, context,
        )
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                return MockResponse.Builder()
                    .addHeader("Cache-Control", if (path == "/private") "private, max-age=600" else "public, max-age=600")
                    .addHeader("Content-Type", if (path == "/forum") "text/html" else "image/png")
                    .apply { if (path == "/set") addHeader("Set-Cookie", "example=value") }
                    .body(if (request.headers["Cookie"] == null) "anonymous" else "signed in")
                    .build()
            }
        }
        server.start()
        try {
            fun get(path: String, authorized: Boolean = false): String {
                val request = Request.Builder().url(server.url(path))
                    .apply { if (authorized) header("Authorization", "Bearer test") }.build()
                return client.newCall(request).execute().use { it.body.string() }
            }
            repeat(2) { assertEquals("anonymous", get("/public")) }
            assertEquals(1, server.requestCount)
            for (path in listOf("/private", "/forum", "/set", "/image?token=test", "/auth")) {
                repeat(2) { get(path, authorized = path == "/auth") }
            }
            assertEquals(11, server.requestCount)
            val url = server.url("/public")
            cookies.saveFromResponse(url, listOf(requireNotNull(Cookie.parse(url, "example=session; Path=/"))))
            assertEquals("signed in", get("/public"))
            assertEquals("signed in", get("/account"))
            cookies.clear()
            assertEquals("anonymous", get("/public"))
            assertEquals("anonymous", get("/account"))
            assertEquals(14, server.requestCount)
        } finally {
            client.connectionPool.evictAll()
            client.cache?.close()
            server.close()
        }
    }
}
