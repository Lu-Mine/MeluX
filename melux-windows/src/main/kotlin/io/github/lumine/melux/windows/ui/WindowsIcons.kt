package io.github.lumine.melux.windows.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * The handful of vectors the shell needs beyond [io.github.lumine.melux.glasmio.core.MeluXIconResolver].
 * Same 24dp grid and 1.8 stroke weight so both sets sit together.
 */
object WindowsIcons {
    private val stroke = SolidColor(Color.Black)

    val home: ImageVector by lazy {
        icon("home") {
            strokePath {
                moveTo(4f, 11.5f); lineTo(12f, 4.5f); lineTo(20f, 11.5f); lineTo(20f, 19.5f)
                curveTo(20f, 20.3f, 19.3f, 21f, 18.5f, 21f)
                lineTo(5.5f, 21f)
                curveTo(4.7f, 21f, 4f, 20.3f, 4f, 19.5f)
                close()
                moveTo(10f, 21f); lineTo(10f, 14.5f); lineTo(14f, 14.5f); lineTo(14f, 21f)
            }
        }
    }

    val search: ImageVector by lazy {
        icon("search") {
            strokePath {
                moveTo(17.5f, 11f)
                arcTo(6.5f, 6.5f, 0f, true, true, 4.5f, 11f)
                arcTo(6.5f, 6.5f, 0f, true, true, 17.5f, 11f)
                close()
                moveTo(16.2f, 16.2f); lineTo(20.5f, 20.5f)
            }
        }
    }

    val person: ImageVector by lazy {
        icon("person") {
            strokePath {
                moveTo(15.5f, 8.5f)
                arcTo(3.5f, 3.5f, 0f, true, true, 8.5f, 8.5f)
                arcTo(3.5f, 3.5f, 0f, true, true, 15.5f, 8.5f)
                close()
                moveTo(5f, 20f)
                curveTo(5f, 16.5f, 8f, 14.5f, 12f, 14.5f)
                curveTo(16f, 14.5f, 19f, 16.5f, 19f, 20f)
            }
        }
    }

    val minimize: ImageVector by lazy {
        icon("minimize") { strokePath { moveTo(5f, 12f); lineTo(19f, 12f) } }
    }

    val maximize: ImageVector by lazy {
        icon("maximize") {
            strokePath {
                moveTo(5.5f, 5.5f); lineTo(18.5f, 5.5f); lineTo(18.5f, 18.5f); lineTo(5.5f, 18.5f); close()
            }
        }
    }

    val restore: ImageVector by lazy {
        icon("restore") {
            strokePath {
                moveTo(8f, 8f); lineTo(18.5f, 8f); lineTo(18.5f, 18.5f); lineTo(8f, 18.5f); close()
                moveTo(5.5f, 15.5f); lineTo(5.5f, 5.5f); lineTo(15.5f, 5.5f)
            }
        }
    }

    val plus: ImageVector by lazy {
        icon("plus") {
            strokePath {
                moveTo(12f, 5f); lineTo(12f, 19f)
                moveTo(5f, 12f); lineTo(19f, 12f)
            }
        }
    }

    val trash: ImageVector by lazy {
        icon("trash") {
            strokePath {
                moveTo(4.5f, 7f); lineTo(19.5f, 7f)
                moveTo(9f, 7f); lineTo(9f, 4.5f); lineTo(15f, 4.5f); lineTo(15f, 7f)
                moveTo(6.5f, 7f); lineTo(7.5f, 19.5f); lineTo(16.5f, 19.5f); lineTo(17.5f, 7f)
            }
        }
    }

    val retry: ImageVector by lazy {
        icon("retry") {
            strokePath {
                moveTo(19f, 12f)
                arcTo(7f, 7f, 0f, true, true, 16.9f, 7.1f)
                moveTo(19.5f, 4f); lineTo(19.5f, 8f); lineTo(15.5f, 8f)
            }
        }
    }

    val back: ImageVector by lazy {
        icon("back") { strokePath { moveTo(14.5f, 5.5f); lineTo(8f, 12f); lineTo(14.5f, 18.5f) } }
    }

    val import: ImageVector by lazy {
        icon("import") {
            strokePath {
                moveTo(12f, 4.5f); lineTo(12f, 14.5f)
                moveTo(8f, 11f); lineTo(12f, 14.5f); lineTo(16f, 11f)
                moveTo(5f, 16.5f); lineTo(5f, 19.5f); lineTo(19f, 19.5f); lineTo(19f, 16.5f)
            }
        }
    }

    private fun icon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply(block).build()

    private fun ImageVector.Builder.strokePath(block: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit) {
        path(
            stroke = stroke,
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = block,
        )
    }
}
