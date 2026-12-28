package net.jejer.hipda.feature.settings

import android.os.SystemClock
import androidx.compose.runtime.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import net.jejer.hipda.data.network.DOH_ROUNDS
import net.jejer.hipda.data.network.DohError
import net.jejer.hipda.data.network.DohMeasurement
import net.jejer.hipda.data.network.DohStatus
import net.jejer.hipda.data.network.compareDohRoutes
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.DohServer
import net.jejer.hipda.data.settings.DohSettings

private const val RESULT_LIFETIME_MS = 120_000L

internal data class DohTestResult(
    val main: DohMeasurement,
    val image: DohMeasurement?,
    val expiresAt: Long,
    val fastest: Boolean = false,
)

// One cache per screen and network environment. Names can change without changing the endpoint.
internal class DohTestResults(private val nowMs: () -> Long = SystemClock::elapsedRealtime) {
    private val entries = mutableStateMapOf<DohServer?, DohTestResult>()
    private val DohServer?.endpoint get() = this?.copy(name = "")

    operator fun get(route: DohServer?) = entries[route.endpoint]?.takeIf { nowMs() < it.expiresAt }

    fun record(route: DohServer?, main: DohMeasurement, image: DohMeasurement?) {
        entries[route.endpoint] = DohTestResult(main, image, nowMs() + RESULT_LIFETIME_MS)
    }

    // Rank a completed batch once. Replacing or expiring a winner never promotes a different sample.
    fun finishBatch(main: Map<DohServer?, DohMeasurement>) {
        val eligible = main.filterValues { it.millis.size == DOH_ROUNDS && it.error == null }
        if (eligible.size < 2) return
        val best = eligible.values.minOf { it.millis.sum() }
        for ((route, sample) in eligible) {
            if (sample.millis.sum() != best) continue
            val result = get(route) ?: continue
            entries[route.endpoint] = result.copy(fastest = true)
        }
    }

    fun clear(routes: List<DohServer?>) {
        for (route in routes) entries.remove(route.endpoint)
    }

    fun retain(providers: List<DohServer>) {
        val endpoints = providers.map { it.endpoint }.toSet()
        for (key in entries.toMap().keys) if (key != null && key !in endpoints) entries.remove(key)
    }

    val nextExpiry get() = entries.values.minOfOrNull { it.expiresAt }

    suspend fun expireAt(time: Long) {
        delay((time - nowMs()).coerceAtLeast(0))
        val now = nowMs()
        entries.toMap().forEach { (key, value) -> if (value.expiresAt <= now) entries.remove(key) }
    }
}

internal class DohTestRun(val routes: List<DohServer?>, val hosts: List<String>, val activate: Boolean) {
    val batch = routes.size > 1
    var completed by mutableIntStateOf(0)
    val total = hosts.size * routes.size
}

/** The block owns the request and its intent. No row composition starts or cancels work. */
internal class DohSpeedTests(
    private val results: DohTestResults,
    private val network: StateFlow<DohStatus>,
    private val generation: Long,
    private val doh: DohSettings,
    private val onChange: (DohSettings) -> Unit,
) {
    var running by mutableStateOf<DohTestRun?>(null)
        private set
    var interruption by mutableStateOf<DohError?>(null)
        private set

    private fun current() = network.value.let { it.generation == generation && it.paused == null }

    fun result(route: DohServer?) = results[route]

    fun cancel() {
        running = null
        interruption = null
    }

    fun choose(route: DohServer?, hosts: List<String>) {
        cancel()
        if (route == doh.selected) return
        if (route == null) {
            onChange(doh.select(null))
        } else if (current() && hosts.isNotEmpty()) {
            if (results[route]?.main?.passed == true) onChange(doh.select(route))
            else start(listOf(route), hosts, activate = true)
        }
    }

    fun start(routes: List<DohServer?>, hosts: List<String>, activate: Boolean = false) {
        if (!current() || hosts.isEmpty()) return
        interruption = null
        results.clear(routes)
        running = DohTestRun(routes, hosts, activate)
    }

    suspend fun execute(run: DohTestRun, measure: suspend (DohServer?, String) -> DohMeasurement) {
        fun valid() = running === run && current()
        val main = mutableMapOf<DohServer?, DohMeasurement>()
        try {
            for ((index, host) in run.hosts.withIndex()) {
                if (!valid()) return
                compareDohRoutes(run.routes, ::valid, { measure(it, host) }) { route, sample ->
                    if (sample.interrupted) {
                        interruption = sample.error
                        running = null
                    } else {
                        if (index == 0) main[route] = sample
                        // Don't publish a partial validation if the optional image phase is cancelled.
                        if (index == run.hosts.lastIndex) {
                            results.record(route, main.getValue(route), sample.takeIf { index > 0 })
                        }
                        run.completed++
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            if (!valid() || run.completed != run.total) return
            if (run.batch) results.finishBatch(main)
            if (run.activate) {
                val server = run.routes.single()
                if (main[server]?.passed == true) onChange(doh.select(server))
            }
        } finally {
            if (running === run) running = null
        }
    }
}

@Composable
internal fun rememberDohSpeedTests(
    settings: AppSettings,
    onChange: (DohSettings) -> Unit,
    network: StateFlow<DohStatus>,
    status: DohStatus,
    targets: List<String>,
    measure: suspend (AppSettings, DohServer?, String) -> DohMeasurement,
): DohSpeedTests {
    val results = remember(
        network, status.environmentGeneration, status.paused, settings.forumServer, settings.directConnectMode,
        settings.dohPending, targets,
    ) { DohTestResults() }
    val expiry = results.nextExpiry
    LaunchedEffect(results, expiry) { if (expiry != null) results.expireAt(expiry) }
    val change by rememberUpdatedState(onChange)
    val tests = remember(results, settings.doh, status.generation) {
        DohSpeedTests(results, network, status.generation, settings.doh) { change(it) }
    }
    DisposableEffect(tests) {
        results.retain(settings.doh.providers)
        onDispose { tests.cancel() }
    }
    val run = tests.running
    LaunchedEffect(tests, run) {
        if (run != null) tests.execute(run) { route, host -> measure(settings, route, host) }
    }
    return tests
}
