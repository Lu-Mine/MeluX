package io.github.lumine.melux.windows.data

import io.github.lumine.melux.source.script.InstallationIds
import io.github.lumine.melux.source.script.PluginStore
import io.github.lumine.melux.source.script.ScriptRuntime
import io.github.lumine.melux.source.script.SourceManager
import io.github.lumine.melux.source.script.HostDevice
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class BundledSourcesTest {
    @Test
    fun shippedPackageIsValidAndVerified() {
        val bytes = assertNotNull(BundledSources.neteaseBytes())
        assertEquals(BundledSources.NETEASE_SHA256, BundledSources.sha256(bytes))
        assertEquals(BundledSources.NETEASE_PACKAGE_ID, assertNotNull(BundledSources.netease()).packageId)
    }

    @Test
    fun provisioningInstallsBundledPackageOnce() = runBlocking {
        val root = Files.createTempDirectory("melux-bundled-test")
        try {
            val store = PluginStore(root.resolve("sources"))
            val manager = SourceManager(
                store = store,
                runtime = ScriptRuntime { id -> HostDevice(id, "test", "test", "test", "test", "test", 1, "test", "test") },
                installationIds = InstallationIds(root.resolve("ids")),
                artworkRoot = root.resolve("artwork"),
            )

            BundledSources.provision(manager)
            val first = manager.installed.value.single()
            assertEquals(BundledSources.NETEASE_PACKAGE_ID, first.manifest.id)
            val installed = store.installed().single()
            assertTrue(Files.isRegularFile(installed.directory.resolve(installed.manifest.entry)))
            assertEquals(SessionState(authenticated = false, kind = null), LoginService().sessionState(first))

            BundledSources.provision(manager)
            assertEquals(1, store.installed().size)
            assertTrue(Files.isRegularFile(root.resolve("sources/.bundled")))
        } finally {
            Files.walk(root).sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists)
        }
    }
}
