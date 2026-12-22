package com.heofen.liquidglass

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Runtime-mutable quality controller for dynamic backdrop and consumer downscaling.
 */
@Stable
class LiquidGlassQualityController(
    initialBackdropScale: Float = 1f,
    initialRenderScale: Float = 1f
) {
    private val _backdropScale: MutableFloatState = mutableFloatStateOf(
        LiquidGlassMath.clampScale(initialBackdropScale)
    )
    private val _renderScale: MutableFloatState = mutableFloatStateOf(
        LiquidGlassMath.clampScale(initialRenderScale)
    )

    var backdropScale: Float
        get() = _backdropScale.floatValue
        set(value) {
            _backdropScale.floatValue = LiquidGlassMath.clampScale(value)
        }

    var renderScale: Float
        get() = _renderScale.floatValue
        set(value) {
            _renderScale.floatValue = LiquidGlassMath.clampScale(value)
        }

    fun setScale(scale: Float) {
        val clamped = LiquidGlassMath.clampScale(scale)
        _backdropScale.floatValue = clamped
        _renderScale.floatValue = clamped
    }

    fun setScale(backdrop: Float, render: Float) {
        backdropScale = backdrop
        renderScale = render
    }
}

val LocalLiquidGlassQuality = compositionLocalOf<LiquidGlassQualityController?> { null }

/**
 * Returns a dynamic scale [State] that drops immediately to [scrollScale] when [scrollableState]
 * starts scrolling and restores to [idleScale] after [restoreDelayMs] of inactivity.
 */
@Composable
fun rememberScrollBackdropScale(
    scrollableState: ScrollableState,
    idleScale: Float = 1f,
    scrollScale: Float = 0.5f,
    restoreDelayMs: Long = 140L
): State<Float> {
    val safeIdle = LiquidGlassMath.clampScale(idleScale)
    val safeScroll = LiquidGlassMath.clampScale(scrollScale)
    val scaleState = remember(safeIdle) { mutableFloatStateOf(safeIdle) }

    LaunchedEffect(scrollableState, safeIdle, safeScroll, restoreDelayMs) {
        snapshotFlow { scrollableState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { scrolling ->
                if (scrolling) {
                    scaleState.floatValue = safeScroll
                } else {
                    if (restoreDelayMs > 0L) delay(restoreDelayMs)
                    scaleState.floatValue = safeIdle
                }
            }
    }
    return scaleState
}
