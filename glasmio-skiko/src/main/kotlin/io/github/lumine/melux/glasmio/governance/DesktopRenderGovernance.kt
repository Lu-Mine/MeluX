/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Day-1 Windows 2K/4K performance governance:
 * - Window lifecycle tracking (Focused / Unfocused / Minimized)
 * - Static-frame backdrop & blur cache toggles
 * - Leaf-isolated telemetry (zero Compose Snapshot invalidation on hot draw paths)
 */

package io.github.lumine.melux.glasmio.governance

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

enum class DesktopWindowState {
    Focused,
    Unfocused,
    Minimized,
}

@Immutable
data class RenderGovernanceConfig(
    val staticFrameCacheEnabled: Boolean = true,
    val unfocusedThrottleEnabled: Boolean = true,
    val minimizedSleepEnabled: Boolean = true,
    val unfocusedTargetFps: Int = 18,
    val mip13TapEnabled: Boolean = true,
    val refractionEnabled: Boolean = true,
    val chromaticAberrationEnabled: Boolean = false,
    val specularHighlightEnabled: Boolean = true,
)

/**
 * High-frequency telemetry store updated on the render/draw path without triggering
 * Compose Snapshot invalidations. Read only by leaf-node HUD widgets at a low cadence.
 */
@Stable
class DesktopRenderTelemetry {
    private val frameCountTotal = AtomicLong(0L)
    private val backdropCaptureCount = AtomicLong(0L)
    private val mipResampleCount = AtomicLong(0L)
    private val staticCacheHitCount = AtomicLong(0L)
    private val containerRecompositionCount = AtomicInteger(0)
    private val lastFrameDurationNs = AtomicLong(0L)

    @Volatile var currentFps: Float = 0f
        private set

    @Volatile var frameTimeMs: Float = 0f
        private set

    @Volatile var resamplesPerSecond: Float = 0f
        private set

    @Volatile var cacheHitRatio: Float = 0f
        private set

    private var windowStartNs = 0L
    private var framesInWindow = 0
    private var resamplesAtWindowStart = 0L
    private var hitsAtWindowStart = 0L
    private var lastFrameTimestampNs = 0L

    fun recordFrame() {
        val nowNs = System.nanoTime()
        frameCountTotal.incrementAndGet()
        if (windowStartNs == 0L) {
            windowStartNs = nowNs
        }
        if (lastFrameTimestampNs != 0L) {
            val dt = (nowNs - lastFrameTimestampNs).coerceAtLeast(1L)
            lastFrameDurationNs.set(dt)
            frameTimeMs = dt / 1_000_000f
        }
        lastFrameTimestampNs = nowNs
        framesInWindow++
        val elapsedNs = nowNs - windowStartNs
        if (elapsedNs >= 400_000_000L) {
            val seconds = elapsedNs / 1_000_000_000f
            currentFps = framesInWindow / seconds
            val resamplesNow = mipResampleCount.get()
            val hitsNow = staticCacheHitCount.get()
            val dResamples = (resamplesNow - resamplesAtWindowStart).coerceAtLeast(0L)
            val dHits = (hitsNow - hitsAtWindowStart).coerceAtLeast(0L)
            resamplesPerSecond = dResamples / seconds
            val totalLookups = dResamples + dHits
            cacheHitRatio = if (totalLookups > 0L) dHits.toFloat() / totalLookups else 1f
            windowStartNs = nowNs
            framesInWindow = 0
            resamplesAtWindowStart = resamplesNow
            hitsAtWindowStart = hitsNow
        }
    }

    fun recordBackdropCapture() {
        backdropCaptureCount.incrementAndGet()
    }

    fun recordMipResample() {
        mipResampleCount.incrementAndGet()
    }

    fun recordStaticCacheHit() {
        staticCacheHitCount.incrementAndGet()
    }

    fun recordContainerRecomposition() {
        containerRecompositionCount.incrementAndGet()
    }

    fun totalFrames(): Long = frameCountTotal.get()
    fun totalCaptures(): Long = backdropCaptureCount.get()
    fun totalResamples(): Long = mipResampleCount.get()
    fun totalCacheHits(): Long = staticCacheHitCount.get()
    fun totalContainerRecompositions(): Int = containerRecompositionCount.get()

    fun resetCounters() {
        backdropCaptureCount.set(0L)
        mipResampleCount.set(0L)
        staticCacheHitCount.set(0L)
        containerRecompositionCount.set(0)
        resamplesAtWindowStart = 0L
        hitsAtWindowStart = 0L
        resamplesPerSecond = 0f
        cacheHitRatio = 1f
    }
}

@Stable
class DesktopRenderGovernanceState(
    initialConfig: RenderGovernanceConfig = RenderGovernanceConfig(),
) {
    var config by mutableStateOf(initialConfig)
    var windowState by mutableStateOf(DesktopWindowState.Focused)
    val telemetry = DesktopRenderTelemetry()

    val isSleeping: Boolean
        get() = windowState == DesktopWindowState.Minimized && config.minimizedSleepEnabled

    val isThrottled: Boolean
        get() = windowState == DesktopWindowState.Unfocused && config.unfocusedThrottleEnabled

    /** Minimum frame interval (ms) for background animations under current window state. */
    val animationIntervalMs: Long
        get() = when {
            isSleeping -> Long.MAX_VALUE
            isThrottled -> (1000L / config.unfocusedTargetFps.coerceAtLeast(1))
            else -> 0L
        }
}

val LocalDesktopRenderGovernance = compositionLocalOf { DesktopRenderGovernanceState() }
