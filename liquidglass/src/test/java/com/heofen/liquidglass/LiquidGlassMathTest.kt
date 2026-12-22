package com.heofen.liquidglass

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class LiquidGlassMathTest {

    @Test
    fun clampScale_handlesBoundsAndNonFinite() {
        assertEquals(LiquidGlassMath.MIN_SCALE, LiquidGlassMath.clampScale(0f), 1e-6f)
        assertEquals(LiquidGlassMath.MIN_SCALE, LiquidGlassMath.clampScale(-5f), 1e-6f)
        assertEquals(LiquidGlassMath.MAX_SCALE, LiquidGlassMath.clampScale(2f), 1e-6f)
        assertEquals(LiquidGlassMath.MAX_SCALE, LiquidGlassMath.clampScale(Float.NaN), 1e-6f)
        assertEquals(LiquidGlassMath.MAX_SCALE, LiquidGlassMath.clampScale(Float.POSITIVE_INFINITY), 1e-6f)
        assertEquals(0.45f, LiquidGlassMath.clampScale(0.45f), 1e-6f)
    }

    @Test
    fun computeScaledDimensions_eliminatesRightBottomGap() {
        val cases = listOf(
            Triple(1081f, 2343f, 0.33f),
            Triple(500f, 300f, 0.5f),
            Triple(100f, 100f, 0.1f),
            Triple(412.7f, 915.3f, 0.75f),
            Triple(1080f, 2400f, 1.0f)
        )
        for ((w, h, s) in cases) {
            val res = LiquidGlassMath.computeScaledDimensions(w, h, s)
            assertTrue(res.width >= 1 && res.height >= 1)
            if (s >= 0.999f) {
                assertEquals(1f, res.scaleX, 1e-6f)
                assertEquals(1f, res.scaleY, 1e-6f)
            } else {
                // Exact fit: w * scaleX == res.width, h * scaleY == res.height
                assertEquals(res.width.toFloat(), w * res.scaleX, 1e-3f)
                assertEquals(res.height.toFloat(), h * res.scaleY, 1e-3f)
            }
        }
    }

    @Test
    fun computeConsumerLayerGeometry_mapsWidgetCornersExactlyAtAllScales() {
        val scales = listOf(0.15f, 0.25f, 0.37f, 0.5f, 0.75f, 1.0f)
        val w = 317f
        val h = 113f
        val pad = 17.4f
        for (s in scales) {
            val g = LiquidGlassMath.computeConsumerLayerGeometry(w, h, pad, s)
            val originMappedX = g.offsetXUnscaled + g.paddingScaledX / g.scaleX
            val originMappedY = g.offsetYUnscaled + g.paddingScaledY / g.scaleY
            assertEquals("originX @ scale=$s", 0f, originMappedX, 1e-3f)
            assertEquals("originY @ scale=$s", 0f, originMappedY, 1e-3f)

            val endMappedX = g.offsetXUnscaled + (g.paddingScaledX + w * g.scaleX) / g.scaleX
            val endMappedY = g.offsetYUnscaled + (g.paddingScaledY + h * g.scaleY) / g.scaleY
            assertEquals("endX @ scale=$s", w, endMappedX, 1e-3f)
            assertEquals("endY @ scale=$s", h, endMappedY, 1e-3f)
        }
    }

    @Test
    fun clampCornerRadii_clampsNegativesNaNAndHalfMinDimension() {
        val out = FloatArray(4)
        LiquidGlassMath.clampCornerRadii(-5f, 120f, Float.NaN, 12f, 80f, 60f, out)
        assertEquals(0f, out[0], 1e-6f)
        assertEquals(30f, out[1], 1e-6f)
        assertEquals(0f, out[2], 1e-6f)
        assertEquals(12f, out[3], 1e-6f)
    }

    @Test
    fun computeShadowLayerBounds_coversNegativeAndPositiveOffsetsWithoutClipping() {
        val neg = LiquidGlassMath.computeShadowLayerBounds(100f, 80f, 10f, -40f, -35f)
        // Cutout shape at [0..100, 0..80] and shadow at [-65..60, -60..45]
        assertTrue(neg.layerTopLeftX <= -65f)
        assertTrue(neg.layerTopLeftY <= -60f)
        assertTrue(neg.layerTopLeftX + neg.width >= 100f)
        assertTrue(neg.layerTopLeftY + neg.height >= 80f)
        assertEquals(0f, neg.layerTopLeftX + neg.drawOffsetX, 1e-4f)
        assertEquals(0f, neg.layerTopLeftY + neg.drawOffsetY, 1e-4f)

        val pos = LiquidGlassMath.computeShadowLayerBounds(100f, 80f, 10f, 40f, 35f)
        assertTrue(pos.layerTopLeftX <= 0f)
        assertTrue(pos.layerTopLeftY <= 0f)
        assertTrue(pos.layerTopLeftX + pos.width >= 165f)
        assertTrue(pos.layerTopLeftY + pos.height >= 140f)
        assertEquals(0f, pos.layerTopLeftX + pos.drawOffsetX, 1e-4f)
        assertEquals(0f, pos.layerTopLeftY + pos.drawOffsetY, 1e-4f)
    }

    @Test
    fun computeAutoBlurScale_preservesLensSharpnessAndScalesHeavyBlur() {
        assertEquals(1f, LiquidGlassMath.computeAutoBlurScale(120f, hasLens = true), 1e-6f)
        assertEquals(1f, LiquidGlassMath.computeAutoBlurScale(8f, hasLens = false), 1e-6f)
        assertEquals(0.5f, LiquidGlassMath.computeAutoBlurScale(16f, hasLens = false), 1e-6f)
        assertEquals(0.35f, LiquidGlassMath.computeAutoBlurScale(30f, hasLens = false), 1e-6f)
        assertEquals(0.25f, LiquidGlassMath.computeAutoBlurScale(55f, hasLens = false), 1e-6f)
        assertEquals(0.25f, LiquidGlassMath.computeAutoBlurScale(100f, hasLens = false, minScale = 0.25f), 1e-6f)
        assertEquals(0.2f, LiquidGlassMath.computeAutoBlurScale(100f, hasLens = false, minScale = 0.1f), 1e-6f)
    }

    @Test
    fun computeInverse2DAffine_exactRoundTripAroundTransformOrigin() {
        val m = FloatArray(16) { 999f } // dirty array to verify full reset
        val w = 240f
        val h = 120f
        val px = 0.5f
        val py = 0.5f
        val tx = 35f
        val ty = -22f
        val sx = 1.4f
        val sy = 0.8f
        val deg = 33f

        val ok = LiquidGlassMath.computeInverse2DAffine(m, w, h, px, py, tx, ty, sx, sy, deg)
        assertTrue(ok)
        // Verify identity slots cleared
        assertEquals(0f, m[2], 1e-6f)
        assertEquals(1f, m[10], 1e-6f)
        assertEquals(1f, m[15], 1e-6f)

        val rad = deg * Math.PI / 180.0
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        val pivX = w * px
        val pivY = h * py

        val testPoints = listOf(0f to 0f, w to 0f, w to h, 0f to h, 73f to 41f)
        for ((x, y) in testPoints) {
            val dx = (x - pivX) * sx
            val dy = (y - pivY) * sy
            val fx = dx * c - dy * s + pivX + tx
            val fy = dx * s + dy * c + pivY + ty

            val rx = m[0] * fx + m[4] * fy + m[12]
            val ry = m[1] * fx + m[5] * fy + m[13]
            assertEquals("rx for ($x,$y)", x, rx, 1e-3f)
            assertEquals("ry for ($x,$y)", y, ry, 1e-3f)
        }
    }

    @Test
    fun computeInverse2DAffine_rejectsZeroScale() {
        val m = FloatArray(16)
        assertFalse(LiquidGlassMath.computeInverse2DAffine(m, 100f, 100f, 0.5f, 0.5f, 0f, 0f, 0f, 1f, 15f))
        assertFalse(LiquidGlassMath.computeInverse2DAffine(m, 100f, 100f, 0.5f, 0.5f, 0f, 0f, 1f, 0f, 0f))
    }

    @Test
    fun quantizeScale_snapsToStepAndPreservesEndpoints() {
        assertEquals(1f, LiquidGlassMath.quantizeScale(1f), 1e-6f)
        assertEquals(1f, LiquidGlassMath.quantizeScale(0.9995f), 1e-6f)
        assertEquals(0.1f, LiquidGlassMath.quantizeScale(0.01f), 1e-6f)
        assertEquals(0.2f, LiquidGlassMath.quantizeScale(0.2f), 1e-6f)
        assertEquals(0.35f, LiquidGlassMath.quantizeScale(0.35f), 1e-6f)
        assertEquals(0.5f, LiquidGlassMath.quantizeScale(0.5f), 1e-6f)
        assertEquals(0.35f, LiquidGlassMath.quantizeScale(0.33f, step = 0.05f), 1e-6f)
        assertEquals(0.5f, LiquidGlassMath.quantizeScale(0.52f, step = 0.05f), 1e-6f)
        assertEquals(0.33f, LiquidGlassMath.quantizeScale(0.33f, step = 0f), 1e-6f)
    }

    @Test
    fun computeForwardOriginShift2D_cancelsCrossWindowDoubleTranslation() {
        val inv = FloatArray(16)
        val shift = FloatArray(2)
        val originX = 60f
        val originY = 90f
        val w = 240f
        val h = 120f
        val px = 0.5f
        val py = 0.5f
        val tx = 35f
        val ty = -22f
        val sx = 1.4f
        val sy = 0.8f
        val deg = 33f

        assertTrue(LiquidGlassMath.computeInverse2DAffine(inv, w, h, px, py, tx, ty, sx, sy, deg))
        LiquidGlassMath.computeForwardOriginShift2D(shift, w, h, px, py, tx, ty, sx, sy, deg)

        // positionInWindow() returns origin + M_layer(0, 0).
        val relX = originX + shift[0]
        val relY = originY + shift[1]
        val transX = -(relX - shift[0])
        val transY = -(relY - shift[1])

        val rad = deg * Math.PI / 180.0
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        val pivX = w * px
        val pivY = h * py

        // Take a point q in src space, apply T(trans) -> M_inverse -> M_layer -> T(origin), must return q.
        val qx = 143f
        val qy = 127f
        val ux = qx + transX
        val uy = qy + transY
        val lx = inv[0] * ux + inv[4] * uy + inv[12]
        val ly = inv[1] * ux + inv[5] * uy + inv[13]
        val dx = (lx - pivX) * sx
        val dy = (ly - pivY) * sy
        val outX = dx * c - dy * s + pivX + tx + originX
        val outY = dx * s + dy * c + pivY + ty + originY
        assertEquals(qx, outX, 1e-3f)
        assertEquals(qy, outY, 1e-3f)
    }

    @Test
    fun verticalAlphaMaskOp_supportsStructuralEquality() {
        val a = BackdropEffectScope.EffectOp.VerticalAlphaMask(
            0f, 0.25f, 0.5f, 0.75f, 1f,
            1f, 0.9f, 0.5f, 0.1f, 0f,
            4f, 4f, 4f, 4f
        )
        val b = a.copy()
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
    }

    @Test
    fun shaders_useCenteredCoordInRadiusAtAndSafeMathGuards() {
        val sdfShaders = listOf(
            Shaders.REFRACTION_SHADER,
            Shaders.REFRACTION_DISPERSION_SHADER,
            Shaders.DEFAULT_HIGHLIGHT_SHADER,
            Shaders.AMBIENT_HIGHLIGHT_SHADER
        )
        for (src in sdfShaders) {
            assertTrue(src.contains("lgRadiusAt(centeredCoord, cornerRadii)"))
            assertFalse(src.contains("lgRadiusAt(coord,"))
            assertTrue(src.contains("lgSafeNormalize"))
            assertTrue(src.contains("max(size * 0.5, float2(0.5))"))
        }
        assertTrue(Shaders.REFRACTION_SHADER.contains("lgCircleMap"))
        assertTrue(Shaders.REFRACTION_SHADER.contains("invRefractionHeight"))
        assertTrue(Shaders.REFRACTION_SHADER.contains("if (depthEffect > 0.0)"))
        assertTrue(Shaders.REFRACTION_DISPERSION_SHADER.contains("cR.a >= half(0.999)"))
        assertFalse(Shaders.DEFAULT_HIGHLIGHT_SHADER.contains("cos(angle)"))
        assertFalse(Shaders.AMBIENT_HIGHLIGHT_SHADER.contains("sin(angle)"))
        assertTrue(Shaders.DEFAULT_HIGHLIGHT_SHADER.contains("uniform float2 lightDir"))
        assertTrue(Shaders.AMBIENT_HIGHLIGHT_SHADER.contains("uniform float2 lightDir"))
        assertTrue(Shaders.GAMMA_ADJUSTMENT_SHADER.contains("float3(c.rgb) / alpha"))
        assertTrue(Shaders.GAMMA_ADJUSTMENT_SHADER.contains("float3(1e-6)"))
        assertTrue(Shaders.VERTICAL_ALPHA_MASK_SHADER.contains("invSpans"))
        assertTrue(Shaders.VERTICAL_ALPHA_MASK_SHADER.contains("if (a <= 0.0)"))
    }
}
