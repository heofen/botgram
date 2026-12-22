package com.heofen.liquidglass

import android.os.Build
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.ObserverModifierNode
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.observeReads
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.node.requireGraphicsContext
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize

internal class DrawBackdropElement(
    val backdrop: Backdrop,
    val shapeSpec: ShapeSpec,
    val effects: BackdropEffectScope.() -> Unit,
    val renderScale: (() -> Float)?,
    val autoBlurDownscale: Boolean,
    val layerBlock: (GraphicsLayerScope.() -> Unit)?,
    val exportedBackdrop: LayerBackdrop?,
    val onDrawBehind: (DrawScope.() -> Unit)?,
    val onDrawBackdrop: DrawScope.(DrawScope.() -> Unit) -> Unit,
    val onDrawSurface: (DrawScope.() -> Unit)?,
    val onDrawFront: (DrawScope.() -> Unit)?
) : ModifierNodeElement<DrawBackdropNode>() {
    override fun create(): DrawBackdropNode = DrawBackdropNode(
        backdrop = backdrop,
        shapeSpec = shapeSpec,
        effects = effects,
        renderScale = renderScale,
        autoBlurDownscale = autoBlurDownscale,
        layerBlock = layerBlock,
        exportedBackdrop = exportedBackdrop,
        onDrawBehind = onDrawBehind,
        onDrawBackdrop = onDrawBackdrop,
        onDrawSurface = onDrawSurface,
        onDrawFront = onDrawFront
    )

    override fun update(node: DrawBackdropNode) {
        node.updateFrom(this)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "drawLiquidGlass"
        properties["backdrop"] = backdrop
        properties["shapeSpec"] = shapeSpec
        properties["autoBlurDownscale"] = autoBlurDownscale
        properties["renderScale"] = renderScale
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DrawBackdropElement) return false
        return backdrop == other.backdrop &&
            shapeSpec == other.shapeSpec &&
            effects == other.effects &&
            renderScale == other.renderScale &&
            autoBlurDownscale == other.autoBlurDownscale &&
            layerBlock == other.layerBlock &&
            exportedBackdrop == other.exportedBackdrop &&
            onDrawBehind == other.onDrawBehind &&
            onDrawBackdrop == other.onDrawBackdrop &&
            onDrawSurface == other.onDrawSurface &&
            onDrawFront == other.onDrawFront
    }

    override fun hashCode(): Int {
        var r = backdrop.hashCode()
        r = 31 * r + shapeSpec.hashCode()
        r = 31 * r + effects.hashCode()
        r = 31 * r + (renderScale?.hashCode() ?: 0)
        r = 31 * r + autoBlurDownscale.hashCode()
        r = 31 * r + (layerBlock?.hashCode() ?: 0)
        r = 31 * r + (exportedBackdrop?.hashCode() ?: 0)
        r = 31 * r + (onDrawBehind?.hashCode() ?: 0)
        r = 31 * r + onDrawBackdrop.hashCode()
        r = 31 * r + (onDrawSurface?.hashCode() ?: 0)
        r = 31 * r + (onDrawFront?.hashCode() ?: 0)
        return r
    }
}

internal class DrawBackdropNode(
    private var backdrop: Backdrop,
    private var shapeSpec: ShapeSpec,
    private var effects: BackdropEffectScope.() -> Unit,
    private var renderScale: (() -> Float)?,
    private var autoBlurDownscale: Boolean,
    private var layerBlock: (GraphicsLayerScope.() -> Unit)?,
    private var exportedBackdrop: LayerBackdrop?,
    private var onDrawBehind: (DrawScope.() -> Unit)?,
    private var onDrawBackdrop: DrawScope.(DrawScope.() -> Unit) -> Unit,
    private var onDrawSurface: (DrawScope.() -> Unit)?,
    private var onDrawFront: (DrawScope.() -> Unit)?
) : Modifier.Node(),
    LayoutModifierNode,
    DrawModifierNode,
    GlobalPositionAwareModifierNode,
    androidx.compose.ui.node.LayoutAwareModifierNode,
    ObserverModifierNode {

    private val effectScope = BackdropEffectScope()
    private val prevOps = ArrayList<BackdropEffectScope.EffectOp>(6)
    private val outlineCache = OutlineCache()
    private val radiiBuffer = FloatArray(4)
    private val scaledRadiiBuffer = FloatArray(4)

    private var graphicsLayer: GraphicsLayer? = null
    private var preBlurLayer: GraphicsLayer? = null
    private var lastCoordinates: LayoutCoordinates? = null
    private val positionInRootStatePacked = mutableLongStateOf(Offset.Unspecified.packedValue)
    private var lastResolvedShape: Shape? = null
    private var lastAreaPx: Float = Float.NaN

    // Cached geometry inputs/results to avoid per-frame data-class allocations.
    private var lastGeoW: Float = Float.NaN
    private var lastGeoH: Float = Float.NaN
    private var lastGeoPad: Float = Float.NaN
    private var lastGeoScale: Float = Float.NaN
    private var lastGeometry: LiquidGlassMath.ConsumerLayerGeometry? = null

    private var lastPreGeoW: Float = Float.NaN
    private var lastPreGeoH: Float = Float.NaN
    private var lastPreGeoPad: Float = Float.NaN
    private var lastPreGeoScale: Float = Float.NaN
    private var lastPreGeometry: LiquidGlassMath.ConsumerLayerGeometry? = null

    private var lastCompiledSplit: Boolean = false
    private var lastCompiledSplitIndex: Int = -1
    private var compiledDirty: Boolean = true
    private var effectsObserved: Boolean = false
    private var hasLayerRenderEffect: Boolean = false

    // Reusable closure for drawing the consumer layer.
    private var activeDrawLayer: GraphicsLayer? = null
    private var activeDrawOffsetX: Float = 0f
    private var activeDrawOffsetY: Float = 0f
    private val drawLayerAction: DrawScope.() -> Unit = {
        val target = activeDrawLayer
        if (target != null) {
            withTransform({
                if (activeDrawOffsetX != 0f || activeDrawOffsetY != 0f) {
                    translate(activeDrawOffsetX, activeDrawOffsetY)
                }
            }) {
                drawLayer(target)
            }
        }
    }

    // Cached API 31-32 DstIn fallback resources.
    private var fallbackPaint: androidx.compose.ui.graphics.Paint? = null
    private var fallbackStops: FloatArray? = null
    private var fallbackAlphas: FloatArray? = null
    private var fallbackBrush: Brush? = null

    private val layoutLayerBlock: GraphicsLayerScope.() -> Unit = {
        clip = true
        shape = shapeSpec.resolve()
        // Auto avoids an extra forced offscreen FBO per glass widget.
        compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Auto
    }

    fun updateFrom(element: DrawBackdropElement) {
        val oldBackdrop = backdrop
        if (oldBackdrop !== element.backdrop) {
            if (isAttached) {
                graphicsLayer?.let { removeBackdropCycleConsumer(oldBackdrop, it) }
                preBlurLayer?.let { removeBackdropCycleConsumer(oldBackdrop, it) }
                removeBackdropConsumerArea(oldBackdrop, this)
                trackBackdropConsumer(oldBackdrop, attach = false)
                trackBackdropConsumer(element.backdrop, attach = true)
            }
            backdrop = element.backdrop
            lastAreaPx = Float.NaN
            if (backdrop.isCoordinatesDependent) {
                if (isAttached && lastCoordinates == null) {
                    val coords = requireLayoutCoordinates()
                    if (coords.isAttached) {
                        lastCoordinates = coords
                        positionInRootStatePacked.longValue = coords.positionInRoot().packedValue
                    }
                }
            } else {
                lastCoordinates = null
                positionInRootStatePacked.longValue = Offset.Unspecified.packedValue
            }
        }
        val oldExported = exportedBackdrop
        if (oldExported !== element.exportedBackdrop) {
            oldExported?.setLayerCoordinates(this, null)
            exportedBackdrop = element.exportedBackdrop
            if (isAttached && exportedBackdrop != null) {
                val coords = lastCoordinates ?: requireLayoutCoordinates()
                if (coords.isAttached) {
                    exportedBackdrop?.setLayerCoordinates(this, coords)
                }
            }
        }
        val effectsChanged = effects != element.effects || shapeSpec != element.shapeSpec
        shapeSpec = element.shapeSpec
        effects = element.effects
        renderScale = element.renderScale
        autoBlurDownscale = element.autoBlurDownscale
        layerBlock = element.layerBlock
        onDrawBehind = element.onDrawBehind
        onDrawBackdrop = element.onDrawBackdrop
        onDrawSurface = element.onDrawSurface
        onDrawFront = element.onDrawFront
        if (effectsChanged) {
            // Re-run Phase 1 to observe any newly captured values; compiledDirty is set only if ops change.
            effectsObserved = false
        }
        invalidateDraw()
    }

    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints
    ): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(0, 0, layerBlock = layoutLayerBlock)
        }
    }

    override fun ContentDrawScope.draw() {
        val widgetSize = size
        if (!LiquidGlassMath.isSafeSize(widgetSize.width, widgetSize.height)) {
            drawContent()
            return
        }

        val areaPx = widgetSize.width * widgetSize.height
        if (areaPx != lastAreaPx) {
            lastAreaPx = areaPx
            updateBackdropConsumerArea(backdrop, this, areaPx)
        }

        val layer = graphicsLayer
        if (layer == null) {
            onDrawBehind?.invoke(this)
            onDrawSurface?.invoke(this)
            drawContent()
            onDrawFront?.invoke(this)
            return
        }

        if (backdrop.isCoordinatesDependent) {
            // Snapshot read guarantees redraw even when onGloballyPositioned/onPlaced runs during layout/dispatch.
            @Suppress("UNUSED_VARIABLE")
            val observedPos = positionInRootStatePacked.longValue
        }

        val resolvedShape = shapeSpec.resolve()
        val envChanged = effectScope.density != density ||
            effectScope.fontScale != fontScale ||
            effectScope.size != widgetSize ||
            effectScope.layoutDirection != layoutDirection ||
            lastResolvedShape != resolvedShape

        if (!effectsObserved || envChanged) {
            val shapeChanged = lastResolvedShape != resolvedShape
            val sizeChanged = effectScope.size != widgetSize
            val scaleEnvChanged = effectScope.density != density ||
                effectScope.fontScale != fontScale ||
                effectScope.layoutDirection != layoutDirection
            effectScope.density = density
            effectScope.fontScale = fontScale
            effectScope.size = widgetSize
            effectScope.layoutDirection = layoutDirection
            lastResolvedShape = resolvedShape
            observePhase1Effects(forceCompileDirty = shapeChanged || sizeChanged || scaleEnvChanged)
        }

        val requestedScale = LiquidGlassMath.quantizeScale(renderScale?.invoke() ?: 1f)
        val effectiveScale = if (autoBlurDownscale) {
            minOf(
                requestedScale,
                LiquidGlassMath.computeAutoBlurScale(
                    blurRadiusPx = effectScope.maxBlurRadiusPx,
                    hasLens = effectScope.hasLens
                )
            )
        } else {
            requestedScale
        }

        val exported = exportedBackdrop
        val canBypassConsumerLayer = effectScope.ops.isEmpty() &&
            effectiveScale >= LiquidGlassMath.FULL_SCALE_THRESHOLD &&
            !effectScope.hasVerticalAlphaMaskFallback &&
            exported == null

        if (canBypassConsumerLayer) {
            if (hasLayerRenderEffect) {
                layer.renderEffect = null
                hasLayerRenderEffect = false
                compiledDirty = true
            }
            releasePreBlurLayer()
            onDrawBehind?.invoke(this)
            val nodeDensity = requireDensity()
            BackdropDrawGuard.runWithConsumerLayer(layer) {
                onDrawBackdrop(this) {
                    with(backdrop) {
                        drawBackdrop(
                            density = nodeDensity,
                            coordinates = lastCoordinates,
                            layerBlock = layerBlock
                        )
                    }
                }
            }
            onDrawSurface?.invoke(this)
            drawContent()
            onDrawFront?.invoke(this)
            return
        }

        val preBlurScale = if (
            Build.VERSION.SDK_INT >= 31 &&
            autoBlurDownscale &&
            effectScope.hasLens &&
            effectScope.firstLensIndex > 0 &&
            effectScope.maxPreBlurRadiusPx >= 12f
        ) {
            LiquidGlassMath.quantizeScale(
                minOf(
                    requestedScale,
                    LiquidGlassMath.computeAutoBlurScale(
                        blurRadiusPx = effectScope.maxPreBlurRadiusPx,
                        hasLens = false
                    )
                )
            )
        } else {
            effectiveScale
        }
        val useSplitPreBlur = Build.VERSION.SDK_INT >= 31 &&
            effectScope.hasLens &&
            effectScope.firstLensIndex > 0 &&
            preBlurScale < effectiveScale - 0.01f

        val geometry = obtainGeometry(
            width = widgetSize.width,
            height = widgetSize.height,
            paddingPx = effectScope.requiredPaddingPx,
            renderScale = effectiveScale
        )
        val preGeometry = if (useSplitPreBlur) {
            obtainPreGeometry(
                width = widgetSize.width,
                height = widgetSize.height,
                paddingPx = effectScope.requiredPaddingPx,
                renderScale = preBlurScale
            )
        } else {
            releasePreBlurLayer()
            null
        }

        val splitChanged = useSplitPreBlur != lastCompiledSplit ||
            (useSplitPreBlur && effectScope.firstLensIndex != lastCompiledSplitIndex)

        if (compiledDirty || splitChanged || (useSplitPreBlur && preBlurLayer == null)) {
            val isDownscaled = geometry.scaleX < LiquidGlassMath.FULL_SCALE_THRESHOLD ||
                geometry.scaleY < LiquidGlassMath.FULL_SCALE_THRESHOLD
            layer.compositingStrategy = if (isDownscaled) {
                CompositingStrategy.Offscreen
            } else {
                CompositingStrategy.Auto
            }
            if (Build.VERSION.SDK_INT >= 31) {
                val cachedOutline = outlineCache.getOrCreate(
                    shape = resolvedShape,
                    size = widgetSize,
                    layoutDirection = layoutDirection,
                    density = density
                ) {
                    resolvedShape.createOutline(widgetSize, layoutDirection, this)
                }
                if (useSplitPreBlur && preGeometry != null) {
                    val pLayer = preBlurLayer ?: requireGraphicsContext().createGraphicsLayer().also {
                        preBlurLayer = it
                    }
                    pLayer.compositingStrategy = CompositingStrategy.Offscreen
                    val preCompiled = BackdropEffectCompiler.compile(
                        scope = effectScope,
                        shape = resolvedShape,
                        cachedOutline = cachedOutline,
                        geometry = preGeometry,
                        radiiBuffer = radiiBuffer,
                        scaledRadiiBuffer = scaledRadiiBuffer,
                        startIndex = 0,
                        endIndex = effectScope.firstLensIndex
                    )
                    pLayer.renderEffect = preCompiled?.asComposeRenderEffect()

                    val mainCompiled = BackdropEffectCompiler.compile(
                        scope = effectScope,
                        shape = resolvedShape,
                        cachedOutline = cachedOutline,
                        geometry = geometry,
                        radiiBuffer = radiiBuffer,
                        scaledRadiiBuffer = scaledRadiiBuffer,
                        startIndex = effectScope.firstLensIndex,
                        endIndex = effectScope.ops.size
                    )
                    layer.renderEffect = mainCompiled?.asComposeRenderEffect()
                    hasLayerRenderEffect = mainCompiled != null
                } else {
                    val compiled = BackdropEffectCompiler.compile(
                        scope = effectScope,
                        shape = resolvedShape,
                        cachedOutline = cachedOutline,
                        geometry = geometry,
                        radiiBuffer = radiiBuffer,
                        scaledRadiiBuffer = scaledRadiiBuffer
                    )
                    layer.renderEffect = compiled?.asComposeRenderEffect()
                    hasLayerRenderEffect = compiled != null
                }
            }
            lastCompiledSplit = useSplitPreBlur
            lastCompiledSplitIndex = if (useSplitPreBlur) effectScope.firstLensIndex else -1
            compiledDirty = false
        }

        if (exported != null) {
            exported.addCycleConsumer(layer)
            preBlurLayer?.let { exported.addCycleConsumer(it) }
            recordBackdropLayer(layer, widgetSize, geometry, preGeometry)
            val exportSize = LiquidGlassMath.computeScaledDimensions(widgetSize.width, widgetSize.height, 1f)
            recordSafe(this@DrawBackdropNode, exported.graphicsLayer, IntSize(exportSize.width, exportSize.height)) {
                onDrawBehind?.invoke(this@draw)
                drawLayerWithOffset(layer, geometry.offsetXUnscaled, geometry.offsetYUnscaled)
                onDrawSurface?.invoke(this@draw)
                if (onDrawFront != null) {
                    onDrawFront?.invoke(this@draw)
                }
            }
            exported.graphicsLayer.pivotOffset = Offset.Zero
            exported.graphicsLayer.scaleX = 1f
            exported.graphicsLayer.scaleY = 1f
            exported.recordedScaleX = 1f
            exported.recordedScaleY = 1f
            exported.hasRecordedFrame = true

            if (onDrawFront == null) {
                drawLayer(exported.graphicsLayer)
                drawContent()
            } else {
                onDrawBehind?.invoke(this)
                drawBackdropLayerVisual(layer, widgetSize, geometry)
                onDrawSurface?.invoke(this)
                drawContent()
                onDrawFront?.invoke(this)
            }
        } else {
            onDrawBehind?.invoke(this)
            recordBackdropLayer(layer, widgetSize, geometry, preGeometry)
            drawBackdropLayerVisual(layer, widgetSize, geometry)
            onDrawSurface?.invoke(this)
            drawContent()
            onDrawFront?.invoke(this)
        }
    }

    private fun ContentDrawScope.recordBackdropLayer(
        layer: GraphicsLayer,
        widgetSize: Size,
        geometry: LiquidGlassMath.ConsumerLayerGeometry,
        preGeometry: LiquidGlassMath.ConsumerLayerGeometry?
    ) {
        val nodeDensity = requireDensity()
        val pLayer = preBlurLayer
        if (pLayer != null && preGeometry != null) {
            val preLayerSize = IntSize(preGeometry.width, preGeometry.height)
            BackdropDrawGuard.runWithConsumerLayer(pLayer) {
                recordSafe(this@DrawBackdropNode, pLayer, preLayerSize) {
                    val targetCanvas = this@recordBackdropLayer.drawContext.canvas
                    val prevSize = this@recordBackdropLayer.drawContext.size
                    targetCanvas.save()
                    try {
                        if (preGeometry.paddingScaledX != 0f || preGeometry.paddingScaledY != 0f) {
                            targetCanvas.translate(preGeometry.paddingScaledX, preGeometry.paddingScaledY)
                        }
                        if (preGeometry.scaleX != 1f || preGeometry.scaleY != 1f) {
                            targetCanvas.scale(preGeometry.scaleX, preGeometry.scaleY)
                        }
                        this@recordBackdropLayer.drawContext.size = widgetSize
                        onDrawBackdrop(this@recordBackdropLayer) {
                            with(backdrop) {
                                drawBackdrop(
                                    density = nodeDensity,
                                    coordinates = lastCoordinates,
                                    layerBlock = layerBlock
                                )
                            }
                        }
                    } finally {
                        this@recordBackdropLayer.drawContext.size = prevSize
                        targetCanvas.restore()
                    }
                }
            }
            pLayer.pivotOffset = Offset.Zero
            pLayer.scaleX = 1f / preGeometry.scaleX
            pLayer.scaleY = 1f / preGeometry.scaleY

            val layerSize = IntSize(geometry.width, geometry.height)
            recordSafe(this@DrawBackdropNode, layer, layerSize) {
                val targetCanvas = this@recordBackdropLayer.drawContext.canvas
                val prevSize = this@recordBackdropLayer.drawContext.size
                targetCanvas.save()
                try {
                    if (geometry.paddingScaledX != 0f || geometry.paddingScaledY != 0f) {
                        targetCanvas.translate(geometry.paddingScaledX, geometry.paddingScaledY)
                    }
                    if (geometry.scaleX != 1f || geometry.scaleY != 1f) {
                        targetCanvas.scale(geometry.scaleX, geometry.scaleY)
                    }
                    this@recordBackdropLayer.drawContext.size = widgetSize
                    drawLayerWithOffset(pLayer, preGeometry.offsetXUnscaled, preGeometry.offsetYUnscaled)
                } finally {
                    this@recordBackdropLayer.drawContext.size = prevSize
                    targetCanvas.restore()
                }
            }
        } else {
            val layerSize = IntSize(geometry.width, geometry.height)
            BackdropDrawGuard.runWithConsumerLayer(layer) {
                recordSafe(this@DrawBackdropNode, layer, layerSize) {
                    val targetCanvas = this@recordBackdropLayer.drawContext.canvas
                    val prevSize = this@recordBackdropLayer.drawContext.size
                    targetCanvas.save()
                    try {
                        if (geometry.paddingScaledX != 0f || geometry.paddingScaledY != 0f) {
                            targetCanvas.translate(geometry.paddingScaledX, geometry.paddingScaledY)
                        }
                        if (geometry.scaleX != 1f || geometry.scaleY != 1f) {
                            targetCanvas.scale(geometry.scaleX, geometry.scaleY)
                        }
                        this@recordBackdropLayer.drawContext.size = widgetSize
                        onDrawBackdrop(this@recordBackdropLayer) {
                            with(backdrop) {
                                drawBackdrop(
                                    density = nodeDensity,
                                    coordinates = lastCoordinates,
                                    layerBlock = layerBlock
                                )
                            }
                        }
                    } finally {
                        this@recordBackdropLayer.drawContext.size = prevSize
                        targetCanvas.restore()
                    }
                }
            }
        }

        layer.pivotOffset = Offset.Zero
        layer.scaleX = 1f / geometry.scaleX
        layer.scaleY = 1f / geometry.scaleY
    }

    private fun DrawScope.drawLayerWithOffset(layer: GraphicsLayer, offsetX: Float, offsetY: Float) {
        withTransform({
            if (offsetX != 0f || offsetY != 0f) {
                translate(offsetX, offsetY)
            }
        }) {
            drawLayer(layer)
        }
    }

    private fun ContentDrawScope.drawBackdropLayerVisual(
        layer: GraphicsLayer,
        widgetSize: Size,
        geometry: LiquidGlassMath.ConsumerLayerGeometry
    ) {
        activeDrawLayer = layer
        activeDrawOffsetX = geometry.offsetXUnscaled
        activeDrawOffsetY = geometry.offsetYUnscaled

        if (effectScope.hasVerticalAlphaMaskFallback && Build.VERSION.SDK_INT < 33) {
            val stops = effectScope.alphaMaskFallbackStops ?: DefaultFallbackStops
            val alphas = effectScope.alphaMaskFallbackAlphas ?: DefaultFallbackAlphas
            val paint = fallbackPaint ?: androidx.compose.ui.graphics.Paint().also { fallbackPaint = it }
            val brush = obtainFallbackBrush(stops, alphas)
            val canvas = drawContext.canvas
            canvas.saveLayer(
                bounds = androidx.compose.ui.geometry.Rect(Offset.Zero, widgetSize),
                paint = paint
            )
            try {
                drawLayerAction()
                drawRect(
                    brush = brush,
                    size = widgetSize,
                    blendMode = BlendMode.DstIn
                )
            } finally {
                canvas.restore()
            }
        } else {
            drawLayerAction()
        }
    }

    private fun obtainFallbackBrush(stops: FloatArray, alphas: FloatArray): Brush {
        val existing = fallbackBrush
        if (existing != null &&
            fallbackStops.contentEquals(stops) &&
            fallbackAlphas.contentEquals(alphas)
        ) {
            return existing
        }
        val colorStops = Array(stops.size) { idx ->
            stops[idx] to Color.Black.copy(alpha = alphas[idx].coerceIn(0f, 1f))
        }
        return Brush.verticalGradient(colorStops = colorStops).also {
            fallbackStops = stops.copyOf()
            fallbackAlphas = alphas.copyOf()
            fallbackBrush = it
        }
    }

    private fun obtainGeometry(
        width: Float,
        height: Float,
        paddingPx: Float,
        renderScale: Float
    ): LiquidGlassMath.ConsumerLayerGeometry {
        val cached = lastGeometry
        if (cached != null &&
            width == lastGeoW &&
            height == lastGeoH &&
            paddingPx == lastGeoPad &&
            renderScale == lastGeoScale
        ) {
            return cached
        }
        return LiquidGlassMath.computeConsumerLayerGeometry(width, height, paddingPx, renderScale).also {
            lastGeoW = width
            lastGeoH = height
            lastGeoPad = paddingPx
            lastGeoScale = renderScale
            lastGeometry = it
            compiledDirty = true
        }
    }

    private fun obtainPreGeometry(
        width: Float,
        height: Float,
        paddingPx: Float,
        renderScale: Float
    ): LiquidGlassMath.ConsumerLayerGeometry {
        val cached = lastPreGeometry
        if (cached != null &&
            width == lastPreGeoW &&
            height == lastPreGeoH &&
            paddingPx == lastPreGeoPad &&
            renderScale == lastPreGeoScale
        ) {
            return cached
        }
        return LiquidGlassMath.computeConsumerLayerGeometry(width, height, paddingPx, renderScale).also {
            lastPreGeoW = width
            lastPreGeoH = height
            lastPreGeoPad = paddingPx
            lastPreGeoScale = renderScale
            lastPreGeometry = it
            compiledDirty = true
        }
    }

    private fun releasePreBlurLayer() {
        preBlurLayer?.let {
            if (isAttached) {
                removeBackdropCycleConsumer(backdrop, it)
                requireGraphicsContext().releaseGraphicsLayer(it)
            }
            preBlurLayer = null
        }
        lastPreGeometry = null
        lastPreGeoW = Float.NaN
        lastPreGeoH = Float.NaN
        lastPreGeoPad = Float.NaN
        lastPreGeoScale = Float.NaN
    }

    private fun observePhase1Effects(forceCompileDirty: Boolean) {
        val prevFallback = effectScope.hasVerticalAlphaMaskFallback
        val prevPadding = effectScope.requiredPaddingPx
        observeReads {
            effectScope.clear()
            effectScope.effects()
        }
        val opsChanged = forceCompileDirty ||
            prevOps != effectScope.ops ||
            prevFallback != effectScope.hasVerticalAlphaMaskFallback ||
            prevPadding != effectScope.requiredPaddingPx
        if (opsChanged) {
            prevOps.clear()
            prevOps.addAll(effectScope.ops)
            compiledDirty = true
        }
        effectsObserved = true
    }

    override fun onObservedReadsChanged() {
        effectsObserved = false
        invalidateDraw()
    }

    override fun onPlaced(coordinates: LayoutCoordinates) {
        updateCoordinates(coordinates)
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        updateCoordinates(coordinates)
    }

    private fun updateCoordinates(coordinates: LayoutCoordinates) {
        if (!coordinates.isAttached) return
        if (backdrop.isCoordinatesDependent) {
            val packed = coordinates.positionInRoot().packedValue
            lastCoordinates = coordinates
            if (packed != positionInRootStatePacked.longValue) {
                positionInRootStatePacked.longValue = packed
                invalidateDraw()
            }
        } else {
            lastCoordinates = null
            positionInRootStatePacked.longValue = Offset.Unspecified.packedValue
        }
        exportedBackdrop?.setLayerCoordinates(this, coordinates)
    }

    override fun onAttach() {
        graphicsLayer = requireGraphicsContext().createGraphicsLayer()
        trackBackdropConsumer(backdrop, attach = true)
        lastAreaPx = Float.NaN
        effectsObserved = false
        compiledDirty = true
    }

    override fun onDetach() {
        removeBackdropConsumerArea(backdrop, this)
        trackBackdropConsumer(backdrop, attach = false)
        preBlurLayer?.let {
            removeBackdropCycleConsumer(backdrop, it)
            requireGraphicsContext().releaseGraphicsLayer(it)
            preBlurLayer = null
        }
        graphicsLayer?.let {
            removeBackdropCycleConsumer(backdrop, it)
            requireGraphicsContext().releaseGraphicsLayer(it)
            graphicsLayer = null
        }
        outlineCache.clear()
        effectScope.clear()
        prevOps.clear()
        activeDrawLayer = null
        fallbackPaint = null
        fallbackStops = null
        fallbackAlphas = null
        fallbackBrush = null
        lastGeometry = null
        lastGeoW = Float.NaN
        lastGeoH = Float.NaN
        lastGeoPad = Float.NaN
        lastGeoScale = Float.NaN
        lastPreGeometry = null
        lastPreGeoW = Float.NaN
        lastPreGeoH = Float.NaN
        lastPreGeoPad = Float.NaN
        lastPreGeoScale = Float.NaN
        lastCompiledSplit = false
        lastCompiledSplitIndex = -1
        hasLayerRenderEffect = false
        lastAreaPx = Float.NaN
        lastResolvedShape = null
        lastCoordinates = null
        positionInRootStatePacked.longValue = Offset.Unspecified.packedValue
        effectsObserved = false
        compiledDirty = true
        exportedBackdrop?.setLayerCoordinates(this, null)
    }

    companion object {
        private val DefaultFallbackStops = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)
        private val DefaultFallbackAlphas = floatArrayOf(1f, 0.9f, 0.55f, 0.1f, 0f)
    }
}
