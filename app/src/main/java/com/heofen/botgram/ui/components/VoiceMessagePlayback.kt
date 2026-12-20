package com.heofen.botgram.ui.components

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.heofen.botgram.database.tables.Message
import java.io.File
import kotlin.math.roundToLong
import kotlinx.coroutines.delay

internal data class VoicePlaybackTarget(
    val chatId: Long,
    val messageId: Long,
    val filePath: String
)

@Stable
class VoiceMessagePlaybackState(
    context: Context,
    internal var onPlaybackStarting: (() -> Unit)? = null
) {
    private val appContext = context.applicationContext
    private var playerInstance: ExoPlayer? = null
    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            this@VoiceMessagePlaybackState.isPlaying = isPlaying
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            isBuffering = playbackState == Player.STATE_BUFFERING
            refreshPosition()

            if (playbackState == Player.STATE_ENDED) {
                isPlaying = false
                currentPositionMs = resolvedDurationMs().takeIf { it > 0L } ?: currentPositionMs
            }
        }
    }

    private fun ensurePlayer(): ExoPlayer {
        playerInstance?.let { return it }
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build()
        return ExoPlayer.Builder(appContext).build().apply {
            setAudioAttributes(audioAttributes, true)
            addListener(listener)
        }.also { playerInstance = it }
    }

    private var activeTarget by mutableStateOf<VoicePlaybackTarget?>(null)
        private set

    var isPlaying by mutableStateOf(false)
        private set

    var isBuffering by mutableStateOf(false)
        private set

    var currentPositionMs by mutableLongStateOf(0L)
        private set

    var totalDurationMs by mutableLongStateOf(0L)
        private set

    fun isActive(message: Message): Boolean =
        activeTarget?.let { target ->
            target.chatId == message.chatId &&
                target.messageId == message.messageId &&
                target.filePath == message.fileLocalPath
        } == true

    fun toggle(message: Message) {
        val file = message.fileLocalPath?.let(::File)
        if (file?.exists() != true) return

        val player = ensurePlayer()
        val target = VoicePlaybackTarget(
            chatId = message.chatId,
            messageId = message.messageId,
            filePath = file.absolutePath
        )

        if (activeTarget != target) {
            onPlaybackStarting?.invoke()
            activeTarget = target
            currentPositionMs = 0L
            totalDurationMs = (message.duration ?: 0L) * 1000L
            isBuffering = true
            player.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
            player.prepare()
            player.playWhenReady = true
            player.play()
            return
        }

        if (player.playbackState == Player.STATE_ENDED) {
            player.seekTo(0L)
            currentPositionMs = 0L
        }

        if (player.isPlaying) {
            player.pause()
        } else {
            onPlaybackStarting?.invoke()
            player.playWhenReady = true
            player.play()
        }
    }

    fun pause() {
        playerInstance?.let { player ->
            if (player.isPlaying) {
                player.pause()
            }
        }
    }

    fun seekToFraction(message: Message, fraction: Float) {
        if (!isActive(message)) return
        val player = playerInstance ?: return

        val duration = resolvedDurationMs().takeIf { it > 0L } ?: return
        val targetPosition = (duration * fraction.coerceIn(0f, 1f)).roundToLong()
        player.seekTo(targetPosition)
        currentPositionMs = targetPosition
    }

    fun progressFor(message: Message): Float {
        if (!isActive(message)) return 0f

        val duration = resolvedDurationMs().takeIf { it > 0L } ?: return 0f
        return (currentPositionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
    }

    fun elapsedSecondsFor(message: Message): Long =
        if (isActive(message)) currentPositionMs / 1000L else 0L

    internal val hasActivePlayback: Boolean
        get() = activeTarget != null

    fun release() {
        playerInstance?.let { player ->
            player.removeListener(listener)
            player.release()
        }
        playerInstance = null
        activeTarget = null
        isPlaying = false
        isBuffering = false
    }

    internal fun refreshPosition() {
        val player = playerInstance ?: return
        currentPositionMs = player.currentPosition.coerceAtLeast(0L)
        totalDurationMs = player.duration.takeIf { it > 0L } ?: totalDurationMs
    }

    private fun resolvedDurationMs(): Long =
        playerInstance?.duration?.takeIf { it > 0L } ?: totalDurationMs
}

@Composable
fun rememberVoiceMessagePlaybackState(
    onPlaybackStarting: (() -> Unit)? = null
): VoiceMessagePlaybackState {
    val context = LocalContext.current.applicationContext
    val playbackState = remember(context) {
        VoiceMessagePlaybackState(context, onPlaybackStarting = onPlaybackStarting)
    }

    LaunchedEffect(playbackState, playbackState.isPlaying, playbackState.isBuffering) {
        while (playbackState.isPlaying || playbackState.isBuffering) {
            playbackState.refreshPosition()
            delay(90L)
        }
    }

    return playbackState
}

internal data class VideoNotePlaybackTarget(val chatId: Long, val messageId: Long)

@Stable
class VideoNotePlaybackState(
    context: Context,
    private val onPlaybackStarting: (() -> Unit)? = null
) {
    private val appContext = context.applicationContext
    private var playerInstance: ExoPlayer? = null
    internal val player: ExoPlayer
        get() = ensurePlayer()

    private fun ensurePlayer(): ExoPlayer {
        playerInstance?.let { return it }
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        return ExoPlayer.Builder(appContext).build().apply {
            setAudioAttributes(audioAttributes, true)
            volume = 1f
            repeatMode = Player.REPEAT_MODE_OFF
            addListener(listener)
        }.also { playerInstance = it }
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            this@VideoNotePlaybackState.isPlaying = isPlaying
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            isBuffering = playbackState == Player.STATE_BUFFERING
            refreshPosition()
            if (playbackState == Player.STATE_ENDED) {
                isPlaying = false
                currentPositionMs = resolvedDurationMs().takeIf { it > 0L } ?: currentPositionMs
                activeTarget = null
            }
        }
    }

    private var activeTarget by mutableStateOf<VideoNotePlaybackTarget?>(null)

    var isPlaying by mutableStateOf(false)
        private set
    var isBuffering by mutableStateOf(false)
        private set
    var currentPositionMs by mutableLongStateOf(0L)
        private set
    var totalDurationMs by mutableLongStateOf(0L)
        private set

    fun isActive(message: Message): Boolean =
        activeTarget?.let { t ->
            t.chatId == message.chatId && t.messageId == message.messageId
        } == true

    fun toggle(message: Message) {
        val file = message.fileLocalPath?.let(::File)
        if (file?.exists() != true) return

        val player = ensurePlayer()
        val target = VideoNotePlaybackTarget(
            chatId = message.chatId,
            messageId = message.messageId
        )

        if (activeTarget != target) {
            onPlaybackStarting?.invoke()
            activeTarget = target
            currentPositionMs = 0L
            totalDurationMs = (message.duration ?: 0L) * 1000L
            isBuffering = true
            player.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
            player.prepare()
            player.playWhenReady = true
            player.play()
            return
        }

        if (player.playbackState == Player.STATE_ENDED) {
            onPlaybackStarting?.invoke()
            activeTarget = target
            player.seekTo(0L)
            currentPositionMs = 0L
            player.playWhenReady = true
            player.play()
            return
        }

        if (player.isPlaying) {
            player.pause()
        } else {
            onPlaybackStarting?.invoke()
            player.playWhenReady = true
            player.play()
        }
    }

    fun pause() {
        playerInstance?.let { player ->
            if (player.isPlaying) {
                player.pause()
            }
        }
    }

    fun progressFor(message: Message): Float {
        if (!isActive(message)) return 0f
        val duration = resolvedDurationMs().takeIf { it > 0L } ?: return 0f
        return (currentPositionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
    }

    fun elapsedSecondsFor(message: Message): Long =
        if (isActive(message)) currentPositionMs / 1000L else 0L

    internal val hasActivePlayback: Boolean get() = activeTarget != null

    fun release() {
        playerInstance?.let { player ->
            player.removeListener(listener)
            player.release()
        }
        playerInstance = null
        activeTarget = null
        isPlaying = false
        isBuffering = false
    }

    internal fun refreshPosition() {
        val player = playerInstance ?: return
        currentPositionMs = player.currentPosition.coerceAtLeast(0L)
        totalDurationMs = player.duration.takeIf { it > 0L } ?: totalDurationMs
    }

    private fun resolvedDurationMs(): Long =
        playerInstance?.duration?.takeIf { it > 0L } ?: totalDurationMs
}

@Composable
fun rememberVideoNotePlaybackState(
    onPlaybackStarting: (() -> Unit)? = null
): VideoNotePlaybackState {
    val context = LocalContext.current.applicationContext
    val state = remember(context) {
        VideoNotePlaybackState(context, onPlaybackStarting = onPlaybackStarting)
    }

    LaunchedEffect(state, state.isPlaying, state.isBuffering) {
        while (state.isPlaying || state.isBuffering) {
            state.refreshPosition()
            delay(90L)
        }
    }

    return state
}
