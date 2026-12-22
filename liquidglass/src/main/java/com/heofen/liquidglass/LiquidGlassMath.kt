package com.heofen.liquidglass

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure JVM geometry, scaling, and transform helpers for `:liquidglass`.
 */
object LiquidGlassMath {
    const val MIN_SCALE: Float = 0.1f
    const val MAX_SCALE: Float = 1.0f
    internal const val FULL_SCALE_THRESHOLD: Float = 0.999f
    private const val DEG_TO_RAD: Double = Math.PI / 180.0
    private const val MATRIX_EPSILON: Float = 1e-6f

    data class ScaledSurface(
        val width: Int,
        val height: Int,
        val scaleX: Float,
        val scaleY: Float
    )

    data class ConsumerLayerGeometry(
        val width: Int,
        val height: Int,
        val scaleX: Float,
        val scaleY: Float,
        val paddingPx: Float,
        val paddingScaledX: Float,
        val paddingScaledY: Float,
        val offsetXUnscaled: Float,
        val offsetYUnscaled: Float
    )

    data class ShadowBounds(
        val width: Int,
        val height: Int,
        val drawOffsetX: Float,
        val drawOffsetY: Float,
        val layerTopLeftX: Float,
        val layerTopLeftY: Float
    )

    fun isSafeSize(width: Float, height: Float): Boolean =
        width.isFinite() && height.isFinite() && width > 0.5f && height > 0.5f

    fun clampScale(scale: Float): Float {
        if (!scale.isFinite()) return MAX_SCALE
        return scale.coerceIn(MIN_SCALE, MAX_SCALE)
    }

    /**
     * Snaps [scale] to discrete [step] increments while preserving exact [MIN_SCALE] and [MAX_SCALE]
     * endpoints, preventing per-frame FBO reallocation when scale is animated smoothly.
     */
    fun quantizeScale(scale: Float, step: Float = 0.05f): Float {
        val clamped = clampScale(scale)
        if (clamped >= FULL_SCALE_THRESHOLD) return MAX_SCALE
        if (!step.isFinite() || step <= 0f) return clamped
        val snapped = kotlin.math.round(clamped / step) * step
        return clampScale(snapped)
    }

    /**
     * Computes integer pixel dimensions and exact scale ratios so that
     * `width * scaleX == result.width` and `height * scaleY == result.height`.
     */
    fun computeScaledDimensions(
        width: Float,
        height: Float,
        scale: Float
    ): ScaledSurface {
        val safeW = width.coerceAtLeast(1f)
        val safeH = height.coerceAtLeast(1f)
        val clamped = clampScale(scale)
        if (clamped >= FULL_SCALE_THRESHOLD) {
            val w = ceil(safeW).toInt().coerceAtLeast(1)
            val h = ceil(safeH).toInt().coerceAtLeast(1)
            return ScaledSurface(
                width = w,
                height = h,
                scaleX = 1f,
                scaleY = 1f
            )
        }
        val w = ceil(safeW * clamped).toInt().coerceAtLeast(1)
        val h = ceil(safeH * clamped).toInt().coerceAtLeast(1)
        return ScaledSurface(
            width = w,
            height = h,
            scaleX = w.toFloat() / safeW,
            scaleY = h.toFloat() / safeH
        )
    }

    /**
     * Computes the consumer offscreen layer size, exact scale factors, and unscaled draw offset.
     */
    fun computeConsumerLayerGeometry(
        width: Float,
        height: Float,
        paddingPx: Float,
        renderScale: Float
    ): ConsumerLayerGeometry {
        val safeW = width.coerceAtLeast(1f)
        val safeH = height.coerceAtLeast(1f)
        val safePad = if (paddingPx.isFinite()) paddingPx.coerceAtLeast(0f) else 0f
        val clamped = clampScale(renderScale)
        if (clamped >= FULL_SCALE_THRESHOLD) {
            val padInt = ceil(safePad).toInt()
            val w = ceil(safeW).toInt().coerceAtLeast(1) + padInt * 2
            val h = ceil(safeH).toInt().coerceAtLeast(1) + padInt * 2
            val padF = padInt.toFloat()
            return ConsumerLayerGeometry(
                width = w,
                height = h,
                scaleX = 1f,
                scaleY = 1f,
                paddingPx = padF,
                paddingScaledX = padF,
                paddingScaledY = padF,
                offsetXUnscaled = -padF,
                offsetYUnscaled = -padF
            )
        }
        val totalW = safeW + safePad * 2f
        val totalH = safeH + safePad * 2f
        val w = ceil(totalW * clamped).toInt().coerceAtLeast(1)
        val h = ceil(totalH * clamped).toInt().coerceAtLeast(1)
        val sx = w.toFloat() / totalW
        val sy = h.toFloat() / totalH
        return ConsumerLayerGeometry(
            width = w,
            height = h,
            scaleX = sx,
            scaleY = sy,
            paddingPx = safePad,
            paddingScaledX = safePad * sx,
            paddingScaledY = safePad * sy,
            offsetXUnscaled = -safePad,
            offsetYUnscaled = -safePad
        )
    }

    fun clampCornerRadii(
        topLeft: Float,
        topRight: Float,
        bottomRight: Float,
        bottomLeft: Float,
        width: Float,
        height: Float,
        out: FloatArray
    ): FloatArray {
        val maxR = (minOf(width, height) * 0.5f).coerceAtLeast(0f)
        out[0] = safeCornerRadius(topLeft, maxR)
        out[1] = safeCornerRadius(topRight, maxR)
        out[2] = safeCornerRadius(bottomRight, maxR)
        out[3] = safeCornerRadius(bottomLeft, maxR)
        return out
    }

    private fun safeCornerRadius(r: Float, maxR: Float): Float =
        if (!r.isFinite() || r <= 0f) 0f else r.coerceAtMost(maxR)

    /**
     * Computes shadow layer bounds covering both the unshifted cutout shape and
     * the blurred shadow for positive, zero, or negative offsets.
     */
    fun computeShadowLayerBounds(
        width: Float,
        height: Float,
        radiusPx: Float,
        offsetXPx: Float,
        offsetYPx: Float
    ): ShadowBounds {
        val safeW = width.coerceAtLeast(1f)
        val safeH = height.coerceAtLeast(1f)
        val safeR = if (radiusPx.isFinite()) radiusPx.coerceAtLeast(0f) else 0f
        val ox = if (offsetXPx.isFinite()) offsetXPx else 0f
        val oy = if (offsetYPx.isFinite()) offsetYPx else 0f
        val margin = if (safeR > 0f) ceil(safeR * 2.5f) else 1f
        val left = minOf(0f, ox - margin)
        val top = minOf(0f, oy - margin)
        val right = maxOf(safeW, safeW + ox + margin)
        val bottom = maxOf(safeH, safeH + oy + margin)
        return ShadowBounds(
            width = ceil(right - left).toInt().coerceAtLeast(1),
            height = ceil(bottom - top).toInt().coerceAtLeast(1),
            drawOffsetX = -left,
            drawOffsetY = -top,
            layerTopLeftX = left,
            layerTopLeftY = top
        )
    }

    /**
     * Suggests a safe consumer downscale ratio for blur-only layers without losing visual quality.
     * When [hasLens] is true, returns 1f so sharp refraction edges are preserved unless overridden.
     */
    fun computeAutoBlurScale(
        blurRadiusPx: Float,
        hasLens: Boolean,
        minScale: Float = 0.25f
    ): Float {
        if (hasLens || !blurRadiusPx.isFinite() || blurRadiusPx < 12f) return MAX_SCALE
        val floor = clampScale(minScale)
        val suggested = when {
            blurRadiusPx >= 72f -> 0.2f
            blurRadiusPx >= 40f -> 0.25f
            blurRadiusPx >= 24f -> 0.35f
            else -> 0.5f
        }
        return suggested.coerceAtLeast(floor)
    }

    /**
     * Writes the exact inverse of a Compose 2D layer transform
     * `T(pivot + trans) * Rz(rotationZDeg) * S(scaleX, scaleY) * T(-pivot)`
     * into a column-major 4x4 matrix [matrixOut].
     *
     * Returns `false` if the transform is singular (e.g. zero scale).
     */
    fun computeInverse2DAffine(
        matrixOut: FloatArray,
        width: Float,
        height: Float,
        pivotFractionX: Float,
        pivotFractionY: Float,
        translationX: Float,
        translationY: Float,
        scaleX: Float,
        scaleY: Float,
        rotationZDeg: Float
    ): Boolean {
        if (matrixOut.size < 16) return false
        if (!scaleX.isFinite() || !scaleY.isFinite() ||
            abs(scaleX) <= MATRIX_EPSILON || abs(scaleY) <= MATRIX_EPSILON
        ) {
            return false
        }
        val pivotX = width * pivotFractionX
        val pivotY = height * pivotFractionY
        val rad = rotationZDeg.toDouble() * DEG_TO_RAD
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()

        val l00 = c / scaleX
        val l01 = s / scaleX
        val l10 = -s / scaleY
        val l11 = c / scaleY

        val px = pivotX + translationX
        val py = pivotY + translationY
        val tx = pivotX - (l00 * px + l01 * py)
        val ty = pivotY - (l10 * px + l11 * py)

        // Reset to identity before writing affine slots (column-major).
        matrixOut[0] = l00; matrixOut[4] = l01; matrixOut[8] = 0f;  matrixOut[12] = tx
        matrixOut[1] = l10; matrixOut[5] = l11; matrixOut[9] = 0f;  matrixOut[13] = ty
        matrixOut[2] = 0f;  matrixOut[6] = 0f;  matrixOut[10] = 1f; matrixOut[14] = 0f
        matrixOut[3] = 0f;  matrixOut[7] = 0f;  matrixOut[11] = 0f; matrixOut[15] = 1f
        return true
    }

    /**
     * Computes where local `(0, 0)` maps under the Compose 2D layer transform
     * `T(pivot + trans) * Rz(rotationZDeg) * S(scaleX, scaleY) * T(-pivot)`
     * and writes `(dx, dy)` into [out] (length >= 2).
     *
     * Used by the cross-window fallback to cancel the `layerBlock` translation/offset already
     * included in `positionInWindow()`.
     */
    fun computeForwardOriginShift2D(
        out: FloatArray,
        width: Float,
        height: Float,
        pivotFractionX: Float,
        pivotFractionY: Float,
        translationX: Float,
        translationY: Float,
        scaleX: Float,
        scaleY: Float,
        rotationZDeg: Float
    ) {
        val pivotX = width * pivotFractionX
        val pivotY = height * pivotFractionY
        val rad = rotationZDeg.toDouble() * DEG_TO_RAD
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        val dx = -pivotX * scaleX
        val dy = -pivotY * scaleY
        out[0] = (dx * c - dy * s) + pivotX + translationX
        out[1] = (dx * s + dy * c) + pivotY + translationY
    }

    /**
     * Normalizes a vector safely with an epsilon guard (mirrors AGSL `lgSafeNormalize`).
     */
    fun safeNormalizeLength(x: Float, y: Float): Pair<Float, Float> {
        val lenSq = x * x + y * y
        if (lenSq <= 1e-8f) return 0f to 0f
        val invLen = 1f / sqrt(lenSq)
        return (x * invLen) to (y * invLen)
    }
}
