package net.jejer.hipda.data.network.access

import java.io.IOException
import java.net.ProtocolException
import javax.net.ssl.SSLException
import kotlin.time.Duration
import kotlin.time.TimeSource
import kotlinx.coroutines.delay
import net.jejer.hipda.data.network.DirectConnectConfig
import okhttp3.Request
import okhttp3.Response

/** Keep one timeout budget and release the dispatcher slot while waiting for a retry. */
internal suspend fun retryGet(
    request: Request,
    timeout: Duration,
    enabled: Boolean = DirectConnectConfig.enabled,
    execute: suspend (Duration) -> Response,
): Response {
    if (!enabled || request.method != "GET" || request.tag(AccessPriority::class.java) == AccessPriority.BackgroundSilent) {
        return execute(timeout)
    }
    val start = TimeSource.Monotonic.markNow()
    var remaining = timeout
    var attempt = 0
    while (true) {
        try {
            return execute(remaining)
        } catch (e: IOException) {
            if (e is SSLException || e is ProtocolException || attempt >= 2) throw e
            val waitMs = 250L * ++attempt
            if ((timeout - start.elapsedNow()).inWholeMilliseconds <= waitMs) throw e
            delay(waitMs)
            remaining = timeout - start.elapsedNow()
            if (remaining <= Duration.ZERO) throw e
        }
    }
}
