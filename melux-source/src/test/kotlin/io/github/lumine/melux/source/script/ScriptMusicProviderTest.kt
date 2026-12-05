package io.github.lumine.melux.source.script

import io.github.lumine.melux.core.model.ContentType
import io.github.lumine.melux.core.model.SourceErrorCode
import io.github.lumine.melux.core.model.SourceException
import io.github.lumine.melux.core.model.SourceStatus
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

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
}
