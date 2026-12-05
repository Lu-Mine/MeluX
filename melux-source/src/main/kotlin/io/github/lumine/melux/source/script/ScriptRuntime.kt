package io.github.lumine.melux.source.script

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.lumine.melux.core.model.SourceErrorCode
import io.github.lumine.melux.core.model.SourceException
import java.security.SecureRandom
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout

data class ScriptInvocation(val result: JsonElement, val storage: Map<String, String>? = null)

/**
 * Runs one plugin operation: load the script, call the entry point, follow the host request
 * protocol and hand the final JSON envelope back to the host.
 */
class ScriptRuntime(private val device: (String) -> HostDevice) {
    private val gson = Gson()
    private val entropy = SecureRandom()

    suspend fun invoke(
        script: String,
        manifest: PluginManifest,
        operation: String,
        params: JsonObject,
        configuration: Map<String, String>,
        storage: Map<String, String>,
        request: suspend (JsonObject) -> JsonObject,
        verifiedUserId: String? = null,
        readOnlyStorage: Boolean = false,
        ensureCurrent: () -> Unit = {},
    ): ScriptInvocation {
        ensureCurrent()
        if (!manifest.supported) throw SourceException(SourceErrorCode.UNSUPPORTED, "Unsupported source API version")
        if (params.has("\$continuation") && params.toString().toByteArray(Charsets.UTF_8).size > MAX_RESULT_BYTES) {
            throw SourceException(SourceErrorCode.INVALID_RESPONSE, "Source continuation parameters exceeded their limit")
        }
        val resultLimit = scriptResultLimit(manifest, operation, params)
        var phase = Phase.LOAD
        try {
            return withTimeout(OPERATION_TIMEOUT_MS) {
                SourceIsolate.withIsolate { isolate ->
                    ensureCurrent()
                    isolate.evaluate(script + "\n;'loaded';", manifest.entry, resultLimit)
                    val context = newContext(manifest, configuration, storage, verifiedUserId, readOnlyStorage)
                    var response: JsonObject? = null
                    var state: JsonElement? = null
                    repeat(MAX_HOPS) { hop ->
                        ensureCurrent()
                        context.addProperty(
                            "secureRandomBase64",
                            Base64.getEncoder().encodeToString(ByteArray(SECURE_RANDOM_BYTES).also(entropy::nextBytes)),
                        )
                        val expression = if (response == null) {
                            "__p[${gson.toJson(operation)}]($params,$context)"
                        } else {
                            "__p.onResponse(${gson.toJson(operation)},$response,${state ?: "null"},$context)"
                        }
                        phase = Phase.OPERATION
                        val raw = isolate.evaluate(invocationSource(expression), "operation.js", resultLimit)
                        phase = Phase.RESULT
                        val result = parseScriptResult(raw, resultLimit)
                        val envelope = result.takeIf(JsonElement::isJsonObject)?.asJsonObject
                        if (envelope?.has("request") == true) {
                            if (hop == MAX_HOPS - 1) {
                                throw SourceException(SourceErrorCode.PLUGIN, "Source request limit exceeded")
                            }
                            val frame = envelope.getAsJsonObject("request")
                            val recovery = frame.get("errorResponse")?.let {
                                if (!it.isJsonPrimitive || !it.asJsonPrimitive.isBoolean) {
                                    throw SourceException(SourceErrorCode.INVALID_RESPONSE)
                                }
                                it.asBoolean
                            } ?: false
                            phase = Phase.REQUEST
                            response = try {
                                request(frame)
                            } catch (error: SourceException) {
                                scriptErrorResponse(error, recovery) ?: throw error
                            }
                            state = envelope.get("state")
                        } else {
                            if (envelope?.has("error") == true) {
                                val code = runCatching { SourceErrorCode.valueOf(envelope.get("error").asString) }
                                    .getOrDefault(SourceErrorCode.PLUGIN)
                                throw SourceException(code)
                            }
                            val updated = envelope?.getAsJsonObject("storage")?.let { values ->
                                if (!manifest.permissions.storage) throw SourceException(SourceErrorCode.PLUGIN)
                                if (values.size() > MAX_STORAGE_KEYS || values.toString().toByteArray().size > MAX_STORAGE_BYTES) {
                                    throw SourceException(SourceErrorCode.INVALID_RESPONSE, "Source storage limit exceeded")
                                }
                                values.entrySet().associate { (key, value) ->
                                    if (!value.isJsonPrimitive || !value.asJsonPrimitive.isString) {
                                        throw SourceException(SourceErrorCode.INVALID_RESPONSE)
                                    }
                                    key to value.asString
                                }.also {
                                    if (readOnlyStorage && it != storage) throw SourceException(SourceErrorCode.INVALID_RESPONSE)
                                }
                            }
                            ensureCurrent()
                            return@withIsolate ScriptInvocation(envelope?.get("result") ?: result, updated.takeUnless { readOnlyStorage })
                        }
                    }
                    throw SourceException(SourceErrorCode.PLUGIN, "Source request limit exceeded")
                }
            }
        } catch (timeout: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            ensureCurrent()
            throw SourceException(SourceErrorCode.TIMEOUT)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: SourceException) {
            ensureCurrent()
            throw error
        } catch (error: Exception) {
            ensureCurrent()
            throw when (error) {
                is SourceEvaluationTimeoutException -> SourceException(SourceErrorCode.TIMEOUT)
                is SourceResultTooLargeException -> SourceException(SourceErrorCode.INVALID_RESPONSE)
                is SourceEvaluationFailedException -> when (phase) {
                    Phase.LOAD -> SourceException(SourceErrorCode.PLUGIN)
                    else -> SourceException(SourceErrorCode.INVALID_RESPONSE)
                }
                else -> SourceException(SourceErrorCode.INVALID_RESPONSE)
            }
        }
    }

    private fun newContext(
        manifest: PluginManifest,
        configuration: Map<String, String>,
        storage: Map<String, String>,
        verifiedUserId: String?,
        readOnlyStorage: Boolean,
    ): JsonObject = JsonObject().apply {
        add("account", JsonObject().apply { verifiedUserId?.let { addProperty("userId", it) } })
        addProperty("apiVersion", manifest.apiVersion)
        if (readOnlyStorage) addProperty("readOnlyStorage", true)
        add("config", gson.toJsonTree(configuration))
        add("storage", gson.toJsonTree(storage.takeIf { manifest.permissions.storage }.orEmpty()))
        add("device", gson.toJsonTree(device(manifest.instanceId)))
    }

    private fun invocationSource(expression: String): String = """
        (function(){
            "use strict";
            const __p = typeof sourcePlugin !== "undefined" ? sourcePlugin : globalThis.sourcePlugin;
            if (!__p) throw new Error("Missing sourcePlugin");
            const __r = $expression;
            if (__r && typeof __r.then === "function") throw new Error("Use the host request protocol");
            return JSON.stringify(__r === undefined ? null : __r);
        })()
    """.trimIndent()

    private enum class Phase { LOAD, OPERATION, RESULT, REQUEST }

    companion object {
        const val MAX_HEAP_BYTES = 32L * 1024 * 1024
        const val MAX_STACK_BYTES = 1024L * 1024
        const val MAX_RESULT_BYTES = 256 * 1024
        const val MAX_CATALOG_RESULT_BYTES = 2 * 1024 * 1024
        const val EVALUATION_TIMEOUT_MS = 3_000L
        const val OPERATION_TIMEOUT_MS = 20_000L
        const val SECURE_RANDOM_BYTES = 256
        private const val MAX_HOPS = 5
        private const val MAX_STORAGE_KEYS = 64
        private const val MAX_STORAGE_BYTES = 64 * 1024
    }
}

internal fun scriptResultLimit(manifest: PluginManifest, operation: String, parameters: JsonObject): Int {
    val bulk = operation in manifest.capabilities && (
        operation == "playlist.get" || operation == "album.get" || operation == "catalog.tracks" ||
            operation == "library.likedTracks" && parameters.get("metadataOnly")?.let {
                it.isJsonPrimitive && it.asJsonPrimitive.isBoolean && it.asBoolean
            } == true
        )
    return if (bulk) ScriptRuntime.MAX_CATALOG_RESULT_BYTES else ScriptRuntime.MAX_RESULT_BYTES
}

internal fun parseScriptResult(raw: String, maximumBytes: Int = ScriptRuntime.MAX_RESULT_BYTES): JsonElement {
    if (maximumBytes != ScriptRuntime.MAX_RESULT_BYTES && maximumBytes != ScriptRuntime.MAX_CATALOG_RESULT_BYTES) {
        throw SourceException(SourceErrorCode.INVALID_RESPONSE)
    }
    val size = raw.toByteArray(Charsets.UTF_8).size
    if (size > maximumBytes) throw SourceException(SourceErrorCode.INVALID_RESPONSE)
    val result = JsonParser.parseString(raw)
    val envelope = result.takeIf(JsonElement::isJsonObject)?.asJsonObject
    val returned = envelope?.get("result") ?: result
    val hostEffect = returned.takeIf(JsonElement::isJsonObject)?.asJsonObject?.has("hostEffect") == true
    if ((envelope?.has("request") == true || hostEffect) && size > ScriptRuntime.MAX_RESULT_BYTES) {
        throw SourceException(SourceErrorCode.INVALID_RESPONSE)
    }
    if (envelope?.get("request")?.takeIf { it.isJsonObject }?.asJsonObject?.has("cache") == true) {
        throw SourceException(SourceErrorCode.INVALID_RESPONSE)
    }
    for (key in listOf("state", "storage")) envelope?.get(key)?.let { state -> boundedJson(state) }
    return result
}

private fun boundedJson(value: JsonElement) {
    val pending = ArrayDeque<Pair<JsonElement, Int>>()
    pending.add(value to 0)
    var nodes = 0
    while (pending.isNotEmpty()) {
        val (current, depth) = pending.removeLast()
        if (depth > 64 || ++nodes > 65_536) throw SourceException(SourceErrorCode.INVALID_RESPONSE)
        if (current.isJsonObject) current.asJsonObject.entrySet().forEach { pending.add(it.value to depth + 1) }
        else if (current.isJsonArray) current.asJsonArray.forEach { pending.add(it to depth + 1) }
    }
    if (value.toString().toByteArray(Charsets.UTF_8).size > 65_536) throw SourceException(SourceErrorCode.INVALID_RESPONSE)
}

/** `errorResponse` lets a plugin recover from transport failures instead of failing the operation. */
internal fun scriptErrorResponse(error: SourceException, allowed: Boolean): JsonObject? {
    if (!allowed) return null
    val code = when {
        error is SourceResponseSizeException -> "RESPONSE_TOO_LARGE"
        error.code in setOf(SourceErrorCode.NETWORK, SourceErrorCode.TIMEOUT) -> error.code.name
        else -> return null
    }
    return JsonObject().apply {
        addProperty("status", 0)
        addProperty("body", "")
        addProperty("error", code)
    }
}
