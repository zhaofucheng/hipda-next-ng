package net.jejer.hipda.data.network

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class ManualRedirectInterceptorTest {

    private lateinit var serverA: MockWebServer
    private lateinit var serverB: MockWebServer

    @Before
    fun setUp() {
        serverA = MockWebServer().apply { start() }
        serverB = MockWebServer().apply { start() }
    }

    @After
    fun tearDown() {
        serverA.close()
        serverB.close()
    }

    @Test
    fun p2_23_crossPortRedirect_stripsSensitiveHeaders() {
        val targetUrl = serverB.url("/landing")
        serverA.enqueue(
            MockResponse.Builder()
                .code(302)
                .addHeader("Location", targetUrl.toString())
                .build(),
        )
        serverB.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("done")
                .build(),
        )
        val client = OkHttpClient.Builder()
            .followRedirects(false)
            .addInterceptor(ManualRedirectInterceptor())
            .build()

        client.newCall(
            Request.Builder()
                .url(serverA.url("/start"))
                .header("Authorization", "Bearer secret")
                .header("Cookie", "cdb_auth=secret")
                .build(),
        ).execute().use { it.body.string() }

        serverA.takeRequest()
        val hop = serverB.takeRequest()
        assertNull("Cross-port redirect must strip Authorization", hop.headers["Authorization"])
        assertNull("Cross-port redirect must strip Cookie", hop.headers["Cookie"])
    }
}
