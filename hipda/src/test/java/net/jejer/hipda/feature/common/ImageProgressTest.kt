package net.jejer.hipda.feature.common

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.jejer.hipda.data.network.ImageBytes
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ImageProgressTest {
    @Test
    fun inkProgress_mergesIntermediateStepsAndNeverReplaysCancelledBytes() = runTest {
        val source = MutableSharedFlow<ImageBytes?>(extraBufferCapacity = 16)
        val events = mutableListOf<Long?>()
        backgroundScope.launch {
            source.inkProgress { testScheduler.currentTime }.collect { events += it?.read }
        }
        runCurrent()
        fun send(bytes: Long?, length: Long? = 100L) {
            source.tryEmit(bytes?.let { ImageBytes(it, length) })
            runCurrent()
        }
        send(25)
        send(29)
        send(41)
        send(75)
        advanceTimeBy(499)
        assertEquals(listOf(25L), events)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(25L, 75L), events)
        send(80)
        send(null)
        send(50)
        send(100)
        advanceTimeBy(600)
        assertEquals(listOf(25L, 75L, null, 50L, 100L), events)
        send(1, null)
        send(20, null)
        send(90, null)
        assertEquals(6, events.size)
    }
}
