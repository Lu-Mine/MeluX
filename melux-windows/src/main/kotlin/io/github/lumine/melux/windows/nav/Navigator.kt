package io.github.lumine.melux.windows.nav

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import io.github.lumine.melux.core.model.AlbumRef
import io.github.lumine.melux.core.model.ArtistRef
import io.github.lumine.melux.core.model.ContentRef
import io.github.lumine.melux.core.model.PlaylistRef

/** Everything the shell can show. Phase 1 has no player, so there is no player destination. */
sealed interface Destination {
    data object Home : Destination
    data object Search : Destination
    data object Playlists : Destination
    data object Settings : Destination
    data class Playlist(val ref: PlaylistRef) : Destination
    data class Album(val ref: AlbumRef) : Destination
    data class Artist(val ref: ArtistRef) : Destination
}

/** One stack entry; the id keeps `AnimatedContent` from reusing a screen for a different ref. */
@Immutable
data class NavEntry(val id: Long, val destination: Destination)

fun ContentRef.toDestination(): Destination? = when (this) {
    is PlaylistRef -> Destination.Playlist(this)
    is AlbumRef -> Destination.Album(this)
    is ArtistRef -> Destination.Artist(this)
    is io.github.lumine.melux.core.model.TrackRef -> null
}

@Stable
class Navigator {
    private var nextId = 1L

    var entries by mutableStateOf(listOf(NavEntry(0L, Destination.Home)))
        private set

    val current: Destination get() = entries.last().destination
    val canGoBack: Boolean get() = entries.size > 1

    fun push(destination: Destination) {
        entries = entries + NavEntry(nextId++, destination)
    }

    /** Sidebar roots replace the stack instead of growing it. */
    fun root(destination: Destination) {
        val top = entries.last()
        if (top.destination == destination) return
        entries = listOf(NavEntry(nextId++, destination))
    }

    fun back(): Boolean {
        if (!canGoBack) return false
        entries = entries.dropLast(1)
        return true
    }
}

val LocalNavigator = staticCompositionLocalOf { Navigator() }
