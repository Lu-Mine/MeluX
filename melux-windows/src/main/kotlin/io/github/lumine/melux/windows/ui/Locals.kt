package io.github.lumine.melux.windows.ui

import androidx.compose.runtime.staticCompositionLocalOf
import io.github.lumine.melux.glasmio.render.LayerBackdrop

/** The single-window backdrop every glass surface samples. Provided once by the window host. */
val LocalBackdrop = staticCompositionLocalOf<LayerBackdrop> { error("LayerBackdrop is not provided") }

/** Inset a page has to respect so its readable content clears the floating sidebar and edges. */
data class ContentInsets(val start: androidx.compose.ui.unit.Dp, val end: androidx.compose.ui.unit.Dp)

val LocalContentInsets = staticCompositionLocalOf {
    ContentInsets(androidx.compose.ui.unit.Dp(0f), androidx.compose.ui.unit.Dp(0f))
}
