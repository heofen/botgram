package com.heofen.liquidglass

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.DefaultShadowColor
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawTransform
import androidx.compose.ui.unit.Density

/**
 * Computes the exact inverse 2D transform of a consumer's `layerBlock` around its
 * actual [transformOrigin] including [translationX]/[translationY], [scaleX]/[scaleY],
 * and [rotationZ].
 */
internal class InverseLayerScope : GraphicsLayerScope {
    override var size: Size = Size.Unspecified
    override var density: Float = 1f
    override var fontScale: Float = 1f
    override var scaleX: Float = 1f
    override var scaleY: Float = 1f
    override var alpha: Float = 1f
    override var translationX: Float = 0f
    override var translationY: Float = 0f
    override var shadowElevation: Float = 0f
    override var ambientShadowColor = DefaultShadowColor
    override var spotShadowColor = DefaultShadowColor
    override var rotationX: Float = 0f
    override var rotationY: Float = 0f
    override var rotationZ: Float = 0f
    override var cameraDistance: Float = 8f
    override var transformOrigin: TransformOrigin = TransformOrigin.Center
    override var shape: Shape = RectangleShape
    override var clip: Boolean = false
    override var renderEffect: RenderEffect? = null
    override var blendMode: BlendMode = BlendMode.SrcOver
    override var colorFilter: ColorFilter? = null
    override var compositingStrategy: CompositingStrategy = CompositingStrategy.Auto

    private val inverseMatrix = Matrix()

    fun readLayerBlock(
        density: Density,
        layerSize: Size,
        layerBlock: GraphicsLayerScope.() -> Unit
    ) {
        this.size = layerSize
        this.density = density.density
        this.fontScale = density.fontScale
        layerBlock(this)
    }

    fun applyInverse(
        transform: DrawTransform,
        density: Density,
        layerSize: Size,
        layerBlock: GraphicsLayerScope.() -> Unit,
        originShiftOut: FloatArray? = null
    ) {
        readLayerBlock(density, layerSize, layerBlock)

        if (originShiftOut != null && originShiftOut.size >= 2) {
            originShiftOut[0] = 0f
            originShiftOut[1] = 0f
        }

        val isIdentity = rotationZ == 0f &&
            scaleX == 1f && scaleY == 1f &&
            translationX == 0f && translationY == 0f
        if (isIdentity) return

        if (originShiftOut != null && originShiftOut.size >= 2) {
            LiquidGlassMath.computeForwardOriginShift2D(
                out = originShiftOut,
                width = layerSize.width,
                height = layerSize.height,
                pivotFractionX = transformOrigin.pivotFractionX,
                pivotFractionY = transformOrigin.pivotFractionY,
                translationX = translationX,
                translationY = translationY,
                scaleX = scaleX,
                scaleY = scaleY,
                rotationZDeg = rotationZ
            )
        }

        val ok = LiquidGlassMath.computeInverse2DAffine(
            matrixOut = inverseMatrix.values,
            width = layerSize.width,
            height = layerSize.height,
            pivotFractionX = transformOrigin.pivotFractionX,
            pivotFractionY = transformOrigin.pivotFractionY,
            translationX = translationX,
            translationY = translationY,
            scaleX = scaleX,
            scaleY = scaleY,
            rotationZDeg = rotationZ
        )
        if (ok) {
            transform.transform(inverseMatrix)
        }
    }

    fun reset() {
        size = Size.Unspecified
        density = 1f
        fontScale = 1f
        scaleX = 1f
        scaleY = 1f
        alpha = 1f
        translationX = 0f
        translationY = 0f
        shadowElevation = 0f
        ambientShadowColor = DefaultShadowColor
        spotShadowColor = DefaultShadowColor
        rotationX = 0f
        rotationY = 0f
        rotationZ = 0f
        cameraDistance = 8f
        transformOrigin = TransformOrigin.Center
        shape = RectangleShape
        clip = false
        renderEffect = null
        blendMode = BlendMode.SrcOver
        colorFilter = null
        compositingStrategy = CompositingStrategy.Auto
    }
}
