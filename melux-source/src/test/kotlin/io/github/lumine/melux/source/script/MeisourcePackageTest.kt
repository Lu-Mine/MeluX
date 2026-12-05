package io.github.lumine.melux.source.script

import io.github.lumine.melux.core.model.SourceErrorCode
import io.github.lumine.melux.core.model.SourceException
import io.github.lumine.melux.core.model.SourceStatus
import java.nio.file.Files
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class MeisourcePackageTest {
    @Test
    fun `accepts the documented package layout`() {
        val bytes = PluginPackageFixtures.packageOf(
            manifest = PluginPackageFixtures.apiOneManifest,
            script = PluginPackageFixtures.apiOneScript,
            assets = mapOf("tone.wav" to byteArrayOf(1, 2, 3)),
            extraEntries = mapOf("LICENSE" to "GPL-3.0".toByteArray()),
        )
        val pkg = MeisourcePackage.read(bytes)

        assertEquals("org.melux.test.mock", pkg.manifest.id)
        assertEquals(1, pkg.manifest.apiVersion)
        assertTrue(pkg.script.contains("sourcePlugin"))
        assertEquals("GPL-3.0", pkg.license)
        assertContentEquals(byteArrayOf(1, 2, 3), pkg.assets.getValue("assets/tone.wav"))
    }

    @Test
    fun `rejects unexpected entries`() {
        listOf(
            "assets/nested/tone.wav",
            "assets/tone.exe",
            "../escape.js",
            "index.mjs",
            "assets/tone.wav/../x.wav",
        ).forEach { name ->
            val bytes = PluginPackageFixtures.packageOf(
                manifest = PluginPackageFixtures.apiOneManifest,
                script = PluginPackageFixtures.apiOneScript,
                extraEntries = mapOf(name to byteArrayOf(1)),
            )
            val error = assertFailsWith<SourceException> { MeisourcePackage.read(bytes) }
            assertEquals(SourceErrorCode.INVALID_RESPONSE, error.code, name)
        }
    }

    @Test
    fun `rejects an oversized script`() {
        val bytes = PluginPackageFixtures.packageOf(
            manifest = PluginPackageFixtures.apiOneManifest,
            script = "x".repeat(MeisourcePackage.MAX_SCRIPT_BYTES + 1),
        )
        assertFailsWith<SourceException> { MeisourcePackage.read(bytes) }
    }

    private fun fixture(id: String = "org.melux.test.mock", script: String = "// old") = MeisourcePackage.read(
        PluginPackageFixtures.packageOf(PluginPackageFixtures.apiOneManifest.replace("org.melux.test.mock", id), script),
    )

    private fun withStore(test: (PluginStore) -> Unit) {
        val root = Files.createTempDirectory("melux-package-test")
        try {
            test(PluginStore(root))
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `file reader applies the same script limit`() = withStore { store ->
        val file = store.root.resolve("test.meisource").toFile()
        file.writeBytes(PluginPackageFixtures.packageOf(PluginPackageFixtures.apiOneManifest, "x".repeat(MeisourcePackage.MAX_SCRIPT_BYTES + 1)))
        assertEquals(SourceErrorCode.INVALID_RESPONSE, assertFailsWith<SourceException> { MeisourcePackage.read(file) }.code)
    }

    @Test
    fun `crash before publish restores old version and its state`() = withStore { store ->
        val installed = store.install(fixture())
        val id = installed.manifest.id
        val state = PluginState(enabled = false, config = mapOf("name" to "custom"), storage = mapOf("cookie" to "session"))
        store.saveState(id, state)
        val txn = Files.createDirectory(store.root.resolve(".install-$id"))
        Files.createDirectory(txn.resolve("new"))
        Files.move(installed.directory, txn.resolve("old"))
        val recovered = PluginStore(store.root).installed().single()
        assertEquals(state, recovered.state)
        assertEquals("// old", Files.readString(recovered.directory.resolve("index.js")))
        assertTrue(Files.notExists(txn))
    }

    @Test
    fun `crash after publish keeps replacement and collects old version and unfinished first install`() = withStore { store ->
        val installed = store.install(fixture())
        val id = installed.manifest.id
        val state = PluginState(storage = mapOf("cookie" to "session"))
        store.saveState(id, state)
        store.install(fixture(script = "// new"))
        val old = Files.createDirectories(store.root.resolve(".install-$id/old"))
        Files.writeString(old.resolve("index.js"), "// old")
        Files.createDirectories(store.root.resolve(".install-org.other/new"))
        Files.createDirectories(store.root.resolve(".removed-org.gone"))
        val recovered = PluginStore(store.root).installed().single()
        assertEquals(state, recovered.state)
        assertEquals("// new", Files.readString(recovered.directory.resolve("index.js")))
        assertEquals(listOf(id), store.root.toFile().list()!!.toList())
    }

    @Test
    fun `missing script and corrupt state do not disable unrelated providers`() = withStore { store ->
        val broken = store.install(fixture("org.broken"))
        val badState = store.install(fixture("org.corrupt"))
        val good = store.install(fixture("org.working"))
        Files.delete(broken.directory.resolve("index.js"))
        Files.writeString(badState.directory.resolve("state.json"), "not-json")
        val manager = SourceManager(store, ScriptRuntime { HostDevice.system("test") }, InstallationIds(store.root), store.root)
        assertEquals(listOf(good.manifest.id), manager.installed.value.map { it.id })
    }

    @Test
    fun `failed config change still retires the previous instance`() = withStore { store ->
        val installed = store.install(fixture())
        val id = installed.manifest.id
        val manager = SourceManager(store, ScriptRuntime { HostDevice.system("test") }, InstallationIds(store.root), store.root)
        val previous = manager.provider(id)!!
        val file = installed.directory.resolve("state.json")
        val valid = Files.readString(file)
        Files.writeString(file, "not-json")
        assertFailsWith<SourceException> { runBlocking { manager.updateConfig(id, mapOf("name" to "custom")) } }
        Files.writeString(file, valid)
        assertEquals(SourceStatus.DISABLED, previous.status)
        manager.reload()
        assertEquals(SourceStatus.READY, manager.provider(id)!!.status)
    }

    @Test
    fun `absent state defaults but invalid state is preserved through reads writes and updates`() = withStore { store ->
        val installed = store.install(fixture())
        val id = installed.manifest.id
        val file = installed.directory.resolve("state.json")
        Files.delete(file)
        assertEquals(PluginState(), store.state(id))
        for (invalid in listOf("", "{", "[]", "{\"enabled\":\"maybe\"}", "{\"storage\":{\"cookie\":42}}")) {
            Files.writeString(file, invalid)
            assertEquals(SourceErrorCode.PLUGIN, assertFailsWith<SourceException> { store.state(id) }.code)
            assertFailsWith<SourceException> { store.saveState(id, PluginState()) }
            assertFailsWith<SourceException> { store.install(fixture()) }
            assertEquals(invalid, Files.readString(file))
        }
    }

    @Test
    fun `concurrent writers publish one complete state and leave no temporary files`() = withStore { store ->
        val installed = store.install(fixture())
        val id = installed.manifest.id
        val pool = Executors.newFixedThreadPool(4)
        val states = (0 until 24).map { PluginState(config = mapOf("a" to "$it"), storage = mapOf("b" to "$it")) }
        try {
            pool.invokeAll(states.map { state -> Callable { store.saveState(id, state) } }).forEach { it.get() }
        } finally {
            pool.shutdownNow()
        }
        assertTrue(store.state(id) in states)
        assertEquals(setOf("state.json", "manifest.json", "index.js"), installed.directory.toFile().list()!!.toSet())
    }

    @Test
    fun `requires both manifest and script`() {
        val output = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(output).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("index.js"))
            zip.write("// no manifest".toByteArray())
            zip.closeEntry()
        }
        assertFailsWith<SourceException> { MeisourcePackage.read(output.toByteArray()) }
    }
}
