package io.github.lumine.melux.source.script

import com.google.gson.JsonParser
import io.github.lumine.melux.core.model.CachePolicy
import io.github.lumine.melux.core.model.LyricFormat
import io.github.lumine.melux.core.model.PlaybackQuality
import io.github.lumine.melux.core.model.SourceErrorCode
import io.github.lumine.melux.core.model.SourceException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScriptContentParserTest {
    private val nowMs = 1_700_000_000_000L
    private val network = ScriptNetworkPolicy(listOf("*.music.126.net", "audio.example.com"))

    private fun parser() = ScriptContentParser(
        providerId = "netease",
        apiVersion = 2,
        playlistActions = emptySet(),
        audioUrlResolver = { url ->
            network.validateUrl(url)
            ScriptContentParser.ResolvedAudioTarget(url)
        },
        headersValidator = network::validateHeaders,
        clockEpochMs = { nowMs },
    )

    private fun jsonObj(raw: String) = JsonParser.parseString(raw).asJsonObject

    @Test
    fun `audio resource parses valid upstream payload and enforces cache policy`() {
        val resource = parser().audioResource(
            jsonObj(
                """
                {
                  "uri": "https://m801.music.126.net/2026/song.flac",
                  "quality": "lossless",
                  "headers": { "Referer": "https://music.163.com/" },
                  "mimeType": "audio/flac",
                  "durationMs": 215000,
                  "contentLength": 28412990,
                  "contentId": "md5-1234",
                  "expiresAtMs": ${nowMs + 600_000},
                  "cachePolicy": "ALLOW"
                }
                """.trimIndent(),
            ),
        )

        assertEquals("https://m801.music.126.net/2026/song.flac", resource.url)
        assertEquals(PlaybackQuality.LOSSLESS, resource.quality)
        assertEquals(mapOf("Referer" to "https://music.163.com/"), resource.headers)
        assertEquals("audio/flac", resource.mimeType)
        assertEquals(999, resource.bitrateKbps)
        assertEquals(215_000L, resource.durationMs)
        assertEquals(28_412_990L, resource.sizeBytes)
        assertEquals("md5-1234", resource.contentId)
        assertEquals(CachePolicy.ALLOW_CACHE, resource.cachePolicy)
        assertTrue(resource.isCacheable)
    }

    @Test
    fun `audio resource honors NO_STORE and structured quality metadata`() {
        val resource = parser().audioResource(
            jsonObj(
                """
                {
                  "uri": "https://audio.example.com/stream.m4a",
                  "quality": {
                    "id": "custom-hi",
                    "label": "Custom Hi",
                    "bitrateKbps": 512,
                    "codec": "aac",
                    "lossless": false,
                    "hiRes": false
                  },
                  "cachePolicy": "NO_STORE"
                }
                """.trimIndent(),
            ),
        )

        assertEquals(CachePolicy.NO_STORE, resource.cachePolicy)
        assertFalse(resource.isCacheable)
        assertEquals("custom-hi", resource.quality.id)
        assertEquals("Custom Hi", resource.quality.label)
        assertEquals(512, resource.bitrateKbps)
        assertEquals("aac", resource.quality.codec)
    }

    @Test
    fun `audio resource rejects unauthorized urls, bad headers, expiry, and malformed fields`() {
        val invalidPayloads = listOf(
            // Host outside network grants
            """{"uri":"https://evil.example.org/song.mp3","quality":"exhigh"}""",
            // Plaintext HTTP rejected
            """{"uri":"http://audio.example.com/song.mp3","quality":"exhigh"}""",
            // IP literal rejected
            """{"uri":"https://127.0.0.1/song.mp3","quality":"exhigh"}""",
            // Missing quality
            """{"uri":"https://audio.example.com/song.mp3"}""",
            // Already expired
            """{"uri":"https://audio.example.com/song.mp3","quality":"exhigh","expiresAtMs":$nowMs}""",
            // Non-positive contentLength
            """{"uri":"https://audio.example.com/song.mp3","quality":"exhigh","contentLength":0}""",
            // Unknown cachePolicy
            """{"uri":"https://audio.example.com/song.mp3","quality":"exhigh","cachePolicy":"FOREVER"}""",
            // Forbidden header
            """{"uri":"https://audio.example.com/song.mp3","quality":"exhigh","headers":{"Host":"spoof.com"}}""",
            // Header CRLF injection
            """{"uri":"https://audio.example.com/song.mp3","quality":"exhigh","headers":{"X-Test":"ok\r\nEvil: 1"}}""",
            // Non-string header value
            """{"uri":"https://audio.example.com/song.mp3","quality":"exhigh","headers":{"X-Num":42}}""",
        )

        invalidPayloads.forEach { raw ->
            val error = assertFailsWith<SourceException>(raw) { parser().audioResource(jsonObj(raw)) }
            assertEquals(SourceErrorCode.INVALID_RESPONSE, error.code, raw)
        }
    }

    @Test
    fun `qualities page parses arrays and paginated objects and rejects invalid payloads`() {
        val (arrayItems, arrayCursor) = parser().qualitiesPage(
            JsonParser.parseString("""["standard", "exhigh", "lossless", "hires"]"""),
        )
        assertNull(arrayCursor)
        assertEquals(listOf("standard", "exhigh", "lossless", "hires"), arrayItems.map { it.id })
        assertTrue(arrayItems[2].lossless)
        assertTrue(arrayItems[3].hiRes)

        val (pagedItems, pagedCursor) = parser().qualitiesPage(
            JsonParser.parseString("""{"items":["standard",{"id":"custom","label":"Studio","bitrateKbps":1411,"lossless":true}],"nextCursor":"p2"}"""),
        )
        assertEquals("p2", pagedCursor)
        assertEquals("Studio", pagedItems[1].label)
        assertEquals(1411, pagedItems[1].bitrateKbps)

        val tooMany = (1..33).joinToString(",") { "\"q$it\"" }
        assertEquals(
            SourceErrorCode.INVALID_RESPONSE,
            assertFailsWith<SourceException> { parser().qualitiesPage(JsonParser.parseString("[$tooMany]")) }.code,
        )
        assertEquals(
            SourceErrorCode.INVALID_RESPONSE,
            assertFailsWith<SourceException> { parser().qualitiesPage(JsonParser.parseString("""{"items":["standard"],"nextCursor":""}""")) }.code,
        )
    }

    @Test
    fun `lyrics parser supports standard lrc, verbatim formats, offsets, and rejects malformed bodies`() {
        val lrc = parser().lyrics(
            jsonObj("""{"text":"[00:00.00]Hello","translation":"[00:00.00]你好","romanization":"[00:00.00]ni hao","offsetMs":-250}"""),
        )
        assertEquals("[00:00.00]Hello", lrc.lrc)
        assertEquals("[00:00.00]你好", lrc.translatedLrc)
        assertEquals("[00:00.00]ni hao", lrc.romanizedLrc)
        assertEquals(LyricFormat.LRC, lrc.format)
        assertEquals(-250L, lrc.offsetMs)

        val verbatim = parser().lyrics(
            jsonObj("""{"lrc":"[00:01.00]Line","yrc":"[1000,500](1000,500,0)Line"}"""),
        )
        assertEquals(LyricFormat.YRC, verbatim.format)
        assertTrue(verbatim.isVerbatim)
        assertEquals("[1000,500](1000,500,0)Line", verbatim.verbatimText)

        val ttml = parser().lyrics(
            jsonObj("""{"text":"<tt xmlns=\"http://www.w3.org/ns/ttml\"><body></body></tt>"}"""),
        )
        assertEquals(LyricFormat.TTML, ttml.format)
        assertNull(ttml.lrc)
        assertTrue(ttml.isVerbatim)

        val pureMusic = parser().lyrics(jsonObj("""{"isPureMusic":true}"""))
        assertTrue(pureMusic.isPureMusic)

        assertEquals(
            SourceErrorCode.INVALID_RESPONSE,
            assertFailsWith<SourceException> { parser().lyrics(jsonObj("{}")) }.code,
        )
        assertEquals(
            SourceErrorCode.INVALID_RESPONSE,
            assertFailsWith<SourceException> { parser().lyrics(jsonObj("""{"text":"hi","format":"unknown"}""")) }.code,
        )
        assertEquals(
            SourceErrorCode.INVALID_RESPONSE,
            assertFailsWith<SourceException> { parser().lyrics(jsonObj("""{"text":"hi","offsetMs":999999}""")) }.code,
        )
    }
}
