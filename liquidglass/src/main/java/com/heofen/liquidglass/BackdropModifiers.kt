package com.heofen.liquidglass

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireGraphicsContext
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import kotlin.math.ceil

private val DefaultLayerOnDraw: ContentDrawScope.() -> Unit = { drawContent() }

private class ProxyContentDrawScope(
    delegate: ContentDrawScope,
    private val contentLayer: GraphicsLayer
) : ContentDrawScope by delegate {
    override fun drawContent() {
        drawLayer(contentLayer)
    }
}

/**
 * Remembers a [LayerBackdrop] whose capture resolution can be dynamically changed at runtime
 * via [LayerBackdrop.scale] or via the `scale` parameter of [Modifier.layerBackdrop].
 */
@Composable
fun rememberLayerBackdrop(
    graphicsLayer: GraphicsLayer = rememberGraphicsLayer(),
    initialScale: Float = 1f,
    cacheAsTexture: Boolean = true,
    forceOffscreenCache: Boolean = false,
    onDraw: ContentDrawScope.() -> Unit = DefaultLayerOnDraw
): LayerBackdrop {
    return remember(graphicsLayer, onDraw) {
        LayerBackdrop(
            graphicsLayer = graphicsLayer,
            onDraw = onDraw,
            initialScale = initialScale,
            cacheAsTexture = cacheAsTexture,
            forceOffscreenCache = forceOffscreenCache
        )
    }.also {
        it.cacheAsTexture = cacheAsTexture
        it.forceOffscreenCache = forceOffscreenCache
    }
}

/**
 * Records this composable's rendered content into [backdrop] with optional frame-level
 * dynamic downscaling via [scale] (values in `[0.1f, 1.0f]`).
 */
fun Modifier.layerBackdrop(
    backdrop: LayerBackdrop,
    scale: (() -> Float)? = null
): Modifier = this.then(LayerBackdropElement(backdrop, scale))

private class LayerBackdropElement(
    val backdrop: LayerBackdrop,
    val scale: (() -> Float)?
) : ModifierNodeElement<LayerBackdropNode>() {
    override fun create(): LayerBackdropNode = LayerBackdropNode(backdrop, scale)

    override fun update(node: LayerBackdropNode) {
        val prevBackdrop = node.backdrop
        val prevScale = node.scale
        if (prevBackdrop !== backdrop) {
            prevBackdrop.setLayerCoordinates(node, null)
            prevBackdrop.clearExternalScaleProvider(node)
            node.backdrop = backdrop
        }
        node.scale = scale
        backdrop.setExternalScaleProvider(node, scale)
        if (prevBackdrop !== backdrop || prevScale !== scale) {
            node.invalidateDraw()
        }
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "layerBackdrop"
        properties["backdrop"] = backdrop
        properties["scale"] = scale
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LayerBackdropElement) return false
        return backdrop == other.backdrop && scale == other.scale
    }

    override fun hashCode(): Int = 31 * backdrop.hashCode() + (scale?.hashCode() ?: 0)
}

private class LayerBackdropNode(
    var backdrop: LayerBackdrop,
    var scale: (() -> Float)?
) : Modifier.Node(),
    DrawModifierNode,
    GlobalPositionAwareModifierNode,
    androidx.compose.ui.node.LayoutAwareModifierNode {

    private var contentLayer: GraphicsLayer? = null
    private var lastProxyDelegate: ContentDrawScope? = null
    private var lastProxyLayer: GraphicsLayer? = null
    private var cachedProxy: ProxyContentDrawScope? = null

    private var lastSrcW: Float = Float.NaN
    private var lastSrcH: Float = Float.NaN
    private var lastTargetScale: Float = Float.NaN
    private var cachedScaledW: Int = 1
    private var cachedScaledH: Int = 1
    private var cachedSx: Float = 1f
    private var cachedSy: Float = 1f

    override fun onAttach() {
        contentLayer = requireGraphicsContext().createGraphicsLayer().apply {
            compositingStrategy = CompositingStrategy.Auto
        }
        backdrop.setExternalScaleProvider(this, scale)
    }

    override fun ContentDrawScope.draw() {
        val srcSize = size
        if (!LiquidGlassMath.isSafeSize(srcSize.width, srcSize.height)) {
            drawContent()
            return
        }

        // Prevent self-reentrancy if this backdrop is already being recorded.
        if (BackdropDrawGuard.isActive(backdrop)) {
            drawContent()
            return
        }

        val shouldCapture = backdrop.captureEnabled || !backdrop.hasRecordedFrame
        if (!shouldCapture) {
            BackdropDrawGuard.runGuarded(backdrop) {
                drawContent()
            }
            return
        }

        val targetScale = LiquidGlassMath.quantizeScale(backdrop.resolveScale())
        if (srcSize.width != lastSrcW || srcSize.height != lastSrcH || targetScale != lastTargetScale) {
            val scaled = LiquidGlassMath.computeScaledDimensions(srcSize.width, srcSize.height, targetScale)
            lastSrcW = srcSize.width
            lastSrcH = srcSize.height
            lastTargetScale = targetScale
            cachedScaledW = scaled.width
            cachedScaledH = scaled.height
            cachedSx = scaled.scaleX
            cachedSy = scaled.scaleY
        }
        val sx = cachedSx
        val sy = cachedSy
        val layer = backdrop.graphicsLayer
        val layerSize = IntSize(cachedScaledW, cachedScaledH)

        layer.compositingStrategy = if (backdrop.shouldUseOffscreenTexture(targetScale, srcSize.width * srcSize.height)) {
            CompositingStrategy.Offscreen
        } else {
            CompositingStrategy.Auto
        }

        BackdropDrawGuard.runGuarded(backdrop) {
            val isDefaultFullScale = backdrop.onDraw === DefaultLayerOnDraw &&
                targetScale >= LiquidGlassMath.FULL_SCALE_THRESHOLD
            val cLayer = contentLayer

            if (isDefaultFullScale || cLayer == null) {
                if (isDefaultFullScale) {
                    // Single pass: record once into backdrop layer and draw directly to screen.
                    recordSafe(this@LayerBackdropNode, layer, layerSize) {
                        this@draw.drawContent()
                    }
                    layer.pivotOffset = androidx.compose.ui.geometry.Offset.Zero
                    layer.scaleX = 1f
                    layer.scaleY = 1f
                    drawLayer(layer)
                } else {
                    drawContent()
                    recordBackdropLayer(this, layer, layerSize, srcSize, sx, sy, this)
                }
            } else {
                // Single Compose subtree traversal: record once into contentLayer,
                // draw it to screen, and replay it into the (optionally downscaled) backdrop layer.
                val fullSize = IntSize(
                    ceil(srcSize.width).toInt().coerceAtLeast(1),
                    ceil(srcSize.height).toInt().coerceAtLeast(1)
                )
                recordSafe(this@LayerBackdropNode, cLayer, fullSize) {
                    this@draw.drawContent()
                }
                cLayer.pivotOffset = androidx.compose.ui.geometry.Offset.Zero
                cLayer.scaleX = 1f
                cLayer.scaleY = 1f
                drawLayer(cLayer)

                val proxy = obtainProxy(this, cLayer)
                recordBackdropLayer(this, layer, layerSize, srcSize, sx, sy, proxy)
            }

            layer.pivotOffset = androidx.compose.ui.geometry.Offset.Zero
            layer.scaleX = if (sx != 1f) 1f / sx else 1f
            layer.scaleY = if (sy != 1f) 1f / sy else 1f
            backdrop.recordedScaleX = sx
            backdrop.recordedScaleY = sy
            backdrop.hasRecordedFrame = true
        }
    }

    private fun recordBackdropLayer(
        drawScope: ContentDrawScope,
        layer: GraphicsLayer,
        layerSize: IntSize,
        srcSize: androidx.compose.ui.geometry.Size,
        sx: Float,
        sy: Float,
        onDrawScope: ContentDrawScope
    ) {
        with(drawScope) {
            recordSafe(this@LayerBackdropNode, layer, layerSize) {
                val targetCanvas = drawScope.drawContext.canvas
                val prevSize = drawScope.drawContext.size
                targetCanvas.save()
                try {
                    if (sx != 1f || sy != 1f) {
                        targetCanvas.scale(sx, sy)
                    }
                    drawScope.drawContext.size = srcSize
                    backdrop.onDraw(onDrawScope)
                } finally {
                    drawScope.drawContext.size = prevSize
                    targetCanvas.restore()
                }
            }
        }
    }

    private fun obtainProxy(delegate: ContentDrawScope, layer: GraphicsLayer): ProxyContentDrawScope {
        val existing = cachedProxy
        if (existing != null && lastProxyDelegate === delegate && lastProxyLayer === layer) {
            return existing
        }
        return ProxyContentDrawScope(delegate, layer).also {
            cachedProxy = it
            lastProxyDelegate = delegate
            lastProxyLayer = layer
        }
    }

    override fun onPlaced(coordinates: LayoutCoordinates) {
        if (coordinates.isAttached) {
            backdrop.setLayerCoordinates(this, coordinates)
        }
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        if (coordinates.isAttached) {
            backdrop.setLayerCoordinates(this, coordinates)
        }
    }

    override fun onDetach() {
        backdrop.setLayerCoordinates(this, null)
        backdrop.clearExternalScaleProvider(this)
        contentLayer?.let {
            requireGraphicsContext().releaseGraphicsLayer(it)
            contentLayer = null
        }
        cachedProxy = null
        lastProxyDelegate = null
        lastProxyLayer = null
        lastSrcW = Float.NaN
        lastSrcH = Float.NaN
        lastTargetScale = Float.NaN
    }
}

@Immutable
object EmptyBackdrop : Backdrop {
    override val isCoordinatesDependent: Boolean = false

    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?
    ) = Unit
}

@Immutable
private class CanvasBackdrop(
    val onDraw: DrawScope.() -> Unit
) : Backdrop {
    override val isCoordinatesDependent: Boolean = false

    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?
    ) {
        onDraw()
    }
}

@Composable
fun rememberCanvasBackdrop(onDraw: DrawScope.() -> Unit): Backdrop =
    remember(onDraw) { CanvasBackdrop(onDraw) }

@Immutable
private class Combined2Backdrops(
    val backdrop1: Backdrop,
    val backdrop2: Backdrop
) : Backdrop {
    override val isCoordinatesDependent: Boolean =
        backdrop1.isCoordinatesDependent || backdrop2.isCoordinatesDependent

    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?
    ) {
        with(backdrop1) { drawBackdrop(density, coordinates, layerBlock) }
        with(backdrop2) { drawBackdrop(density, coordinates, layerBlock) }
    }
}

@Immutable
private class CombinedBackdrops(
    val backdrops: Array<out Backdrop>
) : Backdrop {
    override val isCoordinatesDependent: Boolean = backdrops.any { it.isCoordinatesDependent }

    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?
    ) {
        for (backdrop in backdrops) {
            with(backdrop) { drawBackdrop(density, coordinates, layerBlock) }
        }
    }
}

@Composable
fun rememberCombinedBackdrop(backdrop1: Backdrop, backdrop2: Backdrop): Backdrop =
    remember(backdrop1, backdrop2) { Combined2Backdrops(backdrop1, backdrop2) }

@Composable
fun rememberCombinedBackdrop(vararg backdrops: Backdrop): Backdrop =
    remember(*backdrops) { CombinedBackdrops(backdrops.copyOf()) }

internal fun trackBackdropConsumer(backdrop: Backdrop, attach: Boolean) {
    when (backdrop) {
        is LayerBackdrop -> if (attach) backdrop.onConsumerAttached() else backdrop.onConsumerDetached()
        is Combined2Backdrops -> {
            trackBackdropConsumer(backdrop.backdrop1, attach)
            trackBackdropConsumer(backdrop.backdrop2, attach)
        }
        is CombinedBackdrops -> {
            for (b in backdrop.backdrops) {
                trackBackdropConsumer(b, attach)
            }
        }
    }
}

internal fun updateBackdropConsumerArea(backdrop: Backdrop, owner: Any, areaPx: Float) {
    when (backdrop) {
        is LayerBackdrop -> backdrop.updateConsumerArea(owner, areaPx)
        is Combined2Backdrops -> {
            updateBackdropConsumerArea(backdrop.backdrop1, owner, areaPx)
            updateBackdropConsumerArea(backdrop.backdrop2, owner, areaPx)
        }
        is CombinedBackdrops -> {
            for (b in backdrop.backdrops) {
                updateBackdropConsumerArea(b, owner, areaPx)
            }
        }
    }
}

internal fun removeBackdropConsumerArea(backdrop: Backdrop, owner: Any) {
    when (backdrop) {
        is LayerBackdrop -> backdrop.removeConsumerArea(owner)
        is Combined2Backdrops -> {
            removeBackdropConsumerArea(backdrop.backdrop1, owner)
            removeBackdropConsumerArea(backdrop.backdrop2, owner)
        }
        is CombinedBackdrops -> {
            for (b in backdrop.backdrops) {
                removeBackdropConsumerArea(b, owner)
            }
        }
    }
}

internal fun removeBackdropCycleConsumer(backdrop: Backdrop, layer: GraphicsLayer) {
    when (backdrop) {
        is LayerBackdrop -> backdrop.removeCycleConsumer(layer)
        is Combined2Backdrops -> {
            removeBackdropCycleConsumer(backdrop.backdrop1, layer)
            removeBackdropCycleConsumer(backdrop.backdrop2, layer)
        }
        is CombinedBackdrops -> {
            for (b in backdrop.backdrops) {
                removeBackdropCycleConsumer(b, layer)
            }
        }
    }
}
