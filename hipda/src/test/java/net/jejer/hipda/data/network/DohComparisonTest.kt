package net.jejer.hipda.data.network

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import net.jejer.hipda.data.settings.DohServer
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DohComparisonTest {
    @Test fun bothRoutesRunConcurrentlyWithTwoSequentialSamplesEach() = runTest {
        val starts = mutableListOf<Pair<DohServer?, Long>>()
        val results = mutableMapOf<DohServer?, DohMeasurement>()
        compareDohRoutes(listOf(null, DohServer.ali), { true }, { route ->
            starts += route to testScheduler.currentTime
            val duration = if (route == null) 100L else 150L
            delay(duration)
            DohMeasurement(listOf(duration))
        }, results::put)
        assertEquals(listOf(0L, 100L), starts.filter { it.first == null }.map { it.second })
        assertEquals(listOf(0L, 150L), starts.filter { it.first == DohServer.ali }.map { it.second })
        assertEquals(300L, testScheduler.currentTime)
        assertEquals(listOf(100L, 100L), results.getValue(null).millis)
        assertEquals(listOf(150L, 150L), results.getValue(DohServer.ali).millis)
        assertTrue(results.getValue(DohServer.ali).passed)
    }

    @Test fun oneSuccessInEitherRoundIsEnoughAndOnlySuccessfulTimesCount() = runTest {
        var failed = false
        val results = mutableMapOf<DohServer?, DohMeasurement>()
        compareDohRoutes(listOf(null, DohServer.ali), { true }, { route ->
            if (route != null && !failed) {
                failed = true
                DohMeasurement(error = DohError.TIMEOUT)
            } else DohMeasurement(listOf(30L))
        }, results::put)
        assertTrue(results.getValue(null).passed)
        assertEquals(listOf(30L), results.getValue(DohServer.ali).millis)
        assertEquals(DohError.TIMEOUT, results.getValue(DohServer.ali).error)
        assertTrue(results.getValue(DohServer.ali).passed)
        assertEquals(30.0, requireNotNull(results.getValue(DohServer.ali).averageMs), 0.0)
        compareDohRoutes(listOf(DohServer.ali), { true }, {
            if (failed) {
                failed = false
                DohMeasurement(listOf(17L))
            } else DohMeasurement(error = DohError.DNS)
        }, results::put)
        assertTrue(results.getValue(DohServer.ali).passed)
        assertEquals(17.0, requireNotNull(results.getValue(DohServer.ali).averageMs), 0.0)
    }

    @Test fun interruptionsInvalidateEvenASuccessfulFirstRound() = runTest {
        for (error in listOf(DohError.CHANGED, DohError.CANCELLED)) {
            var attempts = 0
            val results = mutableMapOf<DohServer?, DohMeasurement>()
            compareDohRoutes(listOf(null), { true }, {
                if (++attempts == 1) DohMeasurement(listOf(7L)) else DohMeasurement(error = error)
            }, results::put)
            val result = results.getValue(null)
            assertFalse(result.passed)
            assertNull(result.averageMs)
            assertEquals(error, result.error)
            assertTrue(result.millis.isEmpty())
        }
    }

    @Test fun aCancelledProbeDoesNotLeaveAMissingResultForTheImagePhase() = runTest {
        val results = mutableMapOf<DohServer?, DohMeasurement>()
        compareDohRoutes(listOf(DohServer.ali), { true }, { throw CancellationException() }, results::put)
        assertEquals(DohError.CANCELLED, results.getValue(DohServer.ali).error)
    }

    @Test fun onlyEnvironmentChangesInvalidateCompletedTestsWhileAllRouteChangesAdvanceGeneration() {
        val initial = DohStatus(generation = 10, fallbackHosts = setOf("a"), failedHosts = setOf("b"))
        val switched = initial.nextRoute(null, environmentChanged = false)
        assertEquals(11L, switched.generation)
        assertEquals(initial.environmentGeneration, switched.environmentGeneration)
        assertTrue(switched.fallbackHosts.isEmpty())
        assertTrue(switched.failedHosts.isEmpty())
        val reset = switched.nextRoute(null, environmentChanged = false)
        assertEquals(12L, reset.generation)
        assertEquals(initial.environmentGeneration, reset.environmentGeneration)
        val network = reset.nextRoute(null, environmentChanged = true)
        assertEquals(13L, network.generation)
        assertNotEquals(reset.environmentGeneration, network.environmentGeneration)
        val paused = network.nextRoute(DohPause.PROXY, environmentChanged = false)
        assertNotEquals(network.environmentGeneration, paused.environmentGeneration)
    }

    @Test fun allRoutesShareOneBaselineAndHaveBoundedParallelismAndIsolatedErrors() = runTest {
        val routes = listOf(null, DohServer.ali) + DohServer.presets + listOf(null)
        val results = mutableMapOf<DohServer?, DohMeasurement>()
        val calls = mutableListOf<DohServer?>()
        var running = 0
        var peak = 0
        compareDohRoutes(routes, { true }, { route ->
            calls += route
            peak = maxOf(peak, ++running)
            delay(if (route == null) 500 else 20)
            running--
            if (route == DohServer.ali) throw java.io.IOException()
            DohMeasurement(listOf(20L))
        }, results::put)
        assertEquals(4, peak)
        assertEquals(routes.toSet(), results.keys)
        assertTrue(calls.groupingBy { it }.eachCount().values.all { it == 2 })
        assertTrue(results.filterKeys { it != DohServer.ali }.values.all { it.passed })
        assertFalse(results.getValue(DohServer.ali).passed)
        assertEquals(500L * DOH_ROUNDS, testScheduler.currentTime)
    }

    @Test fun cancellationStopsBothWaitingAndActiveRoutes() = runTest {
        var started = 0
        val batch = launch {
            compareDohRoutes(DohServer.presets, { true }, {
                started++
                delay(50)
                DohMeasurement(listOf(50L))
            }) { _, _ -> fail("cancelled batch published a result") }
        }
        testScheduler.runCurrent()
        batch.cancelAndJoin()
        assertEquals(4, started)
    }
}
