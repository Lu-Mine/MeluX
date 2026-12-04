/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Open-source semantic vector icon resolver.
 * Maps SF-Symbol-style semantic names to clean Compose ImageVectors (zero Apple SF Symbols font).
 */

package io.github.lumine.melux.glasmio.core

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

object MeluXIconResolver {

    private val cache = HashMap<String, ImageVector>()

    fun resolve(symbolName: String): ImageVector = cache.getOrPut(symbolName) {
        when (symbolName) {
            "play.fill" -> buildPlay()
            "pause.fill" -> buildPause()
            "sparkles" -> buildSparkles()
            "sidebar.left" -> buildSidebar()
            "slider.horizontal.3" -> buildSliders()
            "ellipsis.circle" -> buildEllipsisCircle()
            "rectangle.stack" -> buildSheetStack()
            "exclamationmark.triangle" -> buildAlertTriangle()
            "sun.max" -> buildSun()
            "moon.fill" -> buildMoon()
            "speedometer" -> buildGauge()
            "checkmark" -> buildCheckmark()
            "xmark" -> buildClose()
            "chevron.down" -> buildChevronDown()
            "music.note" -> buildMusicNote()
            "waveform" -> buildWaveform()
            "layers" -> buildLayers()
            else -> buildSparkles()
        }
    }

    private fun icon(
        name: String,
        block: ImageVector.Builder.() -> Unit,
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply(block).build()

    private val strokeBrush = SolidColor(Color.Black)

    private fun buildPlay() = icon("play.fill") {
        path(fill = strokeBrush, pathFillType = PathFillType.NonZero) {
            moveTo(7.5f, 5.2f)
            lineTo(19.2f, 12f)
            lineTo(7.5f, 18.8f)
            close()
        }
    }

    private fun buildPause() = icon("pause.fill") {
        path(fill = strokeBrush) {
            moveTo(6.5f, 5f); lineTo(10f, 5f); lineTo(10f, 19f); lineTo(6.5f, 19f); close()
            moveTo(14f, 5f); lineTo(17.5f, 5f); lineTo(17.5f, 19f); lineTo(14f, 19f); close()
        }
    }

    private fun buildSparkles() = icon("sparkles") {
        path(
            stroke = strokeBrush,
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(12f, 3f); lineTo(14.2f, 9.8f); lineTo(21f, 12f); lineTo(14.2f, 14.2f)
            lineTo(12f, 21f); lineTo(9.8f, 14.2f); lineTo(3f, 12f); lineTo(9.8f, 9.8f); close()
        }
    }

    private fun buildSidebar() = icon("sidebar.left") {
        path(
            stroke = strokeBrush,
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(5f, 4f); lineTo(19f, 4f)
            curveTo(20.1f, 4f, 21f, 4.9f, 21f, 6f)
            lineTo(21f, 18f)
            curveTo(21f, 19.1f, 20.1f, 20f, 19f, 20f)
            lineTo(5f, 20f)
            curveTo(3.9f, 20f, 3f, 19.1f, 3f, 18f)
            lineTo(3f, 6f)
            curveTo(3f, 4.9f, 3.9f, 4f, 5f, 4f)
            close()
            moveTo(9f, 4f); lineTo(9f, 20f)
        }
    }

    private fun buildSliders() = icon("slider.horizontal.3") {
        path(stroke = strokeBrush, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round) {
            moveTo(4f, 7f); lineTo(20f, 7f)
            moveTo(4f, 12f); lineTo(20f, 12f)
            moveTo(4f, 17f); lineTo(20f, 17f)
        }
        path(fill = strokeBrush) {
            moveTo(9f, 5f); lineTo(11f, 5f); lineTo(11f, 9f); lineTo(9f, 9f); close()
            moveTo(14f, 10f); lineTo(16f, 10f); lineTo(16f, 14f); lineTo(14f, 14f); close()
            moveTo(7f, 15f); lineTo(9f, 15f); lineTo(9f, 19f); lineTo(7f, 19f); close()
        }
    }

    private fun buildEllipsisCircle() = icon("ellipsis.circle") {
        path(stroke = strokeBrush, strokeLineWidth = 1.8f) {
            moveTo(12f, 3f)
            curveTo(16.97f, 3f, 21f, 7.03f, 21f, 12f)
            curveTo(21f, 16.97f, 16.97f, 21f, 12f, 21f)
            curveTo(7.03f, 21f, 3f, 16.97f, 3f, 12f)
            curveTo(3f, 7.03f, 7.03f, 3f, 12f, 3f)
            close()
        }
        path(fill = strokeBrush) {
            moveTo(8f, 11f); lineTo(9.8f, 11f); lineTo(9.8f, 12.8f); lineTo(8f, 12.8f); close()
            moveTo(11.1f, 11f); lineTo(12.9f, 11f); lineTo(12.9f, 12.8f); lineTo(11.1f, 12.8f); close()
            moveTo(14.2f, 11f); lineTo(16f, 11f); lineTo(16f, 12.8f); lineTo(14.2f, 12.8f); close()
        }
    }

    private fun buildSheetStack() = icon("rectangle.stack") {
        path(stroke = strokeBrush, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(6f, 5f); lineTo(18f, 5f)
            moveTo(5f, 9f); lineTo(19f, 9f)
            moveTo(4f, 13f); lineTo(20f, 13f); lineTo(20f, 19f); lineTo(4f, 19f); close()
        }
    }

    private fun buildAlertTriangle() = icon("exclamationmark.triangle") {
        path(stroke = strokeBrush, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(12f, 3.5f); lineTo(21f, 19.5f); lineTo(3f, 19.5f); close()
            moveTo(12f, 9.5f); lineTo(12f, 14f)
            moveTo(12f, 16.8f); lineTo(12f, 17.2f)
        }
    }

    private fun buildSun() = icon("sun.max") {
        path(stroke = strokeBrush, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round) {
            moveTo(12f, 7.5f)
            curveTo(14.48f, 7.5f, 16.5f, 9.52f, 16.5f, 12f)
            curveTo(16.5f, 14.48f, 14.48f, 16.5f, 12f, 16.5f)
            curveTo(9.52f, 16.5f, 7.5f, 14.48f, 7.5f, 12f)
            curveTo(7.5f, 9.52f, 9.52f, 7.5f, 12f, 7.5f)
            close()
            moveTo(12f, 2.5f); lineTo(12f, 4.8f)
            moveTo(12f, 19.2f); lineTo(12f, 21.5f)
            moveTo(2.5f, 12f); lineTo(4.8f, 12f)
            moveTo(19.2f, 12f); lineTo(21.5f, 12f)
            moveTo(5.3f, 5.3f); lineTo(7f, 7f)
            moveTo(17f, 17f); lineTo(18.7f, 18.7f)
            moveTo(18.7f, 5.3f); lineTo(17f, 7f)
            moveTo(7f, 17f); lineTo(5.3f, 18.7f)
        }
    }

    private fun buildMoon() = icon("moon.fill") {
        path(fill = strokeBrush) {
            moveTo(19.5f, 14.5f)
            curveTo(18.1f, 15.1f, 16.5f, 15.2f, 14.9f, 14.8f)
            curveTo(11.3f, 13.8f, 9.2f, 10.1f, 10.2f, 6.5f)
            curveTo(10.5f, 5.4f, 11.1f, 4.4f, 11.9f, 3.6f)
            curveTo(7.6f, 4.0f, 4.2f, 7.6f, 4.2f, 12.1f)
            curveTo(4.2f, 16.8f, 8.0f, 20.6f, 12.7f, 20.6f)
            curveTo(15.7f, 20.6f, 18.3f, 19.0f, 19.8f, 16.6f)
            curveTo(19.9f, 15.9f, 19.8f, 15.1f, 19.5f, 14.5f)
            close()
        }
    }

    private fun buildGauge() = icon("speedometer") {
        path(stroke = strokeBrush, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round) {
            moveTo(4.5f, 17.5f)
            curveTo(3.2f, 15.4f, 3.2f, 12.4f, 4.5f, 9.7f)
            curveTo(6.3f, 6.0f, 10.1f, 4.2f, 13.8f, 4.7f)
            curveTo(17.9f, 5.3f, 20.8f, 8.8f, 20.8f, 13.0f)
            curveTo(20.8f, 14.7f, 20.3f, 16.2f, 19.5f, 17.5f)
            moveTo(12f, 13.5f); lineTo(16.2f, 9.3f)
        }
    }

    private fun buildCheckmark() = icon("checkmark") {
        path(stroke = strokeBrush, strokeLineWidth = 2.1f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(5f, 12.5f); lineTo(9.8f, 17.2f); lineTo(19f, 7.5f)
        }
    }

    private fun buildClose() = icon("xmark") {
        path(stroke = strokeBrush, strokeLineWidth = 2.0f, strokeLineCap = StrokeCap.Round) {
            moveTo(6f, 6f); lineTo(18f, 18f)
            moveTo(18f, 6f); lineTo(6f, 18f)
        }
    }

    private fun buildChevronDown() = icon("chevron.down") {
        path(stroke = strokeBrush, strokeLineWidth = 2.0f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(6f, 9.5f); lineTo(12f, 15.5f); lineTo(18f, 9.5f)
        }
    }

    private fun buildMusicNote() = icon("music.note") {
        path(stroke = strokeBrush, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(10f, 18f); lineTo(10f, 6.5f); lineTo(19f, 4.5f); lineTo(19f, 15.5f)
            moveTo(7.5f, 18f)
            curveTo(7.5f, 19.4f, 8.6f, 20.3f, 9.9f, 19.8f)
            curveTo(10.7f, 19.4f, 11.1f, 18.6f, 10.9f, 17.8f)
            moveTo(16.5f, 16f)
            curveTo(16.5f, 17.4f, 17.6f, 18.3f, 18.9f, 17.8f)
        }
    }

    private fun buildWaveform() = icon("waveform") {
        path(stroke = strokeBrush, strokeLineWidth = 2.0f, strokeLineCap = StrokeCap.Round) {
            moveTo(4f, 10f); lineTo(4f, 14f)
            moveTo(8f, 7f); lineTo(8f, 17f)
            moveTo(12f, 4f); lineTo(12f, 20f)
            moveTo(16f, 7.5f); lineTo(16f, 16.5f)
            moveTo(20f, 10f); lineTo(20f, 14f)
        }
    }

    private fun buildLayers() = icon("layers") {
        path(stroke = strokeBrush, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(12f, 3.5f); lineTo(21f, 8.5f); lineTo(12f, 13.5f); lineTo(3f, 8.5f); close()
            moveTo(3f, 12.5f); lineTo(12f, 17.5f); lineTo(21f, 12.5f)
            moveTo(3f, 16.5f); lineTo(12f, 21.5f); lineTo(21f, 16.5f)
        }
    }
}
