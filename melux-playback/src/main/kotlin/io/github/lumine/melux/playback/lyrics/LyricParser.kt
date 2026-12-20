package io.github.lumine.melux.playback.lyrics

import io.github.lumine.melux.core.model.LyricFormat
import io.github.lumine.melux.core.model.SourceLyrics
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource
import kotlin.math.abs

/** One timed syllable/word inside a verbatim lyric line. */
data class ParsedLyricWord(
    val text: String,
    val startMs: Long,
    val endMs: Long,
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
}

/** One timed lyric line with optional verbatim words, translation, and romanization. */
data class ParsedLyricLine(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val words: List<ParsedLyricWord> = emptyList(),
    val translation: String? = null,
    val romanization: String? = null,
    val isBackground: Boolean = false,
) {
    val hasVerbatimWords: Boolean get() = words.isNotEmpty()
}

/** Parsed, sorted lyric timeline with O(log N) zero-allocation active line/word lookup. */
data class ParsedLyrics(
    val lines: List<ParsedLyricLine>,
    val format: LyricFormat,
    val isVerbatim: Boolean,
    val isPureMusic: Boolean = false,
    val offsetMs: Long = 0L,
    val sourceName: String? = null,
) {
    val isEmpty: Boolean get() = lines.isEmpty()

    /**
     * Returns the index of the active line at [positionMs] using O(log N) binary search
     * with zero heap allocations, or `-1` if [positionMs] is before the first line (or empty).
     *
     * Applies [offsetMs] automatically: effective lookup time is `positionMs + offsetMs`.
     */
    fun findActiveLineIndex(positionMs: Long): Int {
        val n = lines.size
        if (n == 0) return -1
        val target = positionMs + offsetMs
        if (target < lines[0].startMs) return -1

        var low = 0
        var high = n - 1
        var result = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (lines[mid].startMs <= target) {
                result = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return result
    }

    /**
     * Returns the index of the active word inside `lines[lineIndex]` at [positionMs] using
     * O(log M) binary search with zero allocations, or `-1` if the line has no verbatim words
     * or [positionMs] precedes its first word.
     */
    fun findActiveWordIndex(lineIndex: Int, positionMs: Long): Int {
        if (lineIndex !in lines.indices) return -1
        val words = lines[lineIndex].words
        val m = words.size
        if (m == 0) return -1
        val target = positionMs + offsetMs
        if (target < words[0].startMs) return -1

        var low = 0
        var high = m - 1
        var result = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (words[mid].startMs <= target) {
                result = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return result
    }

    companion object {
        val EMPTY = ParsedLyrics(
            lines = emptyList(),
            format = LyricFormat.PLAIN,
            isVerbatim = false,
        )
    }
}

/**
 * Unified parser for LRC, Netease YRC, AMLL TTML, QRC, and plain lyrics with automatic
 * timestamp-based translation & romanization alignment.
 */
object LyricParser {
    private const val ALIGNMENT_TOLERANCE_MS = 350L
    private const val DEFAULT_LINE_DURATION_MS = 5_000L

    private val LRC_TAG_REGEX = Regex("""\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val LRC_OFFSET_REGEX = Regex("""\[offset:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)
    private val LRC_METADATA_REGEX = Regex("""^\[[a-zA-Z]{2,8}:.*]$""")
    private val YRC_LINE_REGEX = Regex("""^\[(\d+),(\d+)](.*)$""")
    private val YRC_WORD_REGEX = Regex("""\((\d+),(\d+)(?:,\d+)?\)([^(]*)""")
    private val QRC_WORD_REGEX = Regex("""([^(]+?)\((\d+),(\d+)\)""")

    fun parse(source: SourceLyrics): ParsedLyrics {
        val raw = source.primaryText
        if (raw.isNullOrBlank()) {
            return ParsedLyrics(
                lines = emptyList(),
                format = source.format,
                isVerbatim = false,
                isPureMusic = source.isPureMusic,
                offsetMs = source.offsetMs,
                sourceName = source.sourceName,
            )
        }

        val detectedFormat = when {
            source.format == LyricFormat.TTML || looksLikeTtml(raw) -> LyricFormat.TTML
            source.format == LyricFormat.YRC && hasYrcLines(raw) -> LyricFormat.YRC
            source.format == LyricFormat.QRC && hasQrcLines(raw) -> LyricFormat.QRC
            hasYrcLines(raw) -> LyricFormat.YRC
            hasLrcTimestamps(raw) -> LyricFormat.LRC
            else -> LyricFormat.PLAIN
        }

        val parsedOffsetFromText = if (detectedFormat == LyricFormat.LRC) extractLrcOffsetMs(raw) else 0L
        val effectiveOffset = source.offsetMs + parsedOffsetFromText

        var lines: List<ParsedLyricLine> = when (detectedFormat) {
            LyricFormat.TTML -> parseTtml(raw)
            LyricFormat.YRC -> parseYrc(raw)
            LyricFormat.QRC -> parseQrc(raw)
            LyricFormat.LRC -> parseLrc(raw)
            LyricFormat.PLAIN -> parsePlain(raw)
        }

        // Fallback to standard LRC if verbatim text yielded no lines
        if (lines.isEmpty() && !source.lrc.isNullOrBlank() && source.lrc != raw) {
            lines = parseLrc(source.lrc!!)
        }

        // Align external translation & romanization tracks onto parsed lines
        if (lines.isNotEmpty()) {
            if (!source.translatedLrc.isNullOrBlank()) {
                val transMap = parseTimestampTextMap(source.translatedLrc!!)
                if (transMap.isNotEmpty()) {
                    lines = alignSecondaryTrack(lines, transMap) { line, text ->
                        if (line.translation.isNullOrBlank()) line.copy(translation = text) else line
                    }
                }
            }
            if (!source.romanizedLrc.isNullOrBlank()) {
                val romaMap = parseTimestampTextMap(source.romanizedLrc!!)
                if (romaMap.isNotEmpty()) {
                    lines = alignSecondaryTrack(lines, romaMap) { line, text ->
                        if (line.romanization.isNullOrBlank()) line.copy(romanization = text) else line
                    }
                }
            }
        }

        val isVerbatim = lines.any { it.hasVerbatimWords }
        return ParsedLyrics(
            lines = lines,
            format = detectedFormat,
            isVerbatim = isVerbatim,
            isPureMusic = source.isPureMusic,
            offsetMs = effectiveOffset,
            sourceName = source.sourceName,
        )
    }

    /** Parses standard LRC supporting multi-timestamp lines (`[00:10.00][01:10.00]text`). */
    fun parseLrc(lrcText: String): List<ParsedLyricLine> {
        val entries = mutableListOf<Pair<Long, String>>()
        for (rawLine in lrcText.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val matches = LRC_TAG_REGEX.findAll(line).toList()
            if (matches.isEmpty()) continue

            val text = LRC_TAG_REGEX.replace(line, "").trim()
            if (text.isEmpty()) continue
            for (match in matches) {
                val ts = parseLrcTimestamp(match)
                entries.add(ts to text)
            }
        }

        if (entries.isEmpty()) return emptyList()
        entries.sortBy { it.first }
        return entries.mapIndexed { idx, (startMs, text) ->
            val endMs = if (idx + 1 < entries.size) {
                entries[idx + 1].first.coerceAtLeast(startMs)
            } else {
                startMs + DEFAULT_LINE_DURATION_MS
            }
            ParsedLyricLine(startMs = startMs, endMs = endMs, text = text)
        }
    }

    /** Parses Netease YRC verbatim lyrics (`[lineStart,lineDur](wordStart,wordDur,0)text`). */
    fun parseYrc(yrcText: String): List<ParsedLyricLine> {
        val result = mutableListOf<ParsedLyricLine>()
        for (rawLine in yrcText.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("{")) continue
            val match = YRC_LINE_REGEX.matchEntire(line) ?: continue
            val lineStart = match.groupValues[1].toLongOrNull() ?: continue
            val lineDuration = match.groupValues[2].toLongOrNull() ?: 0L
            val body = match.groupValues[3]

            val words = mutableListOf<ParsedLyricWord>()
            val textBuilder = StringBuilder()
            for (wm in YRC_WORD_REGEX.findAll(body)) {
                val wStart = wm.groupValues[1].toLongOrNull() ?: continue
                val wDur = wm.groupValues[2].toLongOrNull() ?: 0L
                val wText = wm.groupValues[3]
                if (wText.isNotEmpty()) {
                    words.add(ParsedLyricWord(text = wText, startMs = wStart, endMs = wStart + wDur))
                    textBuilder.append(wText)
                }
            }
            val fullText = textBuilder.toString().trim()
            if (fullText.isEmpty()) continue
            val lineEnd = maxOf(
                lineStart + lineDuration,
                words.lastOrNull()?.endMs ?: (lineStart + lineDuration),
            )
            result.add(
                ParsedLyricLine(
                    startMs = lineStart,
                    endMs = lineEnd,
                    text = fullText,
                    words = words,
                ),
            )
        }
        result.sortBy { it.startMs }
        return result
    }

    /** Parses QQ QRC verbatim lyrics (`[lineStart,lineDur]word(wordStart,wordDur)`). */
    fun parseQrc(qrcText: String): List<ParsedLyricLine> {
        val result = mutableListOf<ParsedLyricLine>()
        for (rawLine in qrcText.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val match = YRC_LINE_REGEX.matchEntire(line) ?: continue
            val lineStart = match.groupValues[1].toLongOrNull() ?: continue
            val lineDuration = match.groupValues[2].toLongOrNull() ?: 0L
            val body = match.groupValues[3]

            val words = mutableListOf<ParsedLyricWord>()
            val textBuilder = StringBuilder()
            for (wm in QRC_WORD_REGEX.findAll(body)) {
                val wText = wm.groupValues[1]
                val wStart = wm.groupValues[2].toLongOrNull() ?: continue
                val wDur = wm.groupValues[3].toLongOrNull() ?: 0L
                if (wText.isNotEmpty()) {
                    words.add(ParsedLyricWord(text = wText, startMs = wStart, endMs = wStart + wDur))
                    textBuilder.append(wText)
                }
            }
            val fullText = textBuilder.toString().trim()
            if (fullText.isEmpty()) continue
            val lineEnd = maxOf(lineStart + lineDuration, words.lastOrNull()?.endMs ?: (lineStart + lineDuration))
            result.add(ParsedLyricLine(startMs = lineStart, endMs = lineEnd, text = fullText, words = words))
        }
        result.sortBy { it.startMs }
        return result
    }

    /**
     * Parses AMLL / Apple Music TTML XML documents:
     * `<p begin="..." end="..."><span begin="..." end="...">word</span>...</p>`
     * including nested `ttm:role="x-translation"`, `x-roman`, and `x-bg` spans.
     */
    fun parseTtml(ttmlXml: String): List<ParsedLyricLine> {
        val doc = runCatching {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = false
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
                setFeature("http://xml.org/sax/features/external-general-entities", false)
                setFeature("http://xml.org/sax/features/external-parameter-entities", false)
                isExpandEntityReferences = false
            }
            factory.newDocumentBuilder().parse(InputSource(StringReader(ttmlXml.trim())))
        }.getOrNull() ?: return emptyList()

        val paragraphs = doc.getElementsByTagName("p")
        val lines = mutableListOf<ParsedLyricLine>()

        for (i in 0 until paragraphs.length) {
            val pNode = paragraphs.item(i) as? Element ?: continue
            val pBegin = parseTtmlTimeMs(pNode.getAttribute("begin")) ?: continue
            val pEnd = parseTtmlTimeMs(pNode.getAttribute("end"))
                ?: parseTtmlTimeMs(pNode.getAttribute("dur"))?.let { pBegin + it }
                ?: (pBegin + DEFAULT_LINE_DURATION_MS)

            val words = mutableListOf<ParsedLyricWord>()
            val mainText = StringBuilder()
            var translation: String? = null
            var romanization: String? = null
            var isBg = pNode.getAttribute("ttm:role").equals("x-bg", ignoreCase = true)

            val children = pNode.childNodes
            for (c in 0 until children.length) {
                val child = children.item(c)
                when (child.nodeType) {
                    Node.TEXT_NODE -> {
                        val txt = child.textContent ?: ""
                        if (txt.isNotBlank()) {
                            mainText.append(txt)
                        } else if (txt.isNotEmpty() && mainText.isNotEmpty() && words.isNotEmpty()) {
                            // Preserve inter-word whitespace between adjacent <span> elements
                            mainText.append(" ")
                            val lastIdx = words.lastIndex
                            words[lastIdx] = words[lastIdx].copy(text = words[lastIdx].text + " ")
                        }
                    }
                    Node.ELEMENT_NODE -> {
                        val elem = child as Element
                        if (elem.tagName.equals("span", ignoreCase = true)) {
                            val role = elem.getAttribute("ttm:role").lowercase()
                            when (role) {
                                "x-translation" -> {
                                    val t = elem.textContent?.trim()
                                    if (!t.isNullOrEmpty()) translation = t
                                }
                                "x-roman" -> {
                                    val r = elem.textContent?.trim()
                                    if (!r.isNullOrEmpty()) romanization = r
                                }
                                "x-bg" -> {
                                    // Background vocal span can be appended or marked
                                    val bgText = elem.textContent?.trim().orEmpty()
                                    if (bgText.isNotEmpty() && mainText.isEmpty()) {
                                        isBg = true
                                        mainText.append(bgText)
                                    }
                                }
                                else -> {
                                    val wBegin = parseTtmlTimeMs(elem.getAttribute("begin"))
                                    val wEnd = parseTtmlTimeMs(elem.getAttribute("end"))
                                        ?: parseTtmlTimeMs(elem.getAttribute("dur"))?.let { dur ->
                                            wBegin?.plus(dur)
                                        }
                                    val wText = elem.textContent ?: ""
                                    if (wText.isNotEmpty()) {
                                        mainText.append(wText)
                                        if (wBegin != null) {
                                            words.add(
                                                ParsedLyricWord(
                                                    text = wText,
                                                    startMs = wBegin,
                                                    endMs = (wEnd ?: pEnd).coerceAtLeast(wBegin),
                                                ),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            val finalText = mainText.toString().trim()
            if (finalText.isEmpty()) continue
            val finalEnd = maxOf(pEnd, words.lastOrNull()?.endMs ?: pEnd)
            lines.add(
                ParsedLyricLine(
                    startMs = pBegin,
                    endMs = finalEnd,
                    text = finalText,
                    words = words,
                    translation = translation,
                    romanization = romanization,
                    isBackground = isBg,
                ),
            )
        }

        lines.sortBy { it.startMs }
        return lines
    }

    private fun parsePlain(plainText: String): List<ParsedLyricLine> {
        val rawLines = plainText.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !LRC_METADATA_REGEX.matches(it) }
            .toList()
        return rawLines.mapIndexed { idx, text ->
            val start = idx * DEFAULT_LINE_DURATION_MS
            ParsedLyricLine(startMs = start, endMs = start + DEFAULT_LINE_DURATION_MS, text = text)
        }
    }

    private fun parseTimestampTextMap(lrcText: String): List<Pair<Long, String>> {
        val pairs = mutableListOf<Pair<Long, String>>()
        for (rawLine in lrcText.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val matches = LRC_TAG_REGEX.findAll(line).toList()
            if (matches.isEmpty()) continue
            val text = LRC_TAG_REGEX.replace(line, "").trim()
            if (text.isEmpty() || text == "//") continue
            for (m in matches) {
                pairs.add(parseLrcTimestamp(m) to text)
            }
        }
        pairs.sortBy { it.first }
        return pairs
    }

    private fun alignSecondaryTrack(
        lines: List<ParsedLyricLine>,
        secondary: List<Pair<Long, String>>,
        attach: (ParsedLyricLine, String) -> ParsedLyricLine,
    ): List<ParsedLyricLine> {
        if (secondary.isEmpty()) return lines
        val byExact = HashMap<Long, String>(secondary.size)
        for ((ts, txt) in secondary) {
            byExact.putIfAbsent(ts, txt)
        }

        return lines.map { line ->
            val exact = byExact[line.startMs]
            if (exact != null) {
                attach(line, exact)
            } else {
                val nearest = findNearestTimestampText(secondary, line.startMs, ALIGNMENT_TOLERANCE_MS)
                if (nearest != null) attach(line, nearest) else line
            }
        }
    }

    private fun findNearestTimestampText(
        sorted: List<Pair<Long, String>>,
        targetMs: Long,
        toleranceMs: Long,
    ): String? {
        var low = 0
        var high = sorted.lastIndex
        while (low <= high) {
            val mid = (low + high) ushr 1
            val ts = sorted[mid].first
            when {
                ts == targetMs -> return sorted[mid].second
                ts < targetMs -> low = mid + 1
                else -> high = mid - 1
            }
        }
        var bestIdx = -1
        var bestDiff = Long.MAX_VALUE
        for (candidate in intArrayOf(high, low)) {
            if (candidate in sorted.indices) {
                val diff = abs(sorted[candidate].first - targetMs)
                if (diff < bestDiff && diff <= toleranceMs) {
                    bestDiff = diff
                    bestIdx = candidate
                }
            }
        }
        return if (bestIdx >= 0) sorted[bestIdx].second else null
    }

    private fun extractLrcOffsetMs(text: String): Long =
        LRC_OFFSET_REGEX.find(text)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L

    private fun parseLrcTimestamp(match: MatchResult): Long {
        val minutes = match.groupValues[1].toLongOrNull() ?: 0L
        val seconds = match.groupValues[2].toLongOrNull() ?: 0L
        val fracStr = match.groupValues[3]
        val millis = when (fracStr.length) {
            0 -> 0L
            1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
            2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
            else -> fracStr.substring(0, 3).toLongOrNull() ?: 0L
        }
        return minutes * 60_000L + seconds * 1_000L + millis
    }

    /** Parses TTML time expressions (`hh:mm:ss.mmm`, `mm:ss.mmm`, `ss.mmm`, `12.5s`, `12500ms`). */
    internal fun parseTtmlTimeMs(raw: String?): Long? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        if (value.endsWith("ms", ignoreCase = true)) {
            return value.dropLast(2).toDoubleOrNull()?.toLong()
        }
        if (value.endsWith("s", ignoreCase = true)) {
            return value.dropLast(1).toDoubleOrNull()?.let { (it * 1000.0).toLong() }
        }
        val parts = value.split(':')
        return when (parts.size) {
            1 -> parseSecondsAndMillis(parts[0])
            2 -> {
                val min = parts[0].toLongOrNull() ?: return null
                val secMs = parseSecondsAndMillis(parts[1]) ?: return null
                min * 60_000L + secMs
            }
            3 -> {
                val hr = parts[0].toLongOrNull() ?: return null
                val min = parts[1].toLongOrNull() ?: return null
                val secMs = parseSecondsAndMillis(parts[2]) ?: return null
                hr * 3_600_000L + min * 60_000L + secMs
            }
            else -> null
        }
    }

    private fun parseSecondsAndMillis(part: String): Long? {
        val dot = part.indexOf('.')
        if (dot < 0) {
            return part.toLongOrNull()?.times(1000L)
        }
        val sec = part.substring(0, dot).toLongOrNull() ?: return null
        val frac = part.substring(dot + 1)
        val ms = when {
            frac.isEmpty() -> 0L
            frac.length == 1 -> (frac.toLongOrNull() ?: return null) * 100L
            frac.length == 2 -> (frac.toLongOrNull() ?: return null) * 10L
            else -> frac.substring(0, 3).toLongOrNull() ?: return null
        }
        return sec * 1_000L + ms
    }

    private fun looksLikeTtml(text: String): Boolean {
        val trimmed = text.trimStart()
        return trimmed.startsWith("<") && (
            trimmed.contains("<tt", ignoreCase = true) ||
                trimmed.contains("<p ", ignoreCase = true)
            )
    }

    private fun hasYrcLines(text: String): Boolean =
        text.lineSequence().any { line ->
            val t = line.trim()
            YRC_LINE_REGEX.matches(t) && YRC_WORD_REGEX.containsMatchIn(t)
        }

    private fun hasQrcLines(text: String): Boolean =
        text.lineSequence().any { line ->
            val t = line.trim()
            YRC_LINE_REGEX.matches(t) && QRC_WORD_REGEX.containsMatchIn(t)
        }

    private fun hasLrcTimestamps(text: String): Boolean =
        LRC_TAG_REGEX.containsMatchIn(text)
}
