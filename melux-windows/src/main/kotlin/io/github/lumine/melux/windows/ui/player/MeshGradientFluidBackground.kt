package io.github.lumine.melux.windows.ui.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.skiaCanvas
import io.github.lumine.melux.glasmio.governance.LocalDesktopRenderGovernance
import io.github.lumine.melux.glasmio.render.LayerBackdrop
import io.github.lumine.melux.glasmio.render.SkikoRuntimeShader
import io.github.lumine.melux.glasmio.render.layerBackdrop
import io.github.lumine.melux.windows.ui.LocalArtworkLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.jetbrains.skia.BlendMode as SkiaBlendMode
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint as SkiaPaint
import org.jetbrains.skia.Point
import org.jetbrains.skia.Rect as SkiaRect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Shader
import org.jetbrains.skia.Surface
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt

private const val MESH_SURFACE_WIDTH = 360
private const val MESH_SURFACE_HEIGHT = 200
private const val MESH_SUBDIVISION = 20
private const val PAUSE_DECAY_SECONDS = 1.5f
private const val RESUME_RAMP_SECONDS = 0.25f
private const val FOCUSED_INTERVAL_NANOS = 1_000_000_000L / 60L
private const val UNFOCUSED_INTERVAL_NANOS = 1_000_000_000L / 15L
private const val MAX_ACTIVE_MESH_STATES = 3

/**
 * Pure SkSL low-res offscreen (`360x200`) fluid mesh gradient background ported from upstream
 * MeiloX `BHPMesh` + `ShaderSource`, GPU bilinearly upscaled to any 2K/4K desktop viewport.
 *
 * Frame updates read [spectrumProvider] inside the frame clock and invalidate draw-only via
 * an internal tick read exclusively inside `drawBehind` (zero container recomposition).
 */
@Composable
fun MeshGradientFluidBackground(
    artworkUrl: String?,
    isPlaying: Boolean,
    spectrumProvider: () -> SpectrumTelemetryUi,
    modifier: Modifier = Modifier,
    upcomingArtworkUrl: String? = null,
    autoMixProgress: Float = 0f,
    audioReactivity: Float = 0.45f,
    flowSpeed: Float = 0.24f,
    backdrop: LayerBackdrop? = null,
    onPaletteExtracted: ((CoverPalette) -> Unit)? = null,
) {
    val governance = LocalDesktopRenderGovernance.current
    val artworkLoader = LocalArtworkLoader.current
    val latestSpectrum by rememberUpdatedState(spectrumProvider)
    val latestOnPalette by rememberUpdatedState(onPaletteExtracted)

    val renderer = remember { SkiaFluidMeshRenderer() }
    val drawTick = remember { mutableIntStateOf(0) }

    DisposableEffect(renderer) {
        onDispose { renderer.release() }
    }

    val normalizedUrl = artworkUrl?.takeIf { it.isNotBlank() }
    val preparedAlbum by produceState<PreparedMeshAlbum?>(initialValue = null, normalizedUrl) {
        val loadedBitmap: ImageBitmap? = if (normalizedUrl != null) {
            runCatching { artworkLoader.load(normalizedUrl, 256) }.getOrNull()
        } else {
            null
        }
        val (album, palette) = withContext(Dispatchers.Default) {
            val pal = extractCoverPalette(loadedBitmap)
            val meshAlbum = prepareMeshAlbum(
                bitmap = loadedBitmap,
                seed = (normalizedUrl ?: "melux-default").hashCode(),
            )
            meshAlbum to pal
        }
        latestOnPalette?.invoke(palette)
        value = album
    }

    val normalizedUpcoming = upcomingArtworkUrl?.takeIf { it.isNotBlank() && it != normalizedUrl }
    val preparedUpcoming by produceState<PreparedMeshAlbum?>(initialValue = null, normalizedUpcoming) {
        value = if (normalizedUpcoming == null) {
            null
        } else {
            val loaded = runCatching { artworkLoader.load(normalizedUpcoming, 256) }.getOrNull()
            if (loaded != null) {
                withContext(Dispatchers.Default) {
                    prepareMeshAlbum(loaded, normalizedUpcoming.hashCode())
                }
            } else {
                null
            }
        }
    }

    LaunchedEffect(renderer, preparedAlbum) {
        preparedAlbum?.let {
            renderer.setAlbum(it)
            drawTick.intValue++
        }
    }

    LaunchedEffect(renderer, preparedUpcoming, autoMixProgress) {
        renderer.setAutoMix(preparedUpcoming, autoMixProgress)
        drawTick.intValue++
    }

    LaunchedEffect(renderer, isPlaying, flowSpeed, audioReactivity) {
        renderer.setPlaybackParameters(
            playing = isPlaying,
            speed = flowSpeed,
            reactivity = audioReactivity,
        )
        drawTick.intValue++
    }

    val windowState = governance.windowState
    val isSleeping = governance.isSleeping
    val isThrottled = governance.isThrottled

    // Governance-aware frame loop:
    // - Minimized (isSleeping): 0Hz
    // - Unfocused (isThrottled): 15fps
    // - Focused: 60fps while playing, decaying smoothly over 1.5s to 0Hz on pause.
    LaunchedEffect(renderer, isPlaying, isSleeping, isThrottled, windowState, preparedAlbum) {
        renderer.resetFrameClock()
        if (isSleeping) return@LaunchedEffect

        val intervalNanos = if (isThrottled) UNFOCUSED_INTERVAL_NANOS else FOCUSED_INTERVAL_NANOS
        var lastDispatchNanos = 0L

        while (isActive && renderer.needsAnimation) {
            val frameNanos = withFrameNanos { it }
            if (lastDispatchNanos != 0L && (frameNanos - lastDispatchNanos) < intervalNanos) {
                continue
            }
            lastDispatchNanos = frameNanos
            val spectrum = if (isPlaying) latestSpectrum() else SpectrumTelemetryUi.Zero
            if (renderer.advanceFrame(frameNanos, spectrum)) {
                drawTick.intValue++
            }
        }
    }

    val backdropMod = if (backdrop != null) {
        Modifier.layerBackdrop(backdrop) { drawTick.intValue.toLong() }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .then(backdropMod)
            .drawBehind {
                // Leaf draw-only invalidation: container never recomposes on frame ticks.
                drawTick.intValue
                if (size.width <= 0f || size.height <= 0f) return@drawBehind
                val snapshot = renderer.obtainSnapshot()
                if (snapshot != null) {
                    drawIntoCanvas { composeCanvas ->
                        composeCanvas.skiaCanvas.drawImageRect(
                            image = snapshot,
                            src = SkiaRect.makeWH(snapshot.width.toFloat(), snapshot.height.toFloat()),
                            dst = SkiaRect.makeWH(size.width, size.height),
                            samplingMode = SamplingMode.LINEAR,
                            paint = null,
                            strict = true,
                        )
                    }
                } else {
                    drawRect(Color(0xFF12151E))
                }
            },
    )
}

internal class PreparedMeshAlbum(
    val textureImage: Image,
    val textureShader: Shader,
    val scaledPositions: Array<Point>,
    val texCoords: Array<Point>,
    val indices: ShortArray,
    val runtimeShader: SkikoRuntimeShader,
) {
    @Volatile
    private var closed = false

    fun close() {
        if (closed) return
        closed = true
        runCatching { textureShader.close() }
        runCatching { textureImage.close() }
    }
}

private fun prepareMeshAlbum(bitmap: ImageBitmap?, seed: Int): PreparedMeshAlbum {
    val processedImage = SkiaAlbumTextureProcessor.processImageBitmap(bitmap)
    val textureShader = processedImage.makeShader(
        tmx = FilterTileMode.MIRROR,
        tmy = FilterTileMode.MIRROR,
        sampling = SamplingMode.LINEAR,
    )
    val preset = selectFluidPreset(seed)
    val mesh = FluidBhpMesh(preset.width, preset.height, subdivision = MESH_SUBDIVISION).apply {
        configureFromPreset(preset)
    }

    val width = MESH_SURFACE_WIDTH.toFloat()
    val height = MESH_SURFACE_HEIGHT.toFloat()
    val aspect = width / height
    val scaleX = if (aspect > 1f) 1f else 1f / aspect
    val scaleY = if (aspect > 1f) aspect else 1f

    val vertexCount = mesh.positions.size / 2
    val scaledPositions = Array(vertexCount) { idx ->
        val px = (mesh.positions[idx * 2] * scaleX + 1f) * width * 0.5f
        val py = (1f - mesh.positions[idx * 2 + 1] * scaleY) * height * 0.5f
        Point(px, py)
    }
    val texCoords = Array(vertexCount) { idx ->
        Point(mesh.textureCoordinates[idx * 2], mesh.textureCoordinates[idx * 2 + 1])
    }

    val shader = SkikoRuntimeShader(FLUID_MESH_SKSL).apply {
        setChildShader("albumTexture", textureShader)
        setFloatUniform("textureSize", processedImage.width.toFloat(), processedImage.height.toFloat())
    }

    return PreparedMeshAlbum(
        textureImage = processedImage,
        textureShader = textureShader,
        scaledPositions = scaledPositions,
        texCoords = texCoords,
        indices = mesh.triangleIndices,
        runtimeShader = shader,
    )
}

private class SkiaFluidMeshRenderer {
    private class MeshLayerState(
        val album: PreparedMeshAlbum,
        var alpha: Float,
    ) {
        var targetDirection: Float = if (alpha >= 1f) 0f else 1f
    }

    private val surface: Surface = Surface.makeRasterN32Premul(MESH_SURFACE_WIDTH, MESH_SURFACE_HEIGHT)
    private val clearPaint = SkiaPaint().apply { color = 0xFF0E1118.toInt() }
    private val meshPaint = SkiaPaint().apply { isAntiAlias = false }
    private val layerPaint = SkiaPaint()

    private val states = mutableListOf<MeshLayerState>()
    private var currentAlbum: PreparedMeshAlbum? = null
    private var autoMixAlbum: PreparedMeshAlbum? = null
    private var autoMixProgress: Float = 0f

    private var cachedSnapshot: Image? = null
    private var revision: Long = 0L
    private var renderedRevision: Long = -1L

    private var isPlaying: Boolean = false
    private var flowSpeed: Float = 0.24f
    private var audioReactivity: Float = 0.45f

    private var velocityFactor: Float = 0f
    private var accumulatedTimeSec: Float = 0f
    private var lastFrameNanos: Long? = null

    private var smoothedLow = 0f
    private var smoothedMid = 0f
    private var smoothedHigh = 0f
    private var smoothedPulse = 0f
    private var audioScale = 1f
    private var audioContrast = 1f
    private var audioSaturation = 1f

    val needsAnimation: Boolean
        get() {
            if (states.isEmpty()) return false
            val hasFade = states.any { it.targetDirection != 0f }
            val hasMomentum = isPlaying || velocityFactor > 0.001f
            val hasAudioTail = smoothedLow > 0.004f || smoothedPulse > 0.004f || smoothedHigh > 0.004f
            return hasFade || hasMomentum || hasAudioTail
        }

    fun setPlaybackParameters(playing: Boolean, speed: Float, reactivity: Float) {
        val changed = (isPlaying != playing) || (flowSpeed != speed) || (audioReactivity != reactivity)
        isPlaying = playing
        flowSpeed = speed.coerceIn(0.05f, 1.2f)
        audioReactivity = reactivity.coerceIn(0f, 1f)
        if (changed) {
            if (playing && velocityFactor < 0.05f) velocityFactor = 0.05f
            revision++
        }
    }

    fun setAlbum(album: PreparedMeshAlbum) {
        if (currentAlbum === album) return
        val returning = states.firstOrNull { it.album === album }
        val removed = states.filter { it !== returning && it.alpha <= 0f }
        states.removeAll(removed)
        removed.forEach { it.album.close() }

        states.forEach { it.targetDirection = -1f }
        if (returning != null) {
            returning.targetDirection = 1f
        } else {
            val initialAlpha = if (states.isEmpty()) 1f else 0f
            states.add(0, MeshLayerState(album, initialAlpha))
        }
        while (states.size > MAX_ACTIVE_MESH_STATES) {
            val evictIdx = states.indexOfLast { it !== returning && it.album !== album }
            if (evictIdx < 0) break
            states.removeAt(evictIdx).album.close()
        }
        currentAlbum = album
        revision++
    }

    fun setAutoMix(album: PreparedMeshAlbum?, progress: Float) {
        val target = album?.takeUnless { it === currentAlbum }
        val clamped = progress.coerceIn(0f, 1f)
        if (autoMixAlbum === target && autoMixProgress == clamped) return
        if (autoMixAlbum !== target && autoMixAlbum !== null && states.none { it.album === autoMixAlbum }) {
            autoMixAlbum?.close()
        }
        autoMixAlbum = target
        autoMixProgress = clamped
        revision++
    }

    fun resetFrameClock() {
        lastFrameNanos = null
    }

    fun advanceFrame(frameNanos: Long, spectrum: SpectrumTelemetryUi): Boolean {
        val prev = lastFrameNanos
        lastFrameNanos = frameNanos
        val dt = if (prev == null) 0f else ((frameNanos - prev).coerceAtLeast(0L) / 1e9f).coerceAtMost(0.1f)
        if (!needsAnimation) return false

        // Smooth 1.5s damped stop on pause; quick 0.25s ramp on resume
        velocityFactor = if (isPlaying) {
            (velocityFactor + dt / RESUME_RAMP_SECONDS).coerceAtMost(1f)
        } else {
            (velocityFactor - dt / PAUSE_DECAY_SECONDS).coerceAtLeast(0f)
        }
        val easedSpeed = velocityFactor * velocityFactor
        accumulatedTimeSec += dt * flowSpeed * easedSpeed

        updateAudioResponse(dt, spectrum)

        val fadeDelta = dt * 1.45f
        val iter = states.iterator()
        while (iter.hasNext()) {
            val st = iter.next()
            if (st.targetDirection != 0f) {
                st.alpha += fadeDelta * st.targetDirection
                if (st.targetDirection > 0f && st.alpha >= 1f) {
                    st.alpha = 1f
                    st.targetDirection = 0f
                } else if (st.targetDirection < 0f && st.alpha <= 0f) {
                    iter.remove()
                    st.album.close()
                }
            }
        }
        revision++
        return true
    }

    private fun updateAudioResponse(dt: Float, target: SpectrumTelemetryUi) {
        val strength = audioReactivity * velocityFactor
        val blend = 1f - exp(-dt / 0.065f)
        val pulseBlend = 1f - exp(-dt / 0.038f)
        val targetLow = if (strength > 0.001f) target.low.coerceIn(0f, 1.5f) else 0f
        val targetMid = if (strength > 0.001f) target.mid.coerceIn(0f, 1.5f) else 0f
        val targetHigh = if (strength > 0.001f) target.high.coerceIn(0f, 1.5f) else 0f
        val targetPulse = if (strength > 0.001f) target.pulse.coerceIn(0f, 1.5f) else 0f

        smoothedLow += (targetLow - smoothedLow) * blend
        smoothedMid += (targetMid - smoothedMid) * blend
        smoothedHigh += (targetHigh - smoothedHigh) * blend
        smoothedPulse += (targetPulse - smoothedPulse) * pulseBlend

        val scaleBand = smoothedLow * 0.9f + smoothedMid * 0.1f
        audioScale = 1f + (scaleBand * scaleBand * 0.04f + smoothedPulse * 0.56f) * audioReactivity
        audioContrast = 1f + smoothedLow * 0.072f * audioReactivity
        audioSaturation = 1f + smoothedHigh * 0.16f * audioReactivity
    }

    fun obtainSnapshot(): Image? {
        if (states.isEmpty()) return null
        if (cachedSnapshot != null && renderedRevision == revision) return cachedSnapshot

        val canvas = surface.canvas
        val bounds = SkiaRect.makeWH(MESH_SURFACE_WIDTH.toFloat(), MESH_SURFACE_HEIGHT.toFloat())
        canvas.drawRect(bounds, clearPaint)

        val outgoingWeight = 1f - autoMixProgress
        if (outgoingWeight > 0.001f) {
            for (i in states.lastIndex downTo 0) {
                val st = states[i]
                val eased = (1f - cos(st.alpha.coerceIn(0f, 1f) * Math.PI.toFloat())) * 0.5f
                val finalAlpha = eased * outgoingWeight
                drawAlbumMesh(canvas, bounds, st.album, finalAlpha, SkiaBlendMode.SRC_OVER)
            }
        }
        val mixAlbum = autoMixAlbum
        if (mixAlbum != null && autoMixProgress > 0.001f) {
            drawAlbumMesh(canvas, bounds, mixAlbum, autoMixProgress, SkiaBlendMode.PLUS)
        }

        val nextSnapshot = surface.makeImageSnapshot()
        cachedSnapshot?.close()
        cachedSnapshot = nextSnapshot
        renderedRevision = revision
        return nextSnapshot
    }

    private fun drawAlbumMesh(
        canvas: org.jetbrains.skia.Canvas,
        bounds: SkiaRect,
        album: PreparedMeshAlbum,
        alpha: Float,
        blendMode: SkiaBlendMode,
    ) {
        if (alpha <= 0.001f) return
        album.runtimeShader.setFloatUniform("time", accumulatedTimeSec)
        album.runtimeShader.setFloatUniform("audioResponse", audioScale, audioContrast, audioSaturation)
        val compiledShader = album.runtimeShader.makeShader()
        try {
            meshPaint.shader = compiledShader
            val direct = alpha >= 0.999f && blendMode == SkiaBlendMode.SRC_OVER && states.size == 1 && autoMixAlbum == null
            if (direct) {
                canvas.drawTriangles(
                    positions = album.scaledPositions,
                    colors = null,
                    texCoords = album.texCoords,
                    indices = album.indices,
                    blendMode = SkiaBlendMode.SRC,
                    paint = meshPaint,
                )
            } else {
                layerPaint.alpha = (alpha * 255f).roundToInt().coerceIn(0, 255)
                layerPaint.blendMode = blendMode
                val save = canvas.saveLayer(bounds, layerPaint)
                canvas.drawTriangles(
                    positions = album.scaledPositions,
                    colors = null,
                    texCoords = album.texCoords,
                    indices = album.indices,
                    blendMode = SkiaBlendMode.SRC,
                    paint = meshPaint,
                )
                canvas.restoreToCount(save)
            }
        } finally {
            meshPaint.shader = null
            compiledShader.close()
        }
    }

    fun release() {
        cachedSnapshot?.close()
        cachedSnapshot = null
        states.forEach { it.album.close() }
        states.clear()
        autoMixAlbum?.close()
        autoMixAlbum = null
        currentAlbum = null
        clearPaint.close()
        meshPaint.close()
        layerPaint.close()
        surface.close()
    }
}
