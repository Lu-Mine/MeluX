package io.github.lumine.melux.source.script

import io.github.lumine.melux.core.model.SourceErrorCode
import io.github.lumine.melux.core.model.SourceException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PluginManifestTest {
    @Test
    fun `defaults follow the package specification`() {
        val manifest = PluginManifest.parse(PluginPackageFixtures.apiOneManifest)

        assertEquals(manifest.id, manifest.providerId)
        assertEquals("index.js", manifest.entry)
        assertEquals(setOf("track"), manifest.searchTypes)
        assertEquals(30, manifest.catalogBatchSize)
        assertTrue(manifest.supported)
    }

    @Test
    fun `api one rejects api two declarations`() {
        val json = PluginPackageFixtures.apiOneManifest
            .replace("\"apiVersion\": 1", "\"apiVersion\": 1, \"features\": {\"login\": [\"sessionState\"]}")
        assertFailsWith<SourceException> { PluginManifest.parse(json) }
    }

    @Test
    fun `the reserved provider id stays with its own package`() {
        val json = PluginPackageFixtures.apiOneManifest.replace("org.melux.test.mock", "netease")
        assertFailsWith<SourceException> { PluginManifest.parse(json) }
    }

    @Test
    fun `network grants must be concrete or single-label wildcards`() {
        listOf("*.com", "*.co.uk", "example.com:443", "EXAMPLE.com", "localhost", "192.168.0.1", "*.example..com")
            .forEach { grant ->
                val json = PluginPackageFixtures.apiTwoManifest
                    .replace("\"network\": [\"api.example.com\"]", "\"network\": [\"$grant\"]")
                val error = assertFailsWith<SourceException> { PluginManifest.parse(json) }
                assertEquals(SourceErrorCode.PLUGIN, error.code, grant)
            }
    }

    @Test
    fun `link hosts must be covered by a network grant`() {
        val json = PluginPackageFixtures.apiTwoManifest
            .replace("\"feature.invoke\"]", "\"feature.invoke\", \"links.resolve\"]")
            .replace("\"sessionKeys\"", "\"linkHosts\": [\"other.example.com\"], \"sessionKeys\"")
        assertFailsWith<SourceException> { PluginManifest.parse(json) }
    }

    @Test
    fun `unknown capabilities are rejected`() {
        val json = PluginPackageFixtures.apiTwoManifest.replace("\"catalog.track\"", "\"catalog.unknown\"")
        assertFailsWith<SourceException> { PluginManifest.parse(json) }
    }
}
