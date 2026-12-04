/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Phase 0 Interactive Liquid Glass PoC Workspace:
 * Verifies 13-tap Mip Pyramid, CASDF optical refraction & 7-band chromatic aberration,
 * CASDF key/fill specular highlight, interactive Control Lenses, Sidebar mirror-edge blur,
 * FP16 Liquid Menu Morphing, single-window GlasmioOverlayHost (Sheet / Alert / Liquid Menu),
 * and Day-1 Windows 2K/4K performance governance.
 */

package io.github.lumine.melux.poc

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import io.github.lumine.melux.glasmio.components.GlassSurface
import io.github.lumine.melux.glasmio.components.LiquidGlassButton
import io.github.lumine.melux.glasmio.components.LiquidGlassSegmentedControl
import io.github.lumine.melux.glasmio.components.LiquidGlassSidebar
import io.github.lumine.melux.glasmio.components.LiquidGlassSlider
import io.github.lumine.melux.glasmio.components.LiquidGlassSwitch
import io.github.lumine.melux.glasmio.components.LiquidMorphSurface
import io.github.lumine.melux.glasmio.components.defaultLiquidGlassStyle
import io.github.lumine.melux.glasmio.core.ContinuousRoundedRectangle
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.glasmio.core.MeluXIconResolver
import io.github.lumine.melux.glasmio.governance.LocalDesktopRenderGovernance
import io.github.lumine.melux.glasmio.overlay.GlasmioOverlayHost
import io.github.lumine.melux.glasmio.overlay.LiquidMenuItem
import io.github.lumine.melux.glasmio.overlay.LocalGlasmioOverlayController
import io.github.lumine.melux.glasmio.overlay.rememberGlasmioOverlayController
import io.github.lumine.melux.glasmio.render.layerBackdrop
import io.github.lumine.melux.glasmio.render.rememberLayerBackdrop
import kotlin.math.roundToInt
import kotlin.math.sin

enum class ViewportPreset(val label: String, val widthDp: Int, val heightDp: Int) {
    Standard("1440×900", 1440, 900),
    Qhd2K("2560×1440 (2K)", 1680, 980),
    Uhd4K("3840×2160 (4K Sim)", 1920, 1080),
}

@Composable
fun PocShowcaseRoot(
    isDark: Boolean,
    onToggleDark: (Boolean) -> Unit,
    viewportPreset: ViewportPreset,
    onSelectViewport: (ViewportPreset) -> Unit,
) {
    val governance = LocalDesktopRenderGovernance.current
    val backdrop = rememberLayerBackdrop()
    val overlayController = rememberGlasmioOverlayController()
    val scrollState = rememberScrollState()

    var animateBackdrop by remember { mutableStateOf(true) }
    var mirrorSidebarEnabled by remember { mutableStateOf(true) }
    var selectedNavIndex by remember { mutableIntStateOf(0) }
    var materialModeIndex by remember { mutableIntStateOf(0) } // 0=Regular, 1=Clear, 2=Chromatic
    var blurSlider by remember { mutableFloatStateOf(12f) }
    var refractionSlider by remember { mutableFloatStateOf(15f) }
    var morphScrub by remember { mutableFloatStateOf(0.42f) }
    var demoSwitchOn by remember { mutableStateOf(true) }
    var selectedQuality by remember { mutableStateOf("WASAPI Exclusive · 192kHz") }
    var menuAnchorRect by remember { mutableStateOf(Rect(360f, 120f, 540f, 160f)) }

    // Draggable refraction lens card offset
    var dragOffset by remember { mutableStateOf(Offset.Zero) }

    // Record container recompositions to prove leaf isolation works during animation
    SideEffect {
        governance.telemetry.recordContainerRecomposition()
    }

    val clock = rememberBackdropClockState(animateBackdrop = animateBackdrop)

    CompositionLocalProvider(LocalGlasmioOverlayController provides overlayController) {
        Box(modifier = Modifier.fillMaxSize()) {
            // 1. Live Backdrop Capture Layer (captured once in main window Skia DirectContext)
            PocDemoBackdropContent(
                clock = clock,
                scrollState = scrollState,
                isDark = isDark,
                modifier = Modifier
                    .fillMaxSize()
                    .layerBackdrop(
                        backdrop = backdrop,
                        contentRevision = { clock.revision * 100_000L + scrollState.value },
                    ),
            )

            // 2. Left Liquid Glass Sidebar with horizontal mirrored background extension blur
            LiquidGlassSidebar(
                backdrop = backdrop,
                mirrorEdgeEnabled = mirrorSidebarEnabled,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 16.dp, top = 16.dp, bottom = 16.dp)
                    .width(236.dp)
                    .fillMaxHeight(),
            ) {
                val colors = GlasmioTheme.colors
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(ContinuousRoundedRectangle(9.dp))
                            .background(colors.accent),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = MeluXIconResolver.resolve("music.note"),
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Column {
                        Text("MeluX", style = GlasmioTheme.typography.titleMedium, color = colors.content)
                        Text("Phase 0 · Skiko PoC", style = GlasmioTheme.typography.labelSmall, color = colors.secondaryContent)
                    }
                }

                Spacer(Modifier.height(14.dp))

                val navItems = listOf(
                    "Liquid Glass Lab" to "sparkles",
                    "Control Lenses" to "slider.horizontal.3",
                    "FP16 Morph Menu" to "layers",
                    "Overlay Host" to "rectangle.stack",
                )
                navItems.forEachIndexed { idx, (label, icon) ->
                    val active = idx == selectedNavIndex
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(38.dp)
                            .clip(ContinuousRoundedRectangle(12.dp))
                            .background(
                                if (active) colors.accent.copy(alpha = 0.22f) else Color.Transparent,
                            )
                            .clickable { selectedNavIndex = idx }
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = MeluXIconResolver.resolve(icon),
                            contentDescription = null,
                            tint = if (active) colors.accent else colors.secondaryContent,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = label,
                            style = GlasmioTheme.typography.bodyMedium.copy(
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            ),
                            color = if (active) colors.content else colors.secondaryContent,
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                }

                Spacer(Modifier.height(14.dp))
                Text(
                    text = "WINDOWS GOVERNANCE",
                    style = GlasmioTheme.typography.labelSmall,
                    color = colors.tertiaryContent,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
                Spacer(Modifier.height(8.dp))

                val cfg = governance.config
                SidebarToggleRow("Static Blur Cache", cfg.staticFrameCacheEnabled) {
                    governance.config = cfg.copy(staticFrameCacheEnabled = it)
                }
                SidebarToggleRow("Unfocused Throttle", cfg.unfocusedThrottleEnabled) {
                    governance.config = cfg.copy(unfocusedThrottleEnabled = it)
                }
                SidebarToggleRow("Minimized Sleep", cfg.minimizedSleepEnabled) {
                    governance.config = cfg.copy(minimizedSleepEnabled = it)
                }
                SidebarToggleRow("Animate Backdrop", animateBackdrop) {
                    animateBackdrop = it
                }
                SidebarToggleRow("13-Tap Mip Pyramid", cfg.mip13TapEnabled) {
                    governance.config = cfg.copy(mip13TapEnabled = it)
                }
                SidebarToggleRow("CASDF Refraction", cfg.refractionEnabled) {
                    governance.config = cfg.copy(refractionEnabled = it)
                }
                SidebarToggleRow("Sidebar Mirror Blur", mirrorSidebarEnabled) {
                    mirrorSidebarEnabled = it
                }
                SidebarToggleRow("Dark Appearance", isDark) {
                    onToggleDark(it)
                    clock.bumpRevision()
                }

                Spacer(Modifier.weight(1f))

                // Viewport resolution preset switcher
                Text(
                    text = "WINDOW PRESET",
                    style = GlasmioTheme.typography.labelSmall,
                    color = colors.tertiaryContent,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    ViewportPreset.entries.forEach { preset ->
                        val active = preset == viewportPreset
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(28.dp)
                                .clip(ContinuousRoundedRectangle(9.dp))
                                .background(
                                    if (active) colors.accent else colors.content.copy(alpha = 0.08f),
                                )
                                .clickable { onSelectViewport(preset) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = when (preset) {
                                    ViewportPreset.Standard -> "FHD"
                                    ViewportPreset.Qhd2K -> "2K"
                                    ViewportPreset.Uhd4K -> "4K"
                                },
                                style = GlasmioTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = if (active) Color.White else colors.content,
                            )
                        }
                    }
                }
            }

            // 3. Top-Right Leaf-Isolated Performance HUD
            PerformanceHud(
                backdrop = backdrop,
                viewportLabel = viewportPreset.label,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 16.dp, end = 16.dp),
            )

            // 4. Floating Interactive Glass Showcase Deck (positioned over the live scrollable backdrop)
            Column(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 272.dp, top = 16.dp, end = 308.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // Single-Window Overlay Host Trigger Toolbar
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LiquidGlassButton(
                        backdrop = backdrop,
                        text = "Liquid Sheet",
                        symbolName = "rectangle.stack",
                        prominent = true,
                        onClick = {
                            overlayController.showSheet(
                                title = "Single-Window GlasmioOverlayHost",
                                subtitle = "Rendered in main Skia DirectContext — live LayerBackdrop refraction",
                            ) { dismiss ->
                                val c = GlasmioTheme.colors
                                Text(
                                    text = "Compose Desktop OS dialogs create separate Skia contexts that cannot sample the main window's LayerBackdrop. GlasmioOverlayHost keeps Sheets, Alerts, and Liquid Menus inside the single main window so 13-tap Mip blur and CASDF refraction stay 100% live.",
                                    style = GlasmioTheme.typography.bodyMedium,
                                    color = c.secondaryContent,
                                )
                                Spacer(Modifier.height(14.dp))
                                Text(
                                    text = "Selected Output Profile: $selectedQuality",
                                    style = GlasmioTheme.typography.labelLarge,
                                    color = c.accent,
                                )
                                Spacer(Modifier.height(16.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    LiquidGlassButton(
                                        backdrop = backdrop,
                                        text = "Reset Telemetry",
                                        symbolName = "speedometer",
                                        onClick = { governance.telemetry.resetCounters() },
                                    )
                                    LiquidGlassButton(
                                        backdrop = backdrop,
                                        text = "Done",
                                        symbolName = "checkmark",
                                        prominent = true,
                                        onClick = dismiss,
                                    )
                                }
                            }
                        },
                    )

                    LiquidGlassButton(
                        backdrop = backdrop,
                        text = "Liquid Alert",
                        symbolName = "exclamationmark.triangle",
                        onClick = {
                            overlayController.showAlert(
                                title = "WASAPI Exclusive Mode",
                                message = "In Phase 2, MeluX will switch directly to bit-perfect WASAPI Exclusive DAC output while keeping this Liquid Glass alert refracting live playback visuals.",
                                confirmLabel = "Enable Exclusive",
                                cancelLabel = "Keep Shared",
                                onConfirm = { selectedQuality = "WASAPI Exclusive · Bit-Perfect" },
                            )
                        },
                    )

                    LiquidGlassButton(
                        backdrop = backdrop,
                        text = "Liquid Menu ▾",
                        symbolName = "ellipsis.circle",
                        onBoundsChanged = { menuAnchorRect = it },
                        onClick = {
                            overlayController.showLiquidDropdown(
                                anchorBoundsInRoot = menuAnchorRect,
                                width = 268.dp,
                                items = listOf(
                                    LiquidMenuItem(
                                        title = "WASAPI Exclusive · 192kHz",
                                        subtitle = "FP16 RGBA_F16 CASDF Morph",
                                        symbolName = "waveform",
                                        selected = selectedQuality.contains("192kHz"),
                                        onClick = { selectedQuality = "WASAPI Exclusive · 192kHz" },
                                    ),
                                    LiquidMenuItem(
                                        title = "WASAPI Shared · 48kHz",
                                        subtitle = "System Mixer Compatible",
                                        symbolName = "music.note",
                                        selected = selectedQuality.contains("Shared"),
                                        onClick = { selectedQuality = "WASAPI Shared · 48kHz" },
                                    ),
                                    LiquidMenuItem(
                                        title = "Toggle Static-Frame Cache",
                                        subtitle = "Freeze idle mip resamples",
                                        symbolName = "speedometer",
                                        selected = governance.config.staticFrameCacheEnabled,
                                        onClick = {
                                            val c = governance.config
                                            governance.config = c.copy(staticFrameCacheEnabled = !c.staticFrameCacheEnabled)
                                        },
                                    ),
                                    LiquidMenuItem(
                                        title = "Reset HUD Counters",
                                        symbolName = "xmark",
                                        destructive = true,
                                        onClick = { governance.telemetry.resetCounters() },
                                    ),
                                ),
                            )
                        },
                    )
                }

                // Interactive Control Lenses & Optics Tuning Card
                GlassSurface(
                    backdrop = backdrop,
                    shape = ContinuousRoundedRectangle(26.dp),
                    style = defaultLiquidGlassStyle(
                        isDark = isDark,
                        clear = materialModeIndex == 1,
                        blurRadius = blurSlider.dp,
                        refractionHeight = 20.dp,
                        refractionAmount = refractionSlider.dp,
                        chromaticAberration = materialModeIndex == 2,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    val colors = GlasmioTheme.colors
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column {
                                Text(
                                    text = "Liquid Glass Optics & Control Lenses",
                                    style = GlasmioTheme.typography.titleMedium,
                                    color = colors.content,
                                )
                                Text(
                                    text = "13-tap Mip Pyramid · CASDF Refraction · 7-Band Spectral Lens",
                                    style = GlasmioTheme.typography.bodySmall,
                                    color = colors.secondaryContent,
                                )
                            }
                            LiquidGlassSwitch(
                                backdrop = backdrop,
                                checked = demoSwitchOn,
                                onCheckedChange = {
                                    demoSwitchOn = it
                                    governance.config = governance.config.copy(chromaticAberrationEnabled = it && materialModeIndex == 2)
                                },
                            )
                        }

                        LiquidGlassSegmentedControl(
                            backdrop = backdrop,
                            options = listOf("Regular Glass", "Clear Glass", "Chromatic Prism"),
                            selectedIndex = materialModeIndex,
                            onSelect = { materialModeIndex = it },
                            modifier = Modifier.fillMaxWidth(),
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "13-Tap Mip Blur: ${blurSlider.roundToInt()} dp",
                                    style = GlasmioTheme.typography.labelMedium,
                                    color = colors.secondaryContent,
                                )
                                LiquidGlassSlider(
                                    backdrop = backdrop,
                                    value = blurSlider,
                                    onValueChange = { blurSlider = it },
                                    valueRange = 0f..26f,
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "CASDF Refraction: ${refractionSlider.roundToInt()} dp",
                                    style = GlasmioTheme.typography.labelMedium,
                                    color = colors.secondaryContent,
                                )
                                LiquidGlassSlider(
                                    backdrop = backdrop,
                                    value = refractionSlider,
                                    onValueChange = { refractionSlider = it },
                                    valueRange = 0f..28f,
                                )
                            }
                        }
                    }
                }

                // Inline FP16 Liquid Menu Morph Sandbox (scrub the polynomial union neck live!)
                GlassSurface(
                    backdrop = backdrop,
                    shape = ContinuousRoundedRectangle(24.dp),
                    style = defaultLiquidGlassStyle(
                        isDark = isDark,
                        blurRadius = 12.dp,
                        refractionHeight = 16.dp,
                        refractionAmount = 12.dp,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    val colors = GlasmioTheme.colors
                    val density = LocalDensity.current
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "FP16 (RGBA_F16) Liquid Menu Morph Inspector",
                                style = GlasmioTheme.typography.titleSmall,
                                color = colors.content,
                            )
                            Text(
                                text = "Morph ${(morphScrub * 100).roundToInt()}%",
                                style = GlasmioTheme.typography.labelMedium,
                                color = colors.accent,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        LiquidGlassSlider(
                            backdrop = backdrop,
                            value = morphScrub,
                            onValueChange = { morphScrub = it },
                            valueRange = 0f..1f,
                        )
                        Spacer(Modifier.height(8.dp))

                        val boxW = 340.dp
                        val boxH = 124.dp
                        val pillRect = with(density) { Rect(12.dp.toPx(), 16.dp.toPx(), 96.dp.toPx(), 56.dp.toPx()) }
                        val menuTarget = with(density) {
                            val shift = lerp(24.dp.toPx(), 132.dp.toPx(), morphScrub)
                            Rect(shift, 12.dp.toPx(), shift + 188.dp.toPx(), 112.dp.toPx())
                        }
                        val bell = sin(morphScrub * Math.PI).toFloat().coerceIn(0f, 1f)
                        LiquidMorphSurface(
                            backdrop = backdrop,
                            incomingRect = menuTarget,
                            incomingCornerRadius = 22.dp,
                            outgoingRect = pillRect,
                            outgoingCornerRadius = 20.dp,
                            smoothing = (26f * bell + 6f).dp,
                            blurRadius = 10.dp,
                            refractionHeight = 20.dp,
                            refractionAmount = 14.dp,
                            isDark = isDark,
                            modifier = Modifier.size(boxW, boxH),
                        ) {
                            Box(
                                modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                Text(
                                    text = "CASDF Union · Signed FP16 SDF",
                                    style = GlasmioTheme.typography.labelMedium,
                                    color = colors.content,
                                )
                            }
                        }
                    }
                }
            }

            // 5. Draggable Floating Liquid Glass Optical Lens Card (drag over album art to inspect refraction!)
            GlassSurface(
                backdrop = backdrop,
                shape = ContinuousRoundedRectangle(30.dp),
                style = defaultLiquidGlassStyle(
                    isDark = isDark,
                    clear = true,
                    blurRadius = (blurSlider * 0.45f).dp,
                    refractionHeight = 26.dp,
                    refractionAmount = (refractionSlider * 1.2f).dp,
                    chromaticAberration = true,
                ),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 24.dp, bottom = 24.dp)
                    .offset { IntOffset(dragOffset.x.roundToInt(), dragOffset.y.roundToInt()) }
                    .size(width = 276.dp, height = 148.dp)
                    .pointerInput(Unit) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            dragOffset += dragAmount
                        }
                    },
            ) {
                val colors = GlasmioTheme.colors
                Column(
                    modifier = Modifier.fillMaxSize().padding(18.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = MeluXIconResolver.resolve("sparkles"),
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "Drag Refraction Lens",
                            style = GlasmioTheme.typography.titleSmall,
                            color = colors.content,
                        )
                    }
                    Text(
                        text = "Drag this Clear Prism glass card across album artwork & grid lines to inspect CASDF rim refraction, 7-band chromatic dispersion, and specular highlights.",
                        style = GlasmioTheme.typography.bodySmall,
                        color = colors.secondaryContent,
                    )
                }
            }

            // 6. Single-Window GlasmioOverlayHost (Sheet / Alert / FP16 Liquid Dropdown)
            GlasmioOverlayHost(
                backdrop = backdrop,
                controller = overlayController,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun SidebarToggleRow(
    label: String,
    checked: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val colors = GlasmioTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(30.dp)
            .clip(ContinuousRoundedRectangle(8.dp))
            .clickable { onToggle(!checked) }
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = GlasmioTheme.typography.bodySmall,
            color = colors.content,
            maxLines = 1,
        )
        Box(
            modifier = Modifier
                .size(width = 30.dp, height = 16.dp)
                .clip(CircleShape)
                .background(if (checked) colors.accent else colors.content.copy(alpha = 0.20f))
                .padding(2.dp),
            contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(Color.White),
            )
        }
    }
}
