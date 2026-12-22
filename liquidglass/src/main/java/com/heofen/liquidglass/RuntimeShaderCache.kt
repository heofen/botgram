package com.heofen.liquidglass

import android.graphics.RuntimeShader
import androidx.annotation.RequiresApi

/**
 * Node-local cache for compiled AGSL [RuntimeShader] instances.
 *
 * Instances live only for the lifetime of a single modifier node and are cleared on detach.
 */
class RuntimeShaderCache {
    private val shaders = HashMap<String, RuntimeShader>()

    @RequiresApi(33)
    fun obtain(key: String, source: String): RuntimeShader {
        val cached = shaders[key]
        if (cached != null) return cached
        return RuntimeShader(source).also { shaders[key] = it }
    }

    fun clear() {
        shaders.clear()
    }

    internal companion object {
        // Safe for RenderEffect.createRuntimeShaderEffect(), which snapshots uniform data
        // synchronously on the calling thread; isolates multiple ops of the same type via slot keys.
        private val renderEffectShaders = ThreadLocal.withInitial { HashMap<String, RuntimeShader>(8) }

        @RequiresApi(33)
        fun obtainForRenderEffect(key: String, source: String): RuntimeShader {
            val map = renderEffectShaders.get()!!
            val cached = map[key]
            if (cached != null) return cached
            return RuntimeShader(source).also { map[key] = it }
        }
    }
}
