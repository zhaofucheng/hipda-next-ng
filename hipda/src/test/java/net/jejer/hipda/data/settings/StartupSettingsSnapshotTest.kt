package net.jejer.hipda.data.settings

import android.app.Application
import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.jejer.hipda.data.network.DirectConnectConfig
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class StartupSettingsSnapshotTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val prefs get() = context.getSharedPreferences("hi_startup_settings_snapshot", Context.MODE_PRIVATE)
    private val previousMode = DirectConnectConfig.mode
    private val server = DohServer("private-label", "https://dns.example.org/private-id", listOf("1.1.1.1"), true)
    private val selected = DohSettings(custom = listOf(server)).select(server)

    @After
    fun restoreMode() {
        DirectConnectConfig.mode = previousMode
    }

    @Test
    fun inkBoldDefaultsOnAndSurvivesModeChangesAndColdStart() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            context.filesDir.resolve("ink.preferences_pb")
        }
        val snapshot = StartupSettingsSnapshotStore(context)
        val repo = WarmSettingsRepository(DataStoreSettingsRepository(store), snapshot, backgroundScope)
        assertTrue(repo.settings.value.eInkBoldText)
        assertTrue(repo.settings.value.eInkReadingGuide)
        assertEquals(SwipePagingMode.OFF, repo.settings.value.swipePagingMode)
        assertFalse(repo.settings.value.reverseVolumePaging)
        repo.setEInkReadingGuide(false)
        repo.setReverseVolumePaging(true)
        repo.setEInkModeEnabled(true)
        repo.setEInkBoldText(false)
        repo.setEInkModeEnabled(false)
        repo.setEInkModeEnabled(true)
        assertFalse(repo.settings.value.eInkBoldText)
        assertFalse(snapshot.read().eInkBoldText)
        repo.setEInkBoldText(true)
        assertTrue(snapshot.read().eInkBoldText)
        val restored = StartupSettingsSnapshotStore(context).read()
        assertFalse(restored.eInkReadingGuide)
        assertEquals(SwipePagingMode.OFF, restored.swipePagingMode)
        assertTrue(restored.reverseVolumePaging)
    }

    @Test
    fun feedbackPreferences_surviveRapidChangesMasterAndColdStart() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            context.filesDir.resolve("feedback.preferences_pb")
        }
        val repo = WarmSettingsRepository(DataStoreSettingsRepository(store), StartupSettingsSnapshotStore(context), backgroundScope)
        val disabled = setOf(HapticAction.SWITCH_FORUM, HapticAction.OPEN_THREAD)
        assertTrue(repo.settings.value.animationsEnabled)
        assertTrue(repo.settings.value.disabledHaptics.isEmpty())
        disabled.map { action -> launch { repo.setHapticActionEnabled(action, false) } }.forEach { it.join() }
        repo.setHapticFeedbackLevel(HapticFeedbackLevel.OFF)
        repo.setAnimationsEnabled(false)
        val restored = StartupSettingsSnapshotStore(context).read()
        assertEquals(disabled, restored.disabledHaptics)
        assertFalse(restored.animationsEnabled)
        assertEquals(HapticFeedbackLevel.OFF, restored.hapticFeedbackLevel)
        repo.setHapticFeedbackLevel(HapticFeedbackLevel.LIGHT)
        repo.setHapticActionEnabled(HapticAction.OPEN_THREAD, true)
        val edited = StartupSettingsSnapshotStore(context).read()
        assertEquals(setOf(HapticAction.SWITCH_FORUM), edited.disabledHaptics)
        assertEquals(HapticFeedbackLevel.LIGHT, edited.hapticFeedbackLevel)
        assertFalse(edited.animationsEnabled)
        assertEquals(edited.disabledHaptics, HapticAction.fromNames(setOf("SWITCH_FORUM", "UNKNOWN")))
    }

    @Test
    fun failedRead_preservesMirrorAndWaitsForSuccessfulReadEvenWhenEqual() = runTest {
        val mirror = StartupSettingsSnapshotStore(context)
        val trusted = AppSettings(themeMode = ThemeMode.DARK)
        mirror.write(trusted)
        var attempts = 0
        val delegate = object : FakeSettingsRepository() {
            override val confirmedSettings = flow {
                if (++attempts == 1) throw java.io.IOException("temporarily unavailable")
                emit(trusted)
            }
        }
        val repo = WarmSettingsRepository(delegate, mirror, backgroundScope)
        val actual = async { repo.confirmedSettings.first() }
        runCurrent()
        assertEquals(SettingsIssue.ReadFailed, repo.readIssue.value)
        assertFalse(actual.isCompleted)
        assertEquals(trusted, repo.settings.value)
        assertEquals(trusted, StartupSettingsSnapshotStore(context).read())
        repo.acknowledgeIssue()
        runCurrent()
        assertEquals(trusted, actual.await())
        assertEquals(null, repo.readIssue.value)
        assertEquals(2, attempts)
    }

    @Test
    fun coldStart_keepsDohOutOfBothMirrorsUntilDataStoreEmits() = runTest {
        val snapshot = StartupSettingsSnapshotStore(context)
        val initial = AppSettings(themeMode = ThemeMode.DARK, directConnectMode = DirectConnectMode.SMART)
        snapshot.write(initial.copy(doh = selected))
        assertEquals(initial.copy(dohPending = true), snapshot.read())
        val raw = requireNotNull(prefs.getString("snapshot_v15", null))
        assertFalse(raw.contains(server.name))
        assertFalse(raw.contains(server.host))
        assertFalse(raw.contains("private-id"))
        assertFalse(raw.contains(server.bootstrapIps.single()))
        assertFalse(raw.contains("selectedUrl"))

        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            context.filesDir.resolve("cold-start.preferences_pb")
        }
        val delegate = DataStoreSettingsRepository(dataStore)
        delegate.setDoh(selected, initial.forumServer)
        val repo = WarmSettingsRepository(delegate, StartupSettingsSnapshotStore(context), backgroundScope)
        assertEquals(initial.copy(dohPending = true), repo.settings.value)
        assertEquals(DirectConnectMode.SMART, DirectConnectConfig.mode)
        val request = async(start = CoroutineStart.UNDISPATCHED) { repo.awaitNetworkSettings() }
        assertFalse(request.isCompleted)
        assertEquals(AppSettings(doh = selected), request.await())
        assertEquals(DirectConnectMode.Default, DirectConnectConfig.mode)

        repo.setForumServer("https://mirror.example.org")
        repo.setDoh(selected, initial.forumServer)
        assertEquals(selected.select(null), repo.awaitNetworkSettings().doh)
        assertFalse(StartupSettingsSnapshotStore(context).read().dohPending)
    }

    @Test
    fun coldStart_onlySelectedPresetWaitsForTheAuthoritativeValue() = runTest {
        val snapshot = StartupSettingsSnapshotStore(context)
        val unselected = AppSettings(doh = selected.select(null))
        snapshot.write(unselected)
        val fake = object : FakeSettingsRepository(unselected) {
            override suspend fun setDoh(value: DohSettings, forumServer: String) {
                assertTrue(StartupSettingsSnapshotStore(context).read().dohPending)
                super.setDoh(value, forumServer)
            }
        }
        val repo = WarmSettingsRepository(fake, snapshot, backgroundScope)
        val immediate = async(start = CoroutineStart.UNDISPATCHED) { repo.awaitNetworkSettings() }
        assertTrue(immediate.isCompleted)
        assertEquals(DohSettings(), immediate.await().doh)

        val preset = DohServer.presets.first()
        repo.setDoh(selected.select(preset), unselected.forumServer)
        assertEquals(preset, repo.awaitNetworkSettings().doh.selected)
        val restarted = WarmSettingsRepository(fake, StartupSettingsSnapshotStore(context), backgroundScope)
        assertEquals(DohSettings(), restarted.settings.value.doh)
        val request = async(start = CoroutineStart.UNDISPATCHED) { restarted.awaitNetworkSettings() }
        assertFalse(request.isCompleted)
        assertEquals(preset, request.await().doh.selected)
    }

    @Test
    fun staleMarkerAndCorruptSnapshot_waitForNewForumWithoutRestoringOldSelection() = runTest {
        StartupSettingsSnapshotStore(context).markDohPending()
        prefs.edit().putString("snapshot_v15", "{").apply()
        val actual = AppSettings(forumServer = "https://mirror.example.org", doh = selected.select(null))
        val snapshot = StartupSettingsSnapshotStore(context)
        val repo = WarmSettingsRepository(FakeSettingsRepository(actual), snapshot, backgroundScope)
        val request = async(start = CoroutineStart.UNDISPATCHED) { repo.awaitNetworkSettings() }
        assertFalse(request.isCompleted)
        assertEquals(actual, request.await())
        assertFalse(StartupSettingsSnapshotStore(context).read().dohPending)
    }

    @Test
    fun legacySnapshot_ignoresResidualDohAndPreservesDirectConnectMigration() {
        prefs.edit().putString(
            "snapshot_v15",
            """{"autoDirectConnectEnabled":false,"floatingRefreshOnRight":false,"floatingRefreshYRatio":0.06,"doh":{"selectedUrl":"${DohServer.presets.first().url}"}}""",
        ).apply()
        val cold = StartupSettingsSnapshotStore(context).read()
        assertEquals(DohSettings(), cold.doh)
        assertFalse(cold.dohPending)
        assertEquals(DirectConnectMode.SYSTEM, cold.directConnectMode)
        assertEquals(DirectConnectMode.SYSTEM, DirectConnectConfig.mode)
        assertFalse(cold.floatingRefreshOnRight)
        assertEquals(0f, cold.floatingRefreshXRatio, 0.001f)
        assertEquals(0.06f, cold.floatingRefreshYRatio, 0.001f)

        StartupSettingsSnapshotStore(context).write(
            AppSettings(
                floatingRefreshOnRight = false,
                floatingRefreshXRatio = 0.35f,
                floatingRefreshYRatio = 0.45f,
                swipePagingMode = SwipePagingMode.ALWAYS,
            ),
        )
        val restored = StartupSettingsSnapshotStore(context).read()
        assertEquals(0.35f, restored.floatingRefreshXRatio, 0.001f)
        assertEquals(0.45f, restored.floatingRefreshYRatio, 0.001f)
        assertEquals(SwipePagingMode.ALWAYS, restored.swipePagingMode)
    }

    @Test
    fun delayedCollectionAndConcurrentWrite_cannotRestoreDeletedDoh() = runTest {
        val fake = FakeSettingsRepository(AppSettings(doh = selected))
        val releaseInitial = CompletableDeferred<Unit>()
        val releaseThemeRead = CompletableDeferred<Unit>()
        val delegate = object : SettingsRepository by fake {
            private var firstCollection = true
            override val settings = flow {
                val captured = fake.state.value
                if (firstCollection) {
                    firstCollection = false
                    releaseInitial.await()
                } else if (captured.doh == selected) {
                    releaseThemeRead.await()
                }
                emit(captured)
            }
        }
        val snapshot = StartupSettingsSnapshotStore(context)
        val repo = WarmSettingsRepository(delegate, snapshot, backgroundScope)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            repo.settings.collect { published ->
                if (published.doh.selected != null) assertEquals(fake.state.value.doh, published.doh)
            }
        }
        runCurrent()
        val theme = launch { repo.setThemeMode(ThemeMode.DARK) }
        runCurrent()
        val delete = launch { repo.setDoh(selected.remove(server), AppSettings.DEFAULT_FORUM_SERVER) }
        runCurrent()
        releaseThemeRead.complete(Unit)
        theme.join()
        delete.join()
        val expected = AppSettings(themeMode = ThemeMode.DARK)
        assertEquals(expected, repo.settings.value)

        releaseInitial.complete(Unit)
        runCurrent()
        assertEquals(expected, repo.settings.value)
        assertEquals(expected, snapshot.read())
    }
}
