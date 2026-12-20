package io.github.lumine.melux.windows.ui.player

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Vector icons for player controls matching the 24dp / 1.8 stroke style of WindowsIcons.
 */
internal object PlayerIcons {
    private val brush = SolidColor(Color.Black)

    val skipPrevious: ImageVector by lazy {
        icon("skip_previous") {
            fillPath {
                moveTo(6f, 6f); lineTo(8.2f, 6f); lineTo(8.2f, 18f); lineTo(6f, 18f); close()
                moveTo(18f, 6.4f); lineTo(9.4f, 12f); lineTo(18f, 17.6f); close()
            }
        }
    }

    val skipNext: ImageVector by lazy {
        icon("skip_next") {
            fillPath {
                moveTo(15.8f, 6f); lineTo(18f, 6f); lineTo(18f, 18f); lineTo(15.8f, 18f); close()
                moveTo(6f, 6.4f); lineTo(14.6f, 12f); lineTo(6f, 17.6f); close()
            }
        }
    }

    val order: ImageVector by lazy {
        icon("play_order") {
            strokePath {
                moveTo(4f, 8f); lineTo(19f, 8f)
                moveTo(16f, 5f); lineTo(19f, 8f); lineTo(16f, 11f)
                moveTo(4f, 16f); lineTo(19f, 16f)
                moveTo(16f, 13f); lineTo(19f, 16f); lineTo(16f, 19f)
            }
        }
    }

    val repeat: ImageVector by lazy {
        icon("repeat") {
            strokePath {
                moveTo(17f, 4.5f); lineTo(20f, 7.5f); lineTo(17f, 10.5f)
                moveTo(4f, 11.5f); lineTo(4f, 10f); curveTo(4f, 8.6f, 5.1f, 7.5f, 6.5f, 7.5f); lineTo(20f, 7.5f)
                moveTo(7f, 19.5f); lineTo(4f, 16.5f); lineTo(7f, 13.5f)
                moveTo(20f, 12.5f); lineTo(20f, 14f); curveTo(20f, 15.4f, 18.9f, 16.5f, 17.5f, 16.5f); lineTo(4f, 16.5f)
            }
        }
    }

    val repeatOne: ImageVector by lazy {
        icon("repeat_one") {
            strokePath {
                moveTo(17f, 4.5f); lineTo(20f, 7.5f); lineTo(17f, 10.5f)
                moveTo(4f, 11.5f); lineTo(4f, 10f); curveTo(4f, 8.6f, 5.1f, 7.5f, 6.5f, 7.5f); lineTo(20f, 7.5f)
                moveTo(7f, 19.5f); lineTo(4f, 16.5f); lineTo(7f, 13.5f)
                moveTo(20f, 12.5f); lineTo(20f, 14f); curveTo(20f, 15.4f, 18.9f, 16.5f, 17.5f, 16.5f); lineTo(4f, 16.5f)
                moveTo(12f, 9.8f); lineTo(12f, 14.2f)
                moveTo(10.8f, 10.8f); lineTo(12f, 9.8f)
            }
        }
    }

    val shuffle: ImageVector by lazy {
        icon("shuffle") {
            strokePath {
                moveTo(16.5f, 5f); lineTo(20f, 8f); lineTo(16.5f, 11f)
                moveTo(16.5f, 13f); lineTo(20f, 16f); lineTo(16.5f, 19f)
                moveTo(4f, 8f); lineTo(8.5f, 8f); lineTo(14.5f, 16f); lineTo(20f, 16f)
                moveTo(4f, 16f); lineTo(8.5f, 16f); lineTo(10.6f, 13.2f)
                moveTo(13.4f, 10.8f); lineTo(14.5f, 8f); lineTo(20f, 8f)
            }
        }
    }

    val volumeHigh: ImageVector by lazy {
        icon("volume_high") {
            strokePath {
                moveTo(4.5f, 9.5f); lineTo(8.5f, 9.5f); lineTo(13f, 5.5f); lineTo(13f, 18.5f); lineTo(8.5f, 14.5f); lineTo(4.5f, 14.5f); close()
                moveTo(16f, 9f); curveTo(17.4f, 10.5f, 17.4f, 13.5f, 16f, 15f)
                moveTo(18.5f, 6.5f); curveTo(21.2f, 9.5f, 21.2f, 14.5f, 18.5f, 17.5f)
            }
        }
    }

    val volumeLow: ImageVector by lazy {
        icon("volume_low") {
            strokePath {
                moveTo(4.5f, 9.5f); lineTo(8.5f, 9.5f); lineTo(13f, 5.5f); lineTo(13f, 18.5f); lineTo(8.5f, 14.5f); lineTo(4.5f, 14.5f); close()
                moveTo(16f, 9.2f); curveTo(17.4f, 10.6f, 17.4f, 13.4f, 16f, 14.8f)
            }
        }
    }

    val volumeMute: ImageVector by lazy {
        icon("volume_mute") {
            strokePath {
                moveTo(4.5f, 9.5f); lineTo(8.5f, 9.5f); lineTo(13f, 5.5f); lineTo(13f, 18.5f); lineTo(8.5f, 14.5f); lineTo(4.5f, 14.5f); close()
                moveTo(16.2f, 9.2f); lineTo(20.8f, 14.8f)
                moveTo(20.8f, 9.2f); lineTo(16.2f, 14.8f)
            }
        }
    }

    val queue: ImageVector by lazy {
        icon("queue") {
            strokePath {
                moveTo(4.5f, 7f); lineTo(19.5f, 7f)
                moveTo(4.5f, 12f); lineTo(19.5f, 12f)
                moveTo(4.5f, 17f); lineTo(13.5f, 17f)
                moveTo(16.5f, 15.2f); lineTo(19.8f, 17f); lineTo(16.5f, 18.8f); close()
            }
        }
    }

    val lyrics: ImageVector by lazy {
        icon("lyrics") {
            strokePath {
                moveTo(5f, 6.5f); lineTo(19f, 6.5f)
                moveTo(5f, 11.5f); lineTo(15f, 11.5f)
                moveTo(5f, 16.5f); lineTo(12f, 16.5f)
                moveTo(17.5f, 18.5f); lineTo(17.5f, 12.5f); lineTo(20.5f, 11.5f)
                moveTo(15.3f, 18.5f); curveTo(15.3f, 19.6f, 16.3f, 20.2f, 17.3f, 19.7f)
            }
        }
    }

    val autoMix: ImageVector by lazy {
        icon("auto_mix") {
            strokePath {
                moveTo(3.5f, 15.5f); curveTo(7.5f, 15.5f, 9.5f, 8.5f, 13.5f, 8.5f); lineTo(20.5f, 8.5f)
                moveTo(3.5f, 8.5f); curveTo(7.5f, 8.5f, 9.5f, 15.5f, 13.5f, 15.5f); lineTo(20.5f, 15.5f)
            }
        }
    }

    val chevronUp: ImageVector by lazy {
        icon("chevron_up") {
            strokePath { moveTo(6f, 14.5f); lineTo(12f, 8.5f); lineTo(18f, 14.5f) }
        }
    }

    val translate: ImageVector by lazy {
        icon("translate") {
            strokePath {
                moveTo(4.5f, 6.5f); lineTo(13.5f, 6.5f)
                moveTo(9f, 4.5f); lineTo(9f, 6.5f)
                moveTo(11.5f, 6.5f); curveTo(10.8f, 10.5f, 8.5f, 13.8f, 5f, 16f)
                moveTo(6.8f, 10f); curveTo(8.2f, 12f, 10.2f, 13.8f, 12.5f, 15f)
                moveTo(13.5f, 19.5f); lineTo(16.5f, 11.5f); lineTo(19.5f, 19.5f)
                moveTo(14.5f, 17f); lineTo(18.5f, 17f)
            }
        }
    }

    val locate: ImageVector by lazy {
        icon("locate") {
            strokePath {
                moveTo(12f, 5f); lineTo(12f, 19f)
                moveTo(5f, 12f); lineTo(19f, 12f)
                moveTo(15.5f, 12f)
                arcTo(3.5f, 3.5f, 0f, true, true, 8.5f, 12f)
                arcTo(3.5f, 3.5f, 0f, true, true, 15.5f, 12f)
                close()
            }
        }
    }

    val speaker: ImageVector by lazy {
        icon("speaker") {
            strokePath {
                moveTo(6.5f, 4f); lineTo(17.5f, 4f)
                curveTo(18.3f, 4f, 19f, 4.7f, 19f, 5.5f)
                lineTo(19f, 18.5f)
                curveTo(19f, 19.3f, 18.3f, 20f, 17.5f, 20f)
                lineTo(6.5f, 20f)
                curveTo(5.7f, 20f, 5f, 19.3f, 5f, 18.5f)
                lineTo(5f, 5.5f)
                curveTo(5f, 4.7f, 5.7f, 4f, 6.5f, 4f); close()
                moveTo(15f, 14f)
                arcTo(3f, 3f, 0f, true, true, 9f, 14f)
                arcTo(3f, 3f, 0f, true, true, 15f, 14f); close()
                moveTo(12.5f, 7.8f)
                arcTo(0.5f, 0.5f, 0f, true, true, 11.5f, 7.8f)
                arcTo(0.5f, 0.5f, 0f, true, true, 12.5f, 7.8f); close()
            }
        }
    }

    fun forPlayMode(mode: PlayModeUi): ImageVector = when (mode) {
        PlayModeUi.Order -> order
        PlayModeUi.RepeatAll -> repeat
        PlayModeUi.RepeatOne -> repeatOne
        PlayModeUi.Shuffle -> shuffle
    }

    fun forVolume(volume: Float, muted: Boolean): ImageVector = when {
        muted || volume <= 0.001f -> volumeMute
        volume < 0.5f -> volumeLow
        else -> volumeHigh
    }

    private fun icon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply(block).build()

    private fun ImageVector.Builder.strokePath(block: PathBuilder.() -> Unit) {
        path(
            stroke = brush,
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = block,
        )
    }

    private fun ImageVector.Builder.fillPath(block: PathBuilder.() -> Unit) {
        path(fill = brush, pathFillType = PathFillType.NonZero, pathBuilder = block)
    }
}
