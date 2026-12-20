/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Interactive Liquid Glass controls powered by Skiko CASDF refraction & Control Lens optics:
 * - LiquidGlassButton
 * - LiquidGlassSwitch (ControlLensStyle.SwitchThumb)
 * - LiquidGlassSlider (ControlLensStyle.SliderThumb)
 * - LiquidGlassSegmentedControl (ControlLensStyle.SegmentedIndicator)
 * - LiquidGlassSidebar (mirrored edge extension variable blur + SidebarFaceShader)
 */

package io.github.lumine.melux.glasmio.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.glasmio.core.ContinuousRoundedRectangle
import io.github.lumine.melux.glasmio.core.IosTypography
import io.github.lumine.melux.glasmio.core.segmentedControlBackground
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.glasmio.core.MeluXIconResolver
import io.github.lumine.melux.glasmio.render.ControlLensStyle
import io.github.lumine.melux.glasmio.render.LayerBackdrop
import io.github.lumine.melux.glasmio.render.controlLensBackdrop
import io.github.lumine.melux.glasmio.render.sidebarGlassBackdrop
import kotlin.math.roundToInt

@Composable
fun LiquidGlassButton(
    backdrop: LayerBackdrop,
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    symbolName: String? = null,
    prominent: Boolean = false,
    onBoundsChanged: ((Rect) -> Unit)? = null,
) {
    val colors = GlasmioTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
    )

    val style = defaultLiquidGlassStyle(
        isDark = colors.isDark,
        prominentTint = if (prominent) colors.accent else null,
    )
    val fg = if (prominent) Color.White else colors.content

    GlassSurface(
        backdrop = backdrop,
        shape = CircleShape,
        style = style,
        contentColor = fg,
        modifier = modifier
            .height(40.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .onGloballyPositioned { coords ->
                if (coords.isAttached) {
                    onBoundsChanged?.invoke(coords.boundsInRoot())
                }
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        ) {
            if (symbolName != null) {
                Icon(
                    imageVector = MeluXIconResolver.resolve(symbolName),
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(16.dp),
                )
            }
            Text(
                text = text,
                style = GlasmioTheme.typography.labelLarge,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun LiquidGlassSwitch(
    backdrop: LayerBackdrop,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = GlasmioTheme.colors
    var pressed by remember { mutableStateOf(false) }
    val thumbProgress by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.74f, stiffness = Spring.StiffnessMediumLow),
    )
    val lensLift by animateFloatAsState(
        targetValue = if (pressed) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMedium),
    )
    val density = LocalDensity.current
    val trackW = 63.dp
    val trackH = 28.dp
    val thumbW = if (pressed) 47.dp else 38.dp
    val thumbH = if (pressed) 24.dp else 23.dp
    val pad = 2.5.dp
    // UIKit system green, as used by every iOS switch track.
    val onColor = if (colors.isDark) Color(0xFF30D158) else Color(0xFF34C759)
    val offColor = if (colors.isDark) Color(0x52787880) else Color(0x33787880)

    Box(
        modifier = modifier
            .size(trackW, trackH)
            .clip(CircleShape)
            .background(if (checked) onColor else offColor)
            .pointerInput(checked) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        tryAwaitRelease()
                        pressed = false
                        onCheckedChange(!checked)
                    },
                )
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val travelPx = with(density) { (trackW - thumbW - pad * 2).toPx() }
        val offsetPx = with(density) { pad.toPx() } + travelPx * thumbProgress
        Box(
            modifier = Modifier
                .offset { IntOffset(offsetPx.roundToInt(), 0) }
                .size(thumbW, thumbH)
                .controlLensBackdrop(
                    backdrop = backdrop,
                    shape = CircleShape,
                    lensStyle = ControlLensStyle.SwitchThumb,
                    activeProgress = { lensLift },
                    isDark = colors.isDark,
                ),
        )
    }
}

@Composable
fun LiquidGlassSlider(
    backdrop: LayerBackdrop,
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
) {
    val colors = GlasmioTheme.colors
    var dragging by remember { mutableStateOf(false) }
    val lensBoost by animateFloatAsState(
        targetValue = if (dragging) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMedium),
    )
    val fraction = ((value - valueRange.start) / (valueRange.endInclusive - valueRange.start).coerceAtLeast(0.0001f))
        .coerceIn(0f, 1f)

    BoxWithConstraints(
        modifier = modifier
            .height(34.dp)
            .fillMaxWidth()
            .pointerInput(valueRange) {
                detectTapGestures { offset ->
                    val next = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    onValueChange(valueRange.start + next * (valueRange.endInclusive - valueRange.start))
                }
            }
            .pointerInput(valueRange) {
                detectHorizontalDragGestures(
                    onDragStart = { dragging = true },
                    onDragEnd = { dragging = false },
                    onDragCancel = { dragging = false },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val next = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        onValueChange(valueRange.start + next * (valueRange.endInclusive - valueRange.start))
                    },
                )
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val density = LocalDensity.current
        val thumbW = if (dragging) 38.dp else 30.dp
        val thumbH = if (dragging) 26.dp else 22.dp
        val trackW = maxWidth
        val travelPx = with(density) { (trackW - thumbW).coerceAtLeast(0.dp).toPx() }

        // Track background
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(CircleShape)
                .background(colors.content.copy(alpha = if (colors.isDark) 0.18f else 0.14f)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(colors.accent),
            )
        }

        // Magnifying Control Lens thumb
        Box(
            modifier = Modifier
                .offset { IntOffset((travelPx * fraction).roundToInt(), 0) }
                .size(thumbW, thumbH)
                .controlLensBackdrop(
                    backdrop = backdrop,
                    shape = CircleShape,
                    lensStyle = ControlLensStyle.SliderThumb,
                    activeProgress = { lensBoost },
                    isDark = colors.isDark,
                ),
        )
    }
}

@Composable
fun LiquidGlassSegmentedControl(
    backdrop: LayerBackdrop,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = GlasmioTheme.colors
    val animatedIndex by animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow),
    )
    var dragging by remember { mutableStateOf(false) }
    val lensLift by animateFloatAsState(
        targetValue = if (dragging) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.76f, stiffness = Spring.StiffnessMedium),
    )
    // UIKit's resting segmented indicator is a solid fill, not a transparent lens.
    val solidIndicator = if (colors.isDark) Color(0xFF636366) else Color.White

    Box(
        modifier = modifier
            .height(32.dp)
            .clip(CircleShape)
            .background(colors.segmentedControlBackground),
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize().padding(2.dp),
        ) {
            val count = options.size.coerceAtLeast(1)
            val segW = maxWidth / count
            val density = LocalDensity.current
            val segWPx = with(density) { segW.toPx() }

            // Resting: solid capsule. Pressed/dragged: it lifts into a magnifying control lens.
            Box(
                modifier = Modifier
                    .offset { IntOffset((animatedIndex * segWPx).roundToInt(), 0) }
                    .width(segW)
                    .fillMaxHeight()
                    .then(
                        if (lensLift > 0.01f) {
                            Modifier
                                .clip(CircleShape)
                                .background(solidIndicator.copy(alpha = 1f - lensLift))
                                .controlLensBackdrop(
                                    backdrop = backdrop,
                                    shape = CircleShape,
                                    lensStyle = ControlLensStyle.SegmentedIndicator,
                                    activeProgress = { lensLift },
                                    isDark = colors.isDark,
                                )
                        } else {
                            Modifier
                                .clip(CircleShape)
                                .background(solidIndicator)
                        },
                    ),
            )

            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(options.size) {
                        detectTapGestures { offset ->
                            val idx = (offset.x / size.width.toFloat() * options.size)
                                .toInt().coerceIn(0, options.lastIndex)
                            onSelect(idx)
                        }
                    }
                    .pointerInput(options.size) {
                        detectHorizontalDragGestures(
                            onDragStart = { dragging = true },
                            onDragEnd = { dragging = false },
                            onDragCancel = { dragging = false },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                val idx = (change.position.x / size.width.toFloat() * options.size)
                                    .toInt().coerceIn(0, options.lastIndex)
                                if (idx != selectedIndex) onSelect(idx)
                            },
                        )
                    },
            ) {
                options.forEachIndexed { idx, label ->
                    val selected = idx == selectedIndex
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            style = IosTypography.subheadline.copy(
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            ),
                            color = if (selected) colors.content else colors.secondaryContent,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun LiquidGlassSidebar(
    backdrop: LayerBackdrop,
    modifier: Modifier = Modifier,
    shape: Shape = ContinuousRoundedRectangle(26.dp),
    mirrorEdgeEnabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val isDark = GlasmioTheme.colors.isDark
    Column(
        modifier = modifier
            .sidebarGlassBackdrop(
                backdrop = backdrop,
                shape = shape,
                isDark = isDark,
                mirrorEdgeEnabled = mirrorEdgeEnabled,
                isLeftSidebar = true,
            )
            .padding(14.dp),
        content = content,
    )
}
