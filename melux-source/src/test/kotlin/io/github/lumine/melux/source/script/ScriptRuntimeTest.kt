package io.github.lumine.melux.source.script

import com.google.gson.JsonObject
import io.github.lumine.melux.core.model.SourceErrorCode
import io.github.lumine.melux.core.model.SourceException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class ScriptRuntimeTest {
    private val runtime = ScriptRuntime { HostDevice.system("test-instance") }

    private val manifest = PluginManifest.parse(
        """
        {
          "id": "org.melux.test.runtime",
          "name": "Runtime Test",
          "author": "MeluX",
          "version": "1.0.0",
          "apiVersion": 2,
          "capabilities": ["catalog.search"],
          "permissions": {"network": ["api.example.com"], "storage": true},
          "searchTypes": ["track"]
        }
        """.trimIndent(),
    )

    private fun params(vararg pairs: Pair<String, String>) = JsonObject().apply {
        pairs.forEach { (key, value) -> addProperty(key, value) }
    }

    private suspend fun invoke(
        script: String,
        operation: String = "catalog.search",
        parameters: JsonObject = JsonObject(),
        storage: Map<String, String> = emptyMap(),
        readOnlyStorage: Boolean = false,
        request: suspend (JsonObject) -> JsonObject = { error("no request expected") },
    ) = runtime.invoke(
        script = script,
        manifest = manifest,
        operation = operation,
        params = parameters,
        configuration = emptyMap(),
        storage = storage,
        request = request,
        readOnlyStorage = readOnlyStorage,
    )

    @Test
    fun `follows the host request protocol`() = runBlocking {
        val script = """
            globalThis.sourcePlugin = {
              'catalog.search': function (params) {
                return {
                  request: { url: 'https://api.example.com/search', method: 'POST', body: JSON.stringify({ q: params.query }) },
                  state: { offset: params.offset }
                };
              },
              onResponse: function (operation, response, state) {
                return { items: [{ type: 'track', track: { trackId: '1', title: response.body, artists: [] } }], hasMore: false, state: state.offset };
              }
            };
        """.trimIndent()
        val frames = mutableListOf<JsonObject>()
        val invocation = invoke(
            script,
            parameters = params("query" to "melux", "offset" to "0"),
            request = { frame ->
                frames += frame
                JsonObject().apply {
                    addProperty("status", 200)
                    addProperty("body", "remote-title")
                }
            },
        )

        assertEquals(1, frames.size)
        assertEquals("https://api.example.com/search", frames.single().get("url").asString)
        val items = invocation.result.asJsonObject.getAsJsonArray("items")
        assertEquals("remote-title", items.single().asJsonObject.getAsJsonObject("track").get("title").asString)
        assertEquals("0", invocation.result.asJsonObject.get("state").asString)
    }

    @Test
    fun `returns committed storage and marks read-only calls`() = runBlocking {
        val writing = """
            globalThis.sourcePlugin = {
              'catalog.search': function (params, context) {
                return { result: { items: [], hasMore: false }, storage: { cookie: context.storage.cookie || 'first' } };
              }
            };
        """.trimIndent()
        val invocation = invoke(writing, storage = mapOf("cookie" to "existing"))
        assertEquals(mapOf("cookie" to "existing"), invocation.storage)

        val observing = """
            globalThis.sourcePlugin = {
              'catalog.search': function (params, context) {
                return { items: [], hasMore: false, readOnly: context.readOnlyStorage === true };
              }
            };
        """.trimIndent()
        assertTrue(invoke(observing, readOnlyStorage = true).result.asJsonObject.get("readOnly").asBoolean)
        assertEquals(false, invoke(observing).result.asJsonObject.get("readOnly").asBoolean)
    }

    @Test
    fun `rejects storage writes without the permission`() = runBlocking {
        val restricted = manifest.copy(permissions = manifest.permissions.copy(storage = false))
        val error = assertFailsWith<SourceException> {
            runtime.invoke(
                script = "globalThis.sourcePlugin = { 'catalog.search': function () { return { result: {}, storage: { a: 'b' } }; } };",
                manifest = restricted,
                operation = "catalog.search",
                params = JsonObject(),
                configuration = emptyMap(),
                storage = emptyMap(),
                request = { error("no request expected") },
            )
        }
        assertEquals(SourceErrorCode.PLUGIN, error.code)
    }

    @Test
    fun `maps plugin error envelopes and unsupported promises`() = runBlocking {
        val notFound = assertFailsWith<SourceException> {
            invoke("globalThis.sourcePlugin = { 'catalog.search': function () { return { error: 'NOT_FOUND' }; } };")
        }
        assertEquals(SourceErrorCode.NOT_FOUND, notFound.code)

        val promise = assertFailsWith<SourceException> {
            invoke("globalThis.sourcePlugin = { 'catalog.search': function () { return Promise.resolve({}); } };")
        }
        assertEquals(SourceErrorCode.INVALID_RESPONSE, promise.code)
    }

    @Test
    fun `bounds requests, results and evaluation time`() = runBlocking {
        var requests = 0
        val hopLimit = assertFailsWith<SourceException> {
            invoke(
                script = "globalThis.sourcePlugin = { 'catalog.search': function () { return { request: { url: 'https://api.example.com/x' } }; }, onResponse: function () { return { request: { url: 'https://api.example.com/x' } }; } };",
                request = {
                    requests++
                    JsonObject().apply { addProperty("status", 200) }
                },
            )
        }
        assertEquals(SourceErrorCode.PLUGIN, hopLimit.code)
        assertEquals(4, requests)

        val oversized = assertFailsWith<SourceException> {
            invoke("globalThis.sourcePlugin = { 'catalog.search': function () { return { items: [], blob: 'x'.repeat(300000) }; } };")
        }
        assertEquals(SourceErrorCode.INVALID_RESPONSE, oversized.code)

        val timeout = assertFailsWith<SourceException> {
            invoke("globalThis.sourcePlugin = { 'catalog.search': function () { while (true) {} } };")
        }
        assertEquals(SourceErrorCode.TIMEOUT, timeout.code)
    }

    @Test
    fun `a broken script fails the plugin instead of the host`() = runBlocking {
        val error = assertFailsWith<SourceException> { invoke("globalThis.sourcePlugin = {") }
        assertEquals(SourceErrorCode.PLUGIN, error.code)
    }

    @Test
    fun `context exposes bounded device facts and fresh entropy`() = runBlocking {
        val script = """
            globalThis.sourcePlugin = {
              'catalog.search': function (params, context) {
                return {
                  items: [], hasMore: false,
                  device: context.device.installationId,
                  entropy: context.secureRandomBase64.length,
                  apiVersion: context.apiVersion
                };
              }
            };
        """.trimIndent()
        val result = invoke(script).result.asJsonObject
        assertEquals("test-instance", result.get("device").asString)
        assertTrue(result.get("entropy").asInt in 340..344)
        assertEquals(2, result.get("apiVersion").asInt)
        assertNotNull(result.get("items"))
        assertNull(result.get("storage"))
    }
}
