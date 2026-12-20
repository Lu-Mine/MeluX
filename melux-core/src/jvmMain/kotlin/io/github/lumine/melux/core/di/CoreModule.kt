package io.github.lumine.melux.core.di

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import io.github.lumine.melux.core.db.MeluxDatabase
import io.github.lumine.melux.core.db.createMeluxDatabase
import io.github.lumine.melux.core.platform.MeluxPaths
import io.github.lumine.melux.core.prefs.AppPreferences
import org.koin.dsl.module

val coreModule = module {
    single<MeluxDatabase> { createMeluxDatabase() }
    single { get<MeluxDatabase>().trackDao() }
    single { get<MeluxDatabase>().playlistDao() }
    single { get<MeluxDatabase>().playlistTrackDao() }
    single { get<MeluxDatabase>().likeDao() }
    single { get<MeluxDatabase>().playbackHistoryDao() }
    single { get<MeluxDatabase>().cachedLyricDao() }
    single<DataStore<Preferences>> {
        MeluxPaths.ensureDirectories()
        PreferenceDataStoreFactory.create(
            corruptionHandler = AppPreferences.corruptionHandler,
            produceFile = { MeluxPaths.preferences.toFile() },
        )
    }
    single { AppPreferences(get()) }
}
