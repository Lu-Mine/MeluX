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

enum class LibraryCategory(val label: String, val symbol: String) {
    Songs("已喜欢歌曲", "heart"),
    Playlists("歌单", "music.note.list"),
    Albums("专辑", "music.note.square.stack.fill"),
    History("最近播放", "clock"),
}

enum class NavMotionKind {
    Tab,
    Push,
    Pop,
}

/** Primary tabs & detail routes matching upstream MeiloX navigation structure. */
sealed interface Destination {
    data object Home : Destination
    data object Discover : Destination
    data class Library(val category: LibraryCategory = LibraryCategory.Playlists) : Destination
    data class Search(val initialQuery: String = "") : Destination
    data object Settings : Destination
    data object Playlists : Destination // Legacy alias mapped to Library(Playlists) / Discover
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

    var lastMotion by mutableStateOf(NavMotionKind.Tab)
        private set

    val current: Destination get() = entries.last().destination
    val canGoBack: Boolean get() = entries.size > 1

    fun push(destination: Destination) {
        if (entries.lastOrNull()?.destination == destination) return
        lastMotion = NavMotionKind.Push
        entries = entries + NavEntry(nextId++, destination)
    }

    /** Primary tab / sidebar roots replace the stack instead of growing it. */
    fun root(destination: Destination) {
        val top = entries.last()
        if (entries.size == 1 && top.destination == destination) return
        lastMotion = NavMotionKind.Tab
        entries = listOf(NavEntry(nextId++, destination))
    }

    fun back(): Boolean {
        if (!canGoBack) return false
        lastMotion = NavMotionKind.Pop
        entries = entries.dropLast(1)
        return true
    }
}

val LocalNavigator = staticCompositionLocalOf { Navigator() }
