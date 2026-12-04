/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Single-window GlasmioOverlayHost for Compose Desktop (Skiko).
 * Renders Sheet, Alert, and FP16 Liquid Dropdown Menus inside the main window's Skia DirectContext
 * so every overlay samples and refracts the live main-window LayerBackdrop at full frame rate.
 */

package io.github.lumine.melux.glasmio.overlay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import io.github.lumine.melux.glasmio.components.GlassSurface
import io.github.lumine.melux.glasmio.components.LiquidMorphSurface
import io.github.lumine.melux.glasmio.components.defaultLiquidGlassStyle
import io.github.lumine.melux.glasmio.core.ContinuousRoundedRectangle
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.glasmio.core.MeluXIconResolver
import io.github.lumine.melux.glasmio.render.LayerBackdrop
import kotlin.math.roundToInt
import kotlin.math.sin

sealed interface GlasmioOverlayRequest {
    data class Sheet(
        val title: String,
        val subtitle: String? = null,
        val content: @Composable ColumnScope.(dismiss: () -> Unit) -> Unit,
    ) : GlasmioOverlayRequest

    data class Alert(
        val title: String,
        val message: String,
        val confirmLabel: String = "Confirm",
        val cancelLabel: String = "Cancel",
        val destructive: Boolean = false,
        val onConfirm: () -> Unit = {},
    ) : GlasmioOverlayRequest

    data class LiquidDropdown(
        val anchorBoundsInRoot: Rect,
        val width: Dp = 248.dp,
        val items: List<LiquidMenuItem>,
    ) : GlasmioOverlayRequest
}

data class LiquidMenuItem(
    val title: String,
    val subtitle: String? = null,
    val symbolName: String? = null,
    val destructive: Boolean = false,
    val selected: Boolean = false,
    val onClick: () -> Unit,
)

@Stable
class GlasmioOverlayController {
    var activeRequest by mutableStateOf<GlasmioOverlayRequest?>(null)
        private set

    fun showSheet(
        title: String,
        subtitle: String? = null,
        content: @Composable ColumnScope.(dismiss: () -> Unit) -> Unit,
    ) {
        activeRequest = GlasmioOverlayRequest.Sheet(title, subtitle, content)
    }

    fun showAlert(
        title: String,
        message: String,
        confirmLabel: String = "Confirm",
        cancelLabel: String = "Cancel",
        destructive: Boolean = false,
        onConfirm: () -> Unit = {},
    ) {
        activeRequest = GlasmioOverlayRequest.Alert(title, message, confirmLabel, cancelLabel, destructive, onConfirm)
    }

    fun showLiquidDropdown(
        anchorBoundsInRoot: Rect,
        width: Dp = 248.dp,
        items: List<LiquidMenuItem>,
    ) {
        activeRequest = GlasmioOverlayRequest.LiquidDropdown(anchorBoundsInRoot, width, items)
    }

    fun dismiss() {
        activeRequest = null
    }
}

val LocalGlasmioOverlayController = compositionLocalOf { GlasmioOverlayController() }

@Composable
fun rememberGlasmioOverlayController(): GlasmioOverlayController =
    remember { GlasmioOverlayController() }

/**
 * Single-window Overlay Host that renders Sheet / Alert / FP16 Liquid Dropdown Menu directly
 * over the main window's [backdrop] inside the same Skia DirectContext.
 */
@Composable
fun GlasmioOverlayHost(
    backdrop: LayerBackdrop,
    controller: GlasmioOverlayController,
    modifier: Modifier = Modifier,
) {
    val request = controller.activeRequest
    var displayedRequest by remember { mutableStateOf<GlasmioOverlayRequest?>(null) }
    val progress = remember { Animatable(0f) }

    LaunchedEffect(request) {
        if (request != null) {
            displayedRequest = request
            progress.snapTo(0f)
            progress.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = 0.78f,
                    stiffness = Spring.StiffnessMediumLow,
                ),
            )
        } else if (displayedRequest != null) {
            progress.animateTo(
                targetValue = 0f,
                animationSpec = spring(
                    dampingRatio = 0.92f,
                    stiffness = Spring.StiffnessMedium,
                ),
            )
            displayedRequest = null
        }
    }

    val current = displayedRequest ?: return
    val p = progress.value.coerceIn(0f, 1.15f)
    val clampedP = p.coerceIn(0f, 1f)
    val isDark = GlasmioTheme.colors.isDark

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        // Scrim (lighter for dropdown, deeper for sheet/alert)
        val scrimAlpha = when (current) {
            is GlasmioOverlayRequest.LiquidDropdown -> 0.14f * clampedP
            is GlasmioOverlayRequest.Sheet -> 0.34f * clampedP
            is GlasmioOverlayRequest.Alert -> 0.42f * clampedP
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = scrimAlpha))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { controller.dismiss() },
                ),
        )

        when (current) {
            is GlasmioOverlayRequest.Sheet -> {
                SheetOverlayBody(
                    backdrop = backdrop,
                    request = current,
                    progress = p,
                    isDark = isDark,
                    onDismiss = { controller.dismiss() },
                )
            }

            is GlasmioOverlayRequest.Alert -> {
                AlertOverlayBody(
                    backdrop = backdrop,
                    request = current,
                    progress = p,
                    isDark = isDark,
                    onDismiss = { controller.dismiss() },
                )
            }

            is GlasmioOverlayRequest.LiquidDropdown -> {
                LiquidDropdownOverlayBody(
                    backdrop = backdrop,
                    request = current,
                    progress = p,
                    containerWidthPx = with(LocalDensity.current) { maxWidth.toPx() },
                    containerHeightPx = with(LocalDensity.current) { maxHeight.toPx() },
                    isDark = isDark,
                    onDismiss = { controller.dismiss() },
                )
            }
        }
    }
}

@Composable
private fun SheetOverlayBody(
    backdrop: LayerBackdrop,
    request: GlasmioOverlayRequest.Sheet,
    progress: Float,
    isDark: Boolean,
    onDismiss: () -> Unit,
) {
    val colors = GlasmioTheme.colors
    val clamped = progress.coerceIn(0f, 1f)
    Box(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        GlassSurface(
            backdrop = backdrop,
            shape = ContinuousRoundedRectangle(30.dp),
            style = defaultLiquidGlassStyle(
                isDark = isDark,
                blurRadius = 18.dp,
                refractionHeight = 24.dp,
                refractionAmount = 16.dp,
            ),
            modifier = Modifier
                .widthIn(min = 420.dp, max = 640.dp)
                .fillMaxWidth()
                .graphicsLayer {
                    translationY = (1f - progress) * 140f
                    scaleX = lerp(0.95f, 1f, clamped)
                    scaleY = lerp(0.95f, 1f, clamped)
                    alpha = clamped
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(22.dp),
            ) {
                // Sheet grabber pill
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .size(width = 44.dp, height = 5.dp)
                        .clip(CircleShape)
                        .background(colors.content.copy(alpha = 0.25f)),
                )
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = request.title,
                            style = GlasmioTheme.typography.headlineSmall,
                            color = colors.content,
                        )
                        if (request.subtitle != null) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = request.subtitle,
                                style = GlasmioTheme.typography.bodyMedium,
                                color = colors.secondaryContent,
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(colors.content.copy(alpha = 0.12f))
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = MeluXIconResolver.resolve("xmark"),
                            contentDescription = "Close",
                            tint = colors.content,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                request.content(this, onDismiss)
            }
        }
    }
}

@Composable
private fun AlertOverlayBody(
    backdrop: LayerBackdrop,
    request: GlasmioOverlayRequest.Alert,
    progress: Float,
    isDark: Boolean,
    onDismiss: () -> Unit,
) {
    val colors = GlasmioTheme.colors
    val clamped = progress.coerceIn(0f, 1f)
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        GlassSurface(
            backdrop = backdrop,
            shape = ContinuousRoundedRectangle(28.dp),
            style = defaultLiquidGlassStyle(
                isDark = isDark,
                blurRadius = 20.dp,
                refractionHeight = 22.dp,
                refractionAmount = 15.dp,
            ),
            modifier = Modifier
                .width(380.dp)
                .graphicsLayer {
                    val s = lerp(0.86f, 1f, progress)
                    scaleX = s
                    scaleY = s
                    alpha = clamped
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(
                            (if (request.destructive) colors.destructive else colors.accent).copy(alpha = 0.18f),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = MeluXIconResolver.resolve("exclamationmark.triangle"),
                        contentDescription = null,
                        tint = if (request.destructive) colors.destructive else colors.accent,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    text = request.title,
                    style = GlasmioTheme.typography.titleLarge,
                    color = colors.content,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = request.message,
                    style = GlasmioTheme.typography.bodyMedium,
                    color = colors.secondaryContent,
                )
                Spacer(Modifier.height(20.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(ContinuousRoundedRectangle(14.dp))
                            .background(colors.content.copy(alpha = 0.10f))
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = request.cancelLabel,
                            style = GlasmioTheme.typography.labelLarge,
                            color = colors.content,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(ContinuousRoundedRectangle(14.dp))
                            .background(
                                (if (request.destructive) colors.destructive else colors.accent).copy(alpha = 0.88f),
                            )
                            .clickable {
                                request.onConfirm()
                                onDismiss()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = request.confirmLabel,
                            style = GlasmioTheme.typography.labelLarge,
                            color = Color.White,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LiquidDropdownOverlayBody(
    backdrop: LayerBackdrop,
    request: GlasmioOverlayRequest.LiquidDropdown,
    progress: Float,
    containerWidthPx: Float,
    containerHeightPx: Float,
    isDark: Boolean,
    onDismiss: () -> Unit,
) {
    val density = LocalDensity.current
    val colors = GlasmioTheme.colors
    val clamped = progress.coerceIn(0f, 1f)

    val menuWidthPx = with(density) { request.width.toPx() }
    val itemHeightPx = with(density) { 46.dp.toPx() }
    val padPx = with(density) { 10.dp.toPx() }
    val menuHeightPx = request.items.size * itemHeightPx + padPx * 2f
    val gapPx = with(density) { 10.dp.toPx() }
    val marginPx = with(density) { 16.dp.toPx() }

    val anchor = request.anchorBoundsInRoot
    val targetLeft = (anchor.left).coerceIn(marginPx, (containerWidthPx - menuWidthPx - marginPx).coerceAtLeast(marginPx))
    val fitsBelow = anchor.bottom + gapPx + menuHeightPx + marginPx <= containerHeightPx
    val targetTop = if (fitsBelow) {
        anchor.bottom + gapPx
    } else {
        (anchor.top - gapPx - menuHeightPx).coerceAtLeast(marginPx)
    }

    val targetRect = Rect(targetLeft, targetTop, targetLeft + menuWidthPx, targetTop + menuHeightPx)

    // Bounding canvas covering both anchor pill and expanded menu so the FP16 CASDF union neck renders smoothly
    val canvasPadPx = with(density) { 20.dp.toPx() }
    val unionLeft = (minOf(anchor.left, targetRect.left) - canvasPadPx).coerceAtLeast(0f)
    val unionTop = (minOf(anchor.top, targetRect.top) - canvasPadPx).coerceAtLeast(0f)
    val unionRight = (maxOf(anchor.right, targetRect.right) + canvasPadPx).coerceAtMost(containerWidthPx)
    val unionBottom = (maxOf(anchor.bottom, targetRect.bottom) + canvasPadPx).coerceAtMost(containerHeightPx)
    val unionW = (unionRight - unionLeft).coerceAtLeast(1f)
    val unionH = (unionBottom - unionTop).coerceAtLeast(1f)

    // Interpolate incoming menu rect from anchor toward target with organic spring expansion
    val localAnchor = anchor.translate(-unionLeft, -unionTop)
    val localTarget = targetRect.translate(-unionLeft, -unionTop)
    val curRect = Rect(
        left = lerp(localAnchor.left, localTarget.left, clamped),
        top = lerp(localAnchor.top, localTarget.top, clamped),
        right = lerp(localAnchor.right, localTarget.right, clamped),
        bottom = lerp(localAnchor.bottom, localTarget.bottom, clamped),
    )

    // Liquid neck smoothing peaks mid-flight when anchor and expanding menu separate via CASDF polynomial union
    val morphBell = sin(clamped * Math.PI).toFloat().coerceIn(0f, 1f)
    val showOutgoing = clamped < 0.78f
    val outgoingShrink = lerp(1f, 0.45f, (clamped / 0.78f).coerceIn(0f, 1f))
    val outgoingRect = if (showOutgoing) {
        val w = localAnchor.width * outgoingShrink
        val h = localAnchor.height * outgoingShrink
        Rect(
            left = localAnchor.center.x - w * 0.5f,
            top = localAnchor.center.y - h * 0.5f,
            right = localAnchor.center.x + w * 0.5f,
            bottom = localAnchor.center.y + h * 0.5f,
        )
    } else null

    val smoothingDp = (26f * morphBell + 3f).dp

    LiquidMorphSurface(
        backdrop = backdrop,
        incomingRect = curRect,
        incomingCornerRadius = lerp(22f, 20f, clamped).dp,
        outgoingRect = outgoingRect,
        outgoingCornerRadius = 22.dp,
        smoothing = smoothingDp,
        blurRadius = 16.dp,
        refractionHeight = 22.dp,
        refractionAmount = 16.dp,
        isDark = isDark,
        modifier = Modifier
            .offset { IntOffset(unionLeft.roundToInt(), unionTop.roundToInt()) }
            .size(
                width = with(density) { unionW.toDp() },
                height = with(density) { unionH.toDp() },
            ),
    ) {
        // Position menu items inside the incoming menu bounds
        Column(
            modifier = Modifier
                .offset { IntOffset(curRect.left.roundToInt(), curRect.top.roundToInt()) }
                .size(
                    width = with(density) { curRect.width.toDp() },
                    height = with(density) { curRect.height.toDp() },
                )
                .alpha(((clamped - 0.18f) / 0.82f).coerceIn(0f, 1f))
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            request.items.forEach { item ->
                val itemTint = when {
                    item.destructive -> colors.destructive
                    item.selected -> colors.accent
                    else -> colors.content
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .clip(ContinuousRoundedRectangle(12.dp))
                        .background(
                            if (item.selected) colors.accent.copy(alpha = 0.14f) else Color.Transparent,
                        )
                        .clickable {
                            item.onClick()
                            onDismiss()
                        }
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (item.symbolName != null) {
                        Icon(
                            imageVector = MeluXIconResolver.resolve(item.symbolName),
                            contentDescription = null,
                            tint = itemTint,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.title,
                            style = GlasmioTheme.typography.bodyMedium.copy(
                                fontWeight = if (item.selected) FontWeight.SemiBold else FontWeight.Medium,
                            ),
                            color = itemTint,
                            maxLines = 1,
                        )
                        if (item.subtitle != null) {
                            Text(
                                text = item.subtitle,
                                style = GlasmioTheme.typography.labelSmall,
                                color = colors.secondaryContent,
                                maxLines = 1,
                            )
                        }
                    }
                    if (item.selected) {
                        Icon(
                            imageVector = MeluXIconResolver.resolve("checkmark"),
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }
            }
        }
    }
}
