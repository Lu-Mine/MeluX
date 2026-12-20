package io.github.lumine.melux.core.model

import kotlin.jvm.JvmInline

/** Describes one audio stream quality tier offered or resolved by a source. */
data class PlaybackQuality(
    val id: String,
    val label: String = id,
    val bitrateKbps: Int? = null,
    val codec: String? = null,
    val lossless: Boolean = false,
    val hiRes: Boolean = false,
) {
    init {
        require(id.isNotBlank() && id.length <= 64) { "Invalid playback quality id" }
        require(label.isNotBlank() && label.length <= 128) { "Invalid playback quality label" }
        require(bitrateKbps == null || bitrateKbps > 0) { "Playback quality bitrate must be positive" }
        require(codec == null || (codec.isNotBlank() && codec.length <= 32)) { "Invalid playback quality codec" }
    }

    companion object {
        val STANDARD = PlaybackQuality("standard", "标准", bitrateKbps = 128, codec = "mp3")
        val EXHIGH = PlaybackQuality("exhigh", "极高", bitrateKbps = 320, codec = "mp3")
        val LOSSLESS = PlaybackQuality("lossless", "无损", bitrateKbps = 999, codec = "flac", lossless = true)
        val HIRES = PlaybackQuality("hires", "Hi-Res", bitrateKbps = 1999, codec = "flac", lossless = true, hiRes = true)
        val JYEFFECT = PlaybackQuality("jyeffect", "高清环绕声", codec = "flac", lossless = true)
        val SKY = PlaybackQuality("sky", "沉浸环绕声", codec = "flac", lossless = true, hiRes = true)
        val JYMASTER = PlaybackQuality("jymaster", "超清母带", codec = "flac", lossless = true, hiRes = true)
        val DOLBY = PlaybackQuality("dolby", "杜比全景声", codec = "eac3", hiRes = true)

        private val KNOWN: Map<String, PlaybackQuality> = listOf(
            STANDARD,
            EXHIGH,
            LOSSLESS,
            HIRES,
            JYEFFECT,
            SKY,
            JYMASTER,
            DOLBY,
        ).associateBy { it.id }

        fun fromId(id: String): PlaybackQuality {
            val normalized = id.trim()
            val known = KNOWN[normalized.lowercase()]
            return when {
                known == null -> PlaybackQuality(id = normalized, label = normalized)
                known.id == normalized -> known
                else -> known.copy(id = normalized)
            }
        }
    }
}

typealias AudioQuality = PlaybackQuality

/** Controls whether resolved audio bytes may be cached or downloaded by the host. */
enum class CachePolicy(val wireName: String) {
    ALLOW_CACHE("ALLOW"),
    NO_STORE("NO_STORE"),
}

/** Opaque host-issued handle for a resolved audio stream. */
@JvmInline
value class AudioHandle(val value: String) {
    init {
        require(value.isNotBlank() && value.length <= 256) { "Invalid audio handle" }
    }
}

/**
 * Playable audio resource returned by a source. [toString] intentionally redacts [url] and
 * [headers] so signed URLs and session headers do not leak into logs.
 */
data class AudioResource(
    val url: String,
    val quality: PlaybackQuality,
    val headers: Map<String, String> = emptyMap(),
    val mimeType: String? = null,
    val bitrateKbps: Int? = quality.bitrateKbps,
    val durationMs: Long? = null,
    val expiresAtEpochMs: Long? = null,
    val cachePolicy: CachePolicy = CachePolicy.ALLOW_CACHE,
    val sizeBytes: Long? = null,
    val contentId: String? = null,
    val handle: AudioHandle? = null,
) {
    init {
        require(url.isNotBlank() && url.length <= 8192) { "Invalid audio resource url" }
        require(mimeType == null || (mimeType.isNotBlank() && mimeType.length <= 100)) { "Invalid mime type" }
        require(bitrateKbps == null || bitrateKbps > 0) { "Bitrate must be positive" }
        require(durationMs == null || durationMs >= 0) { "Duration cannot be negative" }
        require(sizeBytes == null || sizeBytes > 0) { "Size must be positive" }
        require(contentId == null || (contentId.isNotBlank() && contentId.length <= 256)) { "Invalid content id" }
    }

    val isCacheable: Boolean get() = cachePolicy == CachePolicy.ALLOW_CACHE

    fun isExpired(nowEpochMs: Long): Boolean = expiresAtEpochMs != null && expiresAtEpochMs <= nowEpochMs

    override fun toString(): String =
        "AudioResource(quality=${quality.id}, mimeType=$mimeType, cachePolicy=$cachePolicy, sizeBytes=$sizeBytes)"
}

/** Result of resolving a track for playback, including the selected and known qualities. */
data class PlaybackResolution(
    val trackRef: TrackRef,
    val resource: AudioResource,
    val availableQualities: List<PlaybackQuality> = emptyList(),
    val selectedQuality: PlaybackQuality = resource.quality,
    val resolvedTrackRef: TrackRef = trackRef,
    val providerId: String = resolvedTrackRef.providerId,
    val instanceId: ProviderInstanceId? = null,
    val alternateVersion: Boolean = false,
)

/** Wire and parser format of a lyric payload. */
enum class LyricFormat {
    PLAIN,
    LRC,
    YRC,
    TTML,
    QRC,
}

/** Normalized lyrics returned by a source or read from the local lyric cache. */
data class SourceLyrics(
    val lrc: String? = null,
    val translatedLrc: String? = null,
    val romanizedLrc: String? = null,
    val verbatimText: String? = null,
    val format: LyricFormat = inferFormat(lrc, verbatimText),
    val offsetMs: Long = 0L,
    val isPureMusic: Boolean = false,
    val sourceName: String? = null,
) {
    val primaryText: String?
        get() = verbatimText?.takeIf(String::isNotBlank) ?: lrc?.takeIf(String::isNotBlank)

    val isVerbatim: Boolean
        get() = format == LyricFormat.YRC || format == LyricFormat.TTML || format == LyricFormat.QRC

    companion object {
        private val LRC_TIMESTAMP = Regex("""\[\d{1,2}:\d{2}(?:[.:]\d{1,3})?]""")
        private val YRC_LINE_TIMESTAMP = Regex("""\[\d+,\d+]""")
        private val QRC_WORD_TIMESTAMP = Regex("""\(\d+,\d+\)""")

        fun inferFormat(lrc: String?, verbatimText: String?): LyricFormat {
            val verbatim = verbatimText?.trim().orEmpty()
            if (verbatim.isNotEmpty()) {
                return when {
                    verbatim.startsWith("<") && verbatim.contains("<tt", ignoreCase = true) -> LyricFormat.TTML
                    YRC_LINE_TIMESTAMP.containsMatchIn(verbatim) -> LyricFormat.YRC
                    QRC_WORD_TIMESTAMP.containsMatchIn(verbatim) -> LyricFormat.QRC
                    LRC_TIMESTAMP.containsMatchIn(verbatim) -> LyricFormat.LRC
                    else -> LyricFormat.PLAIN
                }
            }
            val text = lrc?.trim().orEmpty()
            return when {
                text.startsWith("<") && text.contains("<tt", ignoreCase = true) -> LyricFormat.TTML
                YRC_LINE_TIMESTAMP.containsMatchIn(text) -> LyricFormat.YRC
                LRC_TIMESTAMP.containsMatchIn(text) -> LyricFormat.LRC
                else -> LyricFormat.PLAIN
            }
        }
    }
}
