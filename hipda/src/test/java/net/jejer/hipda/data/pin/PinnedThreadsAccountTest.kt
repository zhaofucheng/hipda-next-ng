package net.jejer.hipda.data.pin

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class PinnedThreadsAccountTest {
    @Before
    @After
    fun reset() = PinnedThreadsStore.clearInMemoryForTest()

    @Test
    fun switchingAccountsAndGuestRestoresOnlyTheirOwnPins() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        with(PinnedThreadsStore) {
            ensureInitialized(context, "1001")
            assertTrue(toggle(PinnedThreadEntry("11", "first")))
            ensureInitialized(context, "1002")
            assertTrue(entries.value.isEmpty())
            assertTrue(toggle(PinnedThreadEntry("22", "second")))
            ensureInitialized(context, null)
            assertTrue(entries.value.isEmpty())
            ensureInitialized(context, "1001")
            assertEquals(listOf("11"), entries.value.map { it.tid })
            ensureInitialized(context, "1002")
            assertEquals(listOf("22"), entries.value.map { it.tid })
        }
    }
}
