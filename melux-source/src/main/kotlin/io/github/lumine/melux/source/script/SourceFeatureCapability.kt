package io.github.lumine.melux.source.script

import com.google.gson.JsonElement
import com.google.gson.JsonObject

/** Shared feature screens depend on domain actions, never on platform objects or SDK classes. */
interface SourceFeatureCapability {
    val features: Map<String, Set<String>>

    /**
     * Runs one declared feature action. A plugin may answer with a host-effect envelope; Phase 1
     * supports the internal `source.continue` segment and rejects privileged effects.
     */
    suspend fun invokeFeature(feature: String, action: String, parameters: JsonObject = JsonObject()): JsonElement
}
