package io.github.lumine.melux.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaybackModelsTest {
    @Test
    fun `playback quality maps known tiers and preserves custom ids`() {
        assertEquals(PlaybackQuality.LOSSLESS, PlaybackQuality.fromId("lossless"))
        assertTrue(PlaybackQuality.fromId("hires").hiRes)
        assertTrue(PlaybackQuality.fromId("hires").lossless)
        assertEquals("exhigh", PlaybackQuality.fromId("exhigh").id)
        assertEquals(320, PlaybackQuality.fromId("exhigh").bitrateKbps)

        val custom: AudioQuality = PlaybackQuality.fromId("ogg-192")
        assertEquals("ogg-192", custom.id)
        assertEquals("ogg-192", custom.label)
        assertFalse(custom.lossless)
        assertFalse(custom.hiRes)

        assertFailsWith<IllegalArgumentException> { PlaybackQuality(id = "  ") }
        assertFailsWith<IllegalArgumentException> { PlaybackQuality(id = "bad", bitrateKbps = 0) }
    }

    @Test
    fun `audio resource redacts url and headers in toString and tracks cache and expiry`() {
        val resource = AudioResource(
            url = "https://m801.music.126.net/secret-token/song.flac",
            quality = PlaybackQuality.LOSSLESS,
            headers = mapOf("Cookie" to "MUSIC_U=secret", "Referer" to "https://music.163.com/"),
            mimeType = "audio/flac",
            durationMs = 240_000,
            expiresAtEpochMs = 1_700_000_000_000L,
            cachePolicy = CachePolicy.NO_STORE,
            sizeBytes = 32_000_000L,
            contentId = "md5-abc",
            handle = AudioHandle("melux-audio://script:test:default/1"),
        )

        val printed = resource.toString()
        assertFalse("secret-token" in printed)
        assertFalse("MUSIC_U" in printed)
        assertTrue("lossless" in printed)
        assertTrue("NO_STORE" in printed)

        assertFalse(resource.isCacheable)
        assertFalse(resource.isExpired(1_699_999_999_999L))
        assertTrue(resource.isExpired(1_700_000_000_000L))

        val cacheable = resource.copy(cachePolicy = CachePolicy.ALLOW_CACHE)
        assertTrue(cacheable.isCacheable)

        assertFailsWith<IllegalArgumentException> { resource.copy(url = "") }
        assertFailsWith<IllegalArgumentException> { resource.copy(sizeBytes = 0) }
        assertFailsWith<IllegalArgumentException> { resource.copy(durationMs = -1) }
    }

    @Test
    fun `playback resolution defaults align with track ref and resource quality`() {
        val ref = TrackRef("netease", "186016")
        val resource = AudioResource(
            url = "https://m801.music.126.net/track.mp3",
            quality = PlaybackQuality.EXHIGH,
        )
        val resolution = PlaybackResolution(
            trackRef = ref,
            resource = resource,
            availableQualities = listOf(PlaybackQuality.STANDARD, PlaybackQuality.EXHIGH),
        )

        assertEquals(PlaybackQuality.EXHIGH, resolution.selectedQuality)
        assertEquals(ref, resolution.resolvedTrackRef)
        assertEquals("netease", resolution.providerId)
        assertEquals(2, resolution.availableQualities.size)
    }

    @Test
    fun `source lyrics infers format and exposes primary verbatim text`() {
        val lrc = SourceLyrics(lrc = "[00:01.20]Hello world", translatedLrc = "[00:01.20]你好世界")
        assertEquals(LyricFormat.LRC, lrc.format)
        assertFalse(lrc.isVerbatim)
        assertEquals("[00:01.20]Hello world", lrc.primaryText)

        val yrc = SourceLyrics(
            lrc = "[00:01.00]Hello",
            verbatimText = "[1000,500](1000,250,0)Hel(1250,250,0)lo",
            offsetMs = -200L,
        )
        assertEquals(LyricFormat.YRC, yrc.format)
        assertTrue(yrc.isVerbatim)
        assertEquals(yrc.verbatimText, yrc.primaryText)
        assertEquals(-200L, yrc.offsetMs)

        val ttml = SourceLyrics(verbatimText = """<tt xmlns="http://www.w3.org/ns/ttml"><body></body></tt>""")
        assertEquals(LyricFormat.TTML, ttml.format)
        assertTrue(ttml.isVerbatim)

        val plain = SourceLyrics(lrc = "Unaligned plain lyrics")
        assertEquals(LyricFormat.PLAIN, plain.format)
        assertFalse(plain.isVerbatim)
    }

    @Test
    fun `source capability exposes playback and lyrics entries`() {
        val all = SourceCapability.entries.toSet()
        assertTrue(SourceCapability.PLAYBACK_RESOLVE in all)
        assertTrue(SourceCapability.PLAYBACK_QUALITIES in all)
        assertTrue(SourceCapability.LYRICS_GET in all)
    }
}
