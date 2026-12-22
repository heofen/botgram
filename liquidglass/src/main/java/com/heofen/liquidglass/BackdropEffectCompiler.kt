package com.heofen.liquidglass

import android.graphics.RenderEffect
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.toAndroidTileMode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

/**
 * Phase 2 compiler: converts collected [BackdropEffectScope.EffectOp]s into an Android
 * [RenderEffect] chain scaled accurately to [geometry].
 */
internal object BackdropEffectCompiler {
    @RequiresApi(31)
    fun compile(
        scope: BackdropEffectScope,
        shape: Shape,
        cachedOutline: Outline?,
        geometry: LiquidGlassMath.ConsumerLayerGeometry,
        radiiBuffer: FloatArray,
        scaledRadiiBuffer: FloatArray,
        startIndex: Int = 0,
        endIndex: Int = scope.ops.size
    ): RenderEffect? {
        if (startIndex >= endIndex) return null

        val sx = geometry.scaleX
        val sy = geometry.scaleY
        val avgS = (sx + sy) * 0.5f
        val minS = minOf(sx, sy)
        val scaledW = scope.size.width * sx
        val scaledH = scope.size.height * sy
        val offsetX = -geometry.paddingScaledX
        val offsetY = -geometry.paddingScaledY

        var radiiReady = false
        var radiiFailed = false
        var gammaSlot = 0
        var lensSlot = 0
        var maskSlot = 0
        var current: RenderEffect? = null

        for (i in startIndex until endIndex) {
            val op = scope.ops[i]
            current = when (op) {
                is BackdropEffectScope.EffectOp.Blur -> {
                    val rx = (op.radiusPx * sx).coerceAtLeast(0.01f)
                    val ry = (op.radiusPx * sy).coerceAtLeast(0.01f)
                    val mode = op.tileMode.toAndroidTileMode()
                    if (current != null) {
                        RenderEffect.createBlurEffect(rx, ry, current, mode)
                    } else {
                        RenderEffect.createBlurEffect(rx, ry, mode)
                    }
                }
                is BackdropEffectScope.EffectOp.ColorFilterOp -> {
                    if (current != null) {
                        RenderEffect.createColorFilterEffect(op.filter, current)
                    } else {
                        RenderEffect.createColorFilterEffect(op.filter)
                    }
                }
                is BackdropEffectScope.EffectOp.Gamma -> {
                    if (Build.VERSION.SDK_INT >= 33) {
                        val key = if (gammaSlot == 0) "GammaAdjustment" else "GammaAdjustment#$gammaSlot"
                        gammaSlot++
                        val shader = RuntimeShaderCache.obtainForRenderEffect(key, Shaders.GAMMA_ADJUSTMENT_SHADER)
                        shader.setFloatUniform("power", op.power)
                        chain(RenderEffect.createRuntimeShaderEffect(shader, "content"), current)
                    } else {
                        current
                    }
                }
                is BackdropEffectScope.EffectOp.Lens -> {
                    if (Build.VERSION.SDK_INT >= 33) {
                        val scaledRefractionHeight = op.refractionHeightPx * avgS
                        if (scaledRefractionHeight <= 0.001f) {
                            current
                        } else {
                            if (!radiiReady && !radiiFailed) {
                                val ok = CornerRadiiExtractor.extract(
                                    shape = shape,
                                    size = scope.size,
                                    layoutDirection = scope.layoutDirection,
                                    density = scope,
                                    cachedOutline = cachedOutline,
                                    out = radiiBuffer
                                )
                                if (!ok) {
                                    // Generic path fallback: skip lens cleanly instead of crashing.
                                    radiiBuffer[0] = 0f; radiiBuffer[1] = 0f
                                    radiiBuffer[2] = 0f; radiiBuffer[3] = 0f
                                    radiiFailed = true
                                } else {
                                    scaledRadiiBuffer[0] = radiiBuffer[0] * minS
                                    scaledRadiiBuffer[1] = radiiBuffer[1] * minS
                                    scaledRadiiBuffer[2] = radiiBuffer[2] * minS
                                    scaledRadiiBuffer[3] = radiiBuffer[3] * minS
                                    radiiReady = true
                                }
                            }
                            if (radiiFailed) {
                                current
                            } else {
                                val useDispersion = op.chromaticAberration > 0.001f
                                val baseKey = if (useDispersion) "RefractionDispersion" else "Refraction"
                                val key = if (lensSlot == 0) baseKey else "$baseKey#$lensSlot"
                                lensSlot++
                                val src = if (useDispersion) {
                                    Shaders.REFRACTION_DISPERSION_SHADER
                                } else {
                                    Shaders.REFRACTION_SHADER
                                }
                                val shader = RuntimeShaderCache.obtainForRenderEffect(key, src)
                                shader.setFloatUniform("size", scaledW, scaledH)
                                shader.setFloatUniform("offset", offsetX, offsetY)
                                shader.setFloatUniform("cornerRadii", scaledRadiiBuffer)
                                shader.setFloatUniform("refractionHeight", scaledRefractionHeight)
                                shader.setFloatUniform("invRefractionHeight", 1f / scaledRefractionHeight)
                                shader.setFloatUniform("refractionAmount", -op.refractionAmountPx * avgS)
                                shader.setFloatUniform("depthEffect", if (op.depthEffect) 1f else 0f)
                                shader.setFloatUniform("bevelFactor", op.bevelFactor)
                                if (useDispersion) {
                                    shader.setFloatUniform("chromaticAberration", op.chromaticAberration)
                                }
                                chain(RenderEffect.createRuntimeShaderEffect(shader, "content"), current)
                            }
                        }
                    } else {
                        current
                    }
                }
                is BackdropEffectScope.EffectOp.VerticalAlphaMask -> {
                    if (Build.VERSION.SDK_INT >= 33) {
                        val key = if (maskSlot == 0) "VerticalAlphaMask" else "VerticalAlphaMask#$maskSlot"
                        maskSlot++
                        val shader = RuntimeShaderCache.obtainForRenderEffect(key, Shaders.VERTICAL_ALPHA_MASK_SHADER)
                        shader.setFloatUniform("offsetY", offsetY)
                        shader.setFloatUniform("invHeight", 1f / maxOf(scaledH, 1f))
                        shader.setFloatUniform("stops", op.s0, op.s1, op.s2, op.s3)
                        shader.setFloatUniform("invSpans", op.invSpan0, op.invSpan1, op.invSpan2, op.invSpan3)
                        shader.setFloatUniform("alphas", op.a0, op.a1, op.a2, op.a3)
                        shader.setFloatUniform("endAlpha", op.endAlpha)
                        chain(RenderEffect.createRuntimeShaderEffect(shader, "content"), current)
                    } else {
                        current
                    }
                }
                is BackdropEffectScope.EffectOp.Custom -> chain(op.effect, current)
            }
        }
        return current
    }

    @RequiresApi(31)
    private fun chain(outer: RenderEffect, inner: RenderEffect?): RenderEffect =
        if (inner != null) RenderEffect.createChainEffect(outer, inner) else outer
}
