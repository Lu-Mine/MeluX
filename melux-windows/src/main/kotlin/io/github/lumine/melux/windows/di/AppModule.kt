package io.github.lumine.melux.windows.di

import io.github.lumine.melux.core.db.LikeDao
import io.github.lumine.melux.core.db.PlaybackHistoryDao
import io.github.lumine.melux.core.db.PlaylistDao
import io.github.lumine.melux.core.db.PlaylistTrackDao
import io.github.lumine.melux.core.db.TrackDao
import io.github.lumine.melux.core.prefs.AppPreferences
import io.github.lumine.melux.playback.PlaybackCoordinator
import io.github.lumine.melux.source.script.PluginStore
import io.github.lumine.melux.source.script.SourceManager
import io.github.lumine.melux.windows.data.CatalogRepository
import io.github.lumine.melux.windows.data.LoginService
import io.github.lumine.melux.windows.data.SourceSession
import io.github.lumine.melux.windows.ui.ArtworkLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.dsl.module

/** Everything the window host hands to the composition. */
class AppDependencies(
    val session: SourceSession,
    val catalog: CatalogRepository,
    val artwork: ArtworkLoader,
    val login: LoginService,
    val manager: SourceManager,
    val store: PluginStore,
    val preferences: AppPreferences,
    val playback: PlaybackCoordinator,
    val likeDao: LikeDao,
    val historyDao: PlaybackHistoryDao,
    val trackDao: TrackDao,
)

val appModule = module {
    single { CoroutineScope(SupervisorJob() + Dispatchers.Default) }
    single { CatalogRepository(get<TrackDao>(), get<PlaylistDao>(), get<PlaylistTrackDao>()) }
    single { LoginService() }
    single { SourceSession(get<SourceManager>(), get<AppPreferences>(), get()) }
    single { ArtworkLoader { get<SourceSession>().current.value } }
    single { AppDependencies(get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get()) }
}
