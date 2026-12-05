package io.github.lumine.melux.source.script

import io.github.lumine.melux.core.model.SourceErrorCode
import io.github.lumine.melux.core.model.SourceException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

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
