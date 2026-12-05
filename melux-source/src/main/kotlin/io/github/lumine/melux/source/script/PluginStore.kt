package io.github.lumine.melux.source.script

import com.google.gson.Gson
import com.google.gson.JsonObject
import io.github.lumine.melux.core.model.SourceErrorCode
import io.github.lumine.melux.core.model.SourceException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.UUID

/** Host-owned per-instance state. Phase 3 moves the credential fields behind Windows DPAPI. */
data class PluginState(
    val enabled: Boolean = true,
    val config: Map<String, String> = emptyMap(),
    val storage: Map<String, String> = emptyMap(),
)

data class InstalledPlugin(
    val manifest: PluginManifest,
    val directory: Path,
    val state: PluginState,
)

/** Package files on disk. Import and update always replace a directory atomically. */
class PluginStore(val root: Path) {
    private val gson = Gson()

    init {
        Files.createDirectories(root)
        Files.newDirectoryStream(root, "*.install-*").use { stale ->
            stale.forEach { Files.walk(it).sorted(Comparator.reverseOrder()).forEach(Files::delete) }
        }
    }

    fun installed(): List<InstalledPlugin> = Files.newDirectoryStream(root).use { directories ->
        directories.filter { Files.isDirectory(it) && Files.isRegularFile(it.resolve(MANIFEST)) }
            .mapNotNull { directory ->
                runCatching {
                    val manifest = PluginManifest.parse(directory.resolve(MANIFEST).toFile().readText())
                    InstalledPlugin(manifest, directory, state(manifest.id))
                }.getOrNull()
            }
            .sortedBy { it.manifest.id }
    }

    fun install(pkg: MeisourcePackage): InstalledPlugin {
        val manifest = pkg.manifest
        val target = root.resolve(manifest.id)
        val previous = if (Files.isDirectory(target)) state(manifest.id) else PluginState()
        val staging = root.resolve("${manifest.id}.install-${UUID.randomUUID()}")
        Files.createDirectories(staging)
        try {
            staging.resolve(MANIFEST).toFile().writeText(pkg.manifestJson)
            staging.resolve(SCRIPT).toFile().writeText(pkg.script)
            pkg.license?.let { staging.resolve("LICENSE").toFile().writeText(it) }
            pkg.notice?.let { staging.resolve("NOTICE").toFile().writeText(it) }
            pkg.assets.forEach { (name, bytes) ->
                val asset = staging.resolve(name)
                Files.createDirectories(asset.parent)
                asset.toFile().writeBytes(bytes)
            }
            writeState(staging, previous)
            if (Files.exists(target)) {
                Files.walk(target).sorted(Comparator.reverseOrder()).forEach(Files::delete)
            }
            Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE)
        } catch (error: Exception) {
            runCatching { Files.walk(staging).sorted(Comparator.reverseOrder()).forEach(Files::delete) }
            throw SourceException(SourceErrorCode.PLUGIN, "Source installation failed", outcomeUnknown = true)
        }
        return InstalledPlugin(manifest, target, previous)
    }

    fun uninstall(packageId: String) {
        val target = root.resolve(packageId)
        if (!Files.isDirectory(target)) return
        Files.walk(target).sorted(Comparator.reverseOrder()).forEach(Files::delete)
    }

    fun state(packageId: String): PluginState {
        val file = root.resolve(packageId).resolve(STATE).toFile()
        if (!file.isFile) return PluginState()
        return runCatching {
            val raw = gson.fromJson(file.readText(), JsonObject::class.java)
            PluginState(
                enabled = raw.get("enabled")?.takeUnless { it.isJsonNull }?.asBoolean ?: true,
                config = raw.getAsJsonObject("config")?.entrySet()?.associate { it.key to it.value.asString }.orEmpty(),
                storage = raw.getAsJsonObject("storage")?.entrySet()?.associate { it.key to it.value.asString }.orEmpty(),
            )
        }.getOrDefault(PluginState())
    }

    fun saveState(packageId: String, state: PluginState) {
        val directory = root.resolve(packageId)
        if (!Files.isDirectory(directory)) return
        writeState(directory, state)
    }

    private fun writeState(directory: Path, state: PluginState) {
        val raw = JsonObject().apply {
            addProperty("enabled", state.enabled)
            add("config", gson.toJsonTree(state.config))
            add("storage", gson.toJsonTree(state.storage))
        }
        val temporary = directory.resolve("$STATE.tmp")
        temporary.toFile().writeText(gson.toJson(raw))
        Files.move(temporary, directory.resolve(STATE), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    private companion object {
        const val MANIFEST = "manifest.json"
        const val SCRIPT = "index.js"
        const val STATE = "state.json"
    }
}
