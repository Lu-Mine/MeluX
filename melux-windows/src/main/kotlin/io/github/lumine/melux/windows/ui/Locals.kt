package io.github.lumine.melux.windows.ui

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.core.db.LikeDao
import io.github.lumine.melux.core.db.TrackDao
import io.github.lumine.melux.core.model.ContentRef
import io.github.lumine.melux.glasmio.render.LayerBackdrop
import io.github.lumine.melux.playback.PlaybackCoordinator

/** The single-window backdrop every glass surface samples. Provided once by the window host. */
val LocalBackdrop = staticCompositionLocalOf<LayerBackdrop> { error("LayerBackdrop is not provided") }

/**
 * Insets a page respects so readable content clears the docked sidebar, pinned header,
 * and floating LandscapeMiniPlayer capsule.
 */
data class ContentInsets(
    val start: Dp,
    val end: Dp,
    val top: Dp = 12.dp,
    val bottom: Dp = 36.dp,
)

val LocalContentInsets = staticCompositionLocalOf {
    ContentInsets(0.dp, 0.dp)
}

/** Controls whether detail pages (Playlist / Album / Artist) extract an ambient cover gradient. */
val LocalColorfulPageBackgrounds = compositionLocalOf { true }

/** Exposes [PlaybackCoordinator] to track context menus (enqueueNext, appendToQueue, EQ, etc.). */
val LocalPlaybackCoordinator = staticCompositionLocalOf<PlaybackCoordinator?> { null }

/** Exposes [LikeDao] & [TrackDao] so track rows and player star button can observe/toggle likes. */
val LocalLikeDao = staticCompositionLocalOf<LikeDao?> { null }
val LocalTrackDao = staticCompositionLocalOf<TrackDao?> { null }

/** Allows any component (e.g. TrackActionMenu or Player Title) to navigate to an Album/Artist/Playlist. */
val LocalOpenContent = staticCompositionLocalOf<(ContentRef) -> Unit> { {} }
