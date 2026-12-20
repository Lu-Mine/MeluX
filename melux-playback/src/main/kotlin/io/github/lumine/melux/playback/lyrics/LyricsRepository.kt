package io.github.lumine.melux.playback.lyrics

import io.github.lumine.melux.core.db.CachedLyricDao
import io.github.lumine.melux.core.db.TrackKeys
import io.github.lumine.melux.core.db.toCachedEntity
import io.github.lumine.melux.core.db.toSourceLyrics
import io.github.lumine.melux.core.model.LyricsCapability
import io.github.lumine.melux.core.model.SourceLyrics
import io.github.lumine.melux.core.model.TrackRef

/**
 * Coordinates cached Room lyrics ([CachedLyricDao]) with live source fetches ([LyricsCapability])
 * and parses them into [ParsedLyrics].
 */
class LyricsRepository(
    private val cachedLyricDao: CachedLyricDao? = null,
    private val lyricsFetcher: suspend (TrackRef) -> SourceLyrics?,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    constructor(
        cachedLyricDao: CachedLyricDao?,
        capability: LyricsCapability,
        clock: () -> Long = System::currentTimeMillis,
    ) : this(
        cachedLyricDao = cachedLyricDao,
        lyricsFetcher = { ref -> capability.getLyrics(ref) },
        clock = clock,
    )

    /**
     * Loads lyrics for [trackRef]: checks Room cache first, falls back to [lyricsFetcher],
     * persists freshly fetched lyrics into Room, and returns [ParsedLyrics] (or null if none).
     */
    suspend fun getLyrics(trackRef: TrackRef, forceRefresh: Boolean = false): ParsedLyrics? {
        val key = TrackKeys.of(trackRef.providerId, trackRef.trackId)

        if (!forceRefresh && cachedLyricDao != null) {
            val cached = cachedLyricDao.byTrackKey(key)
            if (cached != null) {
                return LyricParser.parse(cached.toSourceLyrics())
            }
        }

        val fetched = lyricsFetcher(trackRef) ?: return null
        if (cachedLyricDao != null) {
            cachedLyricDao.upsert(
                fetched.toCachedEntity(
                    trackKey = key,
                    sourceName = fetched.sourceName ?: trackRef.providerId,
                    updatedAt = clock(),
                ),
            )
        }
        return LyricParser.parse(fetched)
    }

    suspend fun invalidate(trackRef: TrackRef) {
        val key = TrackKeys.of(trackRef.providerId, trackRef.trackId)
        cachedLyricDao?.delete(key)
    }

    suspend fun clearCache() {
        cachedLyricDao?.clear()
    }
}
