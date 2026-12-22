package com.heofen.liquidglass

import android.graphics.ColorFilter
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.os.Build
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asAndroidColorFilter
import androidx.compose.ui.graphics.toAndroidTileMode
import androidx.compose.ui.unit.Density
import kotlin.math.pow

/**
 * Scope for declaring backdrop effects in order.
 *
 * Effects are collected in Phase 1 to compute the exact final layer padding and
 * auto-downscale factor before Phase 2 compiles the `RenderEffect` chain, eliminating
 * padding/offset ordering bugs between `blur()` and `lens()`.
 */
class BackdropEffectScope internal constructor() : Density {
    override var density: Float = 1f
        internal set
    override var fontScale: Float = 1f
        internal set

    var size: androidx.compose.ui.geometry.Size = androidx.compose.ui.geometry.Size.Unspecified
        internal set

    var layoutDirection: androidx.compose.ui.unit.LayoutDirection =
        androidx.compose.ui.unit.LayoutDirection.Ltr
        internal set

    internal val ops = ArrayList<EffectOp>(6)
    internal var requiredPaddingPx: Float = 0f
    internal var maxBlurRadiusPx: Float = 0f
    internal var hasLens: Boolean = false
    internal var hasSpatialOp: Boolean = false
    internal var firstLensIndex: Int = -1
    internal var maxPreBlurRadiusPx: Float = 0f
    internal var hasVerticalAlphaMaskFallback: Boolean = false
    internal var alphaMaskFallbackStops: FloatArray? = null
    internal var alphaMaskFallbackAlphas: FloatArray? = null

    internal fun clear() {
        ops.clear()
        requiredPaddingPx = 0f
        maxBlurRadiusPx = 0f
        hasLens = false
        hasSpatialOp = false
        firstLensIndex = -1
        maxPreBlurRadiusPx = 0f
        hasVerticalAlphaMaskFallback = false
        alphaMaskFallbackAlphas = null
        alphaMaskFallbackStops = null
    }

    internal sealed class EffectOp {
        data class Blur(
            val radiusPx: Float,
            val tileMode: TileMode,
            val padEdges: Boolean
        ) : EffectOp()

        data class ColorFilterOp(val filter: ColorFilter) : EffectOp()

        data class Gamma(val power: Float) : EffectOp()

        data class Lens(
            val refractionHeightPx: Float,
            val refractionAmountPx: Float,
            val depthEffect: Boolean,
            val chromaticAberration: Float,
            val bevelFactor: Float
        ) : EffectOp()

        data class VerticalAlphaMask(
            val s0: Float,
            val s1: Float,
            val s2: Float,
            val s3: Float,
            val s4: Float,
            val a0: Float,
            val a1: Float,
            val a2: Float,
            val a3: Float,
            val endAlpha: Float,
            val invSpan0: Float,
            val invSpan1: Float,
            val invSpan2: Float,
            val invSpan3: Float
        ) : EffectOp()

        data class Custom(val effect: RenderEffect) : EffectOp()
    }
}

private val ScratchColorMatrix = ThreadLocal.withInitial { ColorMatrix() }
private val DefaultAlphaMaskStops: FloatArray = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)
private val DefaultAlphaMaskAlphas: FloatArray = floatArrayOf(1f, 0.9f, 0.55f, 0.1f, 0f)

private val ColorControlsCache = ThreadLocal.withInitial {
    object : LinkedHashMap<Long, ColorFilter>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ColorFilter>?): Boolean = size > 16
    }
}

private val VibrantColorFilter: ColorFilter = createColorControlsFilter(
    brightness = 0f,
    contrast = 1f,
    saturation = 1.5f
)

private fun createColorControlsFilter(
    brightness: Float,
    contrast: Float,
    saturation: Float
): ColorFilter {
    val invSat = 1f - saturation
    val r = 0.213f * invSat
    val g = 0.715f * invSat
    val b = 0.072f * invSat
    val t = (0.5f - contrast * 0.5f + brightness) * 255f
    val cr = contrast * r
    val cg = contrast * g
    val cb = contrast * b
    val cs = contrast * saturation
    val matrix = ScratchColorMatrix.get()!!
    val m = matrix.array
    m[0] = cr + cs; m[1] = cg;      m[2] = cb;      m[3] = 0f; m[4] = t
    m[5] = cr;      m[6] = cg + cs; m[7] = cb;      m[8] = 0f; m[9] = t
    m[10] = cr;     m[11] = cg;     m[12] = cb + cs; m[13] = 0f; m[14] = t
    m[15] = 0f;     m[16] = 0f;     m[17] = 0f;     m[18] = 1f; m[19] = 0f
    return ColorMatrixColorFilter(matrix)
}

fun BackdropEffectScope.colorFilter(filter: ColorFilter) {
    if (Build.VERSION.SDK_INT < 31) return
    ops.add(BackdropEffectScope.EffectOp.ColorFilterOp(filter))
}

fun BackdropEffectScope.colorFilter(filter: androidx.compose.ui.graphics.ColorFilter) {
    colorFilter(filter.asAndroidColorFilter())
}

fun BackdropEffectScope.vibrancy() {
    colorFilter(VibrantColorFilter)
}

fun BackdropEffectScope.opacity(alpha: Float) {
    if (Build.VERSION.SDK_INT < 31) return
    val a = alpha.coerceIn(0f, 1f)
    if (a == 1f) return
    val key = 0x100000000L or (a.toRawBits().toLong() and 0xFFFFFFFFL)
    val cache = ColorControlsCache.get()!!
    val cached = cache[key]
    if (cached != null) {
        colorFilter(cached)
        return
    }
    val matrix = ScratchColorMatrix.get()!!
    matrix.reset()
    matrix.array[18] = a
    val filter = ColorMatrixColorFilter(matrix)
    cache[key] = filter
    colorFilter(filter)
}

private class ColorControlsEntry(
    var bBits: Int = 0,
    var cBits: Int = 0,
    var sBits: Int = 0,
    var filter: ColorFilter? = null
)

private const val COLOR_CONTROLS_CACHE_SIZE = 8
private val ColorControlsEntries = ThreadLocal.withInitial {
    Array(COLOR_CONTROLS_CACHE_SIZE) { ColorControlsEntry() }
}
private val ColorControlsNextSlot = ThreadLocal.withInitial { IntArray(1) }

fun BackdropEffectScope.colorControls(
    brightness: Float = 0f,
    contrast: Float = 1f,
    saturation: Float = 1f
) {
    if (Build.VERSION.SDK_INT < 31) return
    if (brightness == 0f && contrast == 1f && saturation == 1f) return
    val bBits = brightness.toRawBits()
    val cBits = contrast.toRawBits()
    val sBits = saturation.toRawBits()
    val entries = ColorControlsEntries.get()!!
    for (i in 0 until COLOR_CONTROLS_CACHE_SIZE) {
        val e = entries[i]
        val f = e.filter ?: break
        if (e.bBits == bBits && e.cBits == cBits && e.sBits == sBits) {
            colorFilter(f)
            return
        }
    }
    val filter = createColorControlsFilter(brightness, contrast, saturation)
    val slotArr = ColorControlsNextSlot.get()!!
    val idx = slotArr[0]
    slotArr[0] = (idx + 1) % COLOR_CONTROLS_CACHE_SIZE
    val entry = entries[idx]
    entry.bBits = bBits
    entry.cBits = cBits
    entry.sBits = sBits
    entry.filter = filter
    colorFilter(filter)
}

fun BackdropEffectScope.exposureAdjustment(ev: Float) {
    if (Build.VERSION.SDK_INT < 31) return
    if (ev == 0f) return
    val key = 0x300000000L or (ev.toRawBits().toLong() and 0xFFFFFFFFL)
    val cache = ColorControlsCache.get()!!
    val cached = cache[key]
    if (cached != null) {
        colorFilter(cached)
        return
    }
    val scale = 2.0.pow((ev / 2.2f).toDouble()).toFloat()
    val matrix = ScratchColorMatrix.get()!!
    matrix.reset()
    val m = matrix.array
    m[0] = scale; m[6] = scale; m[12] = scale
    val filter = ColorMatrixColorFilter(matrix)
    cache[key] = filter
    colorFilter(filter)
}

fun BackdropEffectScope.gammaAdjustment(power: Float) {
    if (Build.VERSION.SDK_INT < 33) return
    ops.add(BackdropEffectScope.EffectOp.Gamma(power))
}

fun BackdropEffectScope.blur(
    radiusPx: Float,
    tileMode: TileMode = TileMode.Clamp,
    padEdges: Boolean = false
) {
    if (Build.VERSION.SDK_INT < 31 || !radiusPx.isFinite() || radiusPx <= 0f) return
    if (padEdges || tileMode != TileMode.Clamp || hasSpatialOp) {
        requiredPaddingPx = maxOf(requiredPaddingPx, radiusPx)
    }
    maxBlurRadiusPx = maxOf(maxBlurRadiusPx, radiusPx)
    if (!hasLens) {
        maxPreBlurRadiusPx = maxOf(maxPreBlurRadiusPx, radiusPx)
    }
    ops.add(BackdropEffectScope.EffectOp.Blur(radiusPx, tileMode, padEdges))
}

fun BackdropEffectScope.lens(
    refractionHeightPx: Float,
    refractionAmountPx: Float,
    depthEffect: Boolean = false,
    chromaticAberration: Float = 0f,
    bevelFactor: Float = 1f
) {
    if (Build.VERSION.SDK_INT < 33 || refractionHeightPx <= 0f || refractionAmountPx <= 0f) return
    if (!hasLens) {
        firstLensIndex = ops.size
    }
    hasLens = true
    hasSpatialOp = true
    ops.add(
        BackdropEffectScope.EffectOp.Lens(
            refractionHeightPx = refractionHeightPx,
            refractionAmountPx = refractionAmountPx,
            depthEffect = depthEffect,
            chromaticAberration = chromaticAberration.coerceIn(0f, 1f),
            bevelFactor = bevelFactor.coerceAtLeast(0.01f)
        )
    )
}

/**
 * Applies a 5-stop vertical alpha fade directly inside the `RenderEffect` chain on API 33+,
 * avoiding an extra full-resolution offscreen `DstIn` buffer.
 * On API 31-32 falls back automatically to `DstIn` inside [DrawBackdropNode].
 */
fun BackdropEffectScope.verticalAlphaMask(
    stops: FloatArray = DefaultAlphaMaskStops,
    alphas: FloatArray = DefaultAlphaMaskAlphas
) {
    require(stops.size == 5 && alphas.size == 5) {
        "verticalAlphaMask expects exactly 5 stops and 5 alpha values"
    }
    if (Build.VERSION.SDK_INT >= 33) {
        val s0 = stops[0]; val s1 = stops[1]; val s2 = stops[2]; val s3 = stops[3]; val s4 = stops[4]
        ops.add(
            BackdropEffectScope.EffectOp.VerticalAlphaMask(
                s0 = s0,
                s1 = s1,
                s2 = s2,
                s3 = s3,
                s4 = s4,
                a0 = alphas[0],
                a1 = alphas[1],
                a2 = alphas[2],
                a3 = alphas[3],
                endAlpha = alphas[4],
                invSpan0 = 1f / maxOf(s1 - s0, 1e-4f),
                invSpan1 = 1f / maxOf(s2 - s1, 1e-4f),
                invSpan2 = 1f / maxOf(s3 - s2, 1e-4f),
                invSpan3 = 1f / maxOf(s4 - s3, 1e-4f)
            )
        )
    } else {
        hasVerticalAlphaMaskFallback = true
        alphaMaskFallbackStops = stops
        alphaMaskFallbackAlphas = alphas
    }
}

fun BackdropEffectScope.effect(renderEffect: RenderEffect) {
    if (Build.VERSION.SDK_INT < 31) return
    hasSpatialOp = true
    ops.add(BackdropEffectScope.EffectOp.Custom(renderEffect))
}

fun BackdropEffectScope.effect(renderEffect: androidx.compose.ui.graphics.RenderEffect) {
    if (Build.VERSION.SDK_INT < 31) return
    hasSpatialOp = true
    ops.add(BackdropEffectScope.EffectOp.Custom(renderEffect.asAndroidRenderEffect()))
}
