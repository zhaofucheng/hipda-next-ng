package net.jejer.hipda.data.message

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

/** A single session's last successful page. A notice.php GET can also change server prompts. */
internal class UnreadPageCache<T>(
    private val lock: Any,
    private val scope: CoroutineScope,
    private val finishStartedRequest: Boolean = false,
    private val clockMs: () -> Long,
) {
    private class Flight<T>(
        val version: Long,
        val lane: Int,
        val result: Deferred<MessageResult<T>>,
        var waiters: Int = 0,
    )
    private val flights = mutableMapOf<Int, Flight<T>>()
    private var snapshot: MessageResult.Success<T>? = null
    private var receivedAt = 0L
    private var revision = 0L

    fun dropSnapshot() = synchronized(lock) { snapshot = null }

    fun invalidate() = synchronized(lock) {
        revision++
        snapshot = null
        flights.clear()
    }

    fun isCurrent(version: Long): Boolean = synchronized(lock) { version == revision }

    fun isLoading(): Boolean = synchronized(lock) { flights.values.any { !it.result.isCompleted } }

    suspend fun load(
        reuseSnapshot: Boolean,
        lane: Int = 0,
        joinLane: Int? = null,
        fetch: suspend (version: Long) -> MessageResult<T>,
    ): MessageResult<T> {
        val request = synchronized(lock) {
            val shared = flights[lane] ?: joinLane?.let(flights::get) ?: run {
                if (reuseSnapshot && clockMs() - receivedAt in 0L until ForegroundUnreadPoller.FOREGROUND_POLL_INTERVAL_MS) {
                    snapshot?.let { return it }
                }
                snapshot = null
                val version = revision
                Flight(version, lane, scope.async(start = CoroutineStart.LAZY) {
                    val result = fetch(version)
                    synchronized(lock) {
                        if (version == revision && result is MessageResult.Success) {
                            snapshot = result
                            receivedAt = clockMs()
                        }
                        result
                    }
                }).also { flight ->
                    flights[lane] = flight
                    if (finishStartedRequest) flight.result.invokeOnCompletion {
                        synchronized(lock) { if (flights[lane] === flight) flights.remove(lane) }
                    }
                }
            }
            shared.waiters++
            shared
        }
        return try {
            val result = request.result.await()
            if (isCurrent(request.version)) result else MessageResult.Error("未读状态已更新，请重试")
        } finally {
            synchronized(lock) {
                if (--request.waiters == 0 && (!finishStartedRequest || !request.result.isActive)) {
                    if (flights[request.lane] === request) flights.remove(request.lane)
                    request.result.cancel()
                }
            }
        }
    }
}
