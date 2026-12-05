package io.github.lumine.melux.source.script

import io.github.lumine.melux.core.model.SourceErrorCode
import io.github.lumine.melux.core.model.SourceException
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

/** The accepted contents of one `.meisource` package. Only `index.js` ever executes. */
class MeisourcePackage internal constructor(
    val manifestJson: String,
    val script: String,
    val license: String?,
    val notice: String?,
    val assets: Map<String, ByteArray>,
) {
    val manifest: PluginManifest by lazy { PluginManifest.parse(manifestJson) }

    companion object {
        const val MAX_ENTRIES = 64
        const val MAX_SCRIPT_BYTES = 256 * 1024
        const val MAX_TEXT_BYTES = 64 * 1024
        const val MAX_ASSET_BYTES = 4 * 1024 * 1024
        const val MAX_TOTAL_BYTES = 8 * 1024 * 1024

        private val assetPattern = Regex("assets/[A-Za-z0-9._-]+\\.(wav|mp3|flac|m4a|ogg|opus|aac)")
        private val textFiles = setOf("manifest.json", "index.js", "LICENSE", "NOTICE")

        fun read(file: File): MeisourcePackage {
            return try {
                read(Files.newInputStream(file.toPath()).buffered())
            } catch (_: NoSuchFileException) {
                throw SourceException(SourceErrorCode.NOT_FOUND, "Source package is missing")
            } catch (_: IOException) {
                throw SourceException(SourceErrorCode.INVALID_RESPONSE, "Unreadable source package")
            }
        }

        fun read(bytes: ByteArray): MeisourcePackage = try {
            read(bytes.inputStream())
        } catch (_: IOException) {
            invalid()
        }

        private fun read(input: InputStream): MeisourcePackage {
            val entries = LinkedHashMap<String, ByteArray>()
            var total = 0
            ZipInputStream(input).use { zip ->
                while (true) {
                    val entry: ZipEntry = zip.nextEntry ?: break
                    val name = entry.name
                    if (entries.size >= MAX_ENTRIES || entry.isDirectory || name in entries) invalid()
                    val limit = when {
                        name == "index.js" -> MAX_SCRIPT_BYTES
                        name in textFiles -> MAX_TEXT_BYTES
                        assetPattern.matches(name) -> MAX_ASSET_BYTES
                        else -> invalid()
                    }
                    val content = zip.readBounded(minOf(limit, MAX_TOTAL_BYTES - total))
                    total += content.size
                    entries[name] = content
                }
            }
            val manifestJson = entries["manifest.json"]?.toString(Charsets.UTF_8) ?: invalid()
            val script = entries["index.js"]?.toString(Charsets.UTF_8) ?: invalid()
            return MeisourcePackage(
                manifestJson = manifestJson,
                script = script,
                license = entries["LICENSE"]?.toString(Charsets.UTF_8),
                notice = entries["NOTICE"]?.toString(Charsets.UTF_8),
                assets = entries.filterKeys { it.startsWith("assets/") },
            )
        }

        private fun ZipInputStream.readBounded(limit: Int): ByteArray {
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val count = read(buffer)
                if (count < 0) break
                if (output.size() + count > limit) invalid()
                output.write(buffer, 0, count)
            }
            return output.toByteArray()
        }

        private fun invalid(): Nothing =
            throw SourceException(SourceErrorCode.INVALID_RESPONSE, "Invalid source package")
    }
}
