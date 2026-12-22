package com.heofen.liquidglass

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize

/**
 * Abstraction for any surface that can be drawn behind a liquid glass element.
 */
interface Backdrop {
    val isCoordinatesDependent: Boolean

    fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?
    )
}

/**
 * Prevents infinite recursion if a glass element accidentally lives inside its own backdrop source.
 */
internal object BackdropDrawGuard {
    private val activeBackdrops = ThreadLocal.withInitial { HashSet<Any>(4) }
    private val consumerLayers = ThreadLocal.withInitial { ArrayList<GraphicsLayer>(4) }

    fun isActive(key: Any): Boolean = activeBackdrops.get()!!.contains(key)

    fun currentConsumerLayer(): GraphicsLayer? {
        val stack = consumerLayers.get()!!
        return if (stack.isEmpty()) null else stack[stack.size - 1]
    }

    inline fun runGuarded(key: Any, block: () -> Unit): Boolean {
        val set = activeBackdrops.get()!!
        if (!set.add(key)) return false
        return try {
            block()
            true
        } finally {
            set.remove(key)
        }
    }

    inline fun runWithConsumerLayer(layer: GraphicsLayer, block: () -> Unit) {
        val stack = consumerLayers.get()!!
        stack.add(layer)
        try {
            block()
        } finally {
            stack.removeAt(stack.size - 1)
        }
    }
}

/**
 * A [Backdrop] backed by a Compose [GraphicsLayer] with dynamic runtime downscaling.
 *
 * Updating [scale] (in `[0.1f, 1.0f]`) changes capture resolution on the very next frame
 * without recreating the underlying layer.
 */
@Stable
class LayerBackdrop internal constructor(
    val graphicsLayer: GraphicsLayer,
    internal val onDraw: ContentDrawScope.() -> Unit,
    initialScale: Float = 1f,
    var cacheAsTexture: Boolean = true,
    var forceOffscreenCache: Boolean = false
) : Backdrop {
    private val _scale: MutableFloatState = mutableFloatStateOf(
        LiquidGlassMath.clampScale(initialScale)
    )
    private val _layerCoordinates: MutableState<LayoutCoordinates?> = mutableStateOf(null)
    private val _sourcePositionInRootPacked = mutableLongStateOf(Offset.Unspecified.packedValue)
    private var coordinatesOwner: Any? = null
    private var externalScaleOwner: Any? = null
    private var inverseLayerScope: InverseLayerScope? = null
    private val scratchTransformMatrix = Matrix()
    private val scratchOriginShift = FloatArray(2)
    private val activeConsumers = java.util.concurrent.atomic.AtomicInteger(0)
    private val consumerAreas = HashMap<Any, Float>(4)
    private var totalConsumerAreaPx: Float = 0f
    private val cycleConsumers: MutableSet<GraphicsLayer> =
        java.util.Collections.synchronizedSet(
            java.util.Collections.newSetFromMap(java.util.WeakHashMap())
        )

    internal fun addCycleConsumer(layer: GraphicsLayer) {
        cycleConsumers.add(layer)
    }

    internal fun removeCycleConsumer(layer: GraphicsLayer) {
        cycleConsumers.remove(layer)
    }

    /** Desired dynamic capture scale in `[0.1f, 1.0f]`. Snapshot-observable. */
    var scale: Float
        get() = _scale.floatValue
        set(value) {
            _scale.floatValue = LiquidGlassMath.clampScale(value)
        }

    /**
     * When `false`, the backdrop reuses the last recorded frame instead of re-recording on every draw.
     * The first frame is always recorded so consumers never see an empty layer.
     */
    var captureEnabled: Boolean = true

    /** Actual horizontal scale ratio used during the most recent capture. */
    @Volatile
    var recordedScaleX: Float = 1f
        internal set

    /** Actual vertical scale ratio used during the most recent capture. */
    @Volatile
    var recordedScaleY: Float = 1f
        internal set

    private val _hasRecordedFrame: MutableState<Boolean> = mutableStateOf(false)
    internal var hasRecordedFrame: Boolean
        get() = _hasRecordedFrame.value
        set(value) {
            if (_hasRecordedFrame.value != value) {
                _hasRecordedFrame.value = value
            }
        }

    internal var layerCoordinates: LayoutCoordinates?
        get() = _layerCoordinates.value
        private set(value) {
            _layerCoordinates.value = value
        }

    override val isCoordinatesDependent: Boolean = true

    internal fun onConsumerAttached() {
        activeConsumers.incrementAndGet()
    }

    internal fun onConsumerDetached() {
        activeConsumers.updateAndGet { if (it > 0) it - 1 else 0 }
    }

    internal fun updateConsumerArea(owner: Any, areaPx: Float) {
        val safeArea = if (areaPx.isFinite() && areaPx > 0f) areaPx else 0f
        synchronized(consumerAreas) {
            val prev = consumerAreas.put(owner, safeArea) ?: 0f
            totalConsumerAreaPx = (totalConsumerAreaPx - prev + safeArea).coerceAtLeast(0f)
        }
    }

    internal fun removeConsumerArea(owner: Any) {
        synchronized(consumerAreas) {
            val prev = consumerAreas.remove(owner) ?: 0f
            totalConsumerAreaPx = (totalConsumerAreaPx - prev).coerceAtLeast(0f)
        }
    }

    internal fun shouldUseOffscreenTexture(currentScale: Float, sourceAreaPx: Float = 0f): Boolean {
        if (forceOffscreenCache || currentScale < LiquidGlassMath.FULL_SCALE_THRESHOLD) return true
        if (!cacheAsTexture) return false
        val count = activeConsumers.get()
        if (count <= 1) return false
        if (count >= 3 || sourceAreaPx <= 0f) return true
        val totalArea = synchronized(consumerAreas) { totalConsumerAreaPx }
        return totalArea >= sourceAreaPx * OFFSCREEN_AREA_THRESHOLD
    }

    internal fun setLayerCoordinates(owner: Any, coordinates: LayoutCoordinates?) {
        if (coordinates != null) {
            coordinatesOwner = owner
            layerCoordinates = coordinates
            if (coordinates.isAttached) {
                val packed = coordinates.positionInRoot().packedValue
                if (_sourcePositionInRootPacked.longValue != packed) {
                    _sourcePositionInRootPacked.longValue = packed
                }
            }
        } else if (coordinatesOwner === owner) {
            coordinatesOwner = null
            layerCoordinates = null
            _sourcePositionInRootPacked.longValue = Offset.Unspecified.packedValue
        }
    }

    /** Optional frame-level dynamic scale lambda registered via [Modifier.layerBackdrop]. */
    internal var externalScaleProvider: (() -> Float)? = null

    internal fun setExternalScaleProvider(owner: Any, provider: (() -> Float)?) {
        externalScaleOwner = owner
        externalScaleProvider = provider
    }

    internal fun clearExternalScaleProvider(owner: Any) {
        if (externalScaleOwner === owner) {
            externalScaleOwner = null
            externalScaleProvider = null
        }
    }

    /** Resolves current desired scale in `[0.1f, 1.0f]` (snapshot-observable). */
    fun resolveScale(): Float =
        LiquidGlassMath.clampScale(externalScaleProvider?.invoke() ?: _scale.floatValue)

    companion object {
        private const val OFFSCREEN_AREA_THRESHOLD = 0.25f
    }

    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?
    ) {
        val activeConsumerLayer = BackdropDrawGuard.currentConsumerLayer()
        if (BackdropDrawGuard.isActive(this@LayerBackdrop)) {
            activeConsumerLayer?.let { addCycleConsumer(it) }
            return
        }
        if (activeConsumerLayer != null && cycleConsumers.contains(activeConsumerLayer)) {
            return
        }
        val srcCoords = layerCoordinates ?: return
        @Suppress("UNUSED_VARIABLE")
        val observedSrcPos = _sourcePositionInRootPacked.longValue
        if (coordinates == null || !srcCoords.isAttached || !coordinates.isAttached) return
        if (isSameOrDescendant(coordinates, srcCoords)) {
            activeConsumerLayer?.let { addCycleConsumer(it) }
            return
        }
        if (!hasRecordedFrame) return

        // Observe any snapshot state read inside layerBlock even when transformFrom supplies the matrix.
        if (layerBlock != null) {
            obtainInverseLayerScope().readLayerBlock(density, size, layerBlock)
        }

        val usedTransformFrom = try {
            coordinates.transformFrom(srcCoords, scratchTransformMatrix)
            true
        } catch (_: IllegalArgumentException) {
            false
        }

        if (usedTransformFrom && !isFiniteMatrix(scratchTransformMatrix.values)) {
            return
        }

        BackdropDrawGuard.runGuarded(this@LayerBackdrop) {
            if (usedTransformFrom) {
                withTransform({
                    transform(scratchTransformMatrix)
                }) {
                    drawLayer(graphicsLayer)
                }
            } else {
                // Different root/window (e.g. ModalBottomSheet or Popup).
                val dstWin = coordinates.positionInWindow()
                val srcWin = srcCoords.positionInWindow()
                val relX = dstWin.x - srcWin.x
                val relY = dstWin.y - srcWin.y
                withTransform({
                    if (layerBlock != null) {
                        val scope = obtainInverseLayerScope()
                        scope.applyInverse(this, density, size, layerBlock, scratchOriginShift)
                        translate(
                            left = -(relX - scratchOriginShift[0]),
                            top = -(relY - scratchOriginShift[1])
                        )
                    } else {
                        translate(left = -relX, top = -relY)
                    }
                }) {
                    drawLayer(graphicsLayer)
                }
            }
        }
    }

    private fun isFiniteMatrix(values: FloatArray): Boolean {
        for (i in 0 until values.size) {
            if (!values[i].isFinite()) return false
        }
        return true
    }

    private fun isSameOrDescendant(
        consumer: LayoutCoordinates,
        source: LayoutCoordinates
    ): Boolean {
        var cur: LayoutCoordinates? = consumer
        while (cur != null) {
            if (cur === source) return true
            cur = cur.parentCoordinates
        }
        return false
    }

    private fun obtainInverseLayerScope(): InverseLayerScope {
        val existing = inverseLayerScope
        if (existing != null) {
            existing.reset()
            return existing
        }
        return InverseLayerScope().also { inverseLayerScope = it }
    }
}

// Modifiers and additional Backdrop implementations populated next.
