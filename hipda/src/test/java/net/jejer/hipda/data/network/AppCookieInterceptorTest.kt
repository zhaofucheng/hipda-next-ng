package net.jejer.hipda.data.network

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AppCookieInterceptorTest {

    private lateinit var server: MockWebServer
    private lateinit var store: InMemorySiteCookieStore

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        store = InMemorySiteCookieStore()
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun readOnlyInterceptor_sendsStoredCookiesWithoutPersistingResponseSetCookie() {
        val url = server.url("/image.png")
        store.saveFromResponse(url, listOf(requireNotNull(okhttp3.Cookie.parse(url, "cdb_auth=existing; Path=/"))))
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .addHeader("Set-Cookie", "third_party_track=abc; Path=/")
                .body("img")
                .build(),
        )
        val client = OkHttpClient.Builder()
            .addInterceptor(AppCookieInterceptor(store, persistResponseCookies = false))
            .build()

        client.newCall(Request.Builder().url(url).build()).execute().use { it.body.string() }
        val recorded = server.takeRequest()

        assertEquals("cdb_auth=existing", recorded.headers["Cookie"])
        assertEquals(listOf("cdb_auth"), store.snapshot().map { it.name })
    }

    @Test
    fun hostFilter_skipsPersistingCookiesForDisallowedUrls() {
        val blockedUrl = server.url("/external")
        val allowedUrl = server.url("/forum/")
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .addHeader("Set-Cookie", "ext=1; Path=/")
                .body("ok")
                .build(),
        )
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .addHeader("Set-Cookie", "cdb_sid=allowed; Path=/")
                .body("ok")
                .build(),
        )
        val client = OkHttpClient.Builder()
            .addInterceptor(
                AppCookieInterceptor(
                    siteCookieStore = store,
                    persistResponseCookies = true,
                    shouldPersistCookiesForUrl = { it.encodedPath.startsWith("/forum/") },
                ),
            )
            .build()

        client.newCall(Request.Builder().url(blockedUrl).build()).execute().use { it.body.string() }
        assertTrue(store.snapshot().isEmpty())

        client.newCall(Request.Builder().url(allowedUrl).build()).execute().use { it.body.string() }
        assertEquals(listOf("cdb_sid"), store.snapshot().map { it.name })
    }
}
