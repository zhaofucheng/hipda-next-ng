package net.jejer.hipda.data.readlater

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
class ReadLaterAccountTest {
    @Before
    @After
    fun reset() = ReadLaterStore.clearInMemoryForTest()

    @Test
    fun oldUndoCannotRemoveANewerAdditionOrOtherAccount() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Application>()
        with(ReadLaterStore) {
            ensureInitialized(context, "undo")
            remove()
            val entry = ReadLaterEntry("123", "测试")
            assertTrue(add(entry))
            val old = requireNotNull(removalForCurrent(entry.tid))
            remove(entry.tid)
            assertTrue(add(entry))
            old()
            assertTrue(contains(entry.tid))
            val current = requireNotNull(removalForCurrent(entry.tid))
            ensureInitialized(context, "other")
            add(entry)
            current()
            assertTrue(contains(entry.tid))
            resetPreferences(context)
            assertTrue(contains(entry.tid))
            remove()
        }
    }

    @Test
    fun upgradeClearsOnlyLegacyPinsAndNewQueueSurvivesRestart() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val old = context.getSharedPreferences("hipda_pinned_threads", 0)
        old.edit().putString("pinned_1", "old").putString("pinned_guest", "old").commit()
        with(ReadLaterStore) {
            clearInMemoryForTest()
            ensureInitialized(context, "1")
            assertTrue(context.getSharedPreferences("hipda_pinned_threads", 0).all.isEmpty())
            assertTrue(add(ReadLaterEntry("18", "待读")))
            clearInMemoryForTest()
            ensureInitialized(context, "1")
            assertEquals("18", entries.value.single().tid)
            val restore = remove()
            ensureInitialized(context, "2")
            restore()
            assertTrue(entries.value.isEmpty())
        }
    }

    @Test
    fun switchingAccountsAndGuestRestoresOnlyTheirOwnQueues() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        with(ReadLaterStore) {
            ensureInitialized(context, "1001")
            assertTrue(add(ReadLaterEntry("11", "first")))
            ensureInitialized(context, "1002")
            assertTrue(entries.value.isEmpty())
            assertTrue(add(ReadLaterEntry("22", "second")))
            ensureInitialized(context, null)
            assertTrue(entries.value.isEmpty())
            ensureInitialized(context, "1001")
            assertEquals(listOf("11"), entries.value.map { it.tid })
            ensureInitialized(context, "1002")
            assertEquals(listOf("22"), entries.value.map { it.tid })
        }
    }
}
