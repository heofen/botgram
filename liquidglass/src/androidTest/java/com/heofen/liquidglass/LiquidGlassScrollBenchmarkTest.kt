package com.heofen.liquidglass

import android.os.Build
import android.util.Log
import android.view.Choreographer
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.coroutines.resume

@RunWith(AndroidJUnit4::class)
class LiquidGlassScrollBenchmarkTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun rememberScrollBackdropScale_dropsOnScrollAndRestoresAfterIdle() {
        lateinit var capturedBackdrop: LayerBackdrop
        lateinit var listState: androidx.compose.foundation.lazy.LazyListState
        var observedDuringScroll = 1f

        composeRule.setContent {
            listState = rememberLazyListState()
            val dynamicScale by rememberScrollBackdropScale(
                scrollableState = listState,
                idleScale = 1f,
                scrollScale = 0.35f,
                restoreDelayMs = 100L
            )
            val backdrop = rememberLayerBackdrop {
                drawRect(Color.White)
                drawContent()
            }
            capturedBackdrop = backdrop

            Box(modifier = Modifier.fillMaxSize()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .layerBackdrop(backdrop, scale = { dynamicScale })
                ) {
                    items(40) { index ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(80.dp)
                                .padding(6.dp)
                                .background(
                                    if (index % 2 == 0) Color(0xFF3F51B5) else Color(0xFFE91E63),
                                    RoundedCornerShape(16.dp)
                                )
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(80.dp)
                        .drawLiquidGlass(
                            backdrop = backdrop,
                            shape = RectangleShape,
                            renderScale = { dynamicScale },
                            effects = {
                                blur(55f)
                                verticalAlphaMask()
                            }
                        )
                )
            }
        }

        composeRule.waitForIdle()
        assertEquals(1f, capturedBackdrop.recordedScaleX, 1e-3f)

        runBlocking {
            withContext(Dispatchers.Main) {
                listState.scroll {
                    repeat(10) {
                        scrollBy(120f)
                        awaitFrameNs()
                        val current = capturedBackdrop.resolveScale()
                        if (current < observedDuringScroll) {
                            observedDuringScroll = current
                        }
                    }
                }
            }
        }
        assertTrue(
            "Expected dynamic scale to drop during scroll, got $observedDuringScroll",
            observedDuringScroll < 1f
        )
        composeRule.waitForIdle()
        Thread.sleep(250L)
        composeRule.waitForIdle()
        assertEquals(1f, capturedBackdrop.recordedScaleX, 1e-3f)
    }

    @Test
    fun benchmark_fullResVsDynamicDownscaleDuringScroll() {
        if (Build.VERSION.SDK_INT < 33) return
        val scaleState = mutableFloatStateOf(1f)
        var autoBlur by mutableStateOf(false)
        lateinit var listState: androidx.compose.foundation.lazy.LazyListState
        lateinit var backdropRef: LayerBackdrop

        composeRule.setContent {
            listState = rememberLazyListState()
            val backdrop = rememberLayerBackdrop {
                drawRect(Color(0xFF101318))
                drawContent()
            }
            backdropRef = backdrop

            Box(modifier = Modifier.fillMaxSize()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .layerBackdrop(backdrop, scale = { scaleState.floatValue }),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(60) { i ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(72.dp)
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(
                                            Color.hsv((i * 23f) % 360f, 0.7f, 0.9f),
                                            Color.hsv((i * 23f + 90f) % 360f, 0.7f, 0.6f)
                                        )
                                    ),
                                    RoundedCornerShape(20.dp)
                                )
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(110.dp)
                        .drawLiquidGlass(
                            backdrop = backdrop,
                            shape = RectangleShape,
                            renderScale = { scaleState.floatValue },
                            autoBlurDownscale = autoBlur,
                            effects = {
                                blur(140f)
                                verticalAlphaMask()
                            }
                        )
                )
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    repeat(3) {
                        Box(
                            modifier = Modifier
                                .size(width = 96.dp, height = 48.dp)
                                .drawLiquidGlass(
                                    backdrop = backdrop,
                                    shape = CircleShape,
                                    renderScale = { scaleState.floatValue },
                                    autoBlurDownscale = autoBlur,
                                    effects = {
                                        vibrancy()
                                        blur(8f)
                                        lens(28f, 48f, depthEffect = false)
                                    }
                                )
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        // Warmup to stabilize shader compilation and JIT before timing.
        measureScrollFrames(listState, frames = 10, stepPx = 45f)
        resetScroll(listState)

        val fullStats = measureScrollFrames(listState, frames = 45, stepPx = 45f)
        val fullRec = backdropRef.recordedScaleX

        composeRule.runOnUiThread {
            scaleState.floatValue = 0.35f
            autoBlur = false
        }
        composeRule.waitForIdle()
        resetScroll(listState)
        val downOnlyStats = measureScrollFrames(listState, frames = 45, stepPx = 45f)
        val downOnlyRec = backdropRef.recordedScaleX

        composeRule.runOnUiThread {
            autoBlur = true
        }
        composeRule.waitForIdle()
        resetScroll(listState)
        val downAutoStats = measureScrollFrames(listState, frames = 45, stepPx = 45f)
        val downRec = backdropRef.recordedScaleX

        val summary = "FULL(rec=$fullRec): avg=${"%.2f".format(fullStats.first)}ms p95=${"%.2f".format(fullStats.second)}ms | " +
            "DOWN0.35(rec=$downOnlyRec): avg=${"%.2f".format(downOnlyStats.first)}ms p95=${"%.2f".format(downOnlyStats.second)}ms | " +
            "DOWN0.35+AUTO(rec=$downRec): avg=${"%.2f".format(downAutoStats.first)}ms p95=${"%.2f".format(downAutoStats.second)}ms"
        Log.i("LiquidGlassBench", summary)
        val bundle = android.os.Bundle().apply { putString("bench", summary) }
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().sendStatus(0, bundle)
        assertTrue("Expected downscaled recordedScaleX < 0.5f, got $downRec", downRec < 0.5f)
        assertTrue("Expected valid frame stats", fullStats.first > 0f && downOnlyStats.first > 0f && downAutoStats.first > 0f)
    }

    private fun resetScroll(listState: androidx.compose.foundation.lazy.LazyListState) = runBlocking {
        withContext(Dispatchers.Main) {
            listState.scrollToItem(0, 0)
        }
        composeRule.waitForIdle()
    }

    private fun measureScrollFrames(
        listState: androidx.compose.foundation.lazy.LazyListState,
        frames: Int,
        stepPx: Float
    ): Pair<Float, Float> = runBlocking {
        val deltasMs = ArrayList<Float>(frames)
        withContext(Dispatchers.Main) {
            var lastNs = awaitFrameNs()
            repeat(frames) {
                listState.scrollBy(stepPx)
                val nowNs = awaitFrameNs()
                deltasMs.add((nowNs - lastNs) / 1_000_000f)
                lastNs = nowNs
            }
        }
        val sorted = deltasMs.sorted()
        val avg = deltasMs.average().toFloat()
        val p95 = sorted[((sorted.size - 1) * 0.95f).toInt().coerceIn(0, sorted.lastIndex)]
        avg to p95
    }

    private suspend fun awaitFrameNs(): Long = suspendCancellableCoroutine { cont ->
        val cb = Choreographer.FrameCallback { frameTimeNanos ->
            if (cont.isActive) cont.resume(frameTimeNanos)
        }
        Choreographer.getInstance().postFrameCallback(cb)
        cont.invokeOnCancellation { Choreographer.getInstance().removeFrameCallback(cb) }
    }
}
