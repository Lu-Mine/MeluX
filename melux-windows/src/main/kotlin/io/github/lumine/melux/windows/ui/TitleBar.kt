package io.github.lumine.melux.windows.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.glasmio.core.MeluXIconResolver
import java.awt.MouseInfo
import java.awt.Point

private const val TITLE_BAR_HEIGHT = 40
private const val DOUBLE_TAP_MS = 320L

/** Undecorated window title bar: a drag region plus minimize, maximize and close. */
@Composable
fun TitleBar(
    window: ComposeWindow,
    frame: WindowFrameController,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().height(TITLE_BAR_HEIGHT.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .height(TITLE_BAR_HEIGHT.dp)
                .titleBarDrag(window, frame),
        )
        WindowButton(
            icon = WindowsIcons.minimize,
            contentDescription = "最小化",
            onClick = frame::minimize,
        )
        WindowButton(
            icon = if (frame.maximized) WindowsIcons.restore else WindowsIcons.maximize,
            contentDescription = if (frame.maximized) "还原" else "最大化",
            onClick = frame::toggleMaximize,
        )
        WindowButton(
            icon = MeluXIconResolver.resolve("xmark"),
            contentDescription = "关闭",
            onClick = onClose,
            destructive = true,
        )
    }
}

@Composable
private fun WindowButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    destructive: Boolean = false,
) {
    val colors = GlasmioTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val background = when {
        !hovered -> Color.Transparent
        destructive -> Color(0xFFE81123)
        else -> colors.content.copy(alpha = if (colors.isDark) 0.10f else 0.08f)
    }
    Box(
        modifier = Modifier
            .width(46.dp)
            .height(TITLE_BAR_HEIGHT.dp)
            .background(background)
            .hoverable(interactionSource)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (hovered && destructive) Color.White else colors.content,
            modifier = Modifier.size(14.dp),
        )
    }
}

/**
 * Drags the window with the global pointer position, so moving the window never feeds back into the
 * gesture. A double click toggles maximize, matching the Windows title bar.
 */
private fun Modifier.titleBarDrag(window: ComposeWindow, frame: WindowFrameController): Modifier =
    pointerInput(window, frame) {
        var lastTapAt = 0L
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            var dragging = false
            var origin: Point? = null
            var pointerOrigin: Point? = null
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
                if (!dragging && (change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                    if (!frame.maximized) {
                        dragging = true
                        origin = window.location
                        pointerOrigin = MouseInfo.getPointerInfo()?.location
                    }
                }
                if (dragging) {
                    val start = origin
                    val pointer = pointerOrigin
                    val now = MouseInfo.getPointerInfo()?.location
                    if (start == null || pointer == null || now == null) break
                    window.location = Point(start.x + now.x - pointer.x, start.y + now.y - pointer.y)
                    change.consume()
                }
            }
            if (dragging) return@awaitEachGesture
            val now = System.currentTimeMillis()
            if (now - lastTapAt <= DOUBLE_TAP_MS) {
                lastTapAt = 0L
                frame.toggleMaximize()
            } else {
                lastTapAt = now
            }
        }
    }
