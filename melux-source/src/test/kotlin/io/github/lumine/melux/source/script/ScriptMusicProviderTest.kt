package io.github.lumine.melux.source.script

import com.google.gson.JsonParser
import io.github.lumine.melux.core.model.CachePolicy
import io.github.lumine.melux.core.model.ContentType
import io.github.lumine.melux.core.model.LyricFormat
import io.github.lumine.melux.core.model.PageRequest
import io.github.lumine.melux.core.model.PlaybackQuality
import io.github.lumine.melux.core.model.SourceCapability
import io.github.lumine.melux.core.model.SourceFeedTarget
import io.github.lumine.melux.core.model.TrackRef
import io.github.lumine.melux.core.model.SourceErrorCode
import io.github.lumine.melux.core.model.SourceException
import io.github.lumine.melux.core.model.SourceStatus
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest

class ScriptMusicProviderTest {
    private fun manager(root: java.nio.file.Path) = SourceManager(
        store = PluginStore(root.resolve("plugins")),
        runtime = ScriptRuntime { HostDevice.system("test-instance") },
        installationIds = InstallationIds(root.resolve("installations")),
        artworkRoot = root.resolve("artwork"),
    )

    private suspend fun install(root: java.nio.file.Path, manifest: String, script: String): SourceManager {
        val manager = manager(root)
        val file = root.resolve("package.meisource").toFile()
        file.writeBytes(PluginPackageFixtures.packageOf(manifest, script))
        manager.install(file)
        return manager
    }

    @Test
    fun `api one sources keep their bare-track contract`() = runBlocking {
        val root = Files.createTempDirectory("melux-source")
        val manager = install(root, PluginPackageFixtures.apiOneManifest, PluginPackageFixtures.apiOneScript)
        val provider = manager.provider("org.melux.test.mock")!!

        val page = provider.search("mock", ContentType.TRACK)
        assertEquals(1, page.items.size)
        val track = (page.items.single() as io.github.lumine.melux.core.model.SourceItem.TrackItem).track
        assertEquals("demo:offline/中文 1", track.ref.trackId)
        assertEquals("Mock Recording", track.title)

        assertEquals(track.ref, provider.getTrack(track.ref)?.ref)
        assertNull(provider.getTrack(io.github.lumine.melux.core.model.TrackRef(provider.id, "missing")))
    }

    @Test
    fun `legacy search enforces page size and explicit missing tracks return null`() = runBlocking {
        val root = Files.createTempDirectory("melux-source")
        val script = """
            globalThis.sourcePlugin = {
                'catalog.search'() { return {items: [{trackId: 'a', title: 'A'}, {trackId: 'b', title: 'B'}]}; },
                'catalog.track'() { return {error: 'NOT_FOUND'}; }
            };
        """.trimIndent()
        val provider = install(root, PluginPackageFixtures.apiOneManifest, script).installed.value.single()
        val error = assertFailsWith<SourceException> { provider.search("", ContentType.TRACK, PageRequest(limit = 1)) }
        assertEquals(SourceErrorCode.INVALID_RESPONSE, error.code)
        assertNull(provider.getTrack(TrackRef(provider.id, "missing")))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `continuations share the original operation deadline`() = runTest {
        var segments = 0
        val provider = ScriptMusicProvider(
            manifest = PluginManifest.parse(PluginPackageFixtures.apiOneManifest),
            script = """globalThis.sourcePlugin = { 'catalog.search'() {
                return {hostEffect: {type: 'source.continue', parameters: {}}, continuation: 'next'};
            } };""",
            runtime = ScriptRuntime {
                segments++
                advanceTimeBy(7_001)
                HostDevice.system("test")
            },
            network = ScriptNetworkPolicy(emptyList()),
            state = { PluginState() },
            saveState = { error("No storage expected") },
            isCurrent = { true },
            artworkDirectory = Files.createTempDirectory("melux-source").toFile(),
        )
        val error = assertFailsWith<SourceException> { provider.search("", ContentType.TRACK) }
        assertEquals(SourceErrorCode.TIMEOUT, error.code)
        assertEquals(3, segments)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `waiting for a serialized operation spends the next callers budget`() = runTest {
        lateinit var provider: ScriptMusicProvider
        lateinit var queued: Deferred<SourceException>
        var calls = 0
        provider = ScriptMusicProvider(
            manifest = PluginManifest.parse(PluginPackageFixtures.apiOneManifest),
            script = """globalThis.sourcePlugin = { 'catalog.search'() { return {items: []}; } };""",
            runtime = ScriptRuntime {
                if (++calls == 1) {
                    queued = async(start = CoroutineStart.UNDISPATCHED) {
                        assertFailsWith<SourceException> { provider.search("second", ContentType.TRACK) }
                    }
                    advanceTimeBy(13_000)
                } else {
                    advanceTimeBy(8_000)
                }
                HostDevice.system("test")
            },
            network = ScriptNetworkPolicy(emptyList()), state = { PluginState() },
            saveState = { error("No storage expected") }, isCurrent = { true },
            artworkDirectory = Files.createTempDirectory("melux-source").toFile(),
        )
        assertTrue(provider.search("first", ContentType.TRACK).items.isEmpty())
        assertEquals(SourceErrorCode.TIMEOUT, queued.await().code)
        assertEquals(2, calls)
    }

    @Test
    fun `authentication failures clear account identity while transport failures retain it`() = runBlocking {
        val root = Files.createTempDirectory("melux-source")
        val script = """
            globalThis.sourcePlugin = {
                'account.get'() { return {accountId: '42', displayName: 'Tester'}; },
                'catalog.search'(p) { return {error: p.query}; },
                'feature.invoke'(p, context) { return context.account.userId || null; }
            };
        """.trimIndent()
        val provider = install(root, PluginPackageFixtures.apiTwoManifest, script).installed.value.single()
        assertEquals("42", provider.account()?.ref?.accountId?.value)
        for (code in listOf(SourceErrorCode.NETWORK, SourceErrorCode.AUTH_EXPIRED)) {
            assertEquals(code, assertFailsWith<SourceException> { provider.search(code.name, ContentType.TRACK) }.code)
            val account = provider.invokeFeature("login", "sessionState")
            if (code == SourceErrorCode.NETWORK) assertEquals("42", account.asString) else assertTrue(account.isJsonNull)
        }
    }

    @Test
    fun `podcast queue parameters preserve the feed and route parameters remain bounded`() {
        val parser = ScriptContentParser("source", 2, emptySet(), mapOf("discovery" to setOf("homePlayback")), setOf("home"))
        fun card(target: String) = parser.feed(JsonParser.parseString("""
            {"sections":[{"id":"a","title":"","layout":"hero","items":[],"cards":[
              {"id":"episode","title":"Podcast","target":$target}]}]}
        """).asJsonObject).sections.single().cards.single()
        val queue = card("""{"kind":"queue","feature":"discovery","action":"homePlayback","parameters":
            {"kind":"inlinePodcast","track":{"trackId":"song","title":"Episode"}}}""")
        assertEquals(mapOf("kind" to "inlinePodcast"), (queue.target as SourceFeedTarget.Queue).parameters)
        fun route(count: Int): SourceFeedTarget {
            val fields = (1..count).joinToString(",") { "\"p$it\":\"ok\"" }
            return card("""{"kind":"route","route":"home","parameters":{$fields}}""").target
        }
        assertEquals(10, (route(10) as SourceFeedTarget.Route).parameters.size)
        assertEquals(SourceErrorCode.INVALID_RESPONSE, assertFailsWith<SourceException> { route(11) }.code)
    }

    @Test
    fun `api two sources serve typed pages, accounts and features`() = runBlocking {
        val root = Files.createTempDirectory("melux-source")
        val manager = install(root, PluginPackageFixtures.apiTwoManifest, PluginPackageFixtures.apiTwoScript)
        val provider = manager.provider("org.melux.test.typed")!!

        val tracks = provider.search("any", ContentType.TRACK)
        assertTrue(tracks.hasMore)
        assertEquals("1", tracks.nextCursor)

        val playlists = provider.search("any", ContentType.PLAYLIST)
        assertEquals("Playlist", (playlists.items.single() as io.github.lumine.melux.core.model.SourceItem.PlaylistItem).playlist.title)

        val playlist = provider.playlist(io.github.lumine.melux.core.model.PlaylistRef(provider.id, "p1"))
        assertEquals(1, playlist.trackCount)
        assertEquals(1, provider.playlistTracks(playlist.ref).items.size)

        assertNull(provider.account())
        val state = provider.invokeFeature("login", "sessionState").asJsonObject
        assertEquals(false, state.get("authenticated").asBoolean)

        // The feature call committed the session cookie, so the next read is authenticated.
        val authenticated = provider.invokeFeature("login", "sessionState").asJsonObject
        assertEquals(true, authenticated.get("authenticated").asBoolean)
        assertEquals("web", authenticated.get("kind").asString)
        assertEquals("42", provider.account()?.ref?.accountId?.value)

        val unsupported = assertFailsWith<SourceException> { provider.invokeFeature("login", "unknown") }
        assertEquals(SourceErrorCode.UNSUPPORTED, unsupported.code)
    }

    @Test
    fun `revision gates retire disabled and removed instances`() = runBlocking {
        val root = Files.createTempDirectory("melux-source")
        val manager = install(root, PluginPackageFixtures.apiOneManifest, PluginPackageFixtures.apiOneScript)
        val provider = manager.provider("org.melux.test.mock")!!
        assertEquals(SourceStatus.READY, provider.status)

        manager.setEnabled("org.melux.test.mock", enabled = false)
        assertEquals(SourceStatus.DISABLED, manager.provider("org.melux.test.mock")!!.status)
        val disabled = assertFailsWith<SourceException> {
            manager.provider("org.melux.test.mock")!!.search("mock", ContentType.TRACK)
        }
        assertEquals(SourceErrorCode.MISSING_PROVIDER, disabled.code)
        assertFailsWith<kotlinx.coroutines.CancellationException> { provider.search("mock", ContentType.TRACK) }
        assertFailsWith<kotlinx.coroutines.CancellationException> { provider.artwork("https://api.example.com/cover") }

        manager.uninstall("org.melux.test.mock")
        assertNull(manager.provider("org.melux.test.mock"))
        assertTrue(manager.installed.value.isEmpty())
    }

    @Test
    fun `reimport keeps configuration and storage`() = runBlocking {
        val root = Files.createTempDirectory("melux-source")
        val manager = install(root, PluginPackageFixtures.apiTwoManifest, PluginPackageFixtures.apiTwoScript)
        val file = root.resolve("package.meisource").toFile()

        manager.provider("org.melux.test.typed")!!.invokeFeature("login", "sessionState")
        manager.updateConfig("org.melux.test.typed", mapOf("cookie" to "configured"))
        manager.install(file)

        val provider = manager.provider("org.melux.test.typed")!!
        assertEquals(SourceStatus.READY, provider.status)
        assertTrue(provider.invokeFeature("login", "sessionState").asJsonObject.get("authenticated").asBoolean)
    }

    @Test
    fun `playback resolution supports quality ladder cursors, NO_STORE, and rejects unauthorized urls`() = runBlocking {
        val root = Files.createTempDirectory("melux-source-playback")
        val manifest = """
            {
              "id": "org.melux.test.playback",
              "name": "Playback Test Source",
              "author": "MeluX",
              "version": "1.0.0",
              "apiVersion": 2,
              "capabilities": ["catalog.track", "playback.resolve", "playback.qualities", "lyrics.get"],
              "permissions": {"network": ["api.example.com", "*.cdn.example.com"]}
            }
        """.trimIndent()
        val script = """
            globalThis.sourcePlugin = {
              'catalog.track'(p) { return { trackId: p.trackId, title: 'Track', artists: ['A'], durationMs: 1000 }; },
              'playback.qualities'(p) {
                if (!p.cursor) return { items: ['standard', 'exhigh'], nextCursor: 'page2' };
                return { items: ['exhigh', 'lossless', 'hires'] };
              },
              'playback.resolve'(p) {
                if (p.trackId === 'ladder') {
                  if (!p.cursor) return { nextCursor: 'step-2' };
                  return {
                    uri: 'https://m1.cdn.example.com/audio/ladder.flac',
                    quality: 'lossless',
                    mimeType: 'audio/flac',
                    contentLength: 1048576,
                    contentId: 'md5-ladder',
                    expiresAtMs: Date.now() + 600000,
                    cachePolicy: 'NO_STORE'
                  };
                }
                if (p.trackId === 'evil') {
                  return { uri: 'https://untrusted.other.net/steal.mp3', quality: 'exhigh' };
                }
                return {
                  uri: 'https://api.example.com/stream/' + p.trackId + '.mp3',
                  quality: p.quality || 'exhigh',
                  headers: { 'X-Trace': 'ok' },
                  mimeType: 'audio/mpeg',
                  cachePolicy: 'ALLOW'
                };
              },
              'lyrics.get'(p) {
                if (p.trackId === 'missing') return { error: 'NOT_FOUND' };
                if (p.trackId === 'none') return null;
                return { text: '[00:00.00]Hello', translation: '[00:00.00]你好', offsetMs: 100 };
              }
            };
        """.trimIndent()
        val provider = install(root, manifest, script).provider("org.melux.test.playback")!!

        assertTrue(SourceCapability.PLAYBACK_RESOLVE in provider.capabilities)
        assertTrue(SourceCapability.PLAYBACK_QUALITIES in provider.capabilities)
        assertTrue(SourceCapability.LYRICS_GET in provider.capabilities)

        // Paginated qualities deduplicated in order
        val qualities = provider.listQualities(TrackRef(provider.id, "ladder"))
        assertEquals(listOf("standard", "exhigh", "lossless", "hires"), qualities.map { it.id })

        // Quality ladder cursor hop + NO_STORE
        val ladderRef = TrackRef(provider.id, "ladder")
        val resolved = provider.resolvePlayback(ladderRef, PlaybackQuality.HIRES)
        assertEquals(ladderRef, resolved.trackRef)
        assertEquals(PlaybackQuality.LOSSLESS, resolved.selectedQuality)
        assertEquals("https://m1.cdn.example.com/audio/ladder.flac", resolved.resource.url)
        assertEquals(CachePolicy.NO_STORE, resolved.resource.cachePolicy)
        assertEquals(1_048_576L, resolved.resource.sizeBytes)
        assertTrue(resolved.resource.handle != null)

        // Unauthorized URL is rejected as INVALID_RESPONSE without breaking subsequent operations
        val rejected = assertFailsWith<SourceException> {
            provider.resolvePlayback(TrackRef(provider.id, "evil"), PlaybackQuality.EXHIGH)
        }
        assertEquals(SourceErrorCode.INVALID_RESPONSE, rejected.code)
        assertEquals(SourceStatus.READY, provider.status)

        val normal = provider.resolvePlayback(TrackRef(provider.id, "good"), PlaybackQuality.STANDARD)
        assertEquals("https://api.example.com/stream/good.mp3", normal.resource.url)
        assertEquals(PlaybackQuality.STANDARD, normal.selectedQuality)
        assertEquals(mapOf("X-Trace" to "ok"), normal.resource.headers)
        assertEquals(CachePolicy.ALLOW_CACHE, normal.resource.cachePolicy)

        // Lyrics resolution
        val lyrics = provider.getLyrics(ladderRef)
        assertEquals("[00:00.00]Hello", lyrics?.lrc)
        assertEquals("[00:00.00]你好", lyrics?.translatedLrc)
        assertEquals(LyricFormat.LRC, lyrics?.format)
        assertEquals(100L, lyrics?.offsetMs)
        assertEquals("Playback Test Source", lyrics?.sourceName)
        assertNull(provider.getLyrics(TrackRef(provider.id, "missing")))
        assertNull(provider.getLyrics(TrackRef(provider.id, "none")))
    }

    @Test
    fun `packaged asset audio resolves inside owning package and blocks traversal`() = runBlocking {
        val root = Files.createTempDirectory("melux-source-asset")
        val manifest = """
            {
              "id": "org.melux.test.asset",
              "name": "Asset Source",
              "author": "MeluX",
              "version": "1.0.0",
              "apiVersion": 1,
              "capabilities": ["catalog.track", "playback.resolve", "lyrics.get"]
            }
        """.trimIndent()
        val script = """
            globalThis.sourcePlugin = {
              'catalog.track'(p) { return { trackId: p.trackId, title: 'Tone', artists: ['SDK'], durationMs: 1000 }; },
              'playback.resolve'(p) {
                if (p.trackId === 'escape') return { uri: 'asset://../index.js', quality: 'standard' };
                if (p.trackId === 'missing') return { uri: 'asset://missing.wav', quality: 'standard' };
                return { uri: 'asset://tone.wav', quality: 'standard', mimeType: 'audio/wav' };
              },
              'lyrics.get'() { return { text: '[00:00.00]Tone' }; }
            };
        """.trimIndent()
        val manager = manager(root)
        val pkg = root.resolve("asset.meisource").toFile()
        pkg.writeBytes(
            PluginPackageFixtures.packageOf(
                manifest = manifest,
                script = script,
                assets = mapOf("tone.wav" to ByteArray(44) { 1 }),
            ),
        )
        manager.install(pkg)
        val provider = manager.provider("org.melux.test.asset")!!

        // API 1 without playback.qualities returns empty list instead of throwing
        assertTrue(provider.listQualities(TrackRef(provider.id, "tone")).isEmpty())

        val resolution = provider.resolvePlayback(TrackRef(provider.id, "tone"))
        assertTrue(resolution.resource.url.startsWith("file:"))
        assertEquals(44L, resolution.resource.sizeBytes)

        assertEquals(
            SourceErrorCode.INVALID_RESPONSE,
            assertFailsWith<SourceException> { provider.resolvePlayback(TrackRef(provider.id, "escape")) }.code,
        )
        assertEquals(
            SourceErrorCode.INVALID_RESPONSE,
            assertFailsWith<SourceException> { provider.resolvePlayback(TrackRef(provider.id, "missing")) }.code,
        )
        assertEquals("[00:00.00]Tone", provider.getLyrics(TrackRef(provider.id, "tone"))?.lrc)
    }
}
