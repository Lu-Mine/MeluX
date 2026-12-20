/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Full-bleed window chrome: an invisible drag strip across the top plus a compact cluster of
 * Windows caption buttons. Page content and the sidebar both start at y = 0, so nothing is pushed
 * down by a fake title row.
 */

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.glasmio.core.MeluXIconResolver
import java.awt.MouseInfo
import java.awt.Point

/** Height of the invisible drag area across the top edge. */
val WindowDragStripHeight = 30.dp

/**
 * Caption buttons only. The drag region is a separate transparent layer so it never covers the page
 * toolbar; both live in the shell's root box above the content.
 */
@Composable
fun WindowCaptionButtons(
    frame: WindowFrameController,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier.height(WindowDragStripHeight), verticalAlignment = Alignment.CenterVertically) {
        CaptionButton(
            icon = WindowsIcons.minimize,
            contentDescription = "最小化",
            onClick = frame::minimize,
        )
        CaptionButton(
            icon = if (frame.maximized) WindowsIcons.restore else WindowsIcons.maximize,
            contentDescription = if (frame.maximized) "还原" else "最大化",
            onClick = frame::toggleMaximize,
        )
        CaptionButton(
            icon = MeluXIconResolver.resolve("xmark"),
            contentDescription = "关闭",
            onClick = onClose,
            destructive = true,
        )
    }
}

@Composable
private fun CaptionButton(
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
        else -> colors.content.copy(alpha = if (colors.isDark) 0.12f else 0.09f)
    }
    Box(
        modifier = Modifier
            .width(44.dp)
            .height(30.dp)
            .clip(CircleShape)
            .background(background)
            .hoverable(interactionSource)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (hovered && destructive) Color.White else colors.content.copy(alpha = 0.86f),
            modifier = Modifier.size(12.dp),
        )
    }
}

/**
 * Invisible drag strip. It sits *behind* the toolbar's buttons in z-order but still receives events
 * on empty areas, because the buttons above it consume their own clicks.
 */
@Composable
fun WindowDragStrip(
    window: ComposeWindow,
    frame: WindowFrameController,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .fillMaxWidth()
            .height(WindowDragStripHeight)
            .titleBarDrag(window, frame),
    )
}

private const val DOUBLE_TAP_MS = 320L

/**
 * Drags the window using the global pointer delta so the gesture never feeds back into itself.
 * A double click on empty space toggles maximize, matching the Windows caption bar.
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
