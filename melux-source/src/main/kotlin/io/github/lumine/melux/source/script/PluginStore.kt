package io.github.lumine.melux.source.script

import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.Strictness
import io.github.lumine.melux.core.model.SourceErrorCode
import io.github.lumine.melux.core.model.SourceException
import java.io.IOException
import java.nio.file.DirectoryIteratorException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.attribute.BasicFileAttributes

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

/** The host owns one store per package root. Directory renames journal each replacement. */
class PluginStore(val root: Path) {
    private val gson = GsonBuilder().setStrictness(Strictness.STRICT).create()

    init {
        disk {
            Files.createDirectories(root)
            Files.newDirectoryStream(root).use { it.toList() }.forEach { path ->
                val name = path.fileName.toString()
                if (name.startsWith(TXN)) {
                    val id = name.removePrefix(TXN)
                    if (ID.matches(id)) recover(id)
                } else if (name.startsWith(REMOVED) && ID.matches(name.removePrefix(REMOVED))) {
                    deleteTree(path)
                } else {
                    // Older hosts used a name that could also be a valid package ID.
                    val legacy = LEGACY_STAGE.matchEntire(name) ?: return@forEach
                    if (manifestAt(path)?.id == legacy.groupValues[1]) deleteTree(path)
                }
            }
        }
    }

    @Synchronized
    fun installed(): List<InstalledPlugin> = disk {
        Files.newDirectoryStream(root).use { directories ->
            directories.mapNotNull { directory ->
                val id = directory.fileName.toString()
                if (!ID.matches(id) || !Files.isRegularFile(directory.resolve(SCRIPT), NOFOLLOW_LINKS)) return@mapNotNull null
                val manifest = manifestAt(directory) ?: return@mapNotNull null
                if (id != manifest.id) return@mapNotNull null
                try {
                    InstalledPlugin(manifest, directory, state(id))
                } catch (_: SourceException) {
                    // Keep unreadable state intact; direct access or reinstall reports the error.
                    null
                }
            }.sortedBy { it.manifest.id }
        }
    }

    private fun manifestAt(directory: Path): PluginManifest? = try {
        if (Files.isDirectory(directory, NOFOLLOW_LINKS) && Files.isRegularFile(directory.resolve(MANIFEST), NOFOLLOW_LINKS)) {
            PluginManifest.parse(Files.readString(directory.resolve(MANIFEST)))
        } else null
    } catch (_: SourceException) {
        null
    } catch (_: IOException) {
        null
    }

    @Synchronized
    fun install(pkg: MeisourcePackage): InstalledPlugin = disk {
        val manifest = pkg.manifest
        val id = manifest.id
        val target = directory(id)
        recover(id)
        val previous = state(id)
        val txn = Files.createDirectory(root.resolve("$TXN$id"))
        try {
            val staging = Files.createDirectory(txn.resolve("new"))
            Files.writeString(staging.resolve(MANIFEST), pkg.manifestJson)
            Files.writeString(staging.resolve(SCRIPT), pkg.script)
            pkg.license?.let { Files.writeString(staging.resolve("LICENSE"), it) }
            pkg.notice?.let { Files.writeString(staging.resolve("NOTICE"), it) }
            pkg.assets.forEach { (name, bytes) ->
                val asset = staging.resolve(name)
                Files.createDirectories(asset.parent)
                Files.write(asset, bytes)
            }
            writeState(staging, previous)
            if (!Files.notExists(target, NOFOLLOW_LINKS)) Files.move(target, txn.resolve("old"), ATOMIC_MOVE)
            // Commit point. Both renames have absent destinations, as required on Windows.
            Files.move(staging, target, ATOMIC_MOVE)
        } finally {
            recover(id)
        }
        InstalledPlugin(manifest, target, previous)
    }

    private fun recover(id: String) {
        val txn = root.resolve("$TXN$id")
        if (Files.notExists(txn, NOFOLLOW_LINKS)) return
        if (!Files.isDirectory(txn, NOFOLLOW_LINKS)) throw IOException()
        val old = txn.resolve("old")
        val target = directory(id)
        if (Files.notExists(target, NOFOLLOW_LINKS) && !Files.notExists(old, NOFOLLOW_LINKS)) {
            Files.move(old, target, ATOMIC_MOVE)
        } else if (!Files.exists(target, NOFOLLOW_LINKS) && !Files.notExists(target, NOFOLLOW_LINKS)) {
            throw IOException() // Do not discard the backup if the target cannot be inspected.
        }
        deleteTree(txn)
    }

    @Synchronized
    fun uninstall(packageId: String) = disk {
        val target = directory(packageId)
        recover(packageId)
        val removed = root.resolve("$REMOVED$packageId")
        deleteTree(removed)
        if (!Files.notExists(target, NOFOLLOW_LINKS)) {
            Files.move(target, removed, ATOMIC_MOVE)
            deleteTree(removed)
        }
    }

    @Synchronized
    fun state(packageId: String): PluginState = disk {
        val file = directory(packageId).resolve(STATE)
        val text = try {
            Files.readString(file)
        } catch (_: NoSuchFileException) {
            return@disk PluginState()
        }
        try {
            val raw = gson.fromJson(text, JsonObject::class.java) ?: invalidState()
            fun strings(key: String): Map<String, String> {
                val value = raw.get(key) ?: return emptyMap()
                if (!value.isJsonObject) invalidState()
                return value.asJsonObject.entrySet().associate { (name, entry) ->
                    if (!entry.isJsonPrimitive || !entry.asJsonPrimitive.isString) invalidState()
                    name to entry.asString
                }
            }
            val enabled = raw.get("enabled")?.let {
                if (!it.isJsonPrimitive || !it.asJsonPrimitive.isBoolean) invalidState()
                it.asBoolean
            } ?: true
            PluginState(enabled, strings("config"), strings("storage"))
        } catch (_: JsonParseException) {
            invalidState()
        }
    }

    @Synchronized
    fun saveState(packageId: String, state: PluginState) = disk {
        val target = directory(packageId)
        if (!Files.isDirectory(target, NOFOLLOW_LINKS)) throw SourceException(SourceErrorCode.NOT_FOUND, "Source is missing")
        state(packageId) // Never overwrite unreadable configuration or credentials.
        writeState(target, state)
    }

    private fun writeState(directory: Path, state: PluginState) {
        val temporary = Files.createTempFile(directory, ".$STATE-", ".tmp")
        try {
            Files.writeString(temporary, gson.toJson(state))
            Files.move(temporary, directory.resolve(STATE), REPLACE_EXISTING, ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private fun directory(id: String): Path {
        if (!ID.matches(id)) throw SourceException(SourceErrorCode.NOT_FOUND, "Invalid source ID")
        return root.resolve(id)
    }

    private fun deleteTree(path: Path) {
        if (Files.notExists(path, NOFOLLOW_LINKS)) return
        Files.walkFileTree(path, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                Files.delete(file)
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                if (exc != null) throw exc
                Files.delete(dir)
                return FileVisitResult.CONTINUE
            }
        })
    }

    private inline fun <T> disk(operation: () -> T): T = try {
        operation()
    } catch (_: IOException) {
        throw SourceException(SourceErrorCode.PLUGIN, "Source files could not be accessed")
    } catch (_: DirectoryIteratorException) {
        throw SourceException(SourceErrorCode.PLUGIN, "Source files could not be accessed")
    }

    private fun invalidState(): Nothing = throw SourceException(SourceErrorCode.PLUGIN, "Source state is invalid; file preserved")

    private companion object {
        val ID = Regex("[a-z][a-z0-9._-]{2,79}")
        val LEGACY_STAGE = Regex("($ID)\\.install-[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")
        const val TXN = ".install-"
        const val REMOVED = ".removed-"
        const val MANIFEST = "manifest.json"
        const val SCRIPT = "index.js"
        const val STATE = "state.json"
    }
}
