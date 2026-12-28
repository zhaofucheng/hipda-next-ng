package net.jejer.hipda.data.network

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.jejer.hipda.data.network.ForumResponseState.Failed
import net.jejer.hipda.data.network.ForumResponseState.Idle
import net.jejer.hipda.data.network.ForumResponseState.Measured
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ForumResponseMetricsTest {
    private val route = MutableStateFlow(DohStatus(generation = 1))

    @Test
    fun medianUsesFiveLatestSuccessesInHeaderOrder() {
        val metrics = ForumResponseMetrics(route) { 100L }
        metrics.record(1, 1, 10)
        metrics.record(1, 2, 90)
        assertEquals(Measured(50, 2), metrics.current)
        metrics.record(1, 6, 5000)
        metrics.record(1, 4, 30)
        metrics.record(1, 3, 20)
        metrics.record(1, 5, 40)
        metrics.record(1, 7, null)
        assertEquals(Measured(40, 5), metrics.current)
    }

    @Test
    fun consecutiveFailuresRequireTwoRecentVisitsAndRecoverOnSuccess() {
        var now = 0L
        val metrics = ForumResponseMetrics(route) { now }
        metrics.record(1, now, null)
        now = 120_000
        metrics.record(1, now, null)
        assertEquals(Idle, metrics.current)
        metrics.record(1, ++now, null)
        assertEquals(Failed, metrics.current)
        metrics.record(1, ++now, 186)
        metrics.record(1, ++now, null)
        assertEquals(Measured(186, 1), metrics.current)
        metrics.record(1, ++now, null)
        assertEquals(Failed, metrics.current)
        // This page arrived before both failures but finished parsing after them.
        metrics.record(1, now - 2, 240)
        assertEquals(Failed, metrics.current)
    }

    @Test
    fun expiresAtEachBoundaryWithoutFurtherTraffic() = runTest {
        val metrics = ForumResponseMetrics(route) { testScheduler.currentTime }
        val states = mutableListOf<ForumResponseState>()
        backgroundScope.launch { metrics.changes.collect { states += it } }
        metrics.record(1, 0, 80)
        advanceTimeBy(2_000)
        metrics.record(1, 2_000, 180)
        advanceTimeBy(117_999)
        assertEquals(listOf(Measured(80, 1), Measured(130, 2)), states)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(Measured(180, 1), states.last())
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(Idle, states.last())
        metrics.record(1, 122_000, null)
        metrics.record(1, 122_000, null)
        advanceTimeBy(120_000)
        assertEquals(Failed, states.last())
        runCurrent()
        assertEquals(Idle, states.last())
    }

    @Test
    fun resubscribeAfterSleepDropsExpiredSamples() = runTest {
        var now = 10L
        val metrics = ForumResponseMetrics(route) { now }
        metrics.record(1, now, 15)
        assertEquals(Measured(15, 1), metrics.changes.first())
        now += 120_000
        metrics.record(1, 10, 250)
        assertEquals(Idle, metrics.changes.first())
    }

    @Test
    fun effectiveRouteChangeClearsImmediatelyAndRejectsOldCompletions() = runTest {
        val metrics = ForumResponseMetrics(route) { 42L }
        val states = mutableListOf<ForumResponseState>()
        backgroundScope.launch { metrics.changes.collect { states += it } }
        metrics.record(1, 10, 125)
        runCurrent()
        route.value = route.value.copy(fallbackHosts = setOf("forum.test"))
        runCurrent()
        assertEquals(listOf(Measured(125, 1)), states)
        route.value = route.value.copy(generation = 2)
        runCurrent()
        assertEquals(Idle, states.last())
        metrics.record(2, 24, 200)
        metrics.record(1, 30, 50)
        metrics.record(1, 40, null)
        metrics.record(1, 41, null)
        runCurrent()
        assertEquals(Measured(200, 1), states.last())
        route.value = DohStatus(generation = 3, paused = DohPause.PROXY)
        runCurrent()
        assertEquals(ForumResponseState.Proxy, states.last())
    }
}
