package io.github.lumine.melux.windows.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lumine.melux.glasmio.core.ContinuousRoundedRectangle
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.glasmio.core.MeluXIconResolver
import io.github.lumine.melux.glasmio.governance.LocalDesktopRenderGovernance
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val LYRICS_MANUAL_RESUME_DELAY_MS = 3000L
private const val LYRICS_FOCUSED_INTERVAL_NANOS = 1_000_000_000L / 60L
private const val LYRICS_UNFOCUSED_INTERVAL_NANOS = 1_000_000_000L / 15L

/**
 * Synced word-by-word & line-by-line karaoke lyrics view.
 *
 * - Container recomposes ONLY when `activeLineIndex` changes (every few seconds).
 * - Word-by-word sweep reads [positionMsProvider] inside a leaf [Canvas] at 60fps with zero
 *   container recomposition.
 * - Supports manual wheel/drag scrolling with 3s auto-resume, click-to-seek, translation sublines,
 *   and top/bottom alpha feathering.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun KaraokeLyricsView(
    state: LyricsUiState,
    positionMsProvider: () -> Long,
    isPlaying: Boolean,
    onSeekTo: (Long) -> Unit,
    onToggleTranslation: () -> Unit,
    modifier: Modifier = Modifier,
    textColor: Color = Color.White,
) {
    val governance = LocalDesktopRenderGovernance.current
    val latestPosition by rememberUpdatedState(positionMsProvider)
    val lines = state.lines

    val hasAnyTranslation = remember(lines) { lines.any { !it.translation.isNullOrBlank() } }
    val hasKaraokeWords = remember(lines) { lines.any { it.words.isNotEmpty() } }
    val activeIndexState = remember(lines) {
        mutableIntStateOf(findActiveLyricLineIndex(lines, positionMsProvider()))
    }
    val sweepTickState = remember { mutableLongStateOf(0L) }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var isManualBrowsing by remember { mutableStateOf(false) }
    var isProgrammaticScroll by remember { mutableStateOf(false) }
    var manualScrollEpoch by remember { mutableIntStateOf(0) }

    val isSleeping = governance.isSleeping
    val isThrottled = governance.isThrottled

    // Governance-aware clock: updates integer activeIndex only on line transitions,
    // and ticks sweepTickState solely for the active line's leaf Canvas draw.
    LaunchedEffect(lines, hasKaraokeWords, isPlaying, isSleeping, isThrottled) {
        if (lines.isEmpty() || isSleeping) return@LaunchedEffect
        val initialPos = latestPosition()
        activeIndexState.intValue = findActiveLyricLineIndex(lines, initialPos)
        sweepTickState.longValue++

        if (!isPlaying) return@LaunchedEffect
        if (!hasKaraokeWords) {
            // Line-by-line synced lyrics only need low-frequency line transition checks.
            while (isActive) {
                delay(if (isThrottled) 250L else 100L)
                val idx = findActiveLyricLineIndex(lines, latestPosition())
                if (activeIndexState.intValue != idx) {
                    activeIndexState.intValue = idx
                }
            }
            return@LaunchedEffect
        }

        val intervalNanos = if (isThrottled) LYRICS_UNFOCUSED_INTERVAL_NANOS else LYRICS_FOCUSED_INTERVAL_NANOS
        var lastNanos = 0L
        while (isActive) {
            val now = withFrameNanos { it }
            if (lastNanos != 0L && (now - lastNanos) < intervalNanos) continue
            lastNanos = now
            val pos = latestPosition()
            val idx = findActiveLyricLineIndex(lines, pos)
            if (activeIndexState.intValue != idx) {
                activeIndexState.intValue = idx
            }
            sweepTickState.longValue = now
        }
    }

    // Track user drag scroll interactions to take over scrolling immediately.
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            if (interaction is DragInteraction.Start) {
                isManualBrowsing = true
                manualScrollEpoch++
            }
        }
    }

    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { scrolling ->
                if (scrolling && !isProgrammaticScroll) {
                    isManualBrowsing = true
                    manualScrollEpoch++
                }
            }
    }

    // 3-second inactivity timer to automatically resume following the active line.
    LaunchedEffect(isManualBrowsing, manualScrollEpoch) {
        if (!isManualBrowsing) return@LaunchedEffect
        delay(LYRICS_MANUAL_RESUME_DELAY_MS)
        isManualBrowsing = false
    }

    val activeIndex = activeIndexState.intValue

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .onPointerEvent(PointerEventType.Scroll) {
                isManualBrowsing = true
                manualScrollEpoch++
            },
    ) {
        val viewportHeightPx = with(LocalDensity.current) { maxHeight.roundToPx() }
        val targetCenterOffsetPx = -(viewportHeightPx * 0.30f).toInt()

        LaunchedEffect(activeIndex, isManualBrowsing, lines) {
            if (isManualBrowsing || lines.isEmpty() || activeIndex !in lines.indices) return@LaunchedEffect
            isProgrammaticScroll = true
            try {
                listState.animateScrollToItem(
                    index = activeIndex,
                    scrollOffset = targetCenterOffsetPx,
                )
            } finally {
                isProgrammaticScroll = false
            }
        }

        when {
            state.isLoading -> LyricsCenterPlaceholder(
                title = "正在加载歌词",
                subtitle = null,
                textColor = textColor,
            )

            !state.errorMessage.isNullOrBlank() && lines.isEmpty() -> LyricsCenterPlaceholder(
                title = "歌词加载失败",
                subtitle = state.errorMessage,
                textColor = textColor,
            )

            state.isInstrumental && lines.isEmpty() -> LyricsCenterPlaceholder(
                title = "纯音乐，请欣赏",
                subtitle = null,
                textColor = textColor,
            )

            lines.isEmpty() -> LyricsCenterPlaceholder(
                title = "暂无歌词",
                subtitle = null,
                textColor = textColor,
            )

            else -> {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(top = 96.dp, bottom = 220.dp, start = 16.dp, end = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(22.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        .drawWithCache {
                            val topFadePx = 52.dp.toPx()
                            val bottomFadePx = 96.dp.toPx()
                            onDrawWithContent {
                                drawContent()
                                if (size.height > 1f) {
                                    val t = (topFadePx / size.height).coerceIn(0f, 0.35f)
                                    val b = (bottomFadePx / size.height).coerceIn(0f, 0.35f)
                                    drawRect(
                                        brush = Brush.verticalGradient(
                                            0f to Color.Transparent,
                                            t to Color.Black,
                                            (1f - b) to Color.Black,
                                            1f to Color.Transparent,
                                        ),
                                        blendMode = BlendMode.DstIn,
                                    )
                                }
                            }
                        },
                ) {
                    itemsIndexed(
                        items = lines,
                        key = { index, line -> "${line.id}#$index" },
                        contentType = { _, line -> if (line.words.isNotEmpty()) "karaoke" else "synced" },
                    ) { index, line ->
                        val isActive = index == activeIndex
                        val distance = abs(index - activeIndex)
                        LyricLineRow(
                            line = line,
                            isActive = isActive,
                            distanceFromActive = distance,
                            isManualBrowsing = isManualBrowsing,
                            showTranslation = state.showTranslation,
                            showRomanization = state.showRomanization,
                            positionMsProvider = positionMsProvider,
                            sweepTickProvider = { sweepTickState.longValue },
                            textColor = textColor,
                            onClick = {
                                isManualBrowsing = false
                                onSeekTo(line.startMs)
                            },
                        )
                    }
                }
            }
        }

        // Bottom-right quiet action strip: auto-follow resume (while manually browsing) & translation toggle.
        Row(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AnimatedVisibility(
                visible = isManualBrowsing && lines.isNotEmpty(),
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                LyricsActionChip(
                    icon = PlayerIcons.locate,
                    label = "回到当前",
                    active = false,
                    textColor = textColor,
                    onClick = {
                        isManualBrowsing = false
                        if (activeIndex in lines.indices) {
                            scope.launch {
                                isProgrammaticScroll = true
                                try {
                                    listState.animateScrollToItem(activeIndex, targetCenterOffsetPx)
                                } finally {
                                    isProgrammaticScroll = false
                                }
                            }
                        }
                    },
                )
            }
            if (hasAnyTranslation) {
                LyricsActionChip(
                    icon = PlayerIcons.translate,
                    label = "译文",
                    active = state.showTranslation,
                    textColor = textColor,
                    onClick = onToggleTranslation,
                )
            }
        }
    }
}

@Composable
private fun LyricLineRow(
    line: LyricLineUi,
    isActive: Boolean,
    distanceFromActive: Int,
    isManualBrowsing: Boolean,
    showTranslation: Boolean,
    showRomanization: Boolean,
    positionMsProvider: () -> Long,
    sweepTickProvider: () -> Long,
    textColor: Color,
    onClick: () -> Unit,
) {
    val scale by animateFloatAsState(
        targetValue = if (isActive) 1.03f else 1f,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow),
    )
    val targetAlpha = when {
        isActive -> 1f
        isManualBrowsing -> 0.68f
        distanceFromActive == 1 -> 0.48f
        distanceFromActive == 2 -> 0.34f
        else -> 0.24f
    }
    val rowAlpha by animateFloatAsState(
        targetValue = targetAlpha,
        animationSpec = spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow),
    )

    // Apple Music grades off-focus lines with a real gaussian blur; manual browsing clears it so the
    // reader can target any line.
    val targetBlur = when {
        isActive -> 0f
        isManualBrowsing -> 0f
        distanceFromActive == 1 -> 2.2f
        distanceFromActive == 2 -> 4.8f
        distanceFromActive == 3 -> 8f
        else -> 12f
    }
    val lyricBlur by animateFloatAsState(
        targetValue = targetBlur,
        animationSpec = spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessLow),
        label = "lyricBlur",
    )

    val mainFontSize = if (line.isAccompaniment) 19.sp else 28.sp
    val mainLineHeight = if (line.isAccompaniment) 27.sp else 38.sp
    val mainStyle = GlasmioTheme.typography.headlineMedium.copy(
        fontSize = mainFontSize,
        lineHeight = mainLineHeight,
        fontWeight = FontWeight.Bold,
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ContinuousRoundedRectangle(14.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .then(
                if (lyricBlur > 0.15f) {
                    Modifier.blur(lyricBlur.dp, androidx.compose.ui.draw.BlurredEdgeTreatment.Unbounded)
                } else {
                    Modifier
                },
            )
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(0f, 0.5f)
                alpha = if (line.words.isNotEmpty() && isActive) 1f else rowAlpha
            },
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (line.words.isNotEmpty() && isActive) {
            KaraokeWordSweepLeaf(
                line = line,
                style = mainStyle,
                textColor = textColor,
                positionMsProvider = positionMsProvider,
                sweepTickProvider = sweepTickProvider,
            )
        } else {
            Text(
                text = line.text,
                style = mainStyle,
                color = textColor,
            )
        }

        if (showRomanization && !line.romanization.isNullOrBlank()) {
            Text(
                text = line.romanization,
                style = GlasmioTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                color = textColor.copy(alpha = if (isActive) 0.72f else 0.54f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (showTranslation && !line.translation.isNullOrBlank()) {
            Text(
                text = line.translation,
                style = GlasmioTheme.typography.bodyLarge.copy(
                    fontSize = 16.sp,
                    lineHeight = 23.sp,
                    fontWeight = FontWeight.Medium,
                ),
                color = textColor.copy(alpha = if (isActive) 0.78f else 0.58f),
            )
        }
    }
}

/**
 * Leaf-drawn word-by-word karaoke sweep for the active line.
 * Evaluates exact character-level progress across wrapped visual lines inside `Canvas` draw phase.
 */
@Composable
private fun KaraokeWordSweepLeaf(
    line: LyricLineUi,
    style: TextStyle,
    textColor: Color,
    positionMsProvider: () -> Long,
    sweepTickProvider: () -> Long,
) {
    val textMeasurer = rememberTextMeasurer()
    val fullText = remember(line.id, line.words, line.text) {
        if (line.words.isNotEmpty()) line.words.joinToString("") { it.text } else line.text
    }
    val wordCharRanges = remember(line.id, line.words) {
        var cursor = 0
        line.words.map { w ->
            val start = cursor
            cursor += w.text.length
            start to cursor
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val maxWidthPx = with(density) { maxWidth.roundToPx().coerceAtLeast(1) }
        val layout = remember(fullText, style, maxWidthPx) {
            textMeasurer.measure(
                text = AnnotatedString(fullText),
                style = style,
                constraints = Constraints(maxWidth = maxWidthPx),
            )
        }
        val heightDp = with(density) { layout.size.height.toDp() }

        Canvas(modifier = Modifier.fillMaxWidth().height(heightDp)) {
            sweepTickProvider()
            val posMs = positionMsProvider()
            val (charProgress, heldWordFraction) = computeWordSweepProgress(line.words, wordCharRanges, posMs)

            // Base un-sung text pass
            drawText(layout, color = textColor.copy(alpha = 0.34f))

            if (charProgress <= 0f || fullText.isEmpty()) return@Canvas

            val totalChars = fullText.length
            val clampedChars = charProgress.coerceIn(0f, totalChars.toFloat())
            val floorIdx = clampedChars.toInt().coerceIn(0, (totalChars - 1).coerceAtLeast(0))
            val fracInChar = (clampedChars - floorIdx).coerceIn(0f, 1f)
            val activeVisualLine = if (clampedChars >= totalChars) {
                layout.lineCount - 1
            } else {
                layout.getLineForOffset(floorIdx)
            }

            // Completed visual lines above the active sweep line
            if (activeVisualLine > 0) {
                val topCompletedBottom = layout.getLineBottom(activeVisualLine - 1)
                clipRect(left = 0f, top = 0f, right = size.width, bottom = topCompletedBottom) {
                    drawText(layout, color = textColor)
                }
            }

            // Active visual line horizontal sweep
            val lineTop = layout.getLineTop(activeVisualLine)
            val lineBottom = layout.getLineBottom(activeVisualLine)
            val sweepX = if (clampedChars >= totalChars) {
                size.width
            } else {
                val box = layout.getBoundingBox(floorIdx)
                (box.left + (box.right - box.left) * fracInChar).coerceIn(0f, size.width)
            }

            clipRect(left = 0f, top = lineTop, right = sweepX, bottom = lineBottom) {
                drawText(layout, color = textColor)
            }

            // Subtle soft glow on held long syllables (> 600ms)
            if (heldWordFraction > 0f && sweepX > 2f) {
                val glowRadius = (16.dp.toPx() + 10.dp.toPx() * heldWordFraction)
                val centerY = (lineTop + lineBottom) * 0.5f
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(textColor.copy(alpha = 0.24f), Color.Transparent),
                        center = Offset(sweepX, centerY),
                        radius = glowRadius,
                    ),
                    radius = glowRadius,
                    center = Offset(sweepX, centerY),
                    blendMode = BlendMode.Plus,
                )
            }
        }
    }
}

private fun computeWordSweepProgress(
    words: List<LyricWordUi>,
    charRanges: List<Pair<Int, Int>>,
    positionMs: Long,
): Pair<Float, Float> {
    if (words.isEmpty()) return 0f to 0f
    var lastCompletedChar = 0f
    for (i in words.indices) {
        val word = words[i]
        val (startChar, endChar) = charRanges[i]
        val span = (endChar - startChar).coerceAtLeast(1)
        when {
            positionMs < word.startMs -> return lastCompletedChar to 0f
            positionMs >= word.endMs -> lastCompletedChar = endChar.toFloat()
            else -> {
                val duration = (word.endMs - word.startMs).coerceAtLeast(1L)
                val frac = ((positionMs - word.startMs).toFloat() / duration.toFloat()).coerceIn(0f, 1f)
                val heldGlow = if (duration >= 600L) frac else 0f
                return (startChar + span * frac) to heldGlow
            }
        }
    }
    return lastCompletedChar to 0f
}

private fun findActiveLyricLineIndex(lines: List<LyricLineUi>, positionMs: Long): Int {
    if (lines.isEmpty()) return -1
    var lo = 0
    var hi = lines.lastIndex
    var result = -1
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        if (lines[mid].startMs <= positionMs) {
            result = mid
            lo = mid + 1
        } else {
            hi = mid - 1
        }
    }
    return result
}

@Composable
private fun LyricsActionChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean,
    textColor: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .height(32.dp)
            .clip(ContinuousRoundedRectangle(10.dp))
            .background(textColor.copy(alpha = if (active) 0.22f else 0.10f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = textColor.copy(alpha = if (active) 1f else 0.76f),
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = label,
            style = GlasmioTheme.typography.labelMedium,
            color = textColor.copy(alpha = if (active) 1f else 0.78f),
            maxLines = 1,
        )
    }
}

@Composable
private fun LyricsCenterPlaceholder(
    title: String,
    subtitle: String?,
    textColor: Color,
) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = MeluXIconResolver.resolve("music.note"),
                contentDescription = null,
                tint = textColor.copy(alpha = 0.36f),
                modifier = Modifier.size(28.dp),
            )
            Text(
                text = title,
                style = GlasmioTheme.typography.titleMedium,
                color = textColor.copy(alpha = 0.72f),
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = GlasmioTheme.typography.bodySmall,
                    color = textColor.copy(alpha = 0.50f),
                )
            }
        }
    }
}
