/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Open-source semantic vector icon resolver.
 * Maps SF-Symbol-style semantic names to clean Compose ImageVectors (zero Apple SF Symbols font).
 */

package io.github.lumine.melux.glasmio.core

import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

object MeluXIconResolver {

    private val cache = HashMap<String, ImageVector>()

    fun resolve(symbolName: String): ImageVector = cache.getOrPut(symbolName) {
        when (symbolName) {
            "play.fill" -> buildPlay()
            "pause.fill" -> buildPause()
            "backward.fill" -> buildBackward()
            "forward.fill" -> buildForward()
            "shuffle" -> buildShuffle()
            "repeat" -> buildRepeat()
            "repeat.1" -> buildRepeatOne()
            "house" -> buildHouse()
            "safari" -> buildSafari()
            "sparkles" -> buildSparkles()
            "sidebar.left" -> buildSidebar()
            "slider.horizontal.3" -> buildSliders()
            "gearshape" -> buildGearshape()
            "paintbrush" -> buildPaintbrush()
            "music.note" -> buildMusicNote()
            "music.note.list" -> buildMusicNoteList()
            "music.note.square.stack.fill" -> buildMusicNoteSquareStackFill()
            "heart" -> buildHeart()
            "heart.fill" -> buildHeartFill()
            "star" -> buildStar()
            "star.fill" -> buildStarFill()
            "clock" -> buildClock()
            "quote.bubble" -> buildQuoteBubble()
            "quote.bubble.fill" -> buildQuoteBubbleFill()
            "list.bullet" -> buildListBullet()
            "speaker.fill" -> buildSpeakerFill()
            "speaker.wave.2.fill" -> buildSpeakerWave2Fill()
            "speaker.wave.3.fill" -> buildSpeakerWave3Fill()
            "speaker.slash.fill" -> buildSpeakerSlashFill()
            "chevron.backward", "chevron.left" -> buildChevronLeft(symbolName)
            "chevron.forward", "chevron.right" -> buildChevronRight(symbolName)
            "chevron.up" -> buildChevronUp()
            "chevron.down" -> buildChevronDown()
            "magnifyingglass" -> buildMagnifyingGlass()
            "xmark" -> buildClose()
            "xmark.circle.fill" -> buildXmarkCircleFill()
            "ellipsis" -> buildEllipsis()
            "ellipsis.circle" -> buildEllipsisCircle()
            "line.3.horizontal" -> buildLine3Horizontal()
            "line.3.horizontal.decrease" -> buildLine3HorizontalDecrease()
            "square.and.arrow.down" -> buildSquareAndArrowDown()
            "person.crop.circle" -> buildPersonCropCircle()
            "headphones" -> buildHeadphones()
            "circlebadge.2" -> buildCircleBadge2()
            "scope" -> buildScope()
            "plus" -> buildPlus()
            "trash" -> buildTrash()
            "arrow.clockwise" -> buildArrowClockwise()
            "info.circle" -> buildInfoCircle()
            "checkmark" -> buildCheckmark()
            "checkmark.circle.fill" -> buildCheckmarkCircleFill()
            "circle" -> buildCircle()
            "square.grid.2x2" -> buildSquareGrid2x2()
            "waveform" -> buildWaveform()
            "layers" -> buildLayers()
            "rectangle.stack" -> buildSheetStack()
            "exclamationmark.triangle" -> buildAlertTriangle()
            "sun.max" -> buildSun()
            "moon.fill" -> buildMoon()
            "speedometer" -> buildGauge()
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

    private fun PathBuilder.circlePath(cx: Float, cy: Float, r: Float) {
        val k = r * 0.5522848f
        moveTo(cx, cy - r)
        curveTo(cx + k, cy - r, cx + r, cy - k, cx + r, cy)
        curveTo(cx + r, cy + k, cx + k, cy + r, cx, cy + r)
        curveTo(cx - k, cy + r, cx - r, cy + k, cx - r, cy)
        curveTo(cx - r, cy - k, cx - k, cy - r, cx, cy - r)
        close()
    }

    private fun PathBuilder.roundedRectPath(l: Float, t: Float, r: Float, b: Float, rad: Float) {
        moveTo(l + rad, t)
        lineTo(r - rad, t)
        curveTo(r - rad * 0.45f, t, r, t + rad * 0.45f, r, t + rad)
        lineTo(r, b - rad)
        curveTo(r, b - rad * 0.45f, r - rad * 0.45f, b, r - rad, b)
        lineTo(l + rad, b)
        curveTo(l + rad * 0.45f, b, l, b - rad * 0.45f, l, b - rad)
        lineTo(l, t + rad)
        curveTo(l, t + rad * 0.45f, l + rad * 0.45f, t, l + rad, t)
        close()
    }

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
            roundedRectPath(6.2f, 5f, 10.2f, 19f, 1.2f)
            roundedRectPath(13.8f, 5f, 17.8f, 19f, 1.2f)
        }
    }

    private fun buildBackward() = icon("backward.fill") {
        path(fill = strokeBrush) {
            moveTo(11.8f, 6.2f); lineTo(3.4f, 12f); lineTo(11.8f, 17.8f); close()
            moveTo(20.6f, 6.2f); lineTo(12.2f, 12f); lineTo(20.6f, 17.8f); close()
        }
    }

    private fun buildForward() = icon("forward.fill") {
        path(fill = strokeBrush) {
            moveTo(3.4f, 6.2f); lineTo(11.8f, 12f); lineTo(3.4f, 17.8f); close()
            moveTo(12.2f, 6.2f); lineTo(20.6f, 12f); lineTo(12.2f, 17.8f); close()
        }
    }

    private fun buildShuffle() = icon("shuffle") {
        path(stroke = strokeBrush, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(3.5f, 7f); lineTo(7.2f, 7f)
            curveTo(9.4f, 7f, 10.6f, 9.2f, 12f, 12f)
            curveTo(13.4f, 14.8f, 14.6f, 17f, 16.8f, 17f); lineTo(20.5f, 17f)
            moveTo(18f, 14.5f); lineTo(20.5f, 17f); lineTo(18f, 19.5f)
            moveTo(3.5f, 17f); lineTo(7.2f, 17f)
            curveTo(9.4f, 17f, 10.6f, 14.8f, 12f, 12f)
            curveTo(13.4f, 9.2f, 14.6f, 7f, 16.8f, 7f); lineTo(20.5f, 7f)
            moveTo(18f, 4.5f); lineTo(20.5f, 7f); lineTo(18f, 9.5f)
        }
    }

    private fun buildRepeat() = icon("repeat") {
        path(stroke = strokeBrush, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(17f, 4.5f); lineTo(20f, 7.2f); lineTo(17f, 9.9f)
            moveTo(4f, 11.5f); lineTo(4f, 9.5f)
            curveTo(4f, 8.2f, 5f, 7.2f, 6.4f, 7.2f); lineTo(19.6f, 7.2f)
            moveTo(7f, 19.5f); lineTo(4f, 16.8f); lineTo(7f, 14.1f)
            moveTo(20f, 12.5f); lineTo(20f, 14.5f)
            curveTo(20f, 15.8f, 19f, 16.8f, 17.6f, 16.8f); lineTo(4.4f, 16.8f)
        }
    }

    private fun buildRepeatOne() = icon("repeat.1") {
        path(stroke = strokeBrush, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(17f, 4.5f); lineTo(20f, 7.2f); lineTo(17f, 9.9f)
            moveTo(4f, 11.5f); lineTo(4f, 9.5f)
            curveTo(4f, 8.2f, 5f, 7.2f, 6.4f, 7.2f); lineTo(19.6f, 7.2f)
            moveTo(7f, 19.5f); lineTo(4f, 16.8f); lineTo(7f, 14.1f)
            moveTo(20f, 12.5f); lineTo(20f, 14.5f)
            curveTo(20f, 15.8f, 19f, 16.8f, 17.6f, 16.8f); lineTo(4.4f, 16.8f)
            moveTo(11.1f, 10.6f); lineTo(12.3f, 9.8f); lineTo(12.3f, 14.4f)
        }
    }

    private fun buildHouse() = icon("house") {
        path(stroke = strokeBrush, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(3.5f, 10.8f); lineTo(12f, 3.8f); lineTo(20.5f, 10.8f)
            moveTo(5.8f, 9.2f); lineTo(5.8f, 19.5f)
            curveTo(5.8f, 20.1f, 6.2f, 20.5f, 6.8f, 20.5f)
            lineTo(17.2f, 20.5f)
            curveTo(17.8f, 20.5f, 18.2f, 20.1f, 18.2f, 19.5f)
            lineTo(18.2f, 9.2f)
            moveTo(9.8f, 20.5f); lineTo(9.8f, 14.5f); lineTo(14.2f, 14.5f); lineTo(14.2f, 20.5f)
        }
    }

    private fun buildSafari() = icon("safari") {
        path(stroke = strokeBrush, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            circlePath(12f, 12f, 8.8f)
            moveTo(15.6f, 8.4f); lineTo(13.6f, 13.6f); lineTo(8.4f, 15.6f); lineTo(10.4f, 10.4f); close()
        }
    }

    private fun buildSparkles() = icon("sparkles") {
        path(stroke = strokeBrush, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(12f, 3f); lineTo(14.2f, 9.8f); lineTo(21f, 12f); lineTo(14.2f, 14.2f)
            lineTo(12f, 21f); lineTo(9.8f, 14.2f); lineTo(3f, 12f); lineTo(9.8f, 9.8f); close()
        }
    }

    private fun buildSidebar() = icon("sidebar.left") {
        path(stroke = strokeBrush, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            roundedRectPath(3f, 4f, 21f, 20f, 2.2f)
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
            circlePath(9.5f, 7f, 2f)
            circlePath(15f, 12f, 2f)
            circlePath(8.5f, 17f, 2f)
        }
    }

    private fun buildGearshape() = icon("gearshape") {
        path(stroke = strokeBrush, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            circlePath(12f, 12f, 3.2f)
            moveTo(12f, 3.2f); lineTo(12f, 5.2f)
            moveTo(12f, 18.8f); lineTo(12f, 20.8f)
            moveTo(3.2f, 12f); lineTo(5.2f, 12f)
            moveTo(18.8f, 12f); lineTo(20.8f, 12f)
            moveTo(5.8f, 5.8f); lineTo(7.2f, 7.2f)
            moveTo(16.8f, 16.8f); lineTo(18.2f, 18.2f)
            moveTo(18.2f, 5.8f); lineTo(16.8f, 7.2f)
            moveTo(7.2f, 16.8f); lineTo(5.8f, 18.2f)
            circlePath(12f, 12f, 6.6f)
        }
    }

    private fun buildPaintbrush() = icon("paintbrush") {
        path(stroke = strokeBrush, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(19.5f, 4.5f); lineTo(11.4f, 12.6f)
            moveTo(19.5f, 4.5f); lineTo(17.5f, 3.5f); lineTo(9.8f, 11.2f); lineTo(11.4f, 12.6f)
            moveTo(10.6f, 12.2f)
            curveTo(8.5f, 11.8f, 6.4f, 13.1f, 6.1f, 15.2f)
            curveTo(5.9f, 16.7f, 4.8f, 18.1f, 3.6f, 18.6f)
            curveTo(5.4f, 19.8f, 8.2f, 20.2f, 10.2f, 18.5f)
            curveTo(11.9f, 17.1f, 12.2f, 14.5f, 10.6f, 12.2f)
            close()
        }
    }

    private fun buildMusicNote() = icon("music.note") {
        path(stroke = strokeBrush, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(10f, 18f); lineTo(10f, 6.5f); lineTo(19f, 4.5f); lineTo(19f, 15.5f)
            circlePath(8.2f, 18f, 2.2f)
            circlePath(17.2f, 16f, 2.2f)
        }
    }

    private fun buildMusicNoteList() = icon("music.note.list") {
        path(stroke = strokeBrush, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(3.5f, 6.5f); lineTo(11.5f, 6.5f)
            moveTo(3.5f, 11.5f); lineTo(11.5f, 11.5f)
            moveTo(3.5f, 16.5f); lineTo(8.5f, 16.5f)
            moveTo(15f, 17.5f); lineTo(15f, 6.5f); lineTo(20.5f, 5.2f); lineTo(20.5f, 15.5f)
            circlePath(13.5f, 17.5f, 1.8f)
            circlePath(19f, 15.5f, 1.8f)
        }
    }

    private fun buildMusicNoteSquareStackFill() = icon("music.note.square.stack.fill") {
        path(stroke = strokeBrush, strokeLineWidth = 1.6f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(6.5f, 3.8f); lineTo(17.5f, 3.8f)
            moveTo(5f, 6.8f); lineTo(19f, 6.8f)
        }
        path(fill = strokeBrush, pathFillType = PathFillType.EvenOdd) {
            roundedRectPath(3.8f, 9.2f, 20.2f, 20.6f, 2.6f)
            moveTo(10.6f, 17.4f); lineTo(10.6f, 12.2f); lineTo(15.6f, 11.2f); lineTo(15.6f, 16.2f)
            lineTo(14.3f, 16.2f); lineTo(14.3f, 12.6f); lineTo(11.9f, 13.1f); lineTo(11.9f, 17.4f); close()
            circlePath(9.8f, 17.4f, 1.25f)
            circlePath(14.8f, 16.4f, 1.25f)
        }
    }

    private fun buildHeart() = icon("heart") {
        path(stroke = strokeBrush, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(12f, 19.6f)
            curveTo(12f, 19.6f, 4f, 14.5f, 4f, 9.1f)
            curveTo(4f, 6.4f, 6.1f, 4.5f, 8.6f, 4.5f)
            curveTo(10.2f, 4.5f, 11.4f, 5.4f, 12f, 6.6f)
            curveTo(12.6f, 5.4f, 13.8f, 4.5f, 15.4f, 4.5f)
            curveTo(17.9f, 4.5f, 20f, 6.4f, 20f, 9.1f)
            curveTo(20f, 14.5f, 12f, 19.6f, 12f, 19.6f)
            close()
        }
    }

    private fun buildHeartFill() = icon("heart.fill") {
        path(fill = strokeBrush) {
            moveTo(12f, 20f)
            curveTo(12f, 20f, 3.6f, 14.7f, 3.6f, 9.1f)
            curveTo(3.6f, 6.2f, 5.9f, 4.1f, 8.6f, 4.1f)
            curveTo(10.3f, 4.1f, 11.4f, 5.1f, 12f, 6.3f)
            curveTo(12.6f, 5.1f, 13.7f, 4.1f, 15.4f, 4.1f)
            curveTo(18.1f, 4.1f, 20.4f, 6.2f, 20.4f, 9.1f)
            curveTo(20.4f, 14.7f, 12f, 20f, 12f, 20f)
            close()
        }
    }

    private fun buildStar() = icon("star") {
        path(stroke = strokeBrush, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(12f, 3.5f)
            lineTo(14.6f, 8.8f); lineTo(20.5f, 9.6f); lineTo(16.2f, 13.8f)
            lineTo(17.2f, 19.7f); lineTo(12f, 16.9f); lineTo(6.8f, 19.7f)
            lineTo(7.8f, 13.8f); lineTo(3.5f, 9.6f); lineTo(9.4f, 8.8f); close()
        }
    }

    private fun buildStarFill() = icon("star.fill") {
        path(fill = strokeBrush) {
            moveTo(12f, 3.2f)
            lineTo(14.7f, 8.7f); lineTo(20.8f, 9.6f); lineTo(16.4f, 13.9f)
            lineTo(17.4f, 20f); lineTo(12f, 17.1f); lineTo(6.6f, 20f)
            lineTo(7.6f, 13.9f); lineTo(3.2f, 9.6f); lineTo(9.3f, 8.7f); close()
        }
    }

    private fun buildClock() = icon("clock") {
        path(stroke = strokeBrush, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            circlePath(12f, 12f, 8.8f)
            moveTo(12f, 7.2f); lineTo(12f, 12f); lineTo(15.6f, 14f)
        }
    }

    private fun buildQuoteBubble() = icon("quote.bubble") {
        path(stroke = strokeBrush, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(5.5f, 4.5f); lineTo(18.5f, 4.5f)
            curveTo(19.9f, 4.5f, 21f, 5.6f, 21f, 7f)
            lineTo(21f, 14.5f)
            curveTo(21f, 15.9f, 19.9f, 17f, 18.5f, 17f)
            lineTo(11f, 17f); lineTo(7f, 20.4f); lineTo(7f, 17f); lineTo(5.5f, 17f)
            curveTo(4.1f, 17f, 3f, 15.9f, 3f, 14.5f)
            lineTo(3f, 7f)
            curveTo(3f, 5.6f, 4.1f, 4.5f, 5.5f, 4.5f)
            close()
            moveTo(7.8f, 9.4f); lineTo(16.2f, 9.4f)
            moveTo(7.8f, 12.6f); lineTo(13.6f, 12.6f)
        }
    }

    private fun buildQuoteBubbleFill() = icon("quote.bubble.fill") {
        path(fill = strokeBrush, pathFillType = PathFillType.EvenOdd) {
            moveTo(5.5f, 4.2f); lineTo(18.5f, 4.2f)
            curveTo(20f, 4.2f, 21.2f, 5.4f, 21.2f, 6.9f)
            lineTo(21.2f, 14.6f)
            curveTo(21.2f, 16.1f, 20f, 17.3f, 18.5f, 17.3f)
            lineTo(11f, 17.3f); lineTo(6.8f, 20.8f); lineTo(6.8f, 17.3f); lineTo(5.5f, 17.3f)
            curveTo(4f, 17.3f, 2.8f, 16.1f, 2.8f, 14.6f)
            lineTo(2.8f, 6.9f)
            curveTo(2.8f, 5.4f, 4f, 4.2f, 5.5f, 4.2f)
            close()
            roundedRectPath(7.6f, 8.6f, 16.4f, 10.1f, 0.7f)
            roundedRectPath(7.6f, 11.9f, 13.8f, 13.4f, 0.7f)
        }
    }

    private fun buildListBullet() = icon("list.bullet") {
        path(fill = strokeBrush) {
            circlePath(4.8f, 7f, 1.3f)
            circlePath(4.8f, 12f, 1.3f)
            circlePath(4.8f, 17f, 1.3f)
        }
        path(stroke = strokeBrush, strokeLineWidth = 1.9f, strokeLineCap = StrokeCap.Round) {
            moveTo(8.8f, 7f); lineTo(20f, 7f)
            moveTo(8.8f, 12f); lineTo(20f, 12f)
            moveTo(8.8f, 17f); lineTo(20f, 17f)
        }
    }

    private fun buildSpeakerFill() = icon("speaker.fill") {
        path(fill = strokeBrush) {
            moveTo(4.5f, 9.2f); lineTo(8.8f, 9.2f); lineTo(14f, 4.8f); lineTo(14f, 19.2f)
            lineTo(8.8f, 14.8f); lineTo(4.5f, 14.8f)
            curveTo(3.9f, 14.8f, 3.5f, 14.4f, 3.5f, 13.8f)
            lineTo(3.5f, 10.2f)
            curveTo(3.5f, 9.6f, 3.9f, 9.2f, 4.5f, 9.2f); close()
        }
    }

    private fun buildSpeakerWave2Fill() = icon("speaker.wave.2.fill") {
        path(fill = strokeBrush) {
            moveTo(3.8f, 9.2f); lineTo(7.8f, 9.2f); lineTo(12.6f, 5f); lineTo(12.6f, 19f)
            lineTo(7.8f, 14.8f); lineTo(3.8f, 14.8f)
            curveTo(3.2f, 14.8f, 2.8f, 14.4f, 2.8f, 13.8f)
            lineTo(2.8f, 10.2f)
            curveTo(2.8f, 9.6f, 3.2f, 9.2f, 3.8f, 9.2f); close()
        }
        path(stroke = strokeBrush, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round) {
            moveTo(15.6f, 9.2f); curveTo(17.1f, 10.6f, 17.1f, 13.4f, 15.6f, 14.8f)
            moveTo(18.2f, 6.8f); curveTo(20.9f, 9.6f, 20.9f, 14.4f, 18.2f, 17.2f)
        }
    }

    private fun buildSpeakerWave3Fill() = icon("speaker.wave.3.fill") {
        path(fill = strokeBrush) {
            moveTo(3.2f, 9.2f); lineTo(6.8f, 9.2f); lineTo(11.2f, 5.2f); lineTo(11.2f, 18.8f)
            lineTo(6.8f, 14.8f); lineTo(3.2f, 14.8f)
            curveTo(2.6f, 14.8f, 2.2f, 14.4f, 2.2f, 13.8f)
            lineTo(2.2f, 10.2f)
            curveTo(2.2f, 9.6f, 2.6f, 9.2f, 3.2f, 9.2f); close()
        }
        path(stroke = strokeBrush, strokeLineWidth = 1.7f, strokeLineCap = StrokeCap.Round) {
            moveTo(14f, 9.6f); curveTo(15.2f, 10.9f, 15.2f, 13.1f, 14f, 14.4f)
            moveTo(16.5f, 7.4f); curveTo(18.9f, 9.9f, 18.9f, 14.1f, 16.5f, 16.6f)
            moveTo(19f, 5.2f); curveTo(22.4f, 8.9f, 22.4f, 15.1f, 19f, 18.8f)
        }
    }

    private fun buildSpeakerSlashFill() = icon("speaker.slash.fill") {
        path(fill = strokeBrush) {
            moveTo(4f, 9.2f); lineTo(8f, 9.2f); lineTo(13f, 5f); lineTo(13f, 19f)
            lineTo(8f, 14.8f); lineTo(4f, 14.8f)
            curveTo(3.4f, 14.8f, 3f, 14.4f, 3f, 13.8f)
            lineTo(3f, 10.2f)
            curveTo(3f, 9.6f, 3.4f, 9.2f, 4f, 9.2f); close()
        }
        path(stroke = strokeBrush, strokeLineWidth = 1.9f, strokeLineCap = StrokeCap.Round) {
            moveTo(16.2f, 9.2f); lineTo(20.6f, 14.8f)
            moveTo(20.6f, 9.2f); lineTo(16.2f, 14.8f)
        }
    }

    private fun buildChevronLeft(name: String) = icon(name) {
        path(stroke = strokeBrush, strokeLineWidth = 2.0f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(15f, 6f); lineTo(9f, 12f); lineTo(15f, 18f)
        }
    }

    private fun buildChevronRight(name: String) = icon(name) {
        path(stroke = strokeBrush, strokeLineWidth = 2.0f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(9f, 6f); lineTo(15f, 12f); lineTo(9f, 18f)
        }
    }

    private fun buildChevronUp() = icon("chevron.up") {
        path(stroke = strokeBrush, strokeLineWidth = 2.0f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(6f, 14.5f); lineTo(12f, 8.5f); lineTo(18f, 14.5f)
        }
    }

    private fun buildChevronDown() = icon("chevron.down") {
        path(stroke = strokeBrush, strokeLineWidth = 2.0f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(6f, 9.5f); lineTo(12f, 15.5f); lineTo(18f, 9.5f)
        }
    }

    private fun buildMagnifyingGlass() = icon("magnifyingglass") {
        path(stroke = strokeBrush, strokeLineWidth = 1.9f, strokeLineCap = StrokeCap.Round) {
            circlePath(10.6f, 10.6f, 6.4f)
            moveTo(15.4f, 15.4f); lineTo(20.2f, 20.2f)
        }
    }

    private fun buildClose() = icon("xmark") {
        path(stroke = strokeBrush, strokeLineWidth = 2.0f, strokeLineCap = StrokeCap.Round) {
            moveTo(6f, 6f); lineTo(18f, 18f)
            moveTo(18f, 6f); lineTo(6f, 18f)
        }
    }

    private fun buildXmarkCircleFill() = icon("xmark.circle.fill") {
        path(fill = strokeBrush, pathFillType = PathFillType.EvenOdd) {
            circlePath(12f, 12f, 9.2f)
            moveTo(9.1f, 8.1f); lineTo(12f, 11f); lineTo(14.9f, 8.1f); lineTo(15.9f, 9.1f)
            lineTo(13f, 12f); lineTo(15.9f, 14.9f); lineTo(14.9f, 15.9f); lineTo(12f, 13f)
            lineTo(9.1f, 15.9f); lineTo(8.1f, 14.9f); lineTo(11f, 12f); lineTo(8.1f, 9.1f); close()
        }
    }

    private fun buildEllipsis() = icon("ellipsis") {
        path(fill = strokeBrush) {
            circlePath(5.5f, 12f, 1.6f)
            circlePath(12f, 12f, 1.6f)
            circlePath(18.5f, 12f, 1.6f)
        }
    }

    private fun buildEllipsisCircle() = icon("ellipsis.circle") {
        path(stroke = strokeBrush, strokeLineWidth = 1.8f) {
            circlePath(12f, 12f, 9f)
        }
        path(fill = strokeBrush) {
            circlePath(8.4f, 12f, 1.15f)
            circlePath(12f, 12f, 1.15f)
            circlePath(15.6f, 12f, 1.15f)
        }
    }

    private fun buildLine3Horizontal() = icon("line.3.horizontal") {
        path(stroke = strokeBrush, strokeLineWidth = 1.9f, strokeLineCap = StrokeCap.Round) {
            moveTo(4f, 6.8f); lineTo(20f, 6.8f)
            moveTo(4f, 12f); lineTo(20f, 12f)
            moveTo(4f, 17.2f); lineTo(20f, 17.2f)
        }
    }

    private fun buildLine3HorizontalDecrease() = icon("line.3.horizontal.decrease") {
        path(stroke = strokeBrush, strokeLineWidth = 1.9f, strokeLineCap = StrokeCap.Round) {
            moveTo(3.5f, 6.8f); lineTo(20.5f, 6.8f)
            moveTo(6.5f, 12f); lineTo(17.5f, 12f)
            moveTo(9.5f, 17.2f); lineTo(14.5f, 17.2f)
        }
    }

    private fun buildSquareAndArrowDown() = icon("square.and.arrow.down") {
        path(stroke = strokeBrush, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(12f, 3.8f); lineTo(12f, 14.2f)
            moveTo(8.5f, 10.8f); lineTo(12f, 14.3f); lineTo(15.5f, 10.8f)
            moveTo(8f, 8.8f); lineTo(6f, 8.8f)
            curveTo(4.9f, 8.8f, 4f, 9.7f, 4f, 10.8f)
            lineTo(4f, 18.2f)
            curveTo(4f, 19.3f, 4.9f, 20.2f, 6f, 20.2f)
            lineTo(18f, 20.2f)
            curveTo(19.1f, 20.2f, 20f, 19.3f, 20f, 18.2f)
            lineTo(20f, 10.8f)
            curveTo(20f, 9.7f, 19.1f, 8.8f, 18f, 8.8f); lineTo(16f, 8.8f)
        }
    }

    private fun buildPersonCropCircle() = icon("person.crop.circle") {
        path(stroke = strokeBrush, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            circlePath(12f, 12f, 9f)
            circlePath(12f, 9.4f, 2.7f)
            moveTo(6.6f, 18.2f)
            curveTo(7.8f, 15.6f, 9.7f, 14.4f, 12f, 14.4f)
            curveTo(14.3f, 14.4f, 16.2f, 15.6f, 17.4f, 18.2f)
        }
    }

    private fun buildHeadphones() = icon("headphones") {
        path(stroke = strokeBrush, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(4f, 13.5f); lineTo(4f, 12f)
            curveTo(4f, 7.6f, 7.6f, 4f, 12f, 4f)
            curveTo(16.4f, 4f, 20f, 7.6f, 20f, 12f); lineTo(20f, 13.5f)
            roundedRectPath(3.2f, 13.2f, 7.2f, 19.2f, 1.6f)
            roundedRectPath(16.8f, 13.2f, 20.8f, 19.2f, 1.6f)
        }
    }

    private fun buildCircleBadge2() = icon("circlebadge.2") {
        path(stroke = strokeBrush, strokeLineWidth = 1.8f) {
            circlePath(9.2f, 12f, 5.2f)
            circlePath(15.2f, 12f, 5.2f)
        }
    }

    private fun buildScope() = icon("scope") {
        path(stroke = strokeBrush, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round) {
            circlePath(12f, 12f, 7f)
            moveTo(12f, 2.8f); lineTo(12f, 7f)
            moveTo(12f, 17f); lineTo(12f, 21.2f)
            moveTo(2.8f, 12f); lineTo(7f, 12f)
            moveTo(17f, 12f); lineTo(21.2f, 12f)
        }
    }

    private fun buildPlus() = icon("plus") {
        path(stroke = strokeBrush, strokeLineWidth = 2.0f, strokeLineCap = StrokeCap.Round) {
            moveTo(12f, 5f); lineTo(12f, 19f)
            moveTo(5f, 12f); lineTo(19f, 12f)
        }
    }

    private fun buildTrash() = icon("trash") {
        path(stroke = strokeBrush, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(4.2f, 6.5f); lineTo(19.8f, 6.5f)
            moveTo(9f, 6.5f); lineTo(9.6f, 4.2f); lineTo(14.4f, 4.2f); lineTo(15f, 6.5f)
            moveTo(6.2f, 6.5f); lineTo(7.2f, 19.2f)
            curveTo(7.3f, 19.9f, 7.9f, 20.4f, 8.6f, 20.4f)
            lineTo(15.4f, 20.4f)
            curveTo(16.1f, 20.4f, 16.7f, 19.9f, 16.8f, 19.2f)
            lineTo(17.8f, 6.5f)
            moveTo(10f, 10.2f); lineTo(10.3f, 16.8f)
            moveTo(14f, 10.2f); lineTo(13.7f, 16.8f)
        }
    }

    private fun buildArrowClockwise() = icon("arrow.clockwise") {
        path(stroke = strokeBrush, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(18.6f, 8.2f)
            curveTo(17.2f, 5.7f, 14.5f, 4.2f, 11.5f, 4.4f)
            curveTo(7.3f, 4.6f, 4.1f, 8.2f, 4.4f, 12.5f)
            curveTo(4.6f, 16.7f, 8.2f, 19.9f, 12.5f, 19.6f)
            curveTo(15.8f, 19.4f, 18.5f, 17.2f, 19.3f, 14.2f)
            moveTo(19.2f, 4.6f); lineTo(19.2f, 8.6f); lineTo(15.2f, 8.6f)
        }
    }

    private fun buildInfoCircle() = icon("info.circle") {
        path(stroke = strokeBrush, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round) {
            circlePath(12f, 12f, 9f)
            moveTo(12f, 11f); lineTo(12f, 16.4f)
        }
        path(fill = strokeBrush) {
            circlePath(12f, 8f, 1.1f)
        }
    }

    private fun buildCheckmark() = icon("checkmark") {
        path(stroke = strokeBrush, strokeLineWidth = 2.1f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
            moveTo(5f, 12.5f); lineTo(9.8f, 17.2f); lineTo(19f, 7.5f)
        }
    }

    private fun buildCheckmarkCircleFill() = icon("checkmark.circle.fill") {
        path(fill = strokeBrush, pathFillType = PathFillType.EvenOdd) {
            circlePath(12f, 12f, 9.2f)
            moveTo(16.6f, 8.8f); lineTo(17.7f, 9.9f); lineTo(10.8f, 16.8f)
            lineTo(6.6f, 12.6f); lineTo(7.7f, 11.5f); lineTo(10.8f, 14.6f); close()
        }
    }

    private fun buildCircle() = icon("circle") {
        path(stroke = strokeBrush, strokeLineWidth = 1.8f) {
            circlePath(12f, 12f, 8.8f)
        }
    }

    private fun buildSquareGrid2x2() = icon("square.grid.2x2") {
        path(stroke = strokeBrush, strokeLineWidth = 1.8f, strokeLineJoin = StrokeJoin.Round) {
            roundedRectPath(4f, 4f, 10.4f, 10.4f, 1.8f)
            roundedRectPath(13.6f, 4f, 20f, 10.4f, 1.8f)
            roundedRectPath(4f, 13.6f, 10.4f, 20f, 1.8f)
            roundedRectPath(13.6f, 13.6f, 20f, 20f, 1.8f)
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
            circlePath(12f, 12f, 4.5f)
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

private val GlasmioSidebarToggleVector: ImageVector by lazy {
    val brush = SolidColor(Color.Black)
    ImageVector.Builder(
        name = "GlasmioSidebarToggle",
        defaultWidth = 25.26.dp,
        defaultHeight = 19.78.dp,
        viewportWidth = 25.257f,
        viewportHeight = 19.782f,
    ).apply {
        // Outer rounded frame (25.257 x 19.782 pt) with hollow interior cavity
        path(fill = brush, pathFillType = PathFillType.EvenOdd) {
            // Outer contour: (0,0)-(25.257,19.782), r=4.1
            val ow = 25.257f
            val oh = 19.782f
            val or = 4.1f
            moveTo(or, 0f)
            lineTo(ow - or, 0f)
            curveTo(ow - or * 0.45f, 0f, ow, or * 0.45f, ow, or)
            lineTo(ow, oh - or)
            curveTo(ow, oh - or * 0.45f, ow - or * 0.45f, oh, ow - or, oh)
            lineTo(or, oh)
            curveTo(or * 0.45f, oh, 0f, oh - or * 0.45f, 0f, oh - or)
            lineTo(0f, or)
            curveTo(0f, or * 0.45f, or * 0.45f, 0f, or, 0f)
            close()

            // Inner hollow cavity inset by 1.55pt, r=2.65
            val inset = 1.55f
            val ir = 2.65f
            val il = inset
            val it = inset
            val irx = ow - inset
            val ib = oh - inset
            moveTo(il + ir, it)
            lineTo(irx - ir, it)
            curveTo(irx - ir * 0.45f, it, irx, it + ir * 0.45f, irx, it + ir)
            lineTo(irx, ib - ir)
            curveTo(irx, ib - ir * 0.45f, irx - ir * 0.45f, ib, irx - ir, ib)
            lineTo(il + ir, ib)
            curveTo(il + ir * 0.45f, ib, il, ib - ir * 0.45f, il, ib - ir)
            lineTo(il, it + ir)
            curveTo(il, it + ir * 0.45f, il + ir * 0.45f, it, il + ir, it)
            close()
        }
        // Top centered capsule bar: x=7.28..17.98, y=3.49..4.83
        path(fill = brush) {
            val l = 7.28f
            val r = 17.98f
            val t = 3.49f
            val b = 4.83f
            val rad = (b - t) * 0.5f
            moveTo(l + rad, t)
            lineTo(r - rad, t)
            curveTo(r - rad * 0.45f, t, r, t + rad * 0.45f, r, t + rad)
            curveTo(r, b - rad * 0.45f, r - rad * 0.45f, b, r - rad, b)
            lineTo(l + rad, b)
            curveTo(l + rad * 0.45f, b, l, b - rad * 0.45f, l, b - rad)
            curveTo(l, t + rad * 0.45f, l + rad * 0.45f, t, l + rad, t)
            close()
        }
    }.build()
}

/**
 * Exact iOS 27 sidebar-toggle glyph (25.257 x 19.782 pt outer hollow frame + top centered capsule bar).
 */
@Composable
fun GlasmioSidebarToggleIcon(
    modifier: Modifier = Modifier,
    tint: Color = GlasmioTheme.colors.content,
) {
    Icon(
        imageVector = GlasmioSidebarToggleVector,
        contentDescription = null,
        tint = tint,
        modifier = modifier,
    )
}
