package com.heofen.liquidglass

import android.graphics.RenderEffect
import android.os.Build
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.observeReads
import androidx.compose.ui.node.requireGraphicsContext
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection

private val DefaultOnDrawBackdrop: DrawScope.(DrawScope.() -> Unit) -> Unit = { drawBackdrop ->
    drawBackdrop()
}

/**
 * Node-local outline cache (replaces the mutable `@Immutable ShapeProvider` in `kyant0:backdrop`).
 */
internal class OutlineCache {
    private var lastShape: Shape? = null
    private var lastSize: Size = Size.Unspecified
    private var lastDirection: LayoutDirection? = null
    private var lastDensity: Float = Float.NaN
    var cachedOutline: Outline? = null
        private set

    fun getOrCreate(
        shape: Shape,
        size: Size,
        layoutDirection: LayoutDirection,
        density: Float,
        create: () -> Outline
    ): Outline {
        val current = cachedOutline
        if (current != null &&
            lastShape == shape &&
            lastSize == size &&
            lastDirection == layoutDirection &&
            lastDensity == density
        ) {
            return current
        }
        val created = create()
        lastShape = shape
        lastSize = size
        lastDirection = layoutDirection
        lastDensity = density
        cachedOutline = created
        return created
    }

    fun clear() {
        lastShape = null
        lastSize = Size.Unspecified
        lastDirection = null
        lastDensity = Float.NaN
        cachedOutline = null
    }
}

internal sealed class ShapeSpec {
    abstract fun resolve(): Shape

    data class Static(val shape: Shape) : ShapeSpec() {
        override fun resolve(): Shape = shape
    }

    data class Dynamic(val provider: () -> Shape) : ShapeSpec() {
        override fun resolve(): Shape = provider()
    }
}

/**
 * Draws a [backdrop] behind this composable with compiled `RenderEffect`s, dynamic
 * consumer downscaling ([renderScale]), and optional blur-aware automatic downscaling
 * ([autoBlurDownscale]).
 *
 * Unlike `io.github.kyant0:backdrop`, highlight/shadow/inner-shadow layers are **not**
 * attached implicitly — attach them explicitly via [liquidGlassHighlight],
 * [liquidGlassShadow], or [liquidGlassInnerShadow] when desired.
 */
fun Modifier.drawLiquidGlass(
    backdrop: Backdrop,
    shape: Shape,
    effects: BackdropEffectScope.() -> Unit,
    renderScale: (() -> Float)? = null,
    autoBlurDownscale: Boolean = true,
    layerBlock: (GraphicsLayerScope.() -> Unit)? = null,
    exportedBackdrop: LayerBackdrop? = null,
    onDrawBehind: (DrawScope.() -> Unit)? = null,
    onDrawBackdrop: DrawScope.(DrawScope.() -> Unit) -> Unit = DefaultOnDrawBackdrop,
    onDrawSurface: (DrawScope.() -> Unit)? = null,
    onDrawFront: (DrawScope.() -> Unit)? = null
): Modifier {
    val transformMod = if (layerBlock != null) {
        Modifier.graphicsLayerCompat(layerBlock)
    } else {
        Modifier
    }
    return this
        .then(transformMod)
        .then(
            DrawBackdropElement(
                backdrop = backdrop,
                shapeSpec = ShapeSpec.Static(shape),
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
        )
}

/** Dynamic-shape overload of [drawLiquidGlass]. */
fun Modifier.drawLiquidGlass(
    backdrop: Backdrop,
    shape: () -> Shape,
    effects: BackdropEffectScope.() -> Unit,
    renderScale: (() -> Float)? = null,
    autoBlurDownscale: Boolean = true,
    layerBlock: (GraphicsLayerScope.() -> Unit)? = null,
    exportedBackdrop: LayerBackdrop? = null,
    onDrawBehind: (DrawScope.() -> Unit)? = null,
    onDrawBackdrop: DrawScope.(DrawScope.() -> Unit) -> Unit = DefaultOnDrawBackdrop,
    onDrawSurface: (DrawScope.() -> Unit)? = null,
    onDrawFront: (DrawScope.() -> Unit)? = null
): Modifier {
    val transformMod = if (layerBlock != null) {
        Modifier.graphicsLayerCompat(layerBlock)
    } else {
        Modifier
    }
    return this
        .then(transformMod)
        .then(
            DrawBackdropElement(
                backdrop = backdrop,
                shapeSpec = ShapeSpec.Dynamic(shape),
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
        )
}

private fun Modifier.graphicsLayerCompat(block: GraphicsLayerScope.() -> Unit): Modifier =
    this.graphicsLayer(block)
