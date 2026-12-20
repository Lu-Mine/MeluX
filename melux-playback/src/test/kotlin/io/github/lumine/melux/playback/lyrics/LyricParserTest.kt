package io.github.lumine.melux.playback.lyrics

import io.github.lumine.melux.core.db.CachedLyricDao
import io.github.lumine.melux.core.db.CachedLyricEntity
import io.github.lumine.melux.core.model.LyricFormat
import io.github.lumine.melux.core.model.SourceLyrics
import io.github.lumine.melux.core.model.TrackRef
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LyricParserTest {

    @Test
    fun `parses standard LRC with multi-timestamp lines offset and binary search lookup`() {
        val lrc = """
            [ti:Test Song]
            [ar:Test Artist]
            [offset:200]
            [00:05.50]Verse one
            [00:10.00][00:30.25]Repeated chorus
            [00:20.123]Bridge line
        """.trimIndent()

        val parsed = LyricParser.parse(SourceLyrics(lrc = lrc))
        assertEquals(LyricFormat.LRC, parsed.format)
        assertFalse(parsed.isVerbatim)
        assertEquals(200L, parsed.offsetMs)
        assertEquals(4, parsed.lines.size)

        assertEquals(5_500L, parsed.lines[0].startMs)
        assertEquals("Verse one", parsed.lines[0].text)
        assertEquals(10_000L, parsed.lines[1].startMs)
        assertEquals("Repeated chorus", parsed.lines[1].text)
        assertEquals(20_123L, parsed.lines[2].startMs)
        assertEquals("Bridge line", parsed.lines[2].text)
        assertEquals(30_250L, parsed.lines[3].startMs)
        assertEquals("Repeated chorus", parsed.lines[3].text)

        // Binary search accounts for +200ms offset:
        // position 5_299 + 200 = 5_499 -> -1
        assertEquals(-1, parsed.findActiveLineIndex(5_299L))
        // position 5_300 + 200 = 5_500 -> line 0
        assertEquals(0, parsed.findActiveLineIndex(5_300L))
        // position 9_800 + 200 = 10_000 -> line 1
        assertEquals(1, parsed.findActiveLineIndex(9_800L))
        // position 35_000 + 200 = 35_200 -> last line (3)
        assertEquals(3, parsed.findActiveLineIndex(35_000L))
    }

    @Test
    fun `parses Netease YRC verbatim word-by-word timing and aligns translation and romanization`() {
        val yrc = """
            {"t":0,"c":[{"tx":"作词: Test"}]}
            [1000,3000](1000,500,0)Hel(1500,700,0)lo (2200,800,0)world
            [5000,2000](5000,1000,0)Good(6000,1000,0)night
        """.trimIndent()
        val tlyric = """
            [00:01.05]你好世界
            [00:05.00]晚安
        """.trimIndent()
        val roma = """
            [00:01.00]he lo wo rld
            [00:05.10]gu d na i t
        """.trimIndent()

        val parsed = LyricParser.parse(
            SourceLyrics(
                verbatimText = yrc,
                translatedLrc = tlyric,
                romanizedLrc = roma,
                format = LyricFormat.YRC,
            ),
        )
        assertEquals(LyricFormat.YRC, parsed.format)
        assertTrue(parsed.isVerbatim)
        assertEquals(2, parsed.lines.size)

        val line0 = parsed.lines[0]
        assertEquals(1_000L, line0.startMs)
        assertEquals(4_000L, line0.endMs)
        assertEquals("Hello world", line0.text)
        assertEquals("你好世界", line0.translation)
        assertEquals("he lo wo rld", line0.romanization)
        assertEquals(3, line0.words.size)
        assertEquals(ParsedLyricWord("Hel", 1_000L, 1_500L), line0.words[0])
        assertEquals(ParsedLyricWord("lo ", 1_500L, 2_200L), line0.words[1])
        assertEquals(ParsedLyricWord("world", 2_200L, 3_000L), line0.words[2])

        assertEquals(0, parsed.findActiveWordIndex(0, 1_200L))
        assertEquals(1, parsed.findActiveWordIndex(0, 1_700L))
        assertEquals(2, parsed.findActiveWordIndex(0, 2_500L))

        val line1 = parsed.lines[1]
        assertEquals("晚安", line1.translation)
        assertEquals("gu d na i t", line1.romanization)
    }

    @Test
    fun `parses AMLL TTML with verbatim spans translation and romanization roles`() {
        val ttml = """
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
              <body>
                <div>
                  <p begin="00:01.500" end="00:04.000">
                    <span begin="00:01.500" end="00:02.200">Star</span>
                    <span begin="00:02.200" end="00:04.000">light</span>
                    <span ttm:role="x-translation">星光</span>
                    <span ttm:role="x-roman">su ta ra i to</span>
                  </p>
                  <p begin="00:05.000" end="00:07.500">
                    <span begin="5.0s" end="7.5s">Shining</span>
                  </p>
                </div>
              </body>
            </tt>
        """.trimIndent()

        val parsed = LyricParser.parse(SourceLyrics(verbatimText = ttml, format = LyricFormat.TTML))
        assertEquals(LyricFormat.TTML, parsed.format)
        assertTrue(parsed.isVerbatim)
        assertEquals(2, parsed.lines.size)

        val first = parsed.lines[0]
        assertEquals(1_500L, first.startMs)
        assertEquals(4_000L, first.endMs)
        assertTrue(first.text.contains("Star") && first.text.contains("light"))
        assertEquals("星光", first.translation)
        assertEquals("su ta ra i to", first.romanization)
        assertEquals(2, first.words.size)
        assertEquals(1_500L, first.words[0].startMs)
        assertEquals(2_200L, first.words[1].startMs)

        val second = parsed.lines[1]
        assertEquals(5_000L, second.startMs)
        assertEquals(7_500L, second.endMs)
        assertEquals("Shining", second.text)
    }

    @Test
    fun `falls back cleanly to plain lyrics`() {
        val parsed = LyricParser.parse(SourceLyrics(lrc = "First line\nSecond line\n"))
        assertEquals(LyricFormat.PLAIN, parsed.format)
        assertFalse(parsed.isVerbatim)
        assertEquals(2, parsed.lines.size)
        assertEquals("First line", parsed.lines[0].text)
        assertEquals("Second line", parsed.lines[1].text)
    }

    @Test
    fun `LyricsRepository checks Room cache first and persists remote fetches`() = runTest {
        val storage = LinkedHashMap<String, CachedLyricEntity>()
        val fakeDao = object : CachedLyricDao {
            override suspend fun upsert(lyric: CachedLyricEntity) { storage[lyric.trackKey] = lyric }
            override suspend fun byTrackKey(trackKey: String): CachedLyricEntity? = storage[trackKey]
            override fun observeByTrackKey(trackKey: String): Flow<CachedLyricEntity?> = emptyFlow()
            override suspend fun delete(trackKey: String) { storage.remove(trackKey) }
            override suspend fun deleteOlderThan(beforeEpochMs: Long) {}
            override suspend fun clear() { storage.clear() }
        }

        var remoteCalls = 0
        val repo = LyricsRepository(
            cachedLyricDao = fakeDao,
            lyricsFetcher = { ref ->
                remoteCalls++
                SourceLyrics(lrc = "[00:01.00]Fetched ${ref.trackId}", sourceName = "remote")
            },
            clock = { 123_456L },
        )

        val ref = TrackRef("netease", "999")
        // First call misses cache -> fetches remote & persists
        val first = repo.getLyrics(ref)
        assertNotNull(first)
        assertEquals(1, remoteCalls)
        assertEquals("Fetched 999", first.lines.single().text)
        assertEquals(1, storage.size)

        // Second call hits cache -> zero remote fetches
        val second = repo.getLyrics(ref)
        assertNotNull(second)
        assertEquals(1, remoteCalls)
        assertEquals("Fetched 999", second.lines.single().text)

        // forceRefresh bypasses cache
        val refreshed = repo.getLyrics(ref, forceRefresh = true)
        assertNotNull(refreshed)
        assertEquals(2, remoteCalls)
    }
}
