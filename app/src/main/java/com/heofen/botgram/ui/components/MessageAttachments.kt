package com.heofen.botgram.ui.components

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.Log
import android.graphics.Outline
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.ContactPage
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.media3.exoplayer.ExoPlayer
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.compose.rememberAsyncImagePainter
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.request.ImageRequest
import com.heofen.botgram.MessageType
import com.heofen.botgram.database.tables.Message
import android.util.LruCache
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private object AttachmentTokens {
    val InnerCardRadius = 16.dp
    val InnerCardPadding = 10.dp
    val CardMinHeight = 52.dp
    val IconSize = 32.dp
    val MediaPlayButtonSize = 54.dp
    val VoiceContentWidth = 190.dp
    val VoiceButtonSize = 44.dp
    val VoiceRowHeight = 44.dp
    val VoiceTrackHeight = 14.dp
    val VoiceFooterSpacing = 6.dp
    val CardMaxWidth = 300.dp
}

/** Отрисовывает фото-сообщение или fallback, если файл ещё не скачан. */
@Composable
fun MediaMessage(
    msg: Message,
    icon: ImageVector,
    label: String,
    shape: RoundedCornerShape = RoundedCornerShape(12.dp),
    showMetaOverlay: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val file = remember(msg.fileLocalPath) { msg.fileLocalPath?.let(::File) }
    val exists = rememberFileExistsOnDisk(file)
    val imageAspectRatio = remember(msg.width, msg.height) {
        mediaAspectRatio(msg.width, msg.height)
    }

    MediaFrame(
        file = file,
        hasFile = exists,
        mimeType = "image/*",
        aspectRatio = imageAspectRatio,
        shape = shape,
        onClick = onClick,
        content = {
            if (exists && file != null) {
                val request = remember(context, file.absolutePath) {
                    ImageRequest.Builder(context)
                        .data(file)
                        .size(1080, 1080)
                        .crossfade(false)
                        .build()
                }
                AsyncImage(
                    model = request,
                    contentDescription = label,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            } else {
                MediaPlaceholder(
                    icon = icon,
                    label = label
                )
            }
        },
        bottomEndContent = {
            if (showMetaOverlay) {
                MediaMetaBadge(
                    msg = msg,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(10.dp)
                )
            }
        }
    )
}

/** Отображает видеосообщение-кружок с inline-превью, кольцом прогресса и анимацией масштаба. */
@Composable
fun VideoNoteMessage(
    msg: Message,
    playbackState: VideoNotePlaybackState?,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val file = remember(msg.fileLocalPath) { msg.fileLocalPath?.let(::File) }
    val hasFile = rememberFileExistsOnDisk(file)
    val isActive = playbackState?.isActive(msg) == true
    val isPlaying = isActive && playbackState?.isPlaying == true
    val isBuffering = isActive && playbackState?.isBuffering == true
    val progress = if (isActive) playbackState?.progressFor(msg) ?: 0f else 0f
    val elapsedSeconds = if (isActive) playbackState?.elapsedSecondsFor(msg) ?: 0L else 0L

    val scale by animateFloatAsState(
        targetValue = if (isPlaying) 1.08f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow
        ),
        label = "videoNoteScale"
    )

    val timeLabel = remember(msg.timestamp) {
        LocalDateTime
            .ofInstant(Instant.ofEpochMilli(msg.timestamp), ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("HH:mm"))
    }
    val durationLabel = when {
        isActive && elapsedSeconds > 0L -> formatDuration(elapsedSeconds)
        else -> formatDuration(msg.duration).ifBlank { null }
    }

    val noteSize = 216.dp
    val scalePadding = 14.dp  // буфер для визуального overflow при scale 1.08

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Внешний Box задаёт layout-размер с запасом, чтобы scaled-круг не обрезался родителем
        Box(
            modifier = Modifier.size(noteSize + scalePadding * 2),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(noteSize)
                    .scale(scale)         // scale применяется до clip → clip остаётся внутри слоя
                    .clip(CircleShape)
                    .background(Color.Black)
                    .clickable(enabled = hasFile || isActive) {
                        if (playbackState != null) {
                            playbackState.toggle(msg)
                        } else {
                            openMessageFile(context, file, "video/*")
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                if (isActive) {
                    VideoNoteInlinePlayer(player = playbackState!!.player)
                } else if (hasFile) {
                    AsyncImage(
                        model = file,
                        contentDescription = "Video note",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.22f))
                    )
                }

                when {
                    isBuffering -> CircularProgressIndicator(
                        modifier = Modifier.size(44.dp),
                        color = Color.White,
                        strokeWidth = 2.5.dp
                    )
                    !isPlaying -> Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = "Play video note",
                        tint = Color.White,
                        modifier = Modifier.size(52.dp)
                    )
                }

                // Кольцо прогресса внутри clip: inset=strokePx гарантирует,
                // что внешний край дуги (center + strokePx/2) = 108dp - strokePx/2 < 108dp
                if (isActive) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val strokePx = 5.dp.toPx()
                        val inset = strokePx          // outer edge = 108dp - strokePx/2, строго внутри
                        val arcTopLeft = Offset(inset, inset)
                        val arcSize = Size(size.width - 2f * inset, size.height - 2f * inset)

                        drawArc(
                            color = Color.White.copy(alpha = 0.28f),
                            startAngle = -90f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = arcTopLeft,
                            size = arcSize,
                            style = Stroke(width = strokePx)
                        )

                        if (progress > 0.003f) {
                            drawArc(
                                color = Color.White,
                                startAngle = -90f,
                                sweepAngle = 360f * progress,
                                useCenter = false,
                                topLeft = arcTopLeft,
                                size = arcSize,
                                style = Stroke(width = strokePx, cap = StrokeCap.Round)
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (durationLabel != null) {
                Text(
                    text = durationLabel,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f)
                )
                Text(
                    text = "·",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.38f)
                )
            }
            Text(
                text = timeLabel,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f)
            )
        }
    }
}

/** Встраивает ExoPlayer в кружок через TextureView с круговой обрезкой. */
@Composable
private fun VideoNoteInlinePlayer(player: ExoPlayer) {
    AndroidView(
        factory = { ctx ->
            TextureView(ctx).apply {
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        outline.setOval(0, 0, view.width, view.height)
                    }
                }
                clipToOutline = true
            }
        },
        modifier = Modifier.fillMaxSize(),
        update = { textureView ->
            player.setVideoTextureView(textureView)
        }
    )
    DisposableEffect(player) {
        onDispose { player.clearVideoSurface() }
    }
}

/** Отображает стикер или заглушку, если файл ещё недоступен. */
@Composable
fun StickerMessage(msg: Message) {
    val file = remember(msg.fileLocalPath) { msg.fileLocalPath?.let(::File) }
    val hasFile = rememberFileExistsOnDisk(file)

    Box(
        modifier = Modifier.size(188.dp),
        contentAlignment = Alignment.Center
    ) {
        if (hasFile) {
            AsyncImage(
                model = file,
                contentDescription = "Sticker",
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Box(
                modifier = Modifier
                    .size(132.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.BrokenImage,
                    contentDescription = "Sticker placeholder",
                    modifier = Modifier.size(48.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** Отображает карточку аудиофайла. */
@Composable
fun AudioMessage(
    msg: Message,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val file = remember(msg.fileLocalPath) { msg.fileLocalPath?.let(::File) }
    val hasFile = rememberFileExistsOnDisk(file)

    AttachmentCard(
        modifier = modifier,
        enabled = hasFile,
        onClick = { openMessageFile(context, file, "audio/*") }
    ) {
        AttachmentIconBox(
            size = AttachmentTokens.IconSize,
            backgroundColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
        ) {
            Icon(
                imageVector = Icons.Default.Audiotrack,
                contentDescription = "Audio",
                tint = MaterialTheme.colorScheme.primary
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        AttachmentInfo(
            title = msg.fileName ?: "Audio",
            subtitle = listOfNotNull(
                formatDuration(msg.duration).takeIf { it.isNotBlank() },
                formatFileSize(msg.fileSize).takeIf { it.isNotBlank() }
            ).joinToString(" • ")
        )
    }
}

/** Отображает голосовое сообщение в компактном виде, как в Telegram-пузыре. */
@Composable
fun VoiceMessage(
    msg: Message,
    playbackState: VoiceMessagePlaybackState?,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val file = remember(msg.fileLocalPath) { msg.fileLocalPath?.let(::File) }
    val hasLocalFile = rememberFileExistsOnDisk(file)
    val isActive = playbackState?.isActive(msg) == true
    val isPlaying = isActive && playbackState?.isPlaying == true
    val isBuffering = isActive && playbackState?.isBuffering == true
    val playbackProgress = if (isActive) playbackState?.progressFor(msg) ?: 0f else 0f
    val elapsedSeconds = if (isActive) playbackState?.elapsedSecondsFor(msg) ?: 0L else 0L
    val bubbleTint = if (msg.isOutgoing) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.primaryContainer
    }
    val footerColor = Color.White.copy(alpha = 0.82f)
    val durationLabel = when {
        isActive && elapsedSeconds > 0L -> formatDuration(elapsedSeconds)
        hasLocalFile -> formatDuration(msg.duration).ifBlank { "00:00" }
        msg.fileId != null -> "Loading..."
        else -> "Unavailable"
    }

    Row(
        modifier = modifier
            .width(AttachmentTokens.VoiceContentWidth)
            .height(AttachmentTokens.VoiceRowHeight),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(AttachmentTokens.VoiceButtonSize)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = if (hasLocalFile) 1f else 0.58f))
                .clickable(enabled = hasLocalFile) {
                    if (playbackState != null) {
                        playbackState.toggle(msg)
                    } else {
                        openMessageFile(context, file, "audio/*")
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            when {
                isBuffering -> CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = bubbleTint
                )

                isPlaying -> Icon(
                    imageVector = Icons.Default.Pause,
                    contentDescription = "Pause voice message",
                    tint = bubbleTint,
                    modifier = Modifier.size(20.dp)
                )

                else -> Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = "Play voice message",
                    tint = bubbleTint,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .height(AttachmentTokens.VoiceRowHeight),
            verticalArrangement = Arrangement.Center
        ) {
            VoiceProgressBar(
                progress = playbackProgress,
                isActive = isActive,
                enabled = hasLocalFile,
                onSeek = { fraction ->
                    playbackState?.seekToFraction(msg, fraction)
                }
            )
            Spacer(modifier = Modifier.height(AttachmentTokens.VoiceFooterSpacing))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = durationLabel,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Medium,
                        fontSize = 11.sp
                    ),
                    color = footerColor
                )
                Spacer(modifier = Modifier.weight(1f))
                MessageMetaContent(
                    msg = msg,
                    color = footerColor
                )
            }
        }
    }
}

/** Линейный индикатор проигрывания голосового сообщения. */
@Composable
private fun VoiceProgressBar(
    progress: Float,
    isActive: Boolean,
    enabled: Boolean,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val clampedProgress = progress.coerceIn(0f, 1f)
    val hasProgressMarker = isActive && clampedProgress > 0f
    val activeTrackColor = Color.White
    val passedTrackColor = Color.White.copy(alpha = 0.35f)
    val inactiveTrackColor = Color.White.copy(alpha = if (enabled) 0.92f else 0.42f)
    val handleColor = Color.White.copy(alpha = 0.58f)

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(AttachmentTokens.VoiceTrackHeight)
            .pointerInput(enabled, isActive, onSeek) {
                if (!enabled || !isActive) return@pointerInput

                detectTapGestures { offset ->
                    val fraction = (offset.x / size.width).coerceIn(0f, 1f)
                    onSeek(fraction)
                }
            }
    ) {
        val strokeWidth = size.height * 0.42f
        val centerY = size.height / 2f
        val startX = strokeWidth / 2f
        val endX = size.width - strokeWidth / 2f

        if (!hasProgressMarker) {
            drawLine(
                color = inactiveTrackColor,
                start = Offset(startX, centerY),
                end = Offset(endX, centerY),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round
            )
            return@Canvas
        }

        val progressX = startX + (endX - startX) * clampedProgress

        drawLine(
            color = passedTrackColor,
            start = Offset(startX, centerY),
            end = Offset(progressX, centerY),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round
        )
        drawLine(
            color = activeTrackColor,
            start = Offset(progressX, centerY),
            end = Offset(endX, centerY),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round
        )
        val handleWidth = size.height * 0.22f
        val handleHeight = size.height
        drawRoundRect(
            color = handleColor,
            topLeft = Offset(progressX - handleWidth / 2f, centerY - handleHeight / 2f),
            size = androidx.compose.ui.geometry.Size(handleWidth, handleHeight),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(
                x = handleWidth / 2f,
                y = handleWidth / 2f
            )
        )
    }
}

/** Отображает документ и открывает его внешним приложением. */
@Composable
fun DocumentMessage(
    msg: Message,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val file = remember(msg.fileLocalPath) { msg.fileLocalPath?.let(::File) }
    val hasFile = rememberFileExistsOnDisk(file)
    val sizeLabel = remember(msg.fileSize) {
        formatFileSize(msg.fileSize).takeIf { it.isNotBlank() }
    }

    val statusLabel = if (hasFile) "Tap to open" else "Unavailable"
    val footerLabel = remember(sizeLabel, statusLabel) {
        listOfNotNull(sizeLabel, statusLabel).joinToString(" • ")
    }
    val accentColor = if (msg.isOutgoing) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onPrimaryContainer
    }
    val iconSurface = if (msg.isOutgoing) {
        MaterialTheme.colorScheme.secondary.copy(alpha = 0.18f)
    } else {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
    }
    val metaColor = accentColor.copy(alpha = 0.72f)

    AttachmentCard(
        modifier = modifier,
        enabled = hasFile,
        onClick = { openMessageFile(context, file, "*/*") }
    ) {
        AttachmentIconBox(
            size = AttachmentTokens.IconSize,
            backgroundColor = iconSurface
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.InsertDriveFile,
                contentDescription = "File",
                tint = accentColor,
                modifier = Modifier.size(18.dp)
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = msg.fileName ?: "Document",
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 20.sp
                ),
                color = accentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = footerLabel.ifBlank { "Unavailable" },
                style = MaterialTheme.typography.bodySmall,
                color = metaColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** Отображает контакт как компактную карточку. */
@Composable
fun ContactMessage(
    msg: Message,
    modifier: Modifier = Modifier
) {
    AttachmentCard(
        modifier = modifier
    ) {
        AttachmentIconBox(
            size = AttachmentTokens.IconSize,
            backgroundColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
            shape = RoundedCornerShape(10.dp)
        ) {
            Icon(
                imageVector = Icons.Default.ContactPage,
                contentDescription = "Contact",
                tint = MaterialTheme.colorScheme.primary
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        AttachmentInfo(
            title = "Contact",
            subtitle = msg.text ?: "Shared contact"
        )
    }
}

/** Отображает сообщение с геолокацией и позволяет открыть координаты на карте. */
@Composable
fun LocationMessage(msg: Message) {
    val context = LocalContext.current
    val latitude = msg.latitude
    val longitude = msg.longitude
    val coordinatesLabel = remember(latitude, longitude) {
        if (latitude == null || longitude == null) {
            null
        } else {
            String.format(Locale.US, "%.6f, %.6f", latitude, longitude)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.24f))
            .clickable(enabled = latitude != null && longitude != null) {
                openLocationOnMap(context, latitude, longitude)
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(168.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.LocationOn,
                contentDescription = "Location",
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(48.dp)
            )
        }
        Text(
            text = "Location",
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 12.dp, top = 10.dp, end = 12.dp)
        )
        Text(
            text = coordinatesLabel ?: "Coordinates are unavailable.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
        )
    }
}

/** Открывает геолокацию во внешнем картографическом приложении или браузере. */
private fun openLocationOnMap(context: Context, latitude: Double?, longitude: Double?) {
    if (latitude == null || longitude == null) return

    val intent = Intent(
        Intent.ACTION_VIEW,
        Uri.parse("https://www.google.com/maps/search/?api=1&query=$latitude,$longitude")
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    runCatching { context.startActivity(intent) }
}

/** Форматирует размер файла в удобочитаемый вид. */
fun formatFileSize(size: Long?): String {
    if (size == null) return ""
    val kb = size / 1024.0
    val mb = kb / 1024.0
    return when {
        mb >= 1 -> String.format(Locale.US, "%.1f MB", mb)
        kb >= 1 -> String.format(Locale.US, "%.1f KB", kb)
        else -> "$size B"
    }
}

/** Форматирует длительность медиа в `MM:SS`. */
fun formatDuration(seconds: Long?): String {
    if (seconds == null) return ""
    val minutes = seconds / 60
    val remainingSeconds = seconds % 60
    return "%02d:%02d".format(minutes, remainingSeconds)
}

/** Отображает видео или анимацию с inline-превью, если это возможно. */
@Composable
fun VideoMessage(
    msg: Message,
    label: String = "Video",
    shape: RoundedCornerShape = RoundedCornerShape(12.dp),
    showMetaOverlay: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    val file = remember(msg.fileLocalPath) { msg.fileLocalPath?.let(::File) }
    val hasFile = rememberFileExistsOnDisk(file)
    val renderMode = remember(msg.type, file?.path) {
        resolveAnimatedPreviewMode(msg.type, file)
    }
    val videoAspectRatio = remember(msg.width, msg.height) {
        mediaAspectRatio(msg.width, msg.height)
    }

    MediaFrame(
        file = file,
        hasFile = hasFile,
        mimeType = "video/*",
        aspectRatio = videoAspectRatio,
        shape = shape,
        onClick = onClick,
        content = {
            when {
                hasFile && renderMode == InlinePreviewMode.GIF -> {
                    AnimatedGifContent(file = file!!)
                }

                hasFile && renderMode == InlinePreviewMode.VIDEO -> {
                    Box(modifier = Modifier.fillMaxSize()) {
                        InlineVideoContent(
                            file = file!!,
                            autoplay = true
                        )
                    }
                }

                else -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        if (hasFile) {
                            AsyncImage(
                                model = file,
                                contentDescription = label,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        if (msg.type == MessageType.VIDEO) {
                            CenteredVideoPlayButton(label = label)
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.32f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PlayCircle,
                                    contentDescription = label,
                                    tint = Color.White,
                                    modifier = Modifier.size(40.dp)
                                )
                            }
                        }
                    }
                }
            }
        },
        bottomEndContent = {
            if (showMetaOverlay) {
                MediaMetaBadge(
                    msg = msg,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(10.dp)
                )
            }
        }
    )
}

@Composable
private fun CenteredVideoPlayButton(
    label: String,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(AttachmentTokens.MediaPlayButtonSize)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.42f))
            .border(
                width = 1.dp,
                color = Color.White.copy(alpha = 0.24f),
                shape = CircleShape
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Default.PlayArrow,
            contentDescription = label,
            tint = Color.White,
            modifier = Modifier.size(28.dp)
        )
    }
}

@Volatile
private var cachedGifImageLoader: ImageLoader? = null
private val gifLoaderLock = Any()

private fun getSharedGifImageLoader(context: Context): ImageLoader {
    cachedGifImageLoader?.let { return it }
    return synchronized(gifLoaderLock) {
        cachedGifImageLoader ?: ImageLoader.Builder(context.applicationContext)
            .components {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    add(ImageDecoderDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
            }
            .build()
            .also { cachedGifImageLoader = it }
    }
}

/** Проигрывает GIF-анимацию через общий ImageLoader Coil. */
@Composable
private fun AnimatedGifContent(file: File) {
    val context = LocalContext.current
    val inspectionMode = LocalInspectionMode.current
    val imageLoader = remember(context) { getSharedGifImageLoader(context) }

    if (inspectionMode) {
        AsyncImage(
            model = file,
            contentDescription = "GIF",
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop
        )
        return
    }

    val request = remember(context, file.absolutePath) {
        ImageRequest.Builder(context)
            .data(file)
            .size(540, 540)
            .allowHardware(false)
            .crossfade(false)
            .build()
    }

    Image(
        painter = rememberAsyncImagePainter(
            model = request,
            imageLoader = imageLoader
        ),
        contentDescription = "GIF",
        modifier = Modifier.fillMaxSize(),
        contentScale = ContentScale.Crop
    )
}

/** Встраивает видео-плеер ExoPlayer из экранного пула прямо в сообщение. */
@Composable
private fun InlineVideoContent(
    file: File,
    autoplay: Boolean
) {
    if (LocalInspectionMode.current) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.PlayCircle,
                contentDescription = "GIF",
                tint = Color.White.copy(alpha = 0.8f),
                modifier = Modifier.size(40.dp)
            )
        }
        return
    }

    val sharedPool = LocalInlineVideoPlayerPool.current
    val fallbackPool = if (sharedPool == null) {
        rememberInlineVideoPlayerPool(maxPlayers = 1)
    } else {
        null
    }
    val pool = sharedPool ?: fallbackPool!!
    val owner = remember { Any() }
    var assignedPlayer by remember(pool, owner) { mutableStateOf<ExoPlayer?>(null) }

    DisposableEffect(pool, owner) {
        pool.acquire(owner) { player ->
            assignedPlayer = player
        }
        onDispose {
            assignedPlayer = null
            pool.release(owner)
        }
    }

    LaunchedEffect(pool, owner, assignedPlayer, file.absolutePath, autoplay) {
        if (assignedPlayer != null) {
            pool.bind(owner = owner, file = file, autoplay = autoplay)
        }
    }

    val player = assignedPlayer
    if (player == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.22f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.PlayCircle,
                contentDescription = "GIF",
                tint = Color.White.copy(alpha = 0.72f),
                modifier = Modifier.size(40.dp)
            )
        }
        return
    }

    AndroidView(
        factory = { viewContext ->
            TextureView(viewContext).apply {
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                tag = player
                player.setVideoTextureView(this)
            }
        },
        modifier = Modifier.fillMaxSize(),
        update = { textureView ->
            if (textureView.tag !== player) {
                (textureView.tag as? ExoPlayer)?.clearVideoTextureView(textureView)
                textureView.tag = player
                player.setVideoTextureView(textureView)
            }
        },
        onRelease = { textureView ->
            val bound = textureView.tag as? ExoPlayer
            textureView.tag = null
            bound?.clearVideoTextureView(textureView)
        }
    )
}

private enum class InlinePreviewMode {
    GIF,
    VIDEO,
    NONE
}

/** Определяет, как лучше рендерить анимированное вложение: как GIF, видео или заглушку. */
private fun resolveAnimatedPreviewMode(
    type: MessageType,
    file: File?
): InlinePreviewMode {
    val extension = file?.extension?.lowercase()
    return when {
        type == MessageType.ANIMATION && extension in setOf("gif", "webp") -> InlinePreviewMode.GIF
        type == MessageType.ANIMATION && file != null -> InlinePreviewMode.VIDEO
        else -> InlinePreviewMode.NONE
    }
}

/** Вычисляет безопасное соотношение сторон для медиа-контента. */
private fun mediaAspectRatio(
    width: Int?,
    height: Int?
): Float {
    val mediaWidth = width?.toFloat()
    val mediaHeight = height?.toFloat()
    return if (mediaWidth != null && mediaHeight != null && mediaHeight > 0f) {
        (mediaWidth / mediaHeight).coerceIn(0.56f, 1.9f)
    } else {
        1f
    }
}

/** Открывает локальный файл сообщения через `FileProvider`. */
internal fun openMessageFile(
    context: Context,
    file: File?,
    mimeType: String
) {
    if (!file.existsOnDisk()) return

    runCatching {
        val uri = FileProvider.getUriForFile(
            context,
            context.packageName + ".fileprovider",
            file!!
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    }.onFailure {
        Log.e("MsgBubble", "Failed to open ${file?.absolutePath}", it)
    }
}

/** Общий контейнер для визуальных медиа-вложений. */
@Composable
private fun MediaFrame(
    file: File?,
    hasFile: Boolean,
    mimeType: String,
    aspectRatio: Float,
    shape: RoundedCornerShape,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
    bottomStartContent: @Composable BoxScope.() -> Unit = {},
    bottomEndContent: @Composable BoxScope.() -> Unit = {}
) {
    val context = LocalContext.current

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(aspectRatio)
            .heightIn(min = 140.dp, max = 420.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(enabled = hasFile) {
                if (onClick != null) {
                    onClick()
                } else {
                    openMessageFile(context, file, mimeType)
                }
            }
    ) {
        content()
        bottomStartContent()
        bottomEndContent()
    }
}

/** Заглушка для медиа, которое ещё не скачано или не удалось загрузить. */
@Composable
private fun MediaPlaceholder(
    icon: ImageVector,
    label: String
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            modifier = Modifier.size(48.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** Базовая карточка для файловых вложений. */
@Composable
private fun AttachmentCard(
    modifier: Modifier = Modifier,
    enabled: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable RowScope.() -> Unit
) {
    Row(
        modifier = modifier
            .widthIn(max = AttachmentTokens.CardMaxWidth)
            .heightIn(min = AttachmentTokens.CardMinHeight)
            .clip(RoundedCornerShape(AttachmentTokens.InnerCardRadius))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.26f))
            .then(
                if (enabled && onClick != null) {
                    Modifier.clickable(onClick = onClick)
                } else {
                    Modifier
                }
            )
            .padding(AttachmentTokens.InnerCardPadding),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

/** Контейнер под иконку вложения. */
@Composable
private fun AttachmentIconBox(
    backgroundColor: Color,
    modifier: Modifier = Modifier,
    size: androidx.compose.ui.unit.Dp = AttachmentTokens.IconSize,
    shape: RoundedCornerShape = RoundedCornerShape(16.dp),
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(backgroundColor),
        contentAlignment = Alignment.Center,
        content = content
    )
}

/** Текстовый блок карточки вложения: заголовок и подпись. */
@Composable
private fun AttachmentInfo(
    title: String,
    subtitle: String,
    titleMaxLines: Int = 1
) {
    Column(modifier = Modifier.widthIn(max = 190.dp)) {
        Text(
            text = title,
            fontWeight = FontWeight.SemiBold,
            maxLines = titleMaxLines,
            overflow = TextOverflow.Ellipsis
        )
        if (subtitle.isNotBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** Отрисовывает мозаику медиагруппы: несколько фото/видео в одном пузыре. */
@Composable
fun MediaGroupGrid(
    messages: List<Message>,
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(0.dp),
    onMediaClick: ((Long) -> Unit)? = null
) {
    val display = messages.take(10)
    val overflow = messages.size - display.size
    val rowSizes = mediaGroupRows(display.size)
    val rowAssignments = buildList {
        var idx = 0
        for (size in rowSizes) {
            add(display.subList(idx, minOf(idx + size, display.size)))
            idx += size
        }
    }
    val context = LocalContext.current

    Column(
        modifier = modifier.fillMaxWidth().clip(shape),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        rowAssignments.forEachIndexed { rowIdx, rowMessages ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(mediaGroupRowHeight(rowMessages.size)),
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                rowMessages.forEachIndexed { colIdx, msg ->
                    val isLast = rowIdx == rowAssignments.size - 1 && colIdx == rowMessages.size - 1
                    val file = remember(msg.fileLocalPath) { msg.fileLocalPath?.let(::File) }
                    val exists = rememberFileExistsOnDisk(file)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .clickable(enabled = exists) {
                                if (onMediaClick != null) {
                                    onMediaClick(msg.messageId)
                                } else {
                                    val mime = when (msg.type) {
                                        MessageType.VIDEO, MessageType.ANIMATION -> "video/*"
                                        else -> "image/*"
                                    }
                                    openMessageFile(context, file, mime)
                                }
                            }
                    ) {
                        if (exists && file != null) {
                            val request = remember(context, file.absolutePath) {
                                ImageRequest.Builder(context)
                                    .data(file)
                                    .size(540, 540)
                                    .crossfade(false)
                                    .build()
                            }
                            AsyncImage(
                                model = request,
                                contentDescription = null,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop
                            )
                        }
                        if (msg.type == MessageType.VIDEO || msg.type == MessageType.ANIMATION) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color.Black.copy(alpha = 0.22f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        }
                        if (isLast && overflow > 0) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color.Black.copy(alpha = 0.55f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "+$overflow",
                                    color = Color.White,
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun mediaGroupRows(count: Int): List<Int> = when (count) {
    2 -> listOf(2)
    3 -> listOf(1, 2)
    4 -> listOf(2, 2)
    5 -> listOf(2, 3)
    6 -> listOf(3, 3)
    7 -> listOf(2, 2, 3)
    8 -> listOf(2, 3, 3)
    9 -> listOf(2, 2, 2, 3)
    else -> listOf(2, 2, 3, 3)
}

private fun mediaGroupRowHeight(rowSize: Int): Dp = when (rowSize) {
    1 -> 160.dp
    2 -> 130.dp
    3 -> 110.dp
    else -> 100.dp
}

private val verifiedExistingFiles = LruCache<String, Boolean>(512)

/** Проверяет наличие файла на диске вне UI-потока с LRU-кешем подтверждённых путей. */
@Composable
internal fun rememberFileExistsOnDisk(file: File?): Boolean {
    val path = file?.absolutePath ?: return false
    val cached = verifiedExistingFiles.get(path) == true
    val exists by produceState(initialValue = cached, path) {
        if (value) return@produceState
        val found = withContext(Dispatchers.IO) { File(path).exists() }
        if (found) {
            verifiedExistingFiles.put(path, true)
        }
        value = found
    }
    return exists
}

/** Безопасно проверяет наличие файла на диске (для обработчиков нажатий/фоновых потоков). */
internal fun File?.existsOnDisk(): Boolean {
    val f = this ?: return false
    val path = f.absolutePath
    if (verifiedExistingFiles.get(path) == true) return true
    val exists = f.exists()
    if (exists) verifiedExistingFiles.put(path, true)
    return exists
}

private fun documentExtensionLabel(msg: Message): String? {
    val rawExtension = msg.fileExtension
        ?.trim()
        ?.removePrefix(".")
        ?.takeIf { it.isNotBlank() }
        ?: msg.fileName
            ?.substringAfterLast('.', "")
            ?.trim()
            ?.takeIf { it.isNotBlank() }

    return rawExtension
        ?.uppercase(Locale.US)
        ?.take(6)
}
