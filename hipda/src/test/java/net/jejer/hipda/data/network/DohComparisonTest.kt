package net.jejer.hipda.data.network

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

    @Test fun aSingleSuccessCannotEnableTheCandidate() = runTest {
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
        assertFalse(results.getValue(DohServer.ali).passed)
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
