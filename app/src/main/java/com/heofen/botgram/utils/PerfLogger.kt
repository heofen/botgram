package com.heofen.botgram.utils

import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** Глобальное состояние профайлера (переключается из бокового меню). */
object PerfProfilerState {
    private val _isEnabled = MutableStateFlow(false)
    val isEnabled: StateFlow<Boolean> = _isEnabled.asStateFlow()

    private val _liquidGlassEnabled = MutableStateFlow(true)
    val liquidGlassEnabled: StateFlow<Boolean> = _liquidGlassEnabled.asStateFlow()

    @Volatile
    var currentScreen: String = "chat_list"

    fun setEnabled(enabled: Boolean) {
        _isEnabled.value = enabled
        if (enabled) {
            PerfLogger.log(
                category = "SYS",
                message = "Profiling enabled on screen=$currentScreen glass=${_liquidGlassEnabled.value}"
            )
        } else {
            PerfLogger.log(
                category = "SYS",
                message = "Profiling disabled"
            )
        }
    }

    fun setLiquidGlassEnabled(enabled: Boolean) {
        _liquidGlassEnabled.value = enabled
        PerfLogger.log(
            category = "SYS",
            message = "LiquidGlass=${if (enabled) "ON" else "OFF"} on screen=$currentScreen"
        )
    }

    fun isActive(): Boolean = _isEnabled.value
}

data class PerfLogEntry(
    val timestampMs: Long,
    val timeText: String,
    val category: String,
    val durationMs: Float?,
    val message: String,
    val isSevere: Boolean = false
)

data class PerfBucketStat(
    val key: String,
    val count: Int,
    val totalMs: Float,
    val maxMs: Float
) {
    val avgMs: Float get() = if (count > 0) totalMs / count else 0f
}

/**
 * Лёгкий журнал производительности:
 * - пишет структурированные строки в Logcat под тегом `BotgramPerf` (удобно читать через `adb logcat -s BotgramPerf`);
 * - хранит кольцевой буфер последних событий и агрегированные счётчики по категориям для UI-оверлея.
 */
object PerfLogger {
    const val TAG = "BotgramPerf"
    private const val MAX_EVENTS = 80

    private val timeFormat = ThreadLocal.withInitial {
        SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    }

    private val eventsLock = Any()
    private val eventsBuffer = ArrayDeque<PerfLogEntry>(MAX_EVENTS)
    private val _events = MutableStateFlow<List<PerfLogEntry>>(emptyList())
    val events: StateFlow<List<PerfLogEntry>> = _events.asStateFlow()

    private class MutableBucket(
        var count: Int = 0,
        var totalMs: Double = 0.0,
        var maxMs: Float = 0f
    )

    private val buckets = ConcurrentHashMap<String, MutableBucket>()
    private val _bucketStats = MutableStateFlow<List<PerfBucketStat>>(emptyList())
    val bucketStats: StateFlow<List<PerfBucketStat>> = _bucketStats.asStateFlow()

    private val lastPublishMs = java.util.concurrent.atomic.AtomicLong(0L)

    private val lastEventsPublishMs = java.util.concurrent.atomic.AtomicLong(0L)

    fun clear() {
        synchronized(eventsLock) {
            eventsBuffer.clear()
            _events.value = emptyList()
        }
        buckets.clear()
        _bucketStats.value = emptyList()
        Log.i(TAG, "[SYS] logs cleared")
    }

    fun log(
        category: String,
        message: String,
        durationMs: Float? = null,
        isSevere: Boolean = false
    ) {
        val now = System.currentTimeMillis()
        val timeText = timeFormat.get()?.format(Date(now)) ?: ""
        val entry = PerfLogEntry(
            timestampMs = now,
            timeText = timeText,
            category = category,
            durationMs = durationMs,
            message = message,
            isSevere = isSevere
        )

        val logLine = if (durationMs != null) {
            String.format(Locale.US, "[%s] %.2fms | %s", category, durationMs, message)
        } else {
            "[$category] $message"
        }
        if (isSevere) Log.w(TAG, logLine) else Log.i(TAG, logLine)

        val shouldPublish = synchronized(eventsLock) {
            if (eventsBuffer.size >= MAX_EVENTS) {
                eventsBuffer.removeFirst()
            }
            eventsBuffer.addLast(entry)
            val nowMono = SystemClock.elapsedRealtime()
            val prev = lastEventsPublishMs.get()
            if (category == "SYS" || nowMono - prev >= 500L) {
                lastEventsPublishMs.set(nowMono)
                true
            } else {
                false
            }
        }
        if (shouldPublish) {
            val snapshot = synchronized(eventsLock) { eventsBuffer.toList().asReversed() }
            _events.value = snapshot
        }
    }

    fun record(
        key: String,
        durationMs: Float,
        detail: String? = null,
        logThresholdMs: Float = 2f
    ) {
        if (!PerfProfilerState.isActive()) return

        val bucket = buckets.computeIfAbsent(key) { MutableBucket() }
        synchronized(bucket) {
            bucket.count++
            bucket.totalMs += durationMs
            if (durationMs > bucket.maxMs) bucket.maxMs = durationMs
        }

        val now = SystemClock.elapsedRealtime()
        val prev = lastPublishMs.get()
        if (now - prev >= 300L && lastPublishMs.compareAndSet(prev, now)) {
            publishBuckets()
        }

        if (durationMs >= logThresholdMs) {
            val suffix = if (detail != null) " ($detail)" else ""
            log(
                category = "COST",
                durationMs = durationMs,
                message = "$key$suffix",
                isSevere = durationMs >= logThresholdMs * 3f
            )
        }
    }

    fun publishBuckets() {
        val list = buckets.entries.map { (k, b) ->
            synchronized(b) {
                PerfBucketStat(
                    key = k,
                    count = b.count,
                    totalMs = b.totalMs.toFloat(),
                    maxMs = b.maxMs
                )
            }
        }.sortedByDescending { it.totalMs }
            .take(8)
        _bucketStats.value = list
    }

    inline fun <T> measure(
        key: String,
        detail: String? = null,
        logThresholdMs: Float = 2f,
        block: () -> T
    ): T {
        if (!PerfProfilerState.isActive()) return block()
        val startNs = SystemClock.elapsedRealtimeNanos()
        try {
            return block()
        } finally {
            val elapsedMs = (SystemClock.elapsedRealtimeNanos() - startNs) / 1_000_000f
            record(key = key, durationMs = elapsedMs, detail = detail, logThresholdMs = logThresholdMs)
        }
    }

    suspend inline fun <T> measureSuspend(
        key: String,
        detail: String? = null,
        logThresholdMs: Float = 3f,
        crossinline block: suspend () -> T
    ): T {
        if (!PerfProfilerState.isActive()) return block()
        val startNs = SystemClock.elapsedRealtimeNanos()
        try {
            return block()
        } finally {
            val elapsedMs = (SystemClock.elapsedRealtimeNanos() - startNs) / 1_000_000f
            record(key = key, durationMs = elapsedMs, detail = detail, logThresholdMs = logThresholdMs)
        }
    }
}
