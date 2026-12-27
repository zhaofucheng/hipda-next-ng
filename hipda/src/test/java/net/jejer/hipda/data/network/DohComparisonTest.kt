package net.jejer.hipda.data.network

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import net.jejer.hipda.data.settings.DohServer
import org.junit.Assert.*
import org.junit.Test

class DohComparisonTest {
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun bothRoutesRunConcurrentlyWithTwoSequentialSamplesEach() = runTest {
        val starts = mutableListOf<Pair<DohServer?, Long>>()
        val result = compareDohRoutes(null, DohServer.ali, { true }) { route ->
            starts += route to testScheduler.currentTime
            val duration = if (route == null) 100L else 150L
            delay(duration)
            DohMeasurement(listOf(duration))
        }
        assertEquals(listOf(0L, 100L), starts.filter { it.first == null }.map { it.second })
        assertEquals(listOf(0L, 150L), starts.filter { it.first == DohServer.ali }.map { it.second })
        assertEquals(300L, testScheduler.currentTime)
        assertEquals(listOf(100L, 100L), result.baseline.millis)
        assertEquals(listOf(150L, 150L), result.candidate.millis)
        assertTrue(result.candidate.passed)
    }

    @Test fun aSingleSuccessCannotEnableTheCandidate() = runTest {
        var failed = false
        val result = compareDohRoutes(null, DohServer.ali, { true }) { route ->
            if (route != null && !failed) {
                failed = true
                DohMeasurement(error = DohError.TIMEOUT)
            } else DohMeasurement(listOf(30L))
        }
        assertTrue(result.baseline.passed)
        assertEquals(listOf(30L), result.candidate.millis)
        assertEquals(DohError.TIMEOUT, result.candidate.error)
        assertFalse(result.candidate.passed)
    }
}
