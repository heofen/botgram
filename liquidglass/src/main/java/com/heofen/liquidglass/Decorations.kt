package com.heofen.liquidglass

import android.graphics.BlurMaskFilter
import android.graphics.Shader
import android.os.Build
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PaintingStyle
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireGraphicsContext
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

private fun Canvas.clipOutlineCompat(outline: Outline, path: Path?) {
    when (outline) {
        is Outline.Rectangle -> clipRect(outline.rect)
        is Outline.Rounded -> {
            val p = requireNotNull(path)
            p.rewind()
            p.addRoundRect(outline.roundRect)
            clipPath(p)
        }
        is Outline.Generic -> clipPath(outline.path)
    }
}

private val ClearMaskPaint: Paint = Paint().apply {
    blendMode = BlendMode.Clear
}

@Immutable
data class GlassHighlight(
    val width: Dp = 0.5.dp,
    val blurRadius: Dp = 0.25.dp,
    val alpha: Float = 1f,
    val color: Color = Color.White.copy(alpha = 0.5f),
    val angleDeg: Float = 45f,
    val falloff: Float = 1f,
    val bevelFactor: Float = 1f,
    val blendMode: BlendMode = BlendMode.Plus,
    val ambient: Boolean = false
)

@Immutable
data class GlassShadow(
    val radius: Dp = 16.dp,
    val offset: DpOffset = DpOffset(0.dp, 3.dp),
    val color: Color = Color.Black.copy(alpha = 0.12f),
    val alpha: Float = 1f,
    val blendMode: BlendMode = BlendMode.SrcOver
)

@Immutable
data class GlassInnerShadow(
    val radius: Dp = 8.dp,
    val offset: DpOffset = DpOffset(0.dp, 2.dp),
    val color: Color = Color.Black.copy(alpha = 0.18f),
    val alpha: Float = 1f,
    val blendMode: BlendMode = BlendMode.SrcOver
)

/** Optional specular/ambient rim highlight using fixed SDF corner radii and cached mask filters. */
fun Modifier.liquidGlassHighlight(
    shape: Shape,
    highlight: GlassHighlight = GlassHighlight()
): Modifier = this.then(HighlightElement(shape, highlight))

private data class HighlightElement(
    val shape: Shape,
    val highlight: GlassHighlight
) : ModifierNodeElement<HighlightNode>() {
    override fun create(): HighlightNode = HighlightNode(shape, highlight)
    override fun update(node: HighlightNode) {
        node.shape = shape
        node.highlight = highlight
        node.invalidateDraw()
    }
    override fun InspectorInfo.inspectableProperties() {
        name = "liquidGlassHighlight"
        properties["shape"] = shape
        properties["highlight"] = highlight
    }
}

private fun Color.toOpaqueAndroidColor(): android.graphics.Color {
    val cs = colorSpace
    val androidCs = when (cs) {
        androidx.compose.ui.graphics.colorspace.ColorSpaces.Srgb ->
            android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB)
        androidx.compose.ui.graphics.colorspace.ColorSpaces.DisplayP3 ->
            android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.DISPLAY_P3)
        androidx.compose.ui.graphics.colorspace.ColorSpaces.LinearSrgb ->
            android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.LINEAR_SRGB)
        androidx.compose.ui.graphics.colorspace.ColorSpaces.Bt2020 ->
            android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.BT2020)
        else -> {
            val srgb = convert(androidx.compose.ui.graphics.colorspace.ColorSpaces.Srgb)
            return android.graphics.Color.valueOf(srgb.red, srgb.green, srgb.blue, 1f)
        }
    }
    return android.graphics.Color.valueOf(red, green, blue, 1f, androidCs)
}

private class HighlightNode(
    var shape: Shape,
    var highlight: GlassHighlight
) : Modifier.Node(), DrawModifierNode {
    private val paint = Paint().apply { style = PaintingStyle.Stroke }
    private val shaderCache = RuntimeShaderCache()
    private val outlineCache = OutlineCache()
    private val radiiBuffer = FloatArray(4)
    private var layer: GraphicsLayer? = null
    private var clipPath: Path? = null
    private var prevBlurPx: Float = Float.NaN
    private var prevHighlight: GlassHighlight? = null
    private var prevShaderSize: Size = Size.Unspecified
    private var prevShaderShape: Shape? = null
    private var prevDirection: androidx.compose.ui.unit.LayoutDirection? = null
    private var prevDensity: Float = Float.NaN
    private var cachedShader: Shader? = null
    private var hasRecorded: Boolean = false

    override fun ContentDrawScope.draw() {
        drawContent()
        val hl = highlight
        val l = layer ?: return
        if (!LiquidGlassMath.isSafeSize(size.width, size.height) || hl.width.value <= 0f) return

        val needsRecord = !hasRecorded ||
            hl != prevHighlight ||
            size != prevShaderSize ||
            shape != prevShaderShape ||
            layoutDirection != prevDirection ||
            density != prevDensity

        if (needsRecord) {
            val outline = outlineCache.getOrCreate(shape, size, layoutDirection, density) {
                shape.createOutline(size, layoutDirection, this)
            }
            val path = if (outline is Outline.Rounded) {
                clipPath ?: Path().also { clipPath = it }
            } else null

            val strokePx = (kotlin.math.ceil(hl.width.toPx().coerceAtMost(size.minDimension * 0.5f))) * 2f
            paint.strokeWidth = strokePx
            paint.color = hl.color

            val rawBlurPx = hl.blurRadius.toPx().coerceAtLeast(0f)
            val blurPx = if (rawBlurPx < 0.5f) 0f else rawBlurPx
            if (blurPx != prevBlurPx) {
                paint.asFrameworkPaint().maskFilter =
                    if (blurPx > 0f) BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL) else null
                prevBlurPx = blurPx
            }

            if (Build.VERSION.SDK_INT >= 33) {
                val ok = CornerRadiiExtractor.extract(shape, size, layoutDirection, this, outline, radiiBuffer)
                cachedShader = if (ok) {
                    val key = if (hl.ambient) "Ambient" else "DefaultHighlight"
                    val src = if (hl.ambient) Shaders.AMBIENT_HIGHLIGHT_SHADER else Shaders.DEFAULT_HIGHLIGHT_SHADER
                    val rad = hl.angleDeg.toDouble() * (Math.PI / 180.0)
                    shaderCache.obtain(key, src).apply {
                        setFloatUniform("size", size.width, size.height)
                        setFloatUniform("cornerRadii", radiiBuffer)
                        setFloatUniform("lightDir", kotlin.math.cos(rad).toFloat(), kotlin.math.sin(rad).toFloat())
                        setFloatUniform("falloff", hl.falloff)
                        setFloatUniform("bevelFactor", hl.bevelFactor)
                        if (!hl.ambient) {
                            setColorUniform("color", hl.color.toOpaqueAndroidColor())
                        }
                    }
                } else null
                paint.asFrameworkPaint().shader = cachedShader
            }

            val safeW = kotlin.math.ceil(size.width).toInt() + 2
            val safeH = kotlin.math.ceil(size.height).toInt() + 2
            l.record(size = IntSize(safeW, safeH)) {
                withTransform({ translate(1f, 1f) }) {
                    val c = drawContext.canvas
                    c.save()
                    c.clipOutlineCompat(outline, path)
                    c.drawOutline(outline, paint)
                    c.restore()
                }
            }

            prevHighlight = hl
            prevShaderSize = size
            prevShaderShape = shape
            prevDirection = layoutDirection
            prevDensity = density
            hasRecorded = true
        }

        l.alpha = hl.alpha
        l.blendMode = hl.blendMode
        withTransform({ translate(-1f, -1f) }) {
            drawLayer(l)
        }
    }

    override fun onAttach() {
        layer = requireGraphicsContext().createGraphicsLayer()
        hasRecorded = false
    }

    override fun onDetach() {
        layer?.let {
            requireGraphicsContext().releaseGraphicsLayer(it)
            layer = null
        }
        clipPath = null
        cachedShader = null
        prevHighlight = null
        prevShaderSize = Size.Unspecified
        prevShaderShape = null
        prevDirection = null
        prevDensity = Float.NaN
        prevBlurPx = Float.NaN
        hasRecorded = false
        shaderCache.clear()
        outlineCache.clear()
    }
}

/** Optional drop shadow that handles negative/large offsets without clipping and caches BlurMaskFilter. */
fun Modifier.liquidGlassShadow(
    shape: Shape,
    shadow: GlassShadow = GlassShadow()
): Modifier = this.then(ShadowElement(shape, shadow))

private data class ShadowElement(
    val shape: Shape,
    val shadow: GlassShadow
) : ModifierNodeElement<ShadowNode>() {
    override fun create(): ShadowNode = ShadowNode(shape, shadow)
    override fun update(node: ShadowNode) {
        node.shape = shape
        node.shadow = shadow
        node.invalidateDraw()
    }
    override fun InspectorInfo.inspectableProperties() {
        name = "liquidGlassShadow"
        properties["shape"] = shape
        properties["shadow"] = shadow
    }
}

private class ShadowNode(
    var shape: Shape,
    var shadow: GlassShadow
) : Modifier.Node(), DrawModifierNode {
    private val paint = Paint()
    private val outlineCache = OutlineCache()
    private var layer: GraphicsLayer? = null
    private var prevBlurPx: Float = Float.NaN
    private var prevShadow: GlassShadow? = null
    private var prevShape: Shape? = null
    private var prevSize: Size = Size.Unspecified
    private var prevDirection: androidx.compose.ui.unit.LayoutDirection? = null
    private var prevDensity: Float = Float.NaN
    private var cachedTopLeftX: Float = 0f
    private var cachedTopLeftY: Float = 0f
    private var hasRecorded: Boolean = false

    override fun ContentDrawScope.draw() {
        val sh = shadow
        val l = layer
        if (l != null && LiquidGlassMath.isSafeSize(size.width, size.height)) {
            val needsRecord = !hasRecorded ||
                sh != prevShadow ||
                shape != prevShape ||
                size != prevSize ||
                layoutDirection != prevDirection ||
                density != prevDensity

            if (needsRecord) {
                val radiusPx = sh.radius.toPx().coerceAtLeast(0f)
                val ox = sh.offset.x.toPx()
                val oy = sh.offset.y.toPx()
                val bounds = LiquidGlassMath.computeShadowLayerBounds(size.width, size.height, radiusPx, ox, oy)
                cachedTopLeftX = bounds.layerTopLeftX
                cachedTopLeftY = bounds.layerTopLeftY
                val outline = outlineCache.getOrCreate(shape, size, layoutDirection, density) {
                    shape.createOutline(size, layoutDirection, this)
                }
                paint.color = sh.color
                if (radiusPx != prevBlurPx) {
                    paint.asFrameworkPaint().maskFilter =
                        if (radiusPx > 0f) BlurMaskFilter(radiusPx, BlurMaskFilter.Blur.NORMAL) else null
                    prevBlurPx = radiusPx
                }
                l.record(size = IntSize(bounds.width, bounds.height)) {
                    val c = drawContext.canvas
                    c.save()
                    c.translate(bounds.drawOffsetX + ox, bounds.drawOffsetY + oy)
                    c.drawOutline(outline, paint)
                    c.translate(-ox, -oy)
                    c.drawOutline(outline, ClearMaskPaint)
                    c.restore()
                }
                prevShadow = sh
                prevShape = shape
                prevSize = size
                prevDirection = layoutDirection
                prevDensity = density
                hasRecorded = true
            }
            l.alpha = sh.alpha
            l.blendMode = sh.blendMode
            withTransform({ translate(cachedTopLeftX, cachedTopLeftY) }) {
                drawLayer(l)
            }
        }
        drawContent()
    }

    override fun onAttach() {
        layer = requireGraphicsContext().createGraphicsLayer().apply {
            compositingStrategy = CompositingStrategy.Offscreen
        }
        hasRecorded = false
    }

    override fun onDetach() {
        layer?.let {
            requireGraphicsContext().releaseGraphicsLayer(it)
            layer = null
        }
        prevBlurPx = Float.NaN
        prevShadow = null
        prevShape = null
        prevSize = Size.Unspecified
        prevDirection = null
        prevDensity = Float.NaN
        cachedTopLeftX = 0f
        cachedTopLeftY = 0f
        hasRecorded = false
        outlineCache.clear()
    }
}

/** Optional inner shadow (API 31+) with proper detach state reset for Compose node reuse. */
fun Modifier.liquidGlassInnerShadow(
    shape: Shape,
    shadow: GlassInnerShadow = GlassInnerShadow()
): Modifier = this.then(InnerShadowElement(shape, shadow))

private data class InnerShadowElement(
    val shape: Shape,
    val shadow: GlassInnerShadow
) : ModifierNodeElement<InnerShadowNode>() {
    override fun create(): InnerShadowNode = InnerShadowNode(shape, shadow)
    override fun update(node: InnerShadowNode) {
        node.shape = shape
        node.shadow = shadow
        node.invalidateDraw()
    }
    override fun InspectorInfo.inspectableProperties() {
        name = "liquidGlassInnerShadow"
        properties["shape"] = shape
        properties["shadow"] = shadow
    }
}

private class InnerShadowNode(
    var shape: Shape,
    var shadow: GlassInnerShadow
) : Modifier.Node(), DrawModifierNode {
    private val paint = Paint()
    private val outlineCache = OutlineCache()
    private var layer: GraphicsLayer? = null
    private var clipPath: Path? = null
    private var prevRadiusPx: Float = Float.NaN
    private var prevShadow: GlassInnerShadow? = null
    private var prevShape: Shape? = null
    private var prevSize: Size = Size.Unspecified
    private var prevDirection: androidx.compose.ui.unit.LayoutDirection? = null
    private var prevDensity: Float = Float.NaN
    private var hasRecorded: Boolean = false

    override fun ContentDrawScope.draw() {
        drawContent()
        if (Build.VERSION.SDK_INT < 31) return
        val sh = shadow
        val l = layer ?: return
        if (!LiquidGlassMath.isSafeSize(size.width, size.height)) return

        val outline = outlineCache.getOrCreate(shape, size, layoutDirection, density) {
            shape.createOutline(size, layoutDirection, this)
        }
        val path = if (outline is Outline.Rounded) {
            clipPath ?: Path().also { clipPath = it }
        } else null

        val needsRecord = !hasRecorded ||
            sh != prevShadow ||
            shape != prevShape ||
            size != prevSize ||
            layoutDirection != prevDirection ||
            density != prevDensity

        if (needsRecord) {
            val radiusPx = sh.radius.toPx().coerceAtLeast(0f)
            val ox = sh.offset.x.toPx()
            val oy = sh.offset.y.toPx()

            paint.color = sh.color
            if (radiusPx != prevRadiusPx) {
                l.renderEffect = if (radiusPx > 0f) {
                    androidx.compose.ui.graphics.BlurEffect(
                        radiusX = radiusPx,
                        radiusY = radiusPx,
                        edgeTreatment = androidx.compose.ui.graphics.TileMode.Decal
                    )
                } else null
                prevRadiusPx = radiusPx
            }

            // Inner clip is redundant: the filled outline covers only the shape and ClearMaskPaint only erases.
            l.record {
                val c = drawContext.canvas
                c.save()
                c.drawOutline(outline, paint)
                c.translate(ox, oy)
                c.drawOutline(outline, ClearMaskPaint)
                c.restore()
            }
            prevShadow = sh
            prevShape = shape
            prevSize = size
            prevDirection = layoutDirection
            prevDensity = density
            hasRecorded = true
        }

        l.alpha = sh.alpha
        l.blendMode = sh.blendMode
        val c = drawContext.canvas
        c.save()
        c.clipOutlineCompat(outline, path)
        drawLayer(l)
        c.restore()
    }

    override fun onAttach() {
        layer = requireGraphicsContext().createGraphicsLayer().apply {
            compositingStrategy = CompositingStrategy.Offscreen
        }
        prevRadiusPx = Float.NaN
        hasRecorded = false
    }

    override fun onDetach() {
        layer?.let {
            requireGraphicsContext().releaseGraphicsLayer(it)
            layer = null
        }
        clipPath = null
        prevRadiusPx = Float.NaN
        prevShadow = null
        prevShape = null
        prevSize = Size.Unspecified
        prevDirection = null
        prevDensity = Float.NaN
        hasRecorded = false
        outlineCache.clear()
    }
}
