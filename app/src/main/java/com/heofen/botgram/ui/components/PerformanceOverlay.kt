package com.heofen.botgram.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Window
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.heofen.botgram.utils.PerfBucketStat
import com.heofen.botgram.utils.PerfLogEntry
import com.heofen.botgram.utils.PerfLogger
import com.heofen.botgram.utils.PerfProfilerState
import java.util.Locale

private const val HISTORY_SIZE = 48
private const val PUBLISH_INTERVAL_MS = 250L
private const val SUMMARY_LOG_INTERVAL_MS = 3000L
private const val JANK_LOG_THROTTLE_MS = 180L

private data class StageBreakdown(
    val inputMs: Float = 0f,
    val animMs: Float = 0f,
    val layoutMs: Float = 0f,
    val drawMs: Float = 0f,
    val syncMs: Float = 0f,
    val gpuMs: Float = 0f,
    val swapMs: Float = 0f
)

private data class FrameStatsSnapshot(
    val fps: Int = 0,
    val avgMs: Float = 0f,
    val p95Ms: Float = 0f,
    val maxMs: Float = 0f,
    val jankPercent: Int = 0,
    val severeJankCount: Int = 0,
    val budgetMs: Float = 16.67f,
    val heapUsedMb: Int = 0,
    val heapMaxMb: Int = 0,
    val nativeMb: Int = 0,
    val avgStages: StageBreakdown = StageBreakdown(),
    val samples: FloatArray = FloatArray(HISTORY_SIZE)
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is FrameStatsSnapshot) return false
        return fps == other.fps &&
            avgMs == other.avgMs &&
            p95Ms == other.p95Ms &&
            maxMs == other.maxMs &&
            jankPercent == other.jankPercent &&
            severeJankCount == other.severeJankCount &&
            budgetMs == other.budgetMs &&
            heapUsedMb == other.heapUsedMb &&
            heapMaxMb == other.heapMaxMb &&
            nativeMb == other.nativeMb &&
            avgStages == other.avgStages &&
            samples.contentEquals(other.samples)
    }

    override fun hashCode(): Int {
        var result = fps
        result = 31 * result + avgMs.hashCode()
        result = 31 * result + p95Ms.hashCode()
        result = 31 * result + maxMs.hashCode()
        result = 31 * result + jankPercent
        result = 31 * result + severeJankCount
        result = 31 * result + budgetMs.hashCode()
        result = 31 * result + heapUsedMb
        result = 31 * result + heapMaxMb
        result = 31 * result + nativeMb
        result = 31 * result + avgStages.hashCode()
        result = 31 * result + samples.contentHashCode()
        return result
    }
}

private fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

private fun metricMs(metrics: FrameMetrics, metric: Int): Float {
    val ns = metrics.getMetric(metric)
    return if (ns > 0L) ns / 1_000_000f else 0f
}

/**
 * Подробный HUD профайлинга кадров (`FrameMetrics`):
 * - компактный режим: FPS, avg/p95, jank%, график 48 кадров;
 * - развёрнутый режим (по тапу): разбиение по стадиям кадра (Anim/Layout/Draw/Sync/GPU/Swap),
 *   память Heap/Native, топ горячих точек из `PerfLogger` и живой журнал событий.
 */
@Composable
fun PerformanceOverlay(modifier: Modifier = Modifier) {
    val enabled by PerfProfilerState.isEnabled.collectAsState()
    if (!enabled) return

    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val window = activity?.window ?: return
    val refreshRate = remember(window) {
        window.decorView.display?.refreshRate?.takeIf { it > 1f } ?: 60f
    }
    val budgetMs = remember(refreshRate) { 1000f / refreshRate }

    var expanded by remember { mutableStateOf(false) }
    var stats by remember { mutableStateOf(FrameStatsSnapshot(budgetMs = budgetMs)) }

    DisposableEffect(window, budgetMs) {
        val thread = HandlerThread("botgram_frame_metrics").apply { start() }
        val handler = Handler(thread.looper)

        val ringTotal = FloatArray(HISTORY_SIZE)
        val ringInput = FloatArray(HISTORY_SIZE)
        val ringAnim = FloatArray(HISTORY_SIZE)
        val ringLayout = FloatArray(HISTORY_SIZE)
        val ringDraw = FloatArray(HISTORY_SIZE)
        val ringSync = FloatArray(HISTORY_SIZE)
        val ringGpu = FloatArray(HISTORY_SIZE)
        val ringSwap = FloatArray(HISTORY_SIZE)

        var cursor = 0
        var count = 0
        var windowFrames = 0
        var windowJank = 0
        var totalSevereJank = 0
        var lastVsyncNs = -1L
        var windowStartMs = SystemClock.elapsedRealtime()
        var lastPublishMs = windowStartMs
        var lastSummaryLogMs = windowStartMs
        var lastJankLogMs = 0L

        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            val vsyncNs = metrics.getMetric(FrameMetrics.VSYNC_TIMESTAMP)
            if (vsyncNs > 0L && vsyncNs == lastVsyncNs) return@OnFrameMetricsAvailableListener
            if (vsyncNs > 0L) lastVsyncNs = vsyncNs

            val totalMs = metricMs(metrics, FrameMetrics.TOTAL_DURATION)
            if (totalMs <= 0f) return@OnFrameMetricsAvailableListener

            val inputMs = metricMs(metrics, FrameMetrics.INPUT_HANDLING_DURATION)
            val animMs = metricMs(metrics, FrameMetrics.ANIMATION_DURATION)
            val layoutMs = metricMs(metrics, FrameMetrics.LAYOUT_MEASURE_DURATION)
            val drawMs = metricMs(metrics, FrameMetrics.DRAW_DURATION)
            val syncMs = metricMs(metrics, FrameMetrics.SYNC_DURATION)
            val gpuMs = metricMs(metrics, FrameMetrics.COMMAND_ISSUE_DURATION)
            val swapMs = metricMs(metrics, FrameMetrics.SWAP_BUFFERS_DURATION)

            ringTotal[cursor] = totalMs
            ringInput[cursor] = inputMs
            ringAnim[cursor] = animMs
            ringLayout[cursor] = layoutMs
            ringDraw[cursor] = drawMs
            ringSync[cursor] = syncMs
            ringGpu[cursor] = gpuMs
            ringSwap[cursor] = swapMs
            cursor = (cursor + 1) % HISTORY_SIZE
            if (count < HISTORY_SIZE) count++

            windowFrames++
            val isJank = totalMs > budgetMs
            val isSevere = totalMs > budgetMs * 2f
            if (isJank) windowJank++
            if (isSevere) totalSevereJank++

            val nowMs = SystemClock.elapsedRealtime()
            if (isJank && (isSevere || nowMs - lastJankLogMs >= JANK_LOG_THROTTLE_MS)) {
                lastJankLogMs = nowMs
                val screen = PerfProfilerState.currentScreen
                PerfLogger.log(
                    category = if (isSevere) "JANK!" else "JANK",
                    durationMs = totalMs,
                    message = String.format(
                        Locale.US,
                        "%s | inp=%.1f anim=%.1f lay=%.1f drw=%.1f syn=%.1f gpu=%.1f swp=%.1f",
                        screen,
                        inputMs,
                        animMs,
                        layoutMs,
                        drawMs,
                        syncMs,
                        gpuMs,
                        swapMs
                    ),
                    isSevere = isSevere
                )
            }

            if (nowMs - lastPublishMs >= PUBLISH_INTERVAL_MS) {
                val windowElapsedMs = (nowMs - windowStartMs).coerceAtLeast(1L)
                val fps = ((windowFrames * 1000f) / windowElapsedMs).toInt().coerceAtLeast(0)
                val jankPct = if (windowFrames > 0) (windowJank * 100) / windowFrames else 0

                val ordered = FloatArray(HISTORY_SIZE)
                val valid = FloatArray(count)
                var sumTotal = 0f
                var maxTotal = 0f
                var sumInput = 0f
                var sumAnim = 0f
                var sumLayout = 0f
                var sumDraw = 0f
                var sumSync = 0f
                var sumGpu = 0f
                var sumSwap = 0f
                val startIdx = if (count < HISTORY_SIZE) 0 else cursor
                for (i in 0 until count) {
                    val idx = (startIdx + i) % HISTORY_SIZE
                    val v = ringTotal[idx]
                    ordered[HISTORY_SIZE - count + i] = v
                    valid[i] = v
                    sumTotal += v
                    if (v > maxTotal) maxTotal = v
                    sumInput += ringInput[idx]
                    sumAnim += ringAnim[idx]
                    sumLayout += ringLayout[idx]
                    sumDraw += ringDraw[idx]
                    sumSync += ringSync[idx]
                    sumGpu += ringGpu[idx]
                    sumSwap += ringSwap[idx]
                }
                valid.sort()
                val denom = count.coerceAtLeast(1).toFloat()
                val avg = sumTotal / denom
                val p95 = if (count > 0) valid[((count - 1) * 0.95f).toInt()] else 0f

                val stages = StageBreakdown(
                    inputMs = sumInput / denom,
                    animMs = sumAnim / denom,
                    layoutMs = sumLayout / denom,
                    drawMs = sumDraw / denom,
                    syncMs = sumSync / denom,
                    gpuMs = sumGpu / denom,
                    swapMs = sumSwap / denom
                )

                val runtime = Runtime.getRuntime()
                val heapUsedMb = ((runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024)).toInt()
                val heapMaxMb = (runtime.maxMemory() / (1024 * 1024)).toInt()
                val nativeMb = (Debug.getNativeHeapAllocatedSize() / (1024 * 1024)).toInt()

                val snapshot = FrameStatsSnapshot(
                    fps = fps,
                    avgMs = avg,
                    p95Ms = p95,
                    maxMs = maxTotal,
                    jankPercent = jankPct,
                    severeJankCount = totalSevereJank,
                    budgetMs = budgetMs,
                    heapUsedMb = heapUsedMb,
                    heapMaxMb = heapMaxMb,
                    nativeMb = nativeMb,
                    avgStages = stages,
                    samples = ordered
                )

                if (nowMs - lastSummaryLogMs >= SUMMARY_LOG_INTERVAL_MS) {
                    lastSummaryLogMs = nowMs
                    PerfLogger.publishBuckets()
                    PerfLogger.log(
                        category = "STAT",
                        durationMs = avg,
                        message = String.format(
                            Locale.US,
                            "%s | %dfps p95=%.1f jank=%d%% | inp=%.1f anim=%.1f lay=%.1f drw=%.1f syn=%.1f gpu=%.1f | heap=%d/%dMB nat=%dMB",
                            PerfProfilerState.currentScreen,
                            fps,
                            p95,
                            jankPct,
                            stages.inputMs,
                            stages.animMs,
                            stages.layoutMs,
                            stages.drawMs,
                            stages.syncMs,
                            stages.gpuMs,
                            heapUsedMb,
                            heapMaxMb,
                            nativeMb
                        )
                    )
                }

                lastPublishMs = nowMs
                if (windowElapsedMs >= 1000L) {
                    windowFrames = 0
                    windowJank = 0
                    windowStartMs = nowMs
                }
                window.decorView.post { stats = snapshot }
            }
        }

        window.addOnFrameMetricsAvailableListener(listener, handler)
        onDispose {
            runCatching { window.removeOnFrameMetricsAvailableListener(listener) }
            thread.quitSafely()
        }
    }

    val fpsColor = when {
        stats.fps >= (refreshRate * 0.9f).toInt() -> Color(0xFF4ADE80)
        stats.fps >= (refreshRate * 0.6f).toInt() -> Color(0xFFFBBF24)
        else -> Color(0xFFF87171)
    }

    val panelWidth = if (expanded) 310.dp else 206.dp

    Column(
        modifier = modifier
            .statusBarsPadding()
            .padding(top = 6.dp, end = 8.dp)
            .width(panelWidth)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xE0111318))
            .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(10.dp))
            .clickable { expanded = !expanded }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${stats.fps} FPS",
                color = fpsColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = String.format(Locale.US, "avg %.1f p95 %.1fms", stats.avgMs, stats.p95Ms),
                color = Color(0xFFE5E7EB),
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = String.format(Locale.US, "max %.1f / %.1fms", stats.maxMs, stats.budgetMs),
                color = Color(0xFF9CA3AF),
                fontSize = 8.5.sp,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = "jank ${stats.jankPercent}% (${stats.severeJankCount})",
                color = if (stats.jankPercent > 15) Color(0xFFF87171) else Color(0xFF9CA3AF),
                fontSize = 8.5.sp,
                fontFamily = FontFamily.Monospace
            )
        }

        FrameBarsChart(
            samples = stats.samples,
            budgetMs = stats.budgetMs,
            modifier = Modifier
                .fillMaxWidth()
                .height(26.dp)
        )

        if (!expanded) {
            Text(
                text = "tap for stages & log • ${PerfProfilerState.currentScreen}",
                color = Color(0xFF6B7280),
                fontSize = 7.5.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        } else {
            val bucketStats by PerfLogger.bucketStats.collectAsState()
            val logEntries by PerfLogger.events.collectAsState()

            HorizontalDivider(color = Color(0x26FFFFFF))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "screen: ${PerfProfilerState.currentScreen}",
                    color = Color(0xFFD1D5DB),
                    fontSize = 8.5.sp,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = "H:${stats.heapUsedMb}/${stats.heapMaxMb}M N:${stats.nativeMb}M",
                    color = Color(0xFF93C5FD),
                    fontSize = 8.5.sp,
                    fontFamily = FontFamily.Monospace
                )
            }

            StageRow("input", stats.avgStages.inputMs, stats.budgetMs, Color(0xFF38BDF8))
            StageRow("anim", stats.avgStages.animMs, stats.budgetMs, Color(0xFF60A5FA))
            StageRow("layout", stats.avgStages.layoutMs, stats.budgetMs, Color(0xFFA78BFA))
            StageRow("draw", stats.avgStages.drawMs, stats.budgetMs, Color(0xFF34D399))
            StageRow("sync", stats.avgStages.syncMs, stats.budgetMs, Color(0xFFFBBF24))
            StageRow("gpu", stats.avgStages.gpuMs, stats.budgetMs, Color(0xFFF87171))
            StageRow("swap", stats.avgStages.swapMs, stats.budgetMs, Color(0xFF9CA3AF))

            if (bucketStats.isNotEmpty()) {
                HorizontalDivider(color = Color(0x26FFFFFF))
                Text(
                    text = "HOTSPOTS (avg / max / total)",
                    color = Color(0xFF9CA3AF),
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
                bucketStats.take(5).forEach { bucket ->
                    HotspotRow(bucket)
                }
            }

            HorizontalDivider(color = Color(0x26FFFFFF))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "LOG (adb: ${PerfLogger.TAG})",
                    color = Color(0xFF9CA3AF),
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = "CLEAR",
                    color = Color(0xFF60A5FA),
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .clickable { PerfLogger.clear() }
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                )
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 150.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                items(logEntries.take(25)) { entry ->
                    LogEntryRow(entry)
                }
            }
        }
    }
}

@Composable
private fun FrameBarsChart(
    samples: FloatArray,
    budgetMs: Float,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val maxMs = (budgetMs * 2.5f).coerceAtLeast(32f)
        val gap = 1.dp.toPx()
        val barWidth = ((size.width - gap * (samples.size - 1)) / samples.size).coerceAtLeast(1f)
        val budgetY = size.height * (1f - (budgetMs / maxMs).coerceIn(0f, 1f))

        for (i in samples.indices) {
            val v = samples[i]
            if (v <= 0f) continue
            val ratio = (v / maxMs).coerceIn(0.05f, 1f)
            val barHeight = size.height * ratio
            val color = when {
                v <= budgetMs -> Color(0xFF4ADE80)
                v <= budgetMs * 1.8f -> Color(0xFFFBBF24)
                else -> Color(0xFFF87171)
            }
            drawRoundRect(
                color = color,
                topLeft = Offset(i * (barWidth + gap), size.height - barHeight),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx())
            )
        }

        drawLine(
            color = Color(0x88FFFFFF),
            start = Offset(0f, budgetY),
            end = Offset(size.width, budgetY),
            strokeWidth = 1.dp.toPx()
        )
    }
}

@Composable
private fun StageRow(
    label: String,
    valueMs: Float,
    budgetMs: Float,
    color: Color
) {
    val fraction = (valueMs / budgetMs.coerceAtLeast(1f)).coerceIn(0f, 1f)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = label,
            color = Color(0xFFD1D5DB),
            fontSize = 8.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.width(48.dp)
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(Color(0x22FFFFFF))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(color)
            )
        }
        Text(
            text = String.format(Locale.US, "%.1fms", valueMs),
            color = if (valueMs > budgetMs * 0.5f) color else Color(0xFF9CA3AF),
            fontSize = 8.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.width(40.dp)
        )
    }
}

@Composable
private fun HotspotRow(stat: PerfBucketStat) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = "${stat.key} (${stat.count})",
            color = Color(0xFFE5E7EB),
            fontSize = 7.5.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = String.format(Locale.US, "%.1f/%.1f/%.0fms", stat.avgMs, stat.maxMs, stat.totalMs),
            color = Color(0xFFFBBF24),
            fontSize = 7.5.sp,
            fontFamily = FontFamily.Monospace
        )
    }
}

@Composable
private fun LogEntryRow(entry: PerfLogEntry) {
    val color = when {
        entry.isSevere -> Color(0xFFF87171)
        entry.category == "JANK" -> Color(0xFFFBBF24)
        entry.category == "COST" -> Color(0xFFA78BFA)
        entry.category == "STAT" -> Color(0xFF4ADE80)
        else -> Color(0xFF9CA3AF)
    }
    Text(
        text = buildString {
            append(entry.timeText.substringAfter(':', entry.timeText))
            append(" [")
            append(entry.category)
            append("] ")
            if (entry.durationMs != null) {
                append(String.format(Locale.US, "%.1fms ", entry.durationMs))
            }
            append(entry.message)
        },
        color = color,
        fontSize = 7.sp,
        lineHeight = 9.sp,
        fontFamily = FontFamily.Monospace,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis
    )
}
