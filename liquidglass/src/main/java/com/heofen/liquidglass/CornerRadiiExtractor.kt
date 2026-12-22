package com.heofen.liquidglass

import androidx.compose.foundation.shape.AbsoluteRoundedCornerShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

/**
 * Extracts clamped per-corner radii `[topLeft, topRight, bottomRight, bottomLeft]`
 * into a reusable [FloatArray] without allocating per frame.
 *
 * Handles [AbsoluteRoundedCornerShape], [CornerBasedShape], and any custom [Shape]
 * that produces an [Outline.Rounded] (e.g. squircles or rounded rects from third-party libraries).
 */
internal object CornerRadiiExtractor {
    fun extract(
        shape: Shape,
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
        cachedOutline: Outline?,
        out: FloatArray
    ): Boolean {
        val w = size.width
        val h = size.height
        if (!LiquidGlassMath.isSafeSize(w, h)) {
            out[0] = 0f; out[1] = 0f; out[2] = 0f; out[3] = 0f
            return false
        }
        return when (shape) {
            is AbsoluteRoundedCornerShape -> {
                val tl = shape.topStart.toPx(size, density)
                val tr = shape.topEnd.toPx(size, density)
                val br = shape.bottomEnd.toPx(size, density)
                val bl = shape.bottomStart.toPx(size, density)
                LiquidGlassMath.clampCornerRadii(tl, tr, br, bl, w, h, out)
                true
            }
            is CornerBasedShape -> {
                val isLtr = layoutDirection == LayoutDirection.Ltr
                val tl = (if (isLtr) shape.topStart else shape.topEnd).toPx(size, density)
                val tr = (if (isLtr) shape.topEnd else shape.topStart).toPx(size, density)
                val br = (if (isLtr) shape.bottomEnd else shape.bottomStart).toPx(size, density)
                val bl = (if (isLtr) shape.bottomStart else shape.bottomEnd).toPx(size, density)
                LiquidGlassMath.clampCornerRadii(tl, tr, br, bl, w, h, out)
                true
            }
            else -> {
                val outline = cachedOutline ?: shape.createOutline(size, layoutDirection, density)
                when (outline) {
                    is Outline.Rectangle -> {
                        out[0] = 0f; out[1] = 0f; out[2] = 0f; out[3] = 0f
                        true
                    }
                    is Outline.Rounded -> {
                        val rr = outline.roundRect
                        LiquidGlassMath.clampCornerRadii(
                            minOf(rr.topLeftCornerRadius.x, rr.topLeftCornerRadius.y),
                            minOf(rr.topRightCornerRadius.x, rr.topRightCornerRadius.y),
                            minOf(rr.bottomRightCornerRadius.x, rr.bottomRightCornerRadius.y),
                            minOf(rr.bottomLeftCornerRadius.x, rr.bottomLeftCornerRadius.y),
                            w,
                            h,
                            out
                        )
                        true
                    }
                    is Outline.Generic -> false
                }
            }
        }
    }
}
