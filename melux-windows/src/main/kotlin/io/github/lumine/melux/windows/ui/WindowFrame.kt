package io.github.lumine.melux.windows.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.awt.ComposeWindow
import java.awt.Frame
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent

/**
 * Win11-style window controls for an undecorated window. Maximizing uses the monitor work area so
 * the taskbar stays visible, which `JFrame` maximization would not do on an undecorated frame.
 */
@Stable
class WindowFrameController(private val window: ComposeWindow) {
    var maximized by mutableStateOf(false)
        private set

    private var restoreBounds: Rectangle? = null
    private var maximizedBounds: Rectangle? = null

    init {
        window.addComponentListener(object : ComponentAdapter() {
            override fun componentResized(event: ComponentEvent) = dropMaximizedWhenMoved()

            override fun componentMoved(event: ComponentEvent) = dropMaximizedWhenMoved()
        })
    }

    fun toggleMaximize() {
        if (maximized) restore() else maximize()
    }

    fun minimize() {
        window.extendedState = window.extendedState or Frame.ICONIFIED
    }

    private fun maximize() {
        val configuration = window.graphicsConfiguration ?: return
        val screen = configuration.bounds
        val insets = runCatching { Toolkit.getDefaultToolkit().getScreenInsets(configuration) }.getOrNull()
            ?: java.awt.Insets(0, 0, 0, 0)
        val target = Rectangle(
            screen.x + insets.left,
            screen.y + insets.top,
            screen.width - insets.left - insets.right,
            screen.height - insets.top - insets.bottom,
        )
        restoreBounds = window.bounds
        maximizedBounds = target
        window.bounds = target
        // Compose Desktop repaints from the AWT canvas; a programmatic resize needs a validate pass
        // or the Skia surface keeps the previous size and leaves unpainted edges.
        window.invalidate()
        window.validate()
        window.repaint()
        maximized = true
    }

    private fun restore() {
        val previous = restoreBounds ?: return
        maximizedBounds = null
        window.bounds = previous
        window.invalidate()
        window.validate()
        window.repaint()
        maximized = false
    }

    private fun dropMaximizedWhenMoved() {
        if (maximized && window.bounds != maximizedBounds) maximized = false
    }
}
