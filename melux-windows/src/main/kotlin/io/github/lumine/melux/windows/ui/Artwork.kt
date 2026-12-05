package io.github.lumine.melux.windows.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.glasmio.core.ContinuousRoundedRectangle
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.glasmio.core.MeluXIconResolver
import io.github.lumine.melux.source.script.ScriptMusicProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface

/**
 * Decodes source artwork at the size the UI asks for. Every byte comes from
 * [ScriptMusicProvider.artwork], so a URL outside the source's own network grants is never fetched.
 */
class ArtworkLoader(private val provider: () -> ScriptMusicProvider?) {
    private val lock = Any()
    private val cache = LinkedHashMap<String, ImageBitmap>(96, 0.75f, true)
    private val inFlight = HashMap<String, CompletableDeferred<ImageBitmap?>>()
    private var cachedBytes = 0L

    suspend fun load(url: String, sizePx: Int): ImageBitmap? {
        if (url.isBlank() || sizePx <= 0) return null
        val key = "$url@$sizePx"
        synchronized(lock) { cache[key] }?.let { return it }

        val pending = CompletableDeferred<ImageBitmap?>()
        val leader = synchronized(lock) { inFlight.putIfAbsent(key, pending) == null }
        if (!leader) return synchronized(lock) { inFlight[key] }?.await()

        var result: ImageBitmap? = null
        try {
            result = withContext(Dispatchers.IO) { decode(url, sizePx) }
            if (result != null) remember(key, result)
            return result
        } finally {
            synchronized(lock) { inFlight.remove(key) }
            pending.complete(result)
        }
    }

    private suspend fun decode(url: String, sizePx: Int): ImageBitmap? {
        val file = provider()?.artwork(url) ?: return null
        return runCatching { decodeScaled(file.readBytes(), sizePx) }.getOrNull()
    }

    private fun remember(key: String, image: ImageBitmap) {
        val bytes = image.width.toLong() * image.height * 4L
        synchronized(lock) {
            cache[key]?.let { cachedBytes -= it.width.toLong() * it.height * 4L }
            cache[key] = image
            cachedBytes += bytes
            val iterator = cache.entries.iterator()
            while (iterator.hasNext() && (cache.size > MAX_ENTRIES || cachedBytes > MAX_BYTES)) {
                val entry = iterator.next()
                cachedBytes -= entry.value.width.toLong() * entry.value.height * 4L
                iterator.remove()
            }
        }
    }

    private companion object {
        const val MAX_ENTRIES = 160
        const val MAX_BYTES = 64L * 1024 * 1024
    }
}

val LocalArtworkLoader = staticCompositionLocalOf<ArtworkLoader> {
    error("ArtworkLoader is not provided")
}

/**
 * Decodes through a halving chain so a large cover never lands in a small tile as one aliased pass.
 * Skia objects are released by their own cleaners; the loader only bounds how many stay reachable.
 */
private fun decodeScaled(bytes: ByteArray, sizePx: Int): ImageBitmap? {
    val source = Image.makeFromEncoded(bytes) ?: return null
    if (source.width <= 0 || source.height <= 0) return null
    var current = source
    while (maxOf(current.width, current.height) / 2 >= sizePx) {
        current = scaleTo(current, (current.width / 2).coerceAtLeast(1), (current.height / 2).coerceAtLeast(1))
    }
    val longest = maxOf(current.width, current.height)
    val factor = sizePx.toFloat() / longest.toFloat()
    val output = if (factor >= 1f) {
        current
    } else {
        scaleTo(
            current,
            (current.width * factor).toInt().coerceAtLeast(1),
            (current.height * factor).toInt().coerceAtLeast(1),
        )
    }
    return output.toComposeImageBitmap()
}

private fun scaleTo(image: Image, width: Int, height: Int): Image {
    val surface = Surface.makeRasterN32Premul(width, height)
    surface.canvas.drawImageRect(
        image,
        Rect(0f, 0f, image.width.toFloat(), image.height.toFloat()),
        Rect(0f, 0f, width.toFloat(), height.toFloat()),
        SamplingMode.LINEAR,
        null,
        true,
    )
    return surface.makeImageSnapshot()
}

@Composable
fun ArtworkImage(
    url: String,
    size: Dp,
    modifier: Modifier = Modifier,
    corner: Dp = 10.dp,
) {
    val loader = LocalArtworkLoader.current
    val revision = LocalBackdropRevision.current
    val sizePx = with(LocalDensity.current) { size.roundToPx() }
    val image by produceState<ImageBitmap?>(null, url, sizePx) {
        value = loader.load(url, sizePx)
        if (value != null) revision.bump()
    }
    val colors = GlasmioTheme.colors
    Box(
        modifier = modifier
            .size(size)
            .clip(ContinuousRoundedRectangle(corner))
            .background(colors.content.copy(alpha = if (colors.isDark) 0.08f else 0.06f)),
        contentAlignment = Alignment.Center,
    ) {
        val bitmap = image
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        } else if (url.isBlank()) {
            Icon(
                imageVector = MeluXIconResolver.resolve("music.note"),
                contentDescription = null,
                tint = colors.tertiaryContent,
                modifier = Modifier.size(size * 0.34f),
            )
        }
    }
}
