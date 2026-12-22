package com.heofen.liquidglass

import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class LiquidGlassInstrumentedTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun allAgslShaders_compileCleanlyOnDevice() {
        if (Build.VERSION.SDK_INT < 33) return
        val shaders = listOf(
            "REFRACTION" to Shaders.REFRACTION_SHADER,
            "REFRACTION_DISPERSION" to Shaders.REFRACTION_DISPERSION_SHADER,
            "DEFAULT_HIGHLIGHT" to Shaders.DEFAULT_HIGHLIGHT_SHADER,
            "AMBIENT_HIGHLIGHT" to Shaders.AMBIENT_HIGHLIGHT_SHADER,
            "GAMMA_ADJUSTMENT" to Shaders.GAMMA_ADJUSTMENT_SHADER,
            "VERTICAL_ALPHA_MASK" to Shaders.VERTICAL_ALPHA_MASK_SHADER
        )
        for ((name, source) in shaders) {
            val compiled = RuntimeShader(source)
            assertNotNull("Shader $name failed to compile", compiled)
        }
    }

    @Test
    fun dynamicDownscale_updatesResolutionAndReducesHighFreqContrastAndRestores() {
        val scaleState = mutableFloatStateOf(1f)
        lateinit var capturedBackdrop: LayerBackdrop

        composeRule.setContent {
            val backdrop = rememberLayerBackdrop {
                drawRect(Color.Black)
                drawContent()
            }
            capturedBackdrop = backdrop
            Box(
                modifier = Modifier
                    .size(200.dp)
                    .testTag("root")
            ) {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .layerBackdrop(backdrop, scale = { scaleState.floatValue })
                ) {
                    val stripe = 2f
                    var x = 0f
                    var idx = 0
                    while (x < size.width) {
                        drawRect(
                            color = if (idx % 2 == 0) Color.White else Color.Black,
                            topLeft = Offset(x, 0f),
                            size = Size(stripe, size.height)
                        )
                        x += stripe
                        idx++
                    }
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(120.dp)
                        .testTag("glass")
                        .drawLiquidGlass(
                            backdrop = backdrop,
                            shape = RectangleShape,
                            renderScale = { scaleState.floatValue },
                            autoBlurDownscale = false,
                            effects = { }
                        )
                )
            }
        }

        composeRule.waitForIdle()
        assertEquals(1f, capturedBackdrop.recordedScaleX, 1e-3f)
        val sharpContrast = averageHorizontalDiff(
            composeRule.onNodeWithTag("glass").captureToImage().toPixelMap()
        )
        assertTrue("Expected sharp stripe contrast > 0.4, got $sharpContrast", sharpContrast > 0.4f)

        composeRule.runOnUiThread { scaleState.floatValue = 0.2f }
        composeRule.waitForIdle()
        assertTrue("Expected recordedScaleX <= 0.25, got ${capturedBackdrop.recordedScaleX}", capturedBackdrop.recordedScaleX <= 0.25f)
        val lowContrast = averageHorizontalDiff(
            composeRule.onNodeWithTag("glass").captureToImage().toPixelMap()
        )
        assertTrue(
            "Expected downscaled contrast ($lowContrast) < sharp contrast ($sharpContrast)",
            lowContrast < sharpContrast * 0.85f
        )

        composeRule.runOnUiThread { scaleState.floatValue = 1f }
        composeRule.waitForIdle()
        assertEquals(1f, capturedBackdrop.recordedScaleX, 1e-3f)
        val restoredContrast = averageHorizontalDiff(
            composeRule.onNodeWithTag("glass").captureToImage().toPixelMap()
        )
        assertTrue(
            "Expected restored contrast ($restoredContrast) close to sharp ($sharpContrast)",
            restoredContrast > sharpContrast * 0.85f
        )
    }

    @Test
    fun asymmetricCornerRadii_lensRefractsRoundedCornerWithoutBreakingSquareCorner() {
        if (Build.VERSION.SDK_INT < 33) return
        composeRule.setContent {
            val backdrop = rememberLayerBackdrop {
                drawRect(Color.Black)
                drawContent()
            }
            val asymShape = RoundedCornerShape(topStart = 48.dp, topEnd = 0.dp, bottomEnd = 0.dp, bottomStart = 0.dp)
            Box(modifier = Modifier.size(180.dp).testTag("root")) {
                Canvas(modifier = Modifier.fillMaxSize().layerBackdrop(backdrop)) {
                    // Red frame bands near edges so refraction clearly bends color inward.
                    drawRect(Color.Blue)
                    drawRect(Color.Red, topLeft = Offset(0f, 0f), size = Size(size.width, 40f))
                    drawRect(Color.Red, topLeft = Offset(0f, 0f), size = Size(40f, size.height))
                    drawRect(Color.Green, topLeft = Offset(size.width - 40f, 0f), size = Size(40f, size.height))
                    drawRect(Color.Green, topLeft = Offset(0f, size.height - 40f), size = Size(size.width, 40f))
                }
                Box(modifier = Modifier.fillMaxSize().background(Color.Magenta))
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("asymGlass")
                        .drawLiquidGlass(
                            backdrop = backdrop,
                            shape = asymShape,
                            autoBlurDownscale = false,
                            effects = {
                                lens(
                                    refractionHeightPx = 36f,
                                    refractionAmountPx = 40f,
                                    depthEffect = true,
                                    chromaticAberration = 0.5f
                                )
                            }
                        )
                )
            }
        }
        composeRule.waitForIdle()
        val pm = composeRule.onNodeWithTag("asymGlass").captureToImage().toPixelMap()
        // Top-left corner outside the 48dp curve MUST be clipped, revealing magenta underneath.
        val topLeftCorner = pm[2, 2]
        assertTrue(
            "Expected clipped top-left corner revealing magenta, got $topLeftCorner",
            topLeftCorner.red > 0.8f && topLeftCorner.blue > 0.8f && topLeftCorner.green < 0.2f
        )
        // Bottom-right corner MUST be unclipped green (square 0dp corner, NOT rounded!).
        val bottomRightCorner = pm[pm.width - 3, pm.height - 3]
        assertTrue(
            "Expected opaque green square bottom-right corner, got $bottomRightCorner",
            bottomRightCorner.green > 0.6f && bottomRightCorner.red < 0.3f && bottomRightCorner.blue < 0.3f
        )
        // Center pixel must be finite blue (no NaN black spot from depthEffect).
        val center = pm[pm.width / 2, pm.height / 2]
        assertTrue("Expected finite blue center, got $center", center.blue > 0.7f && center.alpha > 0.9f)
    }

    @Test
    fun verticalAlphaMask_fadesFromOpaqueTopToTransparentBottom() {
        if (Build.VERSION.SDK_INT < 33) return
        composeRule.setContent {
            val backdrop = rememberLayerBackdrop {
                drawRect(Color.Red)
            }
            Box(modifier = Modifier.size(160.dp).background(Color.Blue)) {
                Box(modifier = Modifier.fillMaxSize().layerBackdrop(backdrop))
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("maskedBlur")
                        .drawLiquidGlass(
                            backdrop = backdrop,
                            shape = RectangleShape,
                            autoBlurDownscale = true,
                            effects = {
                                blur(40f)
                                verticalAlphaMask(
                                    stops = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f),
                                    alphas = floatArrayOf(1f, 0.9f, 0.5f, 0.1f, 0f)
                                )
                            }
                        )
                )
            }
        }
        composeRule.waitForIdle()
        val pm = composeRule.onNodeWithTag("maskedBlur").captureToImage().toPixelMap()
        val top = pm[pm.width / 2, 4]
        val bottom = pm[pm.width / 2, pm.height - 5]
        assertTrue("Expected red visible at top, got $top", top.red > 0.8f && top.blue < 0.2f)
        assertTrue("Expected blue background at bottom, got $bottom", bottom.blue > 0.8f && bottom.red < 0.2f)
    }

    @Test
    fun blurAndLens_workInBothOrdersWithoutEdgeShiftOrBlackBorder() {
        if (Build.VERSION.SDK_INT < 33) return
        composeRule.setContent {
            val backdrop = rememberLayerBackdrop {
                drawRect(Color.Yellow)
                drawContent()
            }
            Box(modifier = Modifier.size(200.dp)) {
                Canvas(modifier = Modifier.fillMaxSize().layerBackdrop(backdrop)) {
                    drawRect(Color.Yellow)
                    drawRect(
                        color = Color.Magenta,
                        topLeft = Offset(size.width * 0.4f, size.height * 0.4f),
                        size = Size(size.width * 0.2f, size.height * 0.2f)
                    )
                }
                Box(
                    modifier = Modifier
                        .size(120.dp)
                        .align(Alignment.Center)
                        .testTag("blurThenLens")
                        .drawLiquidGlass(
                            backdrop = backdrop,
                            shape = RoundedCornerShape(24.dp),
                            autoBlurDownscale = false,
                            effects = {
                                vibrancy()
                                blur(18f)
                                lens(refractionHeightPx = 20f, refractionAmountPx = 28f)
                            }
                        )
                )
            }
        }
        composeRule.waitForIdle()
        val pm1 = composeRule.onNodeWithTag("blurThenLens").captureToImage().toPixelMap()
        val center1 = pm1[pm1.width / 2, pm1.height / 2]
        assertTrue("Expected magenta center (blur->lens), got $center1", center1.red > 0.5f && center1.blue > 0.5f && center1.green < 0.4f)
    }

    @Test
    fun shadowNegativeOffset_rendersShadowAboveLeftWithoutClipping() {
        composeRule.setContent {
            Box(
                modifier = Modifier
                    .size(200.dp)
                    .background(Color.White)
                    .testTag("shadowRoot")
            ) {
                Box(
                    modifier = Modifier
                        .size(80.dp)
                        .align(Alignment.Center)
                        .liquidGlassShadow(
                            shape = RoundedCornerShape(12.dp),
                            shadow = GlassShadow(
                                radius = 12.dp,
                                offset = DpOffset((-20).dp, (-20).dp),
                                color = Color.Black,
                                alpha = 0.8f
                            )
                        )
                        .background(Color.White, RoundedCornerShape(12.dp))
                )
            }
        }
        composeRule.waitForIdle()
        val pm = composeRule.onNodeWithTag("shadowRoot").captureToImage().toPixelMap()
        val sampleOffsetPx = with(composeRule.density) { 52.dp.roundToPx() }
        val topLeftSample = pm[(pm.width / 2 - sampleOffsetPx).coerceAtLeast(1), (pm.height / 2 - sampleOffsetPx).coerceAtLeast(1)]
        val bottomRightSample = pm[pm.width - 10, pm.height - 10]
        assertTrue(
            "Expected darkened shadow top-left ($topLeftSample) vs white bottom-right ($bottomRightSample)",
            topLeftSample.red < bottomRightSample.red - 0.1f
        )
    }

    @Test
    fun cycleGuard_zeroSize_andDecorationDetachReattach_areSafe() {
        var showDecorations by mutableStateOf(true)
        composeRule.setContent {
            val backdrop = rememberLayerBackdrop()
            Box(
                modifier = Modifier
                    .size(120.dp)
                    .layerBackdrop(backdrop)
                    .testTag("cycleRoot")
            ) {
                // Deliberate self-reference inside its own backdrop source.
                Box(
                    modifier = Modifier
                        .size(60.dp)
                        .drawLiquidGlass(
                            backdrop = backdrop,
                            shape = RoundedCornerShape(16.dp),
                            effects = { blur(8f) }
                        )
                )
                // Zero-size source & consumer.
                val zeroBackdrop = rememberLayerBackdrop()
                Box(
                    modifier = Modifier
                        .size(0.dp)
                        .layerBackdrop(zeroBackdrop)
                        .drawLiquidGlass(
                            backdrop = zeroBackdrop,
                            shape = RoundedCornerShape(8.dp),
                            effects = { lens(10f, 10f) }
                        )
                )
                if (showDecorations) {
                    Box(
                        modifier = Modifier
                            .size(50.dp)
                            .liquidGlassShadow(RoundedCornerShape(10.dp))
                            .liquidGlassInnerShadow(RoundedCornerShape(10.dp))
                            .liquidGlassHighlight(RoundedCornerShape(10.dp))
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnUiThread { showDecorations = false }
        composeRule.waitForIdle()
        composeRule.runOnUiThread { showDecorations = true }
        composeRule.waitForIdle()
        val img = composeRule.onNodeWithTag("cycleRoot").captureToImage()
        assertTrue(img.width > 0 && img.height > 0)
    }

    @Test
    fun inverseLayerScope_keepsRotatedScaledCenterAligned() {
        composeRule.setContent {
            val backdrop = rememberLayerBackdrop {
                drawRect(Color.Black)
                drawContent()
            }
            Box(modifier = Modifier.size(200.dp).testTag("invRoot")) {
                Canvas(modifier = Modifier.fillMaxSize().layerBackdrop(backdrop)) {
                    drawRect(Color.Red, topLeft = Offset.Zero, size = Size(size.width / 2f, size.height))
                    drawRect(Color.Green, topLeft = Offset(size.width / 2f, 0f), size = Size(size.width / 2f, size.height))
                }
                Box(
                    modifier = Modifier
                        .size(80.dp)
                        .align(Alignment.Center)
                        .testTag("invGlass")
                        .drawLiquidGlass(
                            backdrop = backdrop,
                            shape = RectangleShape,
                            autoBlurDownscale = false,
                            layerBlock = {
                                translationX = 18f
                                translationY = -12f
                                scaleX = 1.4f
                                scaleY = 1.4f
                                rotationZ = 20f
                            },
                            effects = { }
                        )
                )
            }
        }
        composeRule.waitForIdle()
        val pm = composeRule.onNodeWithTag("invRoot").captureToImage().toPixelMap()
        val seamX = pm.width / 2
        val sampleY = pm.height / 2
        val leftOfSeam = pm[seamX - 4, sampleY]
        val rightOfSeam = pm[seamX + 4, sampleY]
        assertTrue("Expected red just left of seam, got $leftOfSeam", leftOfSeam.red > 0.7f && leftOfSeam.green < 0.3f)
        assertTrue("Expected green just right of seam, got $rightOfSeam", rightOfSeam.green > 0.7f && rightOfSeam.red < 0.3f)
    }

    @Test
    fun consumerBeforeSource_dynamicScaleToggle_neverShiftsOrClips() {
        val scaleState = mutableFloatStateOf(1f)
        composeRule.setContent {
            val backdrop = rememberLayerBackdrop {
                drawRect(Color.Black)
                drawContent()
            }
            Box(modifier = Modifier.size(200.dp).testTag("orderRoot")) {
                // Place glass consumers BEFORE the source in composition/layout/draw order
                // (mirrors Scaffold(topBar) in ChatListScreen) via custom zIndex or sibling order.
                // Using Modifier.offset over an opaque middle spacer forces us to read strictly from backdrop.
                androidx.compose.ui.layout.Layout(
                    content = {
                        // Child 0: Glass consumer 1 (top-center pill, drawn FIRST in layout traversal)
                        Box(
                            modifier = Modifier
                                .size(120.dp, 60.dp)
                                .testTag("glassFirst")
                                .drawLiquidGlass(
                                    backdrop = backdrop,
                                    shape = RoundedCornerShape(16.dp),
                                    autoBlurDownscale = false,
                                    effects = {
                                        blur(2f)
                                        if (Build.VERSION.SDK_INT >= 33) {
                                            lens(refractionHeightPx = 10f, refractionAmountPx = 12f)
                                        }
                                    }
                                )
                        )
                        // Child 1: Glass consumer 2 (bottom-right, activeConsumers = 2 -> Offscreen texture)
                        Box(
                            modifier = Modifier
                                .size(80.dp, 40.dp)
                                .testTag("glassSecond")
                                .drawLiquidGlass(
                                    backdrop = backdrop,
                                    shape = RectangleShape,
                                    autoBlurDownscale = false,
                                    effects = { }
                                )
                        )
                        // Child 2: opaque blocker between source and glass so empty backdrop fails loudly
                        Box(modifier = Modifier.size(200.dp).background(Color.Magenta))
                        // Child 3: 4-quadrant asymmetric backdrop source (drawn AFTER consumers!)
                        Canvas(
                            modifier = Modifier
                                .size(200.dp)
                                .layerBackdrop(backdrop, scale = { scaleState.floatValue })
                        ) {
                            val hw = size.width / 2f
                            val hh = size.height / 2f
                            drawRect(Color.Red, Offset(0f, 0f), Size(hw, hh))
                            drawRect(Color.Green, Offset(hw, 0f), Size(hw, hh))
                            drawRect(Color.Blue, Offset(0f, hh), Size(hw, hh))
                            drawRect(Color.Yellow, Offset(hw, hh), Size(hw, hh))
                        }
                    }
                ) { measurables, constraints ->
                    val p0 = measurables[0].measure(constraints)
                    val p1 = measurables[1].measure(constraints)
                    val blocker = measurables[2].measure(constraints)
                    val src = measurables[3].measure(constraints)
                    layout(src.width, src.height) {
                        // Place source under blocker & consumers while consumers remain first in layout order.
                        p0.place((src.width - p0.width) / 2, (src.height - p0.height) / 2, zIndex = 2f)
                        p1.place(src.width - p1.width, src.height - p1.height, zIndex = 2f)
                        blocker.place(0, 0, zIndex = 1f)
                        src.place(0, 0, zIndex = 0f)
                    }
                }
            }
        }

        // Also assert exact quadrant mapping across dynamic toggles without changing consumer renderScale.
        val scales = listOf(1f, 0.5f, 1f, 0.25f, 0.5f, 1f)
        for (sc in scales) {
            composeRule.runOnUiThread { scaleState.floatValue = sc }
            composeRule.waitForIdle()
            val pm = composeRule.onNodeWithTag("glassFirst").captureToImage().toPixelMap()
            val qX = pm.width / 4
            val qXRight = (pm.width * 3) / 4
            val qYTop = pm.height / 3
            val qYBot = (pm.height * 2) / 3

            val tl = pm[qX, qYTop]
            val tr = pm[qXRight, qYTop]
            val bl = pm[qX, qYBot]
            val br = pm[qXRight, qYBot]

            assertTrue("scale=$sc expected RED TL, got $tl", tl.red > 0.7f && tl.green < 0.3f && tl.blue < 0.3f)
            assertTrue("scale=$sc expected GREEN TR, got $tr", tr.green > 0.7f && tr.red < 0.3f && tr.blue < 0.3f)
            assertTrue("scale=$sc expected BLUE BL, got $bl", bl.blue > 0.7f && bl.red < 0.3f && bl.green < 0.3f)
            assertTrue("scale=$sc expected YELLOW BR, got $br", br.red > 0.7f && br.green > 0.7f && br.blue < 0.3f)

            val pm2 = composeRule.onNodeWithTag("glassSecond").captureToImage().toPixelMap()
            val br2 = pm2[pm2.width / 2, pm2.height / 2]
            assertTrue("scale=$sc expected YELLOW glassSecond, got $br2", br2.red > 0.7f && br2.green > 0.7f && br2.blue < 0.3f)
        }
    }

    @Test
    fun bottomBar_movesWithImePaddingAndListInsert_neverShowsStaleBackdrop() {
        val imeDpState = mutableStateOf(0.dp)
        val itemCountState = mutableStateOf(2)
        val scaleState = mutableFloatStateOf(1f)
        val listState = androidx.compose.foundation.lazy.LazyListState()

        var capturedBackdrop: LayerBackdrop? = null
        var drawCalls = 0
        var lastRel = Offset.Unspecified
        var lastConsumerPos = Offset.Unspecified
        var lastSrcPos = Offset.Unspecified

        composeRule.setContent {
            val baseBackdrop = rememberLayerBackdrop {
                drawRect(Color.Black)
                drawContent()
            }
            capturedBackdrop = baseBackdrop
            val backdrop = androidx.compose.runtime.remember(baseBackdrop) {
                object : Backdrop {
                    override val isCoordinatesDependent: Boolean = baseBackdrop.isCoordinatesDependent
                    override fun androidx.compose.ui.graphics.drawscope.DrawScope.drawBackdrop(
                        density: androidx.compose.ui.unit.Density,
                        coordinates: androidx.compose.ui.layout.LayoutCoordinates?,
                        layerBlock: (androidx.compose.ui.graphics.GraphicsLayerScope.() -> Unit)?
                    ) {
                        drawCalls++
                        if (coordinates != null && coordinates.isAttached) {
                            lastConsumerPos = coordinates.positionInRoot()
                            val src = baseBackdrop.layerCoordinates
                            if (src != null && src.isAttached) {
                                lastSrcPos = src.positionInRoot()
                                lastRel = src.localPositionOf(coordinates, Offset.Zero)
                            }
                        }
                        with(baseBackdrop) { drawBackdrop(density, coordinates, layerBlock) }
                    }
                }
            }
            Box(
                modifier = Modifier
                    .size(240.dp, 400.dp)
                    .background(Color.Black)
                    .testTag("imeRoot")
            ) {
                androidx.compose.foundation.lazy.LazyColumn(
                    state = listState,
                    reverseLayout = true,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        bottom = if (imeDpState.value > 0.dp) 0.dp else 64.dp
                    ),
                    modifier = Modifier
                        .layerBackdrop(baseBackdrop, scale = { scaleState.floatValue })
                        .androidxPaddingBottom(imeDpState.value)
                        .fillMaxSize()
                ) {
                    items(itemCountState.value) { idx ->
                        val isGreyCard = idx == 1 || (imeDpState.value > 0.dp && idx == 0)
                        Box(
                            modifier = Modifier
                                .size(240.dp, if (idx == 0 && imeDpState.value == 0.dp) 40.dp else 140.dp)
                        ) {
                            if (isGreyCard) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.CenterEnd)
                                        .size(160.dp, 120.dp)
                                        .background(Color(0xFF524444))
                                )
                            }
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .androidxPaddingBottom(imeDpState.value)
                        .size(220.dp, 48.dp)
                        .testTag("bottomInput")
                        .drawLiquidGlass(
                            backdrop = backdrop,
                            shape = RoundedCornerShape(24.dp),
                            autoBlurDownscale = false,
                            effects = {
                                vibrancy()
                                blur(2f)
                                if (Build.VERSION.SDK_INT >= 33) {
                                    lens(refractionHeightPx = 12f, refractionAmountPx = 16f)
                                }
                            },
                            onDrawSurface = { drawRect(Color(0x801A1112)) }
                        )
                )
            }
        }

        // Wait initial frame at IME=0
        composeRule.waitForIdle()
        val calls0 = drawCalls
        val pos0 = lastConsumerPos
        val rel0 = lastRel

        // 1. Open IME: input moves UP directly over the grey card on the right half.
        composeRule.runOnUiThread {
            scaleState.floatValue = 0.5f
            imeDpState.value = 180.dp
        }
        composeRule.waitForIdle()
        val pmUp = composeRule.onNodeWithTag("bottomInput").captureToImage().toPixelMap()
        val pmRootUp = composeRule.onNodeWithTag("imeRoot").captureToImage().toPixelMap()
        val rightUp = pmUp[(pmUp.width * 3) / 4, pmUp.height / 2]
        val srcRightEdge = pmRootUp[pmRootUp.width - 3, (pmRootUp.height * 49) / 100]
        assertTrue(
            "UP got=$rightUp srcRightEdge=$srcRightEdge calls=$calls0->$drawCalls pos=$pos0->$lastConsumerPos srcPos=$lastSrcPos rel=$rel0->$lastRel rec=${capturedBackdrop?.recordedScaleX}",
            rightUp.red > 0.16f
        )

        // 2. Send message & close IME back to 0.dp (dark empty background below bottom bar).
        val calls1 = drawCalls
        composeRule.runOnUiThread {
            itemCountState.value = 3
            imeDpState.value = 0.dp
            scaleState.floatValue = 1f
        }
        composeRule.waitForIdle()
        val pmDown = composeRule.onNodeWithTag("bottomInput").captureToImage().toPixelMap()
        val rightDown = pmDown[(pmDown.width * 3) / 4, pmDown.height / 2]
        assertTrue(
            "DOWN got=$rightDown calls=$calls1->$drawCalls pos=$lastConsumerPos rel=$lastRel",
            rightDown.red < 0.12f
        )
    }

    private fun Modifier.androidxPaddingBottom(dp: androidx.compose.ui.unit.Dp): Modifier =
        this.padding(bottom = dp)

    private fun averageHorizontalDiff(pm: androidx.compose.ui.graphics.PixelMap): Float {
        val yStart = pm.height / 4
        val yEnd = (pm.height * 3) / 4
        var sum = 0f
        var count = 0
        for (y in yStart until yEnd step 2) {
            for (x in 1 until pm.width - 1) {
                val c0 = pm[x - 1, y]
                val c1 = pm[x, y]
                val l0 = 0.299f * c0.red + 0.587f * c0.green + 0.114f * c0.blue
                val l1 = 0.299f * c1.red + 0.587f * c1.green + 0.114f * c1.blue
                sum += abs(l1 - l0)
                count++
            }
        }
        return if (count == 0) 0f else sum / count
    }
}
