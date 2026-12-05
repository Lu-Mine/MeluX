package io.github.lumine.melux.windows.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Tells `Modifier.layerBackdrop` whether the captured pixels can change. The glass surfaces reuse
 * the previous frame while the revision is unchanged, so the revision must move on every visible
 * change: scrolling, new content and freshly decoded artwork.
 */
@Stable
class BackdropRevision {
    private val generation = mutableLongStateOf(0L)
    private val scrollProviders = mutableListOf<() -> Long>()

    val value: Long
        get() {
            var hash = generation.longValue
            for (provider in scrollProviders) hash = hash * 31L + provider()
            return hash
        }

    fun bump() {
        generation.longValue++
    }

    fun addScroll(provider: () -> Long) {
        scrollProviders += provider
    }

    fun removeScroll(provider: () -> Long) {
        scrollProviders -= provider
    }
}

val LocalBackdropRevision = staticCompositionLocalOf { BackdropRevision() }

@Composable
fun TrackBackdropScroll(state: LazyListState) {
    val revision = LocalBackdropRevision.current
    val provider = remember(state, revision) {
        { state.firstVisibleItemIndex.toLong() * 100_000L + state.firstVisibleItemScrollOffset }
    }
    DisposableEffect(provider) {
        revision.addScroll(provider)
        onDispose { revision.removeScroll(provider) }
    }
}

@Composable
fun TrackBackdropScroll(state: LazyGridState) {
    val revision = LocalBackdropRevision.current
    val provider = remember(state, revision) {
        { state.firstVisibleItemIndex.toLong() * 100_000L + state.firstVisibleItemScrollOffset }
    }
    DisposableEffect(provider) {
        revision.addScroll(provider)
        onDispose { revision.removeScroll(provider) }
    }
}

@Composable
fun TrackBackdropScroll(state: ScrollState) {
    val revision = LocalBackdropRevision.current
    val provider = remember(state, revision) { { state.value.toLong() } }
    DisposableEffect(provider) {
        revision.addScroll(provider)
        onDispose { revision.removeScroll(provider) }
    }
}
