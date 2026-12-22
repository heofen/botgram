package com.heofen.botgram.ui.components

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import java.io.File

internal const val DEFAULT_INLINE_VIDEO_POOL_SIZE = 3

val LocalInlineVideoPlayerPool = staticCompositionLocalOf<InlineVideoPlayerPool?> { null }

/**
 * Screen-scoped pool of reusable, muted [ExoPlayer] instances for inline looping animations.
 * Players are allocated lazily up to [maxPlayers] and recycled across list scroll instead of
 * creating and destroying a player per visible message.
 */
@Stable
class InlineVideoPlayerPool(
    context: Context,
    private val maxPlayers: Int = DEFAULT_INLINE_VIDEO_POOL_SIZE
) {
    internal class PoolSlot(val player: ExoPlayer) {
        var boundPath: String? = null
        var shouldPlay: Boolean = false
        var stoppedByLifecycle: Boolean = false
    }

    private val appContext = context.applicationContext
    private val allSlots = mutableListOf<PoolSlot>()
    private val available = ArrayDeque<PoolSlot>()
    private val active = HashMap<Any, PoolSlot>()
    private val waiters = LinkedHashMap<Any, (ExoPlayer) -> Unit>()

    private var isResumed = true
    private var isReleased = false

    init {
        require(maxPlayers > 0) { "maxPlayers must be positive" }
    }

    fun acquire(owner: Any, onGranted: (ExoPlayer) -> Unit) {
        if (isReleased) return

        active[owner]?.let {
            onGranted(it.player)
            return
        }
        waiters.remove(owner)

        val slot = available.removeLastOrNull() ?: createSlotIfAllowed()
        if (slot != null) {
            active[owner] = slot
            onGranted(slot.player)
        } else {
            waiters[owner] = onGranted
        }
    }

    fun bind(owner: Any, file: File, autoplay: Boolean) {
        if (isReleased) return
        val slot = active[owner] ?: return
        val player = slot.player
        val path = file.absolutePath

        slot.shouldPlay = autoplay
        if (slot.boundPath != path) {
            slot.boundPath = path
            slot.stoppedByLifecycle = false
            player.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
            player.prepare()
        } else if (slot.stoppedByLifecycle && isResumed) {
            slot.stoppedByLifecycle = false
            player.prepare()
        }

        if (autoplay && isResumed && !slot.stoppedByLifecycle) {
            player.play()
        } else {
            player.pause()
        }
    }

    fun release(owner: Any) {
        waiters.remove(owner)
        val slot = active.remove(owner) ?: return
        if (isReleased) return

        resetSlot(slot)

        val iterator = waiters.entries.iterator()
        if (iterator.hasNext()) {
            val next = iterator.next()
            iterator.remove()
            active[next.key] = slot
            next.value(slot.player)
        } else {
            available.addLast(slot)
        }
    }

    fun onPause() {
        isResumed = false
        active.values.forEach { it.player.pause() }
    }

    fun onStop() {
        isResumed = false
        active.values.forEach { slot ->
            slot.player.pause()
            if (slot.boundPath != null) {
                // Free hardware decoders while the screen is stopped without destroying ExoPlayer.
                slot.stoppedByLifecycle = true
                slot.player.stop()
            }
        }
    }

    fun onResume() {
        isResumed = true
        active.values.forEach { slot ->
            if (slot.boundPath != null) {
                if (slot.stoppedByLifecycle) {
                    slot.stoppedByLifecycle = false
                    slot.player.prepare()
                }
                if (slot.shouldPlay) {
                    slot.player.play()
                } else {
                    slot.player.pause()
                }
            }
        }
    }

    fun releaseAll() {
        if (isReleased) return
        isReleased = true
        waiters.clear()
        active.clear()
        available.clear()
        allSlots.forEach { slot ->
            slot.player.stop()
            slot.player.clearVideoSurface()
            slot.player.clearMediaItems()
            slot.player.release()
        }
        allSlots.clear()
    }

    private fun createSlotIfAllowed(): PoolSlot? {
        if (allSlots.size >= maxPlayers) return null
        val player = ExoPlayer.Builder(appContext).build().apply {
            repeatMode = Player.REPEAT_MODE_ONE
            volume = 0f
            playWhenReady = false
        }
        return PoolSlot(player).also { allSlots.add(it) }
    }

    private fun resetSlot(slot: PoolSlot) {
        slot.boundPath = null
        slot.shouldPlay = false
        slot.stoppedByLifecycle = false
        slot.player.pause()
        slot.player.stop()
        slot.player.clearVideoSurface()
        slot.player.clearMediaItems()
    }
}

@Composable
fun rememberInlineVideoPlayerPool(
    maxPlayers: Int = DEFAULT_INLINE_VIDEO_POOL_SIZE
): InlineVideoPlayerPool {
    val context = LocalContext.current.applicationContext
    val lifecycleOwner = LocalLifecycleOwner.current
    val pool = remember(context, maxPlayers) {
        InlineVideoPlayerPool(context = context, maxPlayers = maxPlayers)
    }

    DisposableEffect(lifecycleOwner, pool) {
        if (!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            pool.onPause()
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> pool.onPause()
                Lifecycle.Event.ON_STOP -> pool.onStop()
                Lifecycle.Event.ON_RESUME -> pool.onResume()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    DisposableEffect(pool) {
        onDispose {
            pool.releaseAll()
        }
    }

    return pool
}
