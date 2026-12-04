/*
 * Copyright 2025 Kyant
 * Copyright 2026 Glasmio contributors
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Skiko/Skia RuntimeEffect & RuntimeShaderBuilder backend replacing Android android.graphics.RuntimeShader.
 */

package io.github.lumine.melux.glasmio.render

import androidx.compose.ui.graphics.Color
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import org.jetbrains.skia.Shader
import java.util.concurrent.ConcurrentHashMap

/**
 * Process-wide compiled SkSL [RuntimeEffect] cache.
 * Compiling SkSL to GPU pipeline IR is done once per unique shader source string.
 */
object SkikoRuntimeEffectCache {
    private val effects = ConcurrentHashMap<String, RuntimeEffect>()

    fun compile(source: String): RuntimeEffect =
        effects.computeIfAbsent(source) { code ->
            RuntimeEffect.makeForShader(code)
        }

    fun compiledCount(): Int = effects.size
}

/**
 * Clean Skiko Desktop replacement for Glasmio's RuntimeShader interface.
 * Wraps a compiled Skia [RuntimeEffect] and mutable [RuntimeShaderBuilder].
 */
class SkikoRuntimeShader(
    val effect: RuntimeEffect,
) {
    val builder: RuntimeShaderBuilder = RuntimeShaderBuilder(effect)

    constructor(skslSource: String) : this(SkikoRuntimeEffectCache.compile(skslSource))

    fun setFloatUniform(name: String, value: Float) {
        builder.uniform(name, value)
    }

    fun setFloatUniform(name: String, v1: Float, v2: Float) {
        builder.uniform(name, v1, v2)
    }

    fun setFloatUniform(name: String, v1: Float, v2: Float, v3: Float) {
        builder.uniform(name, v1, v2, v3)
    }

    fun setFloatUniform(name: String, v1: Float, v2: Float, v3: Float, v4: Float) {
        builder.uniform(name, v1, v2, v3, v4)
    }

    fun setFloatUniform(name: String, values: FloatArray) {
        builder.uniform(name, values)
    }

    fun setIntUniform(name: String, value: Int) {
        builder.uniform(name, value)
    }

    fun setIntUniform(name: String, v1: Int, v2: Int) {
        builder.uniform(name, v1, v2)
    }

    fun setIntUniform(name: String, v1: Int, v2: Int, v3: Int) {
        builder.uniform(name, v1, v2, v3)
    }

    fun setIntUniform(name: String, v1: Int, v2: Int, v3: Int, v4: Int) {
        builder.uniform(name, v1, v2, v3, v4)
    }

    fun setColorUniform(name: String, color: Color) {
        builder.uniform(name, color.red, color.green, color.blue, color.alpha)
    }

    fun setChildShader(name: String, shader: Shader) {
        builder.child(name, shader)
    }

    /** Creates an immutable Skia [Shader] snapshot with the current uniform/child bindings. */
    fun makeShader(): Shader = builder.makeShader()
}

/**
 * Per-consumer cache of [SkikoRuntimeShader] builders keyed by logical stage name.
 */
interface SkikoRuntimeShaderCache {
    fun obtainRuntimeShader(key: String, skslSource: String): SkikoRuntimeShader
}

class SkikoRuntimeShaderCacheImpl : SkikoRuntimeShaderCache {
    private data class Entry(val source: String, val shader: SkikoRuntimeShader)
    private val entries = HashMap<String, Entry>()

    override fun obtainRuntimeShader(key: String, skslSource: String): SkikoRuntimeShader {
        val existing = entries[key]
        if (existing != null && existing.source == skslSource) {
            return existing.shader
        }
        val created = SkikoRuntimeShader(skslSource)
        entries[key] = Entry(skslSource, created)
        return created
    }

    fun clear() {
        entries.clear()
    }
}
