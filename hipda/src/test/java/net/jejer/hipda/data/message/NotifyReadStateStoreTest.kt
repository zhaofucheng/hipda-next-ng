package net.jejer.hipda.data.message

import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import net.jejer.hipda.parser.message.NotifyItem
import net.jejer.hipda.parser.message.NotifyKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class NotifyReadStateStoreTest {

    @get:Rule
    val tempFolder: TemporaryFolder = TemporaryFolder()

    private fun createDataStore(
        file: File,
        scope: CoroutineScope,
    ): DataStore<Preferences> = PreferenceDataStoreFactory.create(
        corruptionHandler = ReplaceFileCorruptionHandler(
            produceNewData = { emptyPreferences() },
        ),
        scope = scope,
        produceFile = { file },
    )

    private fun newStoreFile(name: String = "notify_read_state.preferences_pb"): File =
        File(tempFolder.newFolder(), name)

    @Test
    fun freshStore_returnsEmptyDefaultStateForAccount() = runTest {
        val store = NotifyReadStateStore(createDataStore(newStoreFile(), backgroundScope))
        assertEquals(AccountNotifyReadState(), store.getState("10001"))
        assertEquals(AccountNotifyReadState(), store.observeState("10001").first())
    }

    @Test
    fun markRead_persistsAcrossInstancesAndIsolatesByOwnerUid() = runTest {
        val file = newStoreFile()
        val scope1 = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        try {
            val store1 = NotifyReadStateStore(createDataStore(file, scope1))
            store1.syncLoadedFeed("10001", listOf("k1", "k2", "k3"))
            store1.markRead("10001", "k1")
            store1.syncLoadedFeed("10002", listOf("k1", "k4"))
            store1.markRead("10002", "k4")
        } finally {
            scope1.cancel()
            advanceUntilIdle()
            scope1.coroutineContext[Job]?.join()
        }

        val scope2 = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        try {
            val store2 = NotifyReadStateStore(createDataStore(file, scope2))
            val stateA = store2.getState("10001")
            val stateB = store2.getState("10002")

            assertEquals(listOf("k1"), stateA.readKeys)
            assertEquals(listOf("k2", "k3"), stateA.unreadKeys)

            assertEquals(listOf("k4"), stateB.readKeys)
            assertEquals(listOf("k1"), stateB.unreadKeys)
        } finally {
            scope2.cancel()
            advanceUntilIdle()
            scope2.coroutineContext[Job]?.join()
        }
    }

    @Test
    fun markRead_capsReadKeysAt500RetainingMostRecentAndMovesDuplicatesToEnd() = runTest {
        val store = NotifyReadStateStore(createDataStore(newStoreFile(), backgroundScope))
        val initialKeys = (1..520).map { "KEY:$it" }
        store.markAllRead(
            ownerUid = "10001",
            knownKeys = initialKeys,
            suppressedServerCount = 0,
            timestampMs = 1_000L,
        )

        val afterCap = store.getState("10001")
        assertEquals(NotifyReadStateStore.MAX_READ_KEYS, afterCap.readKeys.size)
        assertEquals("KEY:21", afterCap.readKeys.first())
        assertEquals("KEY:520", afterCap.readKeys.last())

        // Re-marking KEY:21 moves it to the most-recent tail so subsequent eviction drops KEY:22 instead.
        store.markRead("10001", "KEY:21")
        store.markRead("10001", "KEY:521")

        val afterRefresh = store.getState("10001")
        assertEquals(NotifyReadStateStore.MAX_READ_KEYS, afterRefresh.readKeys.size)
        assertTrue(afterRefresh.readKeys.contains("KEY:21"))
        assertFalse(afterRefresh.readKeys.contains("KEY:22"))
        assertEquals("KEY:521", afterRefresh.readKeys.last())
    }

    @Test
    fun partialFeedDoesNotMarkMissingRowsReadOrResetSystemFingerprint() = runTest {
        val store = NotifyReadStateStore(createDataStore(newStoreFile(), backgroundScope))
        store.syncLoadedFeed("10001", listOf("a", "b"))
        store.updateLastNotifiedFingerprint("10001", "already-posted")
        val partial = store.syncLoadedFeedWithNewFlags("10001", listOf("a" to false)).state
        assertEquals(listOf("a", "b"), partial.unreadKeys)
        assertEquals("already-posted", partial.lastNotifiedFingerprint)
        assertEquals(listOf("b"), store.markRead("10001", "a").unreadKeys)
    }

    @Test
    fun syncLoadedFeed_computesUnreadAgainstReadKeysAndClearsSuppressedServerCount() = runTest {
        val store = NotifyReadStateStore(createDataStore(newStoreFile(), backgroundScope))
        store.markAllRead(
            ownerUid = "10001",
            knownKeys = listOf("k1", "k2"),
            suppressedServerCount = 5,
            timestampMs = 2_000L,
        )
        assertEquals(5, store.getState("10001").suppressedServerNotifyCount)

        val synced = store.syncLoadedFeed("10001", listOf("k1", "k2", "k3", "k3"))
        assertEquals(listOf("k1", "k2"), synced.readKeys)
        assertEquals(listOf("k3"), synced.unreadKeys)
        assertEquals(0, synced.suppressedServerNotifyCount)
    }

    @Test
    fun markAllRead_doesNotIncludeLaterArrivalsOrReviveOldKeys() = runTest {
        val store = NotifyReadStateStore(createDataStore(newStoreFile(), backgroundScope))
        val confirmed = store.syncLoadedFeed("10001", listOf("a", "b")).unreadKeys
        store.syncLoadedFeed("10001", listOf("c", "b", "a"))
        val saved = store.markAllRead("10001", confirmed, 2, 123L)
        assertEquals(listOf("c"), saved.unreadKeys)
        assertEquals(setOf("a", "b"), saved.readKeys.toSet())
        val again = store.syncLoadedFeedWithNewFlags("10001", listOf("a" to true, "c" to true)).state
        assertEquals(listOf("c"), again.unreadKeys)
    }

    @Test
    fun markAllRead_persistsKnownKeysWatermarkAndTimestampAndClearsUnread() = runTest {
        val store = NotifyReadStateStore(createDataStore(newStoreFile(), backgroundScope))
        store.syncLoadedFeed("10001", listOf("a", "b"))

        val marked = store.markAllRead(
            ownerUid = "10001",
            knownKeys = listOf("a", "b", "c"),
            suppressedServerCount = 4,
            timestampMs = 99_999L,
        )

        assertEquals(listOf("a", "b", "c"), marked.readKeys)
        assertTrue(marked.unreadKeys.isEmpty())
        assertEquals(4, marked.suppressedServerNotifyCount)
        assertEquals(99_999L, marked.markAllReadAtMs)
    }

    @Test
    fun corruptedProtoFileOnDisk_recoversToEmptyDefaultsWithoutThrowing() = runTest {
        val file = newStoreFile()
        file.writeBytes(byteArrayOf(0x00, 0xFF.toByte(), 0x7A, 0x13, 0x55))

        val store = NotifyReadStateStore(createDataStore(file, backgroundScope))
        assertEquals(AccountNotifyReadState(), store.getState("10001"))

        store.markRead("10001", "recovered_key")
        assertEquals(listOf("recovered_key"), store.getState("10001").readKeys)
    }

    @Test
    fun corruptedJsonAndWrongPreferenceTypes_fallbackToEmptyDefaultsWithoutAffectingOtherAccounts() = runTest {
        val dataStore = createDataStore(newStoreFile(), backgroundScope)
        val store = NotifyReadStateStore(dataStore)
        store.markRead("10003", "valid_key")

        dataStore.edit { prefs ->
            prefs[stringPreferencesKey(NotifyReadStateStore.preferenceKeyName("10001"))] = "{not-valid-json"
            prefs[intPreferencesKey(NotifyReadStateStore.preferenceKeyName("10002"))] = 42
        }

        assertEquals(AccountNotifyReadState(), store.getState("10001"))
        assertEquals(AccountNotifyReadState(), store.getState("10002"))
        assertEquals(listOf("valid_key"), store.getState("10003").readKeys)
    }

    @Test
    fun ioExceptionFromDataStore_emitsEmptyDefaultsWithoutThrowing() = runTest {
        val failingDataStore = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = flow {
                throw IOException("Simulated disk read failure")
            }

            override suspend fun updateData(
                transform: suspend (t: Preferences) -> Preferences,
            ): Preferences = emptyPreferences()
        }

        val store = NotifyReadStateStore(failingDataStore)
        assertEquals(AccountNotifyReadState(), store.getState("10001"))
        assertEquals(AccountNotifyReadState(), store.observeState("10001").first())
    }

    @Test
    fun notifyEntryComputeKey_ignoresRelativeTimeDriftAcrossRefreshes() {
        val fiveMinsAgo = NotifyItem(
            kind = NotifyKind.REPLY,
            title = "测试帖子",
            info = "回复了你的帖子",
            time = "5 分钟前",
            author = "alice",
            authorUid = "2001",
            tid = "300001",
            pid = "900001",
            avatarUrl = null,
            isNew = true,
        )
        val tenMinsAgo = fiveMinsAgo.copy(time = "10 分钟前", isNew = false)
        val yesterday = fiveMinsAgo.copy(time = "昨天 23:55", isNew = false)
        val differentPid = fiveMinsAgo.copy(pid = "900002")

        assertEquals(NotifyEntry.computeKey(fiveMinsAgo), NotifyEntry.computeKey(tenMinsAgo))
        assertEquals(NotifyEntry.computeKey(fiveMinsAgo), NotifyEntry.computeKey(yesterday))
        assertNotEquals(NotifyEntry.computeKey(fiveMinsAgo), NotifyEntry.computeKey(differentPid))

        val systemNoticeEarly = NotifyItem(
            kind = NotifyKind.SYSTEM,
            title = "系统通知",
            info = "您的主题已加精",
            time = "1 分钟前",
            author = "系统",
            authorUid = null,
            tid = null,
            pid = null,
            avatarUrl = null,
            isNew = true,
        )
        val systemNoticeLater = systemNoticeEarly.copy(time = "3 小时前", isNew = false)
        assertEquals(NotifyEntry.computeKey(systemNoticeEarly), NotifyEntry.computeKey(systemNoticeLater))
    }

    @Test
    fun aggregate_legacyKeysRequireEvidenceAndKeepUnrelatedUnread() = runTest {
        val store = NotifyReadStateStore(createDataStore(newStoreFile(), backgroundScope))
        store.syncLoadedFeed("10001", listOf("a", "b", "c", "older"))
        store.markRead("10001", "b")
        store.markRead("10001", "c")
        val upgraded = store.syncLoadedFeedWithNewFlags(
            "10001", listOf("a" to true, "b" to true, "c" to false),
            expectedServerNewCount = 1, excludeKnownUnread = true,
            versions = mapOf("a" to "v1", "b" to "v1", "c" to "v1"), confirmedNewFlags = true,
        )
        assertEquals(2, upgraded.resolved)
        assertEquals(listOf("a", "b", "older"), upgraded.state.unreadKeys)
        assertEquals(listOf("c"), upgraded.state.readKeys)
        store.markRead("10001", "b")
        val replay = store.syncLoadedFeedWithNewFlags(
            "10001", listOf("b" to true), versions = mapOf("b" to "v1"), confirmedNewFlags = true,
        )
        assertEquals(listOf("a", "older"), replay.state.unreadKeys)
        assertTrue("b" in replay.state.readKeys)
    }

    @Test
    fun aggregate_partialRetryCannotCountTheSameUpdateTwice() = runTest {
        val store = NotifyReadStateStore(createDataStore(newStoreFile(), backgroundScope))
        store.syncLoadedFeedWithNewFlags("10001", listOf("a" to true), versions = mapOf("a" to "v1"))
        suspend fun refresh(remaining: Int, version: String, vararg more: Pair<String, Boolean>) =
            store.syncLoadedFeedWithNewFlags(
                "10001", listOf("a" to true) + more, expectedServerNewCount = remaining,
                excludeKnownUnread = true, allowFallback = false, versions = mapOf("a" to version),
            )
        assertEquals(1, refresh(2, "v2").resolved)
        assertEquals(0, refresh(1, "v2").resolved)
        val stale = refresh(1, "v1")
        assertEquals(setOf("a"), stale.stale)
        assertEquals("v2", stale.state.threadEvents["a"]?.version)
        val complete = refresh(1, "v2", "b" to true)
        assertEquals(1, complete.resolved)
        assertEquals(listOf("a", "b"), complete.state.unreadKeys)
    }

    @Test
    fun mixedMarkers_neverFillWithReadRowsOrOlderHistory() = runTest {
        val store = NotifyReadStateStore(createDataStore(newStoreFile(), backgroundScope))
        store.markRead("10001", "opened")
        val partial = store.syncLoadedFeedWithNewFlags(
            "10001", listOf("opened" to false, "b" to true, "history" to false), expectedServerNewCount = 2,
        ).state
        assertEquals(listOf("b"), partial.unreadKeys)
        assertFalse("history" in partial.readKeys)
        val retry = store.syncLoadedFeedWithNewFlags(
            "10001", listOf("a" to false, "b" to false, "history" to false),
            expectedServerNewCount = 2, allowFallback = false,
        ).state
        assertEquals(listOf("a", "b"), retry.unreadKeys)
        assertTrue("opened" in retry.readKeys)
        assertTrue("history" in retry.readKeys)
    }

    @Test
    fun mixedMarkers_reserveAllConfirmedRowsAndIgnoreStaleReadFlags() = runTest {
        val store = NotifyReadStateStore(createDataStore(newStoreFile(), backgroundScope))
        store.markRead("10001", "opened")
        val stale = store.syncLoadedFeedWithNewFlags(
            "10001", listOf("unknown" to false, "opened" to true), expectedServerNewCount = 1,
        ).state
        assertTrue(stale.unreadKeys.isEmpty())
        val complete = store.syncLoadedFeedWithNewFlags(
            "10001", listOf("unknown" to false, "a" to true, "b" to true), expectedServerNewCount = 2,
        ).state
        assertEquals(listOf("a", "b"), complete.unreadKeys)
    }

    @Test
    fun syncLoadedFeedWithNewFlags_usesExpectedServerNewCountFallbackWhenNoExplicitNewFlags() = runTest {
        val store = NotifyReadStateStore(createDataStore(newStoreFile(), backgroundScope))
        store.markRead("10001", "old_read")

        val synced = store.syncLoadedFeedWithNewFlags(
            ownerUid = "10001",
            feedItems = listOf(
                "fresh_1" to false,
                "old_read" to false,
                "fresh_2" to false,
                "historical_3" to false,
            ),
            expectedServerNewCount = 2,
        ).state

        assertEquals(listOf("fresh_1", "fresh_2"), synced.unreadKeys)
        assertTrue("historical_3" in synced.readKeys)
        assertTrue("old_read" in synced.readKeys)
    }
}
