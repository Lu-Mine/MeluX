package io.github.lumine.melux.source.script

import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A first-run package the host ships, verified by digest before it is installed. */
class BundledSource(val packageId: String, val bytes: ByteArray, val sha256: String)

/** Owns installed packages, their revision gates and the providers built from them. */
class SourceManager(
    private val store: PluginStore,
    private val runtime: ScriptRuntime,
    private val installationIds: InstallationIds,
    private val artworkRoot: Path,
) {
    private val mutex = Mutex()
    private val generations = ConcurrentHashMap<String, Long>()
    private val providers = MutableStateFlow<List<ScriptMusicProvider>>(emptyList())

    val installed: StateFlow<List<ScriptMusicProvider>> = providers.asStateFlow()

    init {
        reload()
    }

    fun provider(providerId: String): ScriptMusicProvider? = providers.value.firstOrNull { it.id == providerId }

    fun reload() {
        providers.value = store.installed().map(::create)
    }

    suspend fun install(file: File): PluginManifest = mutex.withLock {
        val installed = store.install(MeisourcePackage.read(file))
        retire(installed.manifest.id)
        reload()
        installed.manifest
    }

    suspend fun uninstall(packageId: String) = mutex.withLock {
        store.uninstall(packageId)
        markBundled(packageId, removed = true)
        retire(packageId)
        reload()
    }

    suspend fun setEnabled(packageId: String, enabled: Boolean) = mutex.withLock {
        store.saveState(packageId, store.state(packageId).copy(enabled = enabled))
        retire(packageId)
        reload()
    }

    suspend fun updateConfig(packageId: String, config: Map<String, String>) = mutex.withLock {
        store.saveState(packageId, store.state(packageId).copy(config = config))
        retire(packageId)
        reload()
    }

    /** Installs a shipped package once; a later explicit removal is never undone. */
    suspend fun provisionBundled(bundled: BundledSource) = mutex.withLock {
        if (bundledMarker().read().any { it == "installed:${bundled.packageId}" || it == "removed:${bundled.packageId}" }) {
            return@withLock
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(bundled.bytes).joinToString("") { "%02x".format(it) }
        if (digest != bundled.sha256) return@withLock
        if (store.installed().none { it.manifest.id == bundled.packageId }) {
            store.install(MeisourcePackage.read(bundled.bytes))
            retire(bundled.packageId)
            reload()
        }
        markBundled(bundled.packageId, removed = false)
    }

    private fun create(installed: InstalledPlugin): ScriptMusicProvider {
        val packageId = installed.manifest.id
        val generation = generations.getOrDefault(packageId, 0L)
        return ScriptMusicProvider(
            manifest = installed.manifest,
            script = installed.directory.resolve(installed.manifest.entry).toFile().readText(),
            runtime = runtime,
            network = ScriptNetworkPolicy(
                domains = installed.manifest.permissions.network,
                nativeSdks = installed.manifest.permissions.nativeSdks,
            ),
            state = { store.state(packageId) },
            saveState = { store.saveState(packageId, it) },
            isCurrent = { generations.getOrDefault(packageId, 0L) == generation },
            artworkDirectory = artworkRoot.resolve(packageId).toFile(),
        )
    }

    private fun retire(packageId: String) {
        generations.merge(packageId, 1L, Long::plus)
    }

    private fun bundledMarker(): Path = store.root.resolve(".bundled")

    private fun Path.read(): List<String> = if (Files.isRegularFile(this)) Files.readAllLines(this) else emptyList()

    private fun markBundled(packageId: String, removed: Boolean) {
        val marker = bundledMarker()
        val existing = marker.read()
        if (removed && "installed:$packageId" !in existing) return
        val entries = existing.filterNot { it.endsWith(":$packageId") } + "${if (removed) "removed" else "installed"}:$packageId"
        val temporary = marker.resolveSibling("${marker.fileName}.tmp")
        Files.write(temporary, entries)
        Files.move(temporary, marker, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
}
