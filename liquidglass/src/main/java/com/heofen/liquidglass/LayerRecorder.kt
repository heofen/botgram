package com.heofen.liquidglass

import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.unit.IntSize

/**
 * Records into [layer] while restoring the node's immutable `Density` on `drawContext`,
 * preventing the `LayoutNodeDrawScope <-> CanvasDrawScope` `getDensity()` StackOverflowError
 * triggered when `DrawScope.record` swaps `drawContext.density` to itself.
 */
internal fun DrawScope.recordSafe(
    node: DelegatableNode,
    layer: GraphicsLayer,
    size: IntSize,
    block: DrawScope.() -> Unit
) {
    val nodeDensity = node.requireDensity()
    layer.record(size = size) {
        val prevDensity = drawContext.density
        drawContext.density = nodeDensity
        try {
            block()
        } finally {
            drawContext.density = prevDensity
        }
    }
}
