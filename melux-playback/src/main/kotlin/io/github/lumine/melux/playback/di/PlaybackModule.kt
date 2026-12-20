package io.github.lumine.melux.playback.di

import io.github.lumine.melux.core.db.CachedLyricDao
import io.github.lumine.melux.core.db.PlaybackHistoryDao
import io.github.lumine.melux.core.model.LyricsCapability
import io.github.lumine.melux.core.model.PlaybackCapability
import io.github.lumine.melux.core.platform.MeluxPaths
import io.github.lumine.melux.playback.DeckAudioEngine
import io.github.lumine.melux.playback.PlaybackCoordinator
import io.github.lumine.melux.playback.RoutingPlaybackGateway
import io.github.lumine.melux.playback.cache.HttpRangeAudioCache
import io.github.lumine.melux.playback.createDesktopDeckAudioEngine
import io.github.lumine.melux.playback.lyrics.LyricsRepository
import io.github.lumine.melux.source.script.SourceManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import org.koin.core.qualifier.named
import org.koin.dsl.module

private const val PLAYBACK_SCOPE_NAME = "meluxPlaybackScope"
private const val PLAYBACK_HTTP_CLIENT_NAME = "meluxPlaybackHttpClient"

/**
 * Koin dependency module for `:melux-playback`.
 *
 * Expects `:melux-core` (`coreModule`) and `:melux-source` (`sourceModule`) to be loaded alongside it.
 */
val playbackModule = module {
    single<CoroutineScope>(named(PLAYBACK_SCOPE_NAME)) {
        CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    single<OkHttpClient>(named(PLAYBACK_HTTP_CLIENT_NAME)) {
        OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    single<HttpRangeAudioCache> {
        HttpRangeAudioCache(
            cacheDir = MeluxPaths.root.resolve("audio-cache"),
            httpClient = get(named(PLAYBACK_HTTP_CLIENT_NAME)),
        )
    }

    single<DeckAudioEngine> {
        createDesktopDeckAudioEngine()
    }

    single<RoutingPlaybackGateway> {
        val sourceManager: SourceManager = get()
        RoutingPlaybackGateway(
            lookupPlayback = { providerId -> sourceManager.provider(providerId) },
            lookupLyrics = { providerId -> sourceManager.provider(providerId) },
        )
    }

    single<PlaybackCapability> { get<RoutingPlaybackGateway>() }
    single<LyricsCapability> { get<RoutingPlaybackGateway>() }

    single<LyricsRepository> {
        LyricsRepository(
            cachedLyricDao = getOrNull<CachedLyricDao>(),
            capability = get<LyricsCapability>(),
        )
    }

    single<PlaybackCoordinator> {
        PlaybackCoordinator(
            engine = get(),
            playbackCapability = get(),
            audioCache = get(),
            scope = get(named(PLAYBACK_SCOPE_NAME)),
            lyricsRepository = get(),
            historyDao = getOrNull<PlaybackHistoryDao>(),
        )
    }
}
