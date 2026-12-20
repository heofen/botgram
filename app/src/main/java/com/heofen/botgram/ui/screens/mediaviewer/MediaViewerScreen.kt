package com.heofen.botgram.ui.screens.mediaviewer

import android.net.Uri
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.heofen.botgram.MessageType
import com.heofen.botgram.database.tables.Message
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.saket.telephoto.zoomable.coil.ZoomableAsyncImage
import me.saket.telephoto.zoomable.rememberZoomableState
import me.saket.telephoto.zoomable.zoomable
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaViewerScreen(
    viewModel: MediaViewerViewModel,
    onBackClick: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()
    var currentPageIndex by remember { mutableIntStateOf(0) }

    Scaffold(
        containerColor = Color.Black,
        topBar = {
            TopAppBar(
                title = {
                    if (!uiState.isLoading && uiState.mediaMessages.isNotEmpty()) {
                        Text(
                            text = "${currentPageIndex + 1} / ${uiState.mediaMessages.size}",
                            color = Color.White,
                            fontSize = 16.sp
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = Color.White
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Black.copy(alpha = 0.5f),
                    titleContentColor = Color.White
                )
            )
        }
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            if (uiState.isLoading) {
                CircularProgressIndicator(
                    color = Color.White,
                    modifier = Modifier.align(Alignment.Center)
                )
            } else if (uiState.mediaMessages.isEmpty()) {
                Text(
                    text = "No media found",
                    color = Color.White,
                    modifier = Modifier.align(Alignment.Center)
                )
            } else {
                val pagerState = rememberPagerState(
                    initialPage = uiState.initialIndex,
                    pageCount = { uiState.mediaMessages.size }
                )

                LaunchedEffect(pagerState.currentPage) {
                    currentPageIndex = pagerState.currentPage
                }

                val currentMessage = uiState.mediaMessages.getOrNull(pagerState.currentPage)
                val sender = currentMessage?.senderId?.let { uiState.senders[it] }

                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize()
                ) { page ->
                    val message = uiState.mediaMessages[page]
                    MediaViewerItem(
                        message = message,
                        isActivePage = pagerState.currentPage == page,
                        onMissingMedia = { viewModel.ensureMediaLoaded(message) }
                    )
                }

                // Overlay Top Header for current message
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(paddingValues)
                        .background(Color.Black.copy(alpha = 0.4f))
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Column {
                        val senderName = sender?.let { "${it.firstName} ${it.lastName ?: ""}".trim() } ?: "Unknown"
                        Text(
                            text = senderName,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                        currentMessage?.let { msg ->
                            val timeStr = remember(msg.timestamp) {
                                Instant.ofEpochMilli(msg.timestamp)
                                    .atZone(ZoneId.systemDefault())
                                    .format(DateTimeFormatter.ofPattern("MMM dd, HH:mm"))
                            }
                            Text(
                                text = timeStr,
                                color = Color.White.copy(alpha = 0.7f),
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MediaViewerItem(
    message: Message,
    isActivePage: Boolean = true,
    onMissingMedia: () -> Unit = {}
) {
    val file = remember(message.fileLocalPath) { message.fileLocalPath?.let(::File) }
    val fileExists by produceState(initialValue = false, file?.absolutePath) {
        value = withContext(Dispatchers.IO) { file?.exists() == true }
    }

    LaunchedEffect(message.messageId, file?.absolutePath, fileExists) {
        if (!fileExists) {
            onMissingMedia()
        }
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        if (fileExists && file != null) {
            when (message.type) {
                MessageType.PHOTO -> {
                    ZoomableAsyncImage(
                        model = file,
                        contentDescription = "Photo",
                        modifier = Modifier.fillMaxSize()
                    )
                }
                MessageType.VIDEO, MessageType.ANIMATION -> {
                    val zoomableState = rememberZoomableState()
                    ExoPlayerVideoView(
                        file = file,
                        isActive = isActivePage,
                        modifier = Modifier
                            .fillMaxSize()
                            .zoomable(zoomableState)
                    )
                }
                else -> {
                    Text("Unsupported media type", color = Color.White)
                }
            }
        } else {
            CircularProgressIndicator(color = Color.White)
        }
    }
}

@Composable
fun ExoPlayerVideoView(
    file: File,
    isActive: Boolean = true,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val fileUri = remember(file.absolutePath) { Uri.fromFile(file) }
    var isResumed by remember { mutableStateOf(true) }

    val exoPlayer = remember(file.absolutePath) {
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        ExoPlayer.Builder(context.applicationContext).build().apply {
            setAudioAttributes(audioAttributes, true)
            setMediaItem(MediaItem.fromUri(fileUri))
            repeatMode = ExoPlayer.REPEAT_MODE_ONE
            prepare()
            playWhenReady = isActive
        }
    }

    LaunchedEffect(exoPlayer, isActive, isResumed) {
        if (isActive && isResumed) {
            exoPlayer.play()
        } else {
            exoPlayer.pause()
        }
    }

    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    isResumed = false
                    exoPlayer.pause()
                }
                Lifecycle.Event.ON_RESUME -> {
                    isResumed = true
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    DisposableEffect(exoPlayer) {
        onDispose {
            exoPlayer.stop()
            exoPlayer.clearMediaItems()
            exoPlayer.release()
        }
    }

    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                player = exoPlayer
                useController = true
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
        },
        onRelease = { playerView ->
            playerView.player = null
        },
        modifier = modifier
    )
}
