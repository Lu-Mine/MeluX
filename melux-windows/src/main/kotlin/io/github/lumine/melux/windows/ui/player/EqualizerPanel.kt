package io.github.lumine.melux.windows.ui.player

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.glasmio.components.LiquidGlassSwitch
import io.github.lumine.melux.glasmio.core.ContinuousRoundedRectangle
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.glasmio.core.LocalMeluXTextRoles
import io.github.lumine.melux.glasmio.render.LayerBackdrop
import io.github.lumine.melux.windows.ui.WindowsIcons
import kotlin.math.abs
import kotlin.math.roundToInt

private const val EQ_MIN_DB = -12f
private const val EQ_MAX_DB = 12f
private const val EQ_ZERO_SNAP_DB = 0.35f

/**
 * 10-band desktop parametric/graphic EQ panel (31Hz..16kHz) with preset selector,
 * bypass toggle, live frequency-response curve preview, and WASAPI Shared/Exclusive selector.
 */
@Composable
fun EqualizerPanel(
    state: EqStateUi,
    onToggleEnabled: (Boolean) -> Unit,
    onBandChange: (Int, Float) -> Unit,
    onSelectPreset: (String, List<Float>) -> Unit,
    onSelectWasapiMode: (WasapiModeUi) -> Unit,
    modifier: Modifier = Modifier,
    backdrop: LayerBackdrop? = null,
    onDarkBackground: Boolean = true,
) {
    val colors = GlasmioTheme.colors
    val primaryColor = if (onDarkBackground) Color.White else colors.content
    val secondaryColor = if (onDarkBackground) Color.White.copy(alpha = 0.68f) else colors.secondaryContent
    val tertiaryColor = if (onDarkBackground) Color.White.copy(alpha = 0.44f) else colors.tertiaryContent
    val surfaceTint = if (onDarkBackground) Color.White else colors.content
    val accentColor = if (onDarkBackground) Color(0xFF7CB7FF) else colors.accent
    val bands = remember(state.bands) {
        if (state.bands.size == 10) state.bands else defaultEqBands()
    }

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // Header row: title + bypass switch + reset action
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "均衡器",
                    style = GlasmioTheme.typography.titleLarge,
                    color = primaryColor,
                )
                Text(
                    text = if (state.enabled) "当前预设：${state.presetName}" else "已直通（未启用音效处理）",
                    style = GlasmioTheme.typography.bodySmall,
                    color = secondaryColor,
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier
                        .height(32.dp)
                        .clip(ContinuousRoundedRectangle(10.dp))
                        .background(surfaceTint.copy(alpha = 0.10f))
                        .clickable {
                            val flat = BuiltinEqPresets.first()
                            onSelectPreset(flat.name, flat.gainsDb)
                        }
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = WindowsIcons.retry,
                        contentDescription = null,
                        tint = primaryColor.copy(alpha = 0.85f),
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = "重置",
                        style = GlasmioTheme.typography.labelMedium,
                        color = primaryColor.copy(alpha = 0.85f),
                    )
                }

                if (backdrop != null) {
                    LiquidGlassSwitch(
                        backdrop = backdrop,
                        checked = state.enabled,
                        onCheckedChange = onToggleEnabled,
                    )
                } else {
                    CompactToggleSwitch(
                        checked = state.enabled,
                        accentColor = accentColor,
                        trackColor = surfaceTint.copy(alpha = 0.18f),
                        onCheckedChange = onToggleEnabled,
                    )
                }
            }
        }

        // Preset strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BuiltinEqPresets.forEach { preset ->
                val selected = state.presetName == preset.name
                Box(
                    modifier = Modifier
                        .height(32.dp)
                        .clip(ContinuousRoundedRectangle(10.dp))
                        .background(
                            if (selected) accentColor.copy(alpha = 0.28f)
                            else surfaceTint.copy(alpha = 0.08f),
                        )
                        .clickable { onSelectPreset(preset.name, preset.gainsDb) }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = preset.name,
                        style = GlasmioTheme.typography.labelMedium.copy(
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        color = if (selected) primaryColor else secondaryColor,
                        maxLines = 1,
                    )
                }
            }
        }

        // 10-band vertical fader deck with smooth response curve backdrop
        val deckAlpha by animateFloatAsState(
            targetValue = if (state.enabled) 1f else 0.42f,
            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = true)
                .clip(ContinuousRoundedRectangle(18.dp))
                .background(surfaceTint.copy(alpha = 0.06f))
                .padding(horizontal = 14.dp, vertical = 16.dp)
                .alpha(deckAlpha),
        ) {
            // Left dB reference ticks + background curve + 10 fader columns
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxHeight().padding(top = 22.dp, bottom = 24.dp).width(30.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.End,
                ) {
                    val mono = LocalMeluXTextRoles.current.monoSmall
                    Text("+12", style = mono, color = tertiaryColor)
                    Text("0", style = mono, color = secondaryColor)
                    Text("-12", style = mono, color = tertiaryColor)
                }

                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    EqCurveBackdrop(
                        bands = bands,
                        accentColor = accentColor,
                        gridColor = surfaceTint.copy(alpha = 0.14f),
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = 24.dp, bottom = 26.dp, start = 10.dp, end = 10.dp),
                    )

                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        bands.forEach { band ->
                            EqBandFaderColumn(
                                band = band,
                                enabled = state.enabled,
                                primaryColor = primaryColor,
                                secondaryColor = secondaryColor,
                                trackColor = surfaceTint.copy(alpha = 0.15f),
                                accentColor = accentColor,
                                onGainChange = { nextDb -> onBandChange(band.index, nextDb) },
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                            )
                        }
                    }
                }
            }
        }

        // WASAPI output mode selector
        WasapiOutputSection(
            selected = state.wasapiMode,
            exclusiveSupported = state.wasapiExclusiveSupported,
            primaryColor = primaryColor,
            secondaryColor = secondaryColor,
            tertiaryColor = tertiaryColor,
            surfaceTint = surfaceTint,
            accentColor = accentColor,
            onSelect = onSelectWasapiMode,
        )
    }
}

@Composable
private fun EqCurveBackdrop(
    bands: List<EqBandUi>,
    accentColor: Color,
    gridColor: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val midY = size.height * 0.5f
        // Zero dB dashed centerline
        drawLine(
            color = gridColor,
            start = Offset(0f, midY),
            end = Offset(size.width, midY),
            strokeWidth = 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f),
        )
        if (bands.size < 2) return@Canvas

        val stepX = size.width / (bands.size - 1).coerceAtLeast(1)
        val pts = bands.mapIndexed { idx, band ->
            val norm = ((EQ_MAX_DB - band.gainDb) / (EQ_MAX_DB - EQ_MIN_DB)).coerceIn(0f, 1f)
            Offset(idx * stepX, norm * size.height)
        }

        val linePath = Path().apply {
            moveTo(pts.first().x, pts.first().y)
            for (i in 0 until pts.lastIndex) {
                val p0 = pts[i]
                val p1 = pts[i + 1]
                val cx = (p0.x + p1.x) * 0.5f
                cubicTo(cx, p0.y, cx, p1.y, p1.x, p1.y)
            }
        }

        val fillPath = Path().apply {
            addPath(linePath)
            lineTo(pts.last().x, midY)
            lineTo(pts.first().x, midY)
            close()
        }

        drawPath(
            path = fillPath,
            brush = Brush.verticalGradient(
                colors = listOf(accentColor.copy(alpha = 0.22f), accentColor.copy(alpha = 0.03f)),
            ),
        )
        drawPath(
            path = linePath,
            color = accentColor.copy(alpha = 0.65f),
            style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round),
        )
    }
}

@Composable
private fun EqBandFaderColumn(
    band: EqBandUi,
    enabled: Boolean,
    primaryColor: Color,
    secondaryColor: Color,
    trackColor: Color,
    accentColor: Color,
    onGainChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val mono = LocalMeluXTextRoles.current.monoSmall
    val formattedDb = remember(band.gainDb) {
        val rounded = (band.gainDb * 2f).roundToInt() / 2f
        when {
            abs(rounded) < 0.05f -> "0.0"
            rounded > 0f -> "+%.1f".format(rounded)
            else -> "%.1f".format(rounded)
        }
    }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = formattedDb,
            style = mono,
            color = if (abs(band.gainDb) > 0.2f) primaryColor else secondaryColor,
            maxLines = 1,
        )

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(vertical = 8.dp)
                .pointerInput(band.index, enabled) {
                    if (!enabled) return@pointerInput
                    detectTapGestures { pos ->
                        val h = size.height.coerceAtLeast(1).toFloat()
                        val rawDb = EQ_MAX_DB - (pos.y / h).coerceIn(0f, 1f) * (EQ_MAX_DB - EQ_MIN_DB)
                        val snapped = if (abs(rawDb) <= EQ_ZERO_SNAP_DB) 0f else rawDb
                        onGainChange(snapped.coerceIn(EQ_MIN_DB, EQ_MAX_DB))
                    }
                }
                .pointerInput(band.index, enabled) {
                    if (!enabled) return@pointerInput
                    detectVerticalDragGestures { change, _ ->
                        change.consume()
                        val h = size.height.coerceAtLeast(1).toFloat()
                        val rawDb = EQ_MAX_DB - (change.position.y / h).coerceIn(0f, 1f) * (EQ_MAX_DB - EQ_MIN_DB)
                        val snapped = if (abs(rawDb) <= EQ_ZERO_SNAP_DB) 0f else rawDb
                        onGainChange(snapped.coerceIn(EQ_MIN_DB, EQ_MAX_DB))
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val centerX = size.width * 0.5f
                val trackW = 4.dp.toPx()
                val radius = CornerRadius(trackW * 0.5f, trackW * 0.5f)
                val norm = ((EQ_MAX_DB - band.gainDb) / (EQ_MAX_DB - EQ_MIN_DB)).coerceIn(0f, 1f)
                val thumbY = norm * size.height
                val midY = size.height * 0.5f

                // Full vertical track
                drawRoundRect(
                    color = trackColor,
                    topLeft = Offset(centerX - trackW * 0.5f, 0f),
                    size = Size(trackW, size.height),
                    cornerRadius = radius,
                )

                // Active gain fill from 0dB centerline
                val topY = minOf(midY, thumbY)
                val fillH = abs(thumbY - midY)
                if (fillH > 0.5f) {
                    drawRoundRect(
                        color = accentColor,
                        topLeft = Offset(centerX - trackW * 0.5f, topY),
                        size = Size(trackW, fillH),
                        cornerRadius = radius,
                    )
                }

                // Thumb
                val thumbR = 6.dp.toPx()
                val clampedY = thumbY.coerceIn(thumbR, (size.height - thumbR).coerceAtLeast(thumbR))
                drawCircle(
                    color = Color.Black.copy(alpha = 0.28f),
                    radius = thumbR + 1.dp.toPx(),
                    center = Offset(centerX, clampedY + 1.dp.toPx()),
                )
                drawCircle(
                    color = Color.White,
                    radius = thumbR,
                    center = Offset(centerX, clampedY),
                )
            }
        }

        Text(
            text = band.label,
            style = GlasmioTheme.typography.labelSmall,
            color = secondaryColor,
            maxLines = 1,
        )
    }
}

@Composable
private fun WasapiOutputSection(
    selected: WasapiModeUi,
    exclusiveSupported: Boolean,
    primaryColor: Color,
    secondaryColor: Color,
    tertiaryColor: Color,
    surfaceTint: Color,
    accentColor: Color,
    onSelect: (WasapiModeUi) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ContinuousRoundedRectangle(14.dp))
            .background(surfaceTint.copy(alpha = 0.06f))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = PlayerIcons.speaker,
                    contentDescription = null,
                    tint = secondaryColor,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = "WASAPI 音频输出",
                    style = GlasmioTheme.typography.titleSmall,
                    color = primaryColor,
                )
            }

            Row(
                modifier = Modifier
                    .clip(ContinuousRoundedRectangle(10.dp))
                    .background(surfaceTint.copy(alpha = 0.08f))
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                WasapiModeUi.entries.forEach { mode ->
                    val isSelected = mode == selected
                    val isEnabled = mode == WasapiModeUi.Shared || exclusiveSupported
                    Box(
                        modifier = Modifier
                            .height(28.dp)
                            .clip(ContinuousRoundedRectangle(8.dp))
                            .background(if (isSelected) accentColor.copy(alpha = 0.30f) else Color.Transparent)
                            .clickable(enabled = isEnabled) { onSelect(mode) }
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = mode.label,
                            style = GlasmioTheme.typography.labelMedium.copy(
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            ),
                            color = when {
                                !isEnabled -> tertiaryColor
                                isSelected -> primaryColor
                                else -> secondaryColor
                            },
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        Text(
            text = when (selected) {
                WasapiModeUi.Shared -> "共享模式通过系统混音器输出，可与其他应用同时发声。"
                WasapiModeUi.Exclusive -> "独占模式绕过系统混音器，按原始采样率直通声卡。"
            },
            style = GlasmioTheme.typography.bodySmall,
            color = tertiaryColor,
        )
    }
}

@Composable
private fun CompactToggleSwitch(
    checked: Boolean,
    accentColor: Color,
    trackColor: Color,
    onCheckedChange: (Boolean) -> Unit,
) {
    val progress by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow),
    )
    val density = LocalDensity.current
    val travelPx = with(density) { 20.dp.toPx() }

    Box(
        modifier = Modifier
            .size(44.dp, 24.dp)
            .clip(CircleShape)
            .background(if (checked) accentColor.copy(alpha = 0.85f) else trackColor)
            .clickable { onCheckedChange(!checked) }
            .padding(2.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .offset { IntOffset((travelPx * progress).roundToInt(), 0) }
                .size(20.dp)
                .clip(CircleShape)
                .background(Color.White),
        )
    }
}
