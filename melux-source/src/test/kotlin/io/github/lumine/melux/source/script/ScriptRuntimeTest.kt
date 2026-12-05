package io.github.lumine.melux.source.script

import com.google.gson.JsonObject
import io.github.lumine.melux.core.model.SourceErrorCode
import io.github.lumine.melux.core.model.SourceException
import java.nio.file.Files
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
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

        val readOnlyError = assertFailsWith<SourceException> { invoke(writing, readOnlyStorage = true) }
        assertEquals(SourceErrorCode.INVALID_RESPONSE, readOnlyError.code)
        assertNull(invoke(writing, storage = mapOf("cookie" to "existing"), readOnlyStorage = true).storage)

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
    fun `heap exhaustion during a loaded operation fails the plugin`() = runBlocking {
        val error = assertFailsWith<SourceException> {
            invoke("globalThis.sourcePlugin = { 'catalog.search'() { return new ArrayBuffer(40 * 1024 * 1024); } }")
        }
        assertEquals(SourceErrorCode.PLUGIN, error.code)
    }

    @Test
    fun `rejects cache requests and oversized continuation parameters before dispatch`() = runBlocking {
        val script = "globalThis.sourcePlugin = { 'catalog.search'() { return { request: { cache: false } }; } }"
        val error = assertFailsWith<SourceException> { invoke(script) }
        assertEquals(SourceErrorCode.INVALID_RESPONSE, error.code)

        val continued = params("padding" to "界".repeat(90_000), "\$continuation" to "state")
        val oversized = assertFailsWith<SourceException> {
            invoke("globalThis.sourcePlugin = { 'catalog.search'() { return true; } }", parameters = continued)
        }
        assertEquals(SourceErrorCode.INVALID_RESPONSE, oversized.code)
    }

    @Test
    fun `separate runtime instances share four isolate slots and release them on cancellation`() = runBlocking {
        val admitted = Channel<Int>(Channel.UNLIMITED)
        val release = CompletableDeferred<Unit>()
        val script = "globalThis.sourcePlugin = { 'catalog.search'() { return { request: {} }; }, onResponse() { return true; } }"
        val calls = (1..5).map { id ->
            async(start = CoroutineStart.UNDISPATCHED) {
                ScriptRuntime { HostDevice.system(id.toString()) }.invoke(
                    script, manifest, "catalog.search", JsonObject(), emptyMap(), emptyMap(),
                    request = {
                        admitted.send(id)
                        release.await()
                        JsonObject()
                    },
                )
            }
        }
        val active = List(4) { admitted.receive() }
        assertTrue(admitted.tryReceive().isFailure)
        calls[active.first() - 1].cancel()
        assertTrue(admitted.receive() !in active)
        release.complete(Unit)
        calls.filterNot { it.isCancelled }.forEach { assertTrue(it.await().result.asBoolean) }
    }

    @Test
    fun `codec validation failures survive asynchronous OkHttp dispatch`() = runBlocking {
        val policy = ScriptNetworkPolicy(listOf("api.example.com"), setOf("netease.transport"))
        val frame = params("url" to "https://api.example.com/", "sdk" to "netease.transport").apply {
            add("sdkConfig", params("mode" to "invalid"))
        }
        val error = assertFailsWith<SourceException> { policy.request(frame) }
        assertEquals(SourceErrorCode.INVALID_RESPONSE, error.code)
        assertNull(scriptErrorResponse(error, allowed = true))
        assertEquals("RESPONSE_TOO_LARGE", scriptErrorResponse(SourceResponseSizeException(), true)?.get("error")?.asString)
    }

    @Test
    fun `a broken script fails the plugin instead of the host`() = runBlocking {
        val error = assertFailsWith<SourceException> { invoke("globalThis.sourcePlugin = {") }
        assertEquals(SourceErrorCode.PLUGIN, error.code)
    }

    @Test
    fun `first access persists one installation ID per source across concurrent managers`() = runBlocking {
        val directory = Files.createTempDirectory("melux-installation-ids")
        try {
            val start = CompletableDeferred<Unit>()
            val calls = List(16) {
                async(Dispatchers.IO) {
                    val manager = InstallationIds(directory)
                    start.await()
                    manager.of("alpha")
                }
            }
            start.complete(Unit)
            val id = calls.awaitAll().distinct().single()
            assertEquals(id, UUID.fromString(id).toString())
            val reopened = InstallationIds(directory)
            assertEquals(id, reopened.of("alpha"))
            assertNotEquals(id, reopened.of("beta"))
            assertEquals("melux", HostDevice.system(id).processName)
        } finally {
            directory.toFile().deleteRecursively()
        }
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
