/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Phase 0 Windows Liquid Glass PoC Entry Point.
 * Wires AWT WindowFocusListener / WindowStateListener into DesktopRenderGovernanceState
 * for automatic unfocused throttling and minimized GPU sleep.
 */

package io.github.lumine.melux.poc

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.glasmio.governance.DesktopRenderGovernanceState
import io.github.lumine.melux.glasmio.governance.DesktopWindowState
import io.github.lumine.melux.glasmio.governance.LocalDesktopRenderGovernance
import kotlinx.coroutines.delay
import java.awt.Frame
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent

fun main(args: Array<String>) {
    val smokeTest = args.contains("--smoke-test")

    application {
        var isDark by remember { mutableStateOf(true) }
        var viewportPreset by remember { mutableStateOf(ViewportPreset.Standard) }
        val governance = remember { DesktopRenderGovernanceState() }
        val windowState = rememberWindowState(
            size = DpSize(viewportPreset.widthDp.dp, viewportPreset.heightDp.dp),
            position = WindowPosition(Alignment.Center),
        )

        LaunchedEffect(viewportPreset) {
            windowState.size = DpSize(viewportPreset.widthDp.dp, viewportPreset.heightDp.dp)
        }

        Window(
            onCloseRequest = ::exitApplication,
            state = windowState,
            title = "MeluX Phase 0 — Glasmio Skiko Liquid Glass PoC (Windows)",
        ) {
            // Wire real Windows focus & minimize lifecycle into DesktopRenderGovernanceState
            DisposableEffect(window) {
                val listener = object : WindowAdapter() {
                    override fun windowGainedFocus(e: WindowEvent?) {
                        governance.windowState = DesktopWindowState.Focused
                    }

                    override fun windowLostFocus(e: WindowEvent?) {
                        val iconified = (window.extendedState and Frame.ICONIFIED) != 0
                        governance.windowState = if (iconified) {
                            DesktopWindowState.Minimized
                        } else {
                            DesktopWindowState.Unfocused
                        }
                    }

                    override fun windowIconified(e: WindowEvent?) {
                        governance.windowState = DesktopWindowState.Minimized
                    }

                    override fun windowDeiconified(e: WindowEvent?) {
                        governance.windowState = if (window.isFocused) {
                            DesktopWindowState.Focused
                        } else {
                            DesktopWindowState.Unfocused
                        }
                    }
                }
                window.addWindowFocusListener(listener)
                window.addWindowStateListener(listener)
                onDispose {
                    window.removeWindowFocusListener(listener)
                    window.removeWindowStateListener(listener)
                }
            }

            if (smokeTest) {
                LaunchedEffect(Unit) {
                    delay(2_200L)
                    println(
                        "MELUX_POC_SMOKE_OK frames=${governance.telemetry.totalFrames()} " +
                            "captures=${governance.telemetry.totalCaptures()} " +
                            "resamples=${governance.telemetry.totalResamples()} " +
                            "cacheHits=${governance.telemetry.totalCacheHits()} " +
                            "rootRecomps=${governance.telemetry.totalContainerRecompositions()} " +
                            "fps=${"%.1f".format(governance.telemetry.currentFps)} " +
                            "frameMs=${"%.2f".format(governance.telemetry.frameTimeMs)}",
                    )
                    exitApplication()
                }
            }

            CompositionLocalProvider(LocalDesktopRenderGovernance provides governance) {
                GlasmioTheme(isDark = isDark) {
                    PocShowcaseRoot(
                        isDark = isDark,
                        onToggleDark = { isDark = it },
                        viewportPreset = viewportPreset,
                        onSelectViewport = { viewportPreset = it },
                    )
                }
            }
        }
    }
}
