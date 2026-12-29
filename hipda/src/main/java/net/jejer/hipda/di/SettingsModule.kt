package net.jejer.hipda.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import net.jejer.hipda.data.settings.DataStoreSettingsRepository
import net.jejer.hipda.data.settings.SettingsRepository
import net.jejer.hipda.data.settings.SettingsResetMigration
import net.jejer.hipda.data.settings.StartupSettingsSnapshotStore
import net.jejer.hipda.data.settings.WarmSettingsRepository

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class SettingsDataStore

@Module
@InstallIn(SingletonComponent::class)
object SettingsModule {

    const val SETTINGS_STORE_NAME: String = "settings"

    internal fun settingsDataStoreFile(context: Context): File =
        context.preferencesDataStoreFile(SETTINGS_STORE_NAME)

    @Provides
    @Singleton
    @SettingsDataStore
    fun provideSettingsDataStore(
        @ApplicationContext context: Context,
        @ApplicationScope scope: CoroutineScope,
    ): DataStore<Preferences> {
        runCatching { SettingsResetMigration.runIfNeeded(context) }
        StartupSettingsSnapshotStore.forContext(context)
        return PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler(
                produceNewData = { emptyPreferences() },
            ),
            scope = scope,
            produceFile = { settingsDataStoreFile(context) },
        )
    }

    @Provides
    @Singleton
    fun provideSettingsRepository(
        @SettingsDataStore dataStore: DataStore<Preferences>,
        @ApplicationScope scope: CoroutineScope,
    ): SettingsRepository {
        val delegate = DataStoreSettingsRepository(dataStore)
        val snapshotStore = StartupSettingsSnapshotStore.peekActiveOrNull() ?: return delegate
        return WarmSettingsRepository(
            delegate = delegate,
            snapshotStore = snapshotStore,
            scope = scope,
        )
    }
}
