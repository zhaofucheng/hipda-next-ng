package net.jejer.hipda.data.network

import android.os.SystemClock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update

internal sealed interface ForumResponseState {
    data object Idle : ForumResponseState
    data object Proxy : ForumResponseState
    data object Failed : ForumResponseState
    data class Measured(val medianMs: Long, val count: Int) : ForumResponseState
}

/** Only timing data survives the request. A null duration represents one failed visit. */
internal class ForumResponseMetrics(
    val network: StateFlow<DohStatus>,
    val nowMs: () -> Long,
) {
    private data class Visit(val atMs: Long, val durationMs: Long?)
    private data class Window(val generation: Long, val visits: List<Visit>)

    private val window = MutableStateFlow(Window(network.value.generation, emptyList()))

    fun record(generation: Long, atMs: Long, durationMs: Long?) {
        window.update { old ->
            val route = network.value
            if (generation != route.generation || route.paused == DohPause.PROXY) return@update old
            val cutoff = nowMs() - WINDOW_MS
            if (atMs <= cutoff) return@update old
            // Body decoding can finish out of order. Order visits by header arrival, not parsing.
            val previous = if (old.generation == generation) old.visits else emptyList()
            val visits = (previous.filter { it.atMs > cutoff } + Visit(atMs, durationMs)).sortedBy { it.atMs }
            val successes = visits.filter { it.durationMs != null }.takeLast(MAX_SAMPLES)
            val failures = visits.takeLastWhile { it.durationMs == null }.takeLast(FAILURE_LIMIT)
            Window(generation, successes + failures)
        }
    }

    val current: ForumResponseState
        get() = snapshot(window.value, network.value, nowMs()).first

    // No process-wide timer. A new visit or route cancels the pending expiry. Re-subscribing
    // after sleep computes a fresh snapshot from elapsed time, even with no further traffic.
    @OptIn(ExperimentalCoroutinesApi::class)
    val changes: Flow<ForumResponseState> = combine(window, network) { data, route -> data to route }
        .transformLatest { (data, route) ->
            while (true) {
                val (state, expiresAt) = snapshot(data, route, nowMs())
                emit(state)
                if (expiresAt == null) break
                delay(expiresAt - nowMs())
            }
        }.distinctUntilChanged()

    private fun snapshot(data: Window, route: DohStatus, now: Long): Pair<ForumResponseState, Long?> {
        if (route.paused == DohPause.PROXY) return ForumResponseState.Proxy to null
        if (route.generation != data.generation) return ForumResponseState.Idle to null
        val recent = data.visits.dropWhile { it.atMs <= now - WINDOW_MS }
        val failures = recent.takeLastWhile { it.durationMs == null }
        if (failures.size == FAILURE_LIMIT) return ForumResponseState.Failed to (failures.first().atMs + WINDOW_MS)
        val times = recent.mapNotNull { it.durationMs }.sorted()
        if (times.isEmpty()) return ForumResponseState.Idle to null
        val median = (times[(times.size - 1) / 2] + times[times.size / 2]) / 2
        return ForumResponseState.Measured(median, times.size) to (recent.first().atMs + WINDOW_MS)
    }

    private companion object {
        const val WINDOW_MS = 120_000L
        const val MAX_SAMPLES = 5
        const val FAILURE_LIMIT = 2
    }
}

internal val forumResponses = ForumResponseMetrics(ForumDoh.status, SystemClock::elapsedRealtime)
