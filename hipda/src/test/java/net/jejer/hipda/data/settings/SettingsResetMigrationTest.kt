package net.jejer.hipda.data.settings

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import net.jejer.hipda.data.network.DirectConnectConfig
import net.jejer.hipda.di.SettingsModule
import net.jejer.hipda.feature.app.SharedPrefsReleaseNotesPromptStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SettingsResetMigrationTest {
    private lateinit var app: Context
    private var previousMode: DirectConnectMode = DirectConnectMode.Default

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        previousMode = DirectConnectConfig.mode
        app.getSharedPreferences(SettingsResetMigration.MIGRATION_PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("hi_startup_settings_snapshot", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("hipda_read_later", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences(SharedPrefsReleaseNotesPromptStore.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        val dsFile = SettingsModule.settingsDataStoreFile(app)
        listOf(dsFile, dsFile.parentFile?.resolve("${dsFile.name}.bak"), dsFile.parentFile?.resolve("${dsFile.name}.tmp"))
            .forEach { it?.delete() }
    }

    @After
    fun tearDown() {
        DirectConnectConfig.mode = previousMode
    }

    @Test
    fun freshInstall_marksVersionWithoutDeletingOrSettingNotice() {
        val ran = SettingsResetMigration.runIfNeeded(app, currentVersionCode = 1090)
        assertFalse(ran)
        assertFalse(SettingsResetMigration.hasPendingNotice(app))
        val prefs = app.getSharedPreferences(SettingsResetMigration.MIGRATION_PREFS_NAME, Context.MODE_PRIVATE)
        assertEquals(1090, prefs.getInt(SettingsResetMigration.KEY_LAST_RESET_VERSION, 0))
    }

    @Test
    fun upgradeFromOlderVersion_resetsSettingsPreservingReadLaterQueueAndIsIdempotent() {
        val dsFile = SettingsModule.settingsDataStoreFile(app)
        dsFile.parentFile?.mkdirs()
        dsFile.writeText("old-datastore")
        val bakFile = dsFile.parentFile!!.resolve("${dsFile.name}.bak").apply { writeText("old-bak") }
        val tmpFile = dsFile.parentFile!!.resolve("${dsFile.name}.tmp").apply { writeText("old-tmp") }

        val snapshotPrefs = app.getSharedPreferences("hi_startup_settings_snapshot", Context.MODE_PRIVATE)
        snapshotPrefs.edit().putString("snapshot_v15", """{"directConnectMode":"IPV4_ONLY"}""").commit()

        val releasePrefs = app.getSharedPreferences(SharedPrefsReleaseNotesPromptStore.PREFS_NAME, Context.MODE_PRIVATE)
        releasePrefs.edit().putInt(SharedPrefsReleaseNotesPromptStore.KEY_LAST_SEEN_VERSION_CODE, 1081).commit()

        val readLaterPrefs = app.getSharedPreferences("hipda_read_later", Context.MODE_PRIVATE)
        val preservedQueue = """[{"tid":"123","title":"keep-me"}]"""
        readLaterPrefs.edit()
            .putString("entries_u1", preservedQueue)
            .putBoolean("right", false)
            .putFloat("x_ratio", 0.3f)
            .putFloat("ratio", 0.5f)
            .putBoolean("auto_remove_on_open", true)
            .putString("icon_color", "teal")
            .commit()

        DirectConnectConfig.mode = DirectConnectMode.IPV4_ONLY

        val ran = SettingsResetMigration.runIfNeeded(app, currentVersionCode = 1090)
        assertTrue(ran)
        assertTrue(SettingsResetMigration.hasPendingNotice(app))
        assertFalse(dsFile.exists())
        assertFalse(bakFile.exists())
        assertFalse(tmpFile.exists())
        assertFalse(snapshotPrefs.contains("snapshot_v15"))
        assertEquals(DirectConnectMode.SYSTEM, DirectConnectConfig.mode)

        // UI preference keys cleared, queue preserved verbatim
        assertEquals(preservedQueue, readLaterPrefs.getString("entries_u1", null))
        assertFalse(readLaterPrefs.contains("right"))
        assertFalse(readLaterPrefs.contains("x_ratio"))
        assertFalse(readLaterPrefs.contains("ratio"))
        assertFalse(readLaterPrefs.contains("auto_remove_on_open"))
        assertFalse(readLaterPrefs.contains("icon_color"))

        // Idempotent on second launch: newly written DataStore survives
        dsFile.writeText("new-v1.9-datastore")
        assertFalse(SettingsResetMigration.runIfNeeded(app, currentVersionCode = 1090))
        assertTrue(dsFile.exists())
        assertEquals("new-v1.9-datastore", dsFile.readText())

        SettingsResetMigration.clearPendingNotice(app)
        assertFalse(SettingsResetMigration.hasPendingNotice(app))
    }
}
