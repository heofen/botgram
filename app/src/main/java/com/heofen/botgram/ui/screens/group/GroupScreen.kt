package com.heofen.botgram.ui.screens.group

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentResolver
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemContentType
import androidx.paging.compose.itemKey
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import android.graphics.RenderEffect
import android.graphics.Shader
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.heofen.botgram.ChatType
import com.heofen.botgram.R
import com.heofen.botgram.database.tables.Message
import com.heofen.botgram.ui.components.AttachmentGalleryItem
import com.heofen.botgram.ui.components.AttachmentSheet
import com.heofen.botgram.ui.components.ForwardChatSheet
import com.heofen.botgram.ui.components.GroupScreenBar
import com.heofen.botgram.ui.components.LocalInlineVideoPlayerPool
import com.heofen.botgram.ui.components.LocalMessageHashtagClick
import com.heofen.botgram.ui.components.MessageActionsHelper
import com.heofen.botgram.ui.components.MessageDateDivider
import com.heofen.botgram.ui.components.MessageDetailsDialog
import com.heofen.botgram.ui.components.MessageFocusOverlay
import com.heofen.botgram.ui.components.MessageFocusTarget
import com.heofen.botgram.ui.components.MessageInput
import com.heofen.botgram.ui.components.MediaGroupBubble
import com.heofen.botgram.ui.components.MsgBubble
import com.heofen.botgram.ui.components.MsgBubbleClusterPosition
import com.heofen.botgram.ui.components.PinnedMessageBanner
import com.heofen.botgram.ui.components.SelectionBottomBar
import com.heofen.botgram.ui.components.SelectionTopBar
import com.heofen.botgram.ui.components.rememberInlineVideoPlayerPool
import com.heofen.botgram.ui.components.rememberVideoNotePlaybackState
import com.heofen.botgram.ui.components.rememberVoiceMessagePlaybackState
import androidx.compose.ui.platform.LocalConfiguration
import com.heofen.botgram.ui.theme.BotgramTheme
import com.heofen.botgram.ui.theme.botgramBackdropSource
import com.heofen.botgram.ui.theme.rememberBotgramBackdrop
import com.heofen.botgram.utils.PerfProfilerState
import com.heofen.liquidglass.rememberScrollBackdropScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.os.CancellationSignal
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** Экран переписки: история сообщений, поле ввода и действия над сообщениями. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GroupScreen(
    viewModel: GroupViewModel,
    onBackClick: () -> Unit,
    onChatProfileClick: (Long) -> Unit,
    onUserProfileClick: (Long) -> Unit,
    onMediaClick: (Long) -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()
    val users by viewModel.users.collectAsState()
    val sendingMessages by viewModel.sendingMessages.collectAsState()
    val isSearchActive by viewModel.isSearchActive.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val searchResults by viewModel.searchResults.collectAsState()
    val currentSearchIndex by viewModel.currentSearchIndex.collectAsState()
    val lazyPagingItems = viewModel.messagesFlow.collectAsLazyPagingItems()
    val listState = rememberLazyListState()
    val showScrollToBottom by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 3 }
    }

    BackHandler(enabled = isSearchActive) {
        viewModel.toggleSearch(false)
    }

    val focusedMessageId = remember(searchResults, currentSearchIndex) {
        searchResults.getOrNull(currentSearchIndex)?.messageId
    }
    var pendingSearchScrollId by remember { mutableStateOf<Long?>(null) }

    fun findMessageItemIndex(
        snapshot: List<MessageUiModel?>,
        targetId: Long
    ): Int = snapshot.indexOfFirst { item ->
        item is MessageUiModel.MessageItem && (
            item.message.messageId == targetId ||
                item.mediaGroupMessages?.any { it.messageId == targetId } == true
            )
    }

    LaunchedEffect(focusedMessageId) {
        pendingSearchScrollId = focusedMessageId
        val id = focusedMessageId ?: return@LaunchedEffect
        val snapshot = lazyPagingItems.itemSnapshotList
        val itemIndex = findMessageItemIndex(snapshot, id)
        if (itemIndex != -1) {
            pendingSearchScrollId = null
            listState.animateScrollToItem(sendingMessages.size + itemIndex)
        } else if (lazyPagingItems.itemCount > 0 && lazyPagingItems.loadState.append !is LoadState.Loading) {
            val target = searchResults.getOrNull(currentSearchIndex)
            val oldestLoaded = (snapshot.lastOrNull { it is MessageUiModel.MessageItem } as? MessageUiModel.MessageItem)?.message
            val isOlder = target != null && oldestLoaded != null && (
                target.timestamp < oldestLoaded.timestamp ||
                    (target.timestamp == oldestLoaded.timestamp && target.messageId < oldestLoaded.messageId)
                )
            if (isOlder) {
                listState.animateScrollToItem(sendingMessages.size + snapshot.size - 1)
            }
        }
    }

    LaunchedEffect(lazyPagingItems.itemCount, lazyPagingItems.loadState.append) {
        val id = pendingSearchScrollId ?: return@LaunchedEffect
        val snapshot = lazyPagingItems.itemSnapshotList
        val itemIndex = findMessageItemIndex(snapshot, id)
        if (itemIndex != -1) {
            pendingSearchScrollId = null
            listState.animateScrollToItem(sendingMessages.size + itemIndex)
        } else if (lazyPagingItems.itemCount > 0 && lazyPagingItems.loadState.append !is LoadState.Loading) {
            val target = searchResults.getOrNull(currentSearchIndex)
            val oldestLoaded = (snapshot.lastOrNull { it is MessageUiModel.MessageItem } as? MessageUiModel.MessageItem)?.message
            val isOlder = target != null && oldestLoaded != null && (
                target.timestamp < oldestLoaded.timestamp ||
                    (target.timestamp == oldestLoaded.timestamp && target.messageId < oldestLoaded.messageId)
                )
            if (isOlder && !lazyPagingItems.loadState.append.endOfPaginationReached) {
                listState.animateScrollToItem(sendingMessages.size + snapshot.size - 1)
            } else {
                pendingSearchScrollId = null
            }
        }
    }
    val backdrop = rememberBotgramBackdrop()
    val backdropScale = rememberScrollBackdropScale(
        scrollableState = listState,
        idleScale = 1f,
        scrollScale = 0.5f
    )
    val liquidGlassEnabled by PerfProfilerState.liquidGlassEnabled.collectAsState()
    val focusOverlayProgress = remember { mutableFloatStateOf(0f) }
    val context = LocalContext.current
    val hapticFeedback = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()
    val voicePlaybackState = rememberVoiceMessagePlaybackState()
    val videoNotePlaybackState = rememberVideoNotePlaybackState(
        onPlaybackStarting = { voicePlaybackState.pause() }
    )
    val inlineVideoPlayerPool = rememberInlineVideoPlayerPool()
    SideEffect {
        voicePlaybackState.onPlaybackStarting = { videoNotePlaybackState.pause() }
    }
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val horizontalContentPadding = 12.dp
    val bubbleAvailableWidth = remember(configuration.screenWidthDp, horizontalContentPadding) {
        (configuration.screenWidthDp.dp - horizontalContentPadding * 2).coerceAtLeast(0.dp)
    }
    val messageCoordinates = remember { mutableMapOf<String, LayoutCoordinates>() }
    var focusedMessage by remember { mutableStateOf<MessageFocusTarget?>(null) }
    var isFocusOverlayReady by remember { mutableStateOf(false) }
    var detailsTarget by remember { mutableStateOf<MessageFocusTarget?>(null) }
    var deleteMessage by remember { mutableStateOf<Message?>(null) }
    var deleteBatchMessages by remember { mutableStateOf<List<Message>?>(null) }
    var forwardMessages by remember { mutableStateOf<List<Message>?>(null) }
    var selectedItems by remember { mutableStateOf<Map<String, List<Message>>>(emptyMap()) }
    val isSelectionMode = selectedItems.isNotEmpty()
    var pendingReplyJumpTarget by remember { mutableStateOf<Message?>(null) }
    var highlightedReplyMessageId by remember { mutableStateOf<Long?>(null) }

    BackHandler(enabled = isSelectionMode) {
        selectedItems = emptyMap()
    }

    LaunchedEffect(highlightedReplyMessageId) {
        if (highlightedReplyMessageId != null) {
            delay(1800)
            highlightedReplyMessageId = null
        }
    }

    fun jumpToMessage(messageId: Long) {
        coroutineScope.launch {
            val snapshot = lazyPagingItems.itemSnapshotList
            val existingIdx = findMessageItemIndex(snapshot, messageId)
            if (existingIdx != -1) {
                pendingReplyJumpTarget = null
                listState.animateScrollToItem(sendingMessages.size + existingIdx)
                highlightedReplyMessageId = messageId
                return@launch
            }
            val target = viewModel.findMessageById(messageId)
            if (target == null) {
                Toast.makeText(
                    context,
                    context.getString(R.string.message_reply_not_found),
                    Toast.LENGTH_SHORT
                ).show()
                return@launch
            }
            pendingReplyJumpTarget = target
            val oldestLoaded = (snapshot.lastOrNull { it is MessageUiModel.MessageItem } as? MessageUiModel.MessageItem)?.message
            val isOlder = oldestLoaded != null && (
                target.timestamp < oldestLoaded.timestamp ||
                    (target.timestamp == oldestLoaded.timestamp && target.messageId < oldestLoaded.messageId)
                )
            if (isOlder && snapshot.isNotEmpty() && !lazyPagingItems.loadState.append.endOfPaginationReached) {
                listState.animateScrollToItem(sendingMessages.size + snapshot.size - 1)
            } else {
                pendingReplyJumpTarget = null
                Toast.makeText(
                    context,
                    context.getString(R.string.message_reply_not_found),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    LaunchedEffect(lazyPagingItems.itemCount, lazyPagingItems.loadState.append, pendingReplyJumpTarget) {
        val target = pendingReplyJumpTarget ?: return@LaunchedEffect
        val snapshot = lazyPagingItems.itemSnapshotList
        val itemIndex = findMessageItemIndex(snapshot, target.messageId)
        if (itemIndex != -1) {
            pendingReplyJumpTarget = null
            listState.animateScrollToItem(sendingMessages.size + itemIndex)
            highlightedReplyMessageId = target.messageId
        } else if (lazyPagingItems.itemCount > 0 && lazyPagingItems.loadState.append !is LoadState.Loading) {
            val oldestLoaded = (snapshot.lastOrNull { it is MessageUiModel.MessageItem } as? MessageUiModel.MessageItem)?.message
            val isOlder = oldestLoaded != null && (
                target.timestamp < oldestLoaded.timestamp ||
                    (target.timestamp == oldestLoaded.timestamp && target.messageId < oldestLoaded.messageId)
                )
            if (isOlder && !lazyPagingItems.loadState.append.endOfPaginationReached) {
                listState.animateScrollToItem(sendingMessages.size + snapshot.size - 1)
            } else {
                pendingReplyJumpTarget = null
                Toast.makeText(
                    context,
                    context.getString(R.string.message_reply_not_found),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    fun toggleItemSelection(itemKey: String, messages: List<Message>) {
        selectedItems = if (selectedItems.containsKey(itemKey)) {
            selectedItems - itemKey
        } else {
            selectedItems + (itemKey to messages)
        }
    }

    var attachmentSheetVisible by remember { mutableStateOf(false) }
    var composerHeightPx by remember { mutableStateOf(0) }
    var hasMediaPermission by remember { mutableStateOf(context.hasMediaAccessPermission()) }
    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult

        coroutineScope.launch {
            val preparedDocument = runCatching {
                withContext(Dispatchers.IO) {
                    prepareFileForUpload(
                        contentResolver = context.contentResolver,
                        cacheDir = context.cacheDir,
                        uri = uri
                    )
                }
            }.getOrNull()

            if (preparedDocument == null) {
                context.showUploadToast(R.string.document_prepare_failed)
                return@launch
            }

            val appContext = context.applicationContext
            viewModel.sendDocumentInBackground(
                localPath = preparedDocument.localPath,
                mimeType = preparedDocument.mimeType
            ) { sent ->
                appContext.showUploadToast(
                    if (sent) R.string.document_sent_success else R.string.document_send_failed
                )
            }
        }
    }
    val mediaPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        hasMediaPermission = context.hasMediaAccessPermission()
        if (!hasMediaPermission) {
            context.showUploadToast(R.string.media_permission_denied)
        }
    }
    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        if (permissions.any { it.value }) {
            coroutineScope.launch {
                context.sendCurrentLocationOrNotify(viewModel)
            }
        } else {
            context.showLocationToast(R.string.location_permission_denied)
        }
    }
    val selectedReplyMessage = uiState.replyMessage
    val selectedReplySender = uiState.replySender

    DisposableEffect(voicePlaybackState) {
        onDispose {
            voicePlaybackState.release()
        }
    }
    DisposableEffect(videoNotePlaybackState) {
        onDispose {
            videoNotePlaybackState.release()
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel, voicePlaybackState, videoNotePlaybackState) {
        val tracker = viewModel.activeChatTracker
        val chatId = viewModel.chatId
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> tracker.setActive(chatId)
                Lifecycle.Event.ON_PAUSE -> {
                    if (tracker.current() == chatId) tracker.setActive(null)
                    voicePlaybackState.pause()
                    videoNotePlaybackState.pause()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            if (tracker.current() == chatId) tracker.setActive(null)
            voicePlaybackState.pause()
            videoNotePlaybackState.pause()
        }
    }

    val onHashtagClick = remember(viewModel) {
        { tag: String ->
            selectedItems = emptyMap()
            viewModel.toggleSearch(true)
            viewModel.onSearchQueryChange(tag)
        }
    }
    val cachedBlurEffect = remember {
        object {
            var lastRadiusPx: Int = -1
            var effect: androidx.compose.ui.graphics.RenderEffect? = null
        }
    }

    CompositionLocalProvider(
        LocalMessageHashtagClick provides onHashtagClick,
        LocalInlineVideoPlayerPool provides inlineVideoPlayerPool
    ) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .graphicsLayer {
                    val p = focusOverlayProgress.floatValue
                    if (liquidGlassEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && p > 0.001f) {
                        val quantized = (22.dp * p).toPx().roundToInt().coerceAtLeast(1)
                        if (quantized != cachedBlurEffect.lastRadiusPx) {
                            cachedBlurEffect.lastRadiusPx = quantized
                            cachedBlurEffect.effect = RenderEffect.createBlurEffect(
                                quantized.toFloat(),
                                quantized.toFloat(),
                                Shader.TileMode.CLAMP
                            ).asComposeRenderEffect()
                        }
                        renderEffect = cachedBlurEffect.effect
                    } else {
                        renderEffect = null
                    }
                }
        ) {
        val isInitialLoading = (uiState.isLoading || (lazyPagingItems.loadState.refresh is LoadState.Loading && lazyPagingItems.itemCount == 0)) && sendingMessages.isEmpty()
        val isRefreshError = lazyPagingItems.loadState.refresh is LoadState.Error && lazyPagingItems.itemCount == 0 && sendingMessages.isEmpty()
        val composerHeight = with(density) { composerHeightPx.toDp() }
        val navigationBarPadding = WindowInsets.navigationBars.asPaddingValues()
        val targetBottomPadding = if (isSearchActive) {
            navigationBarPadding.calculateBottomPadding() + 8.dp
        } else {
            maxOf(
                70.dp,
                composerHeight + navigationBarPadding.calculateBottomPadding() + 16.dp
            )
        }
        val animatedBottomPadding by animateDpAsState(
            targetValue = targetBottomPadding,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow
            ),
            label = "bottomInputPadding"
        )

        if (isInitialLoading) {
            CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
        } else if (isRefreshError) {
            val refreshError = (lazyPagingItems.loadState.refresh as LoadState.Error).error
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = refreshError.localizedMessage ?: stringResource(R.string.action_retry),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 14.sp
                )
                Spacer(modifier = Modifier.height(12.dp))
                Button(onClick = { lazyPagingItems.retry() }) {
                    Text(text = stringResource(R.string.action_retry))
                }
            }
        } else {
            val isPersonalChat = uiState.chat?.type == ChatType.PRIVATE
            val layoutDirection = LocalLayoutDirection.current

            val statusBarPadding = WindowInsets.statusBars.asPaddingValues()
            val topContentPadding = statusBarPadding.calculateTopPadding() +
                if (uiState.pinnedMessage != null) 122.dp else 64.dp

            if (lazyPagingItems.loadState.refresh is LoadState.NotLoading && lazyPagingItems.itemCount == 0 && sendingMessages.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = animatedBottomPadding),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.empty_chat_messages),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 15.sp
                    )
                }
            }

            val listStartPadding = statusBarPadding.calculateStartPadding(layoutDirection) + horizontalContentPadding
            val listEndPadding = statusBarPadding.calculateEndPadding(layoutDirection) + horizontalContentPadding

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .botgramBackdropSource(backdrop, scale = { backdropScale.value })
                    .imePadding()
                    .fillMaxSize(),
                reverseLayout = true,
                contentPadding = PaddingValues(
                    top = topContentPadding + 8.dp,
                    bottom = animatedBottomPadding + 36.dp
                )
            ) {
                items(
                    items = sendingMessages.asReversed(),
                    key = { "pending_${it.localId}" }
                ) { pending ->
                    val replyTo = pending.message.replyMsgId?.let { replyId ->
                        if (uiState.replyMessage?.messageId == replyId) uiState.replyMessage
                        else null
                    }
                    val replySender = replyTo?.senderId?.let { users[it] ?: uiState.replySender }

                    val swipeModifier = replySwipeModifier(
                        onReply = { viewModel.selectReplyMessage(pending.message) }
                    )

                    MsgBubble(
                        msg = pending.message,
                        sender = null,
                        availableWidth = bubbleAvailableWidth,
                        replyToMessage = replyTo,
                        replySender = replySender,
                        modifier = swipeModifier.padding(
                            start = listStartPadding,
                            end = listEndPadding
                        ),
                        isPersonalMsg = isPersonalChat,
                        showAvatar = false,
                        showSenderName = false,
                        clusterPosition = MsgBubbleClusterPosition.Single,
                        voicePlaybackState = voicePlaybackState,
                        videoNotePlaybackState = videoNotePlaybackState,
                        onAvatarClick = null,
                        onClick = {
                            if (pending.status == com.heofen.botgram.ui.components.SendStatus.FAILED) {
                                viewModel.retryPendingMessage(pending.localId)
                            }
                        },
                        onMediaClick = {},
                        sendStatus = pending.status,
                        highlightQuery = if (isSearchActive) searchQuery.trim().takeIf { it.isNotEmpty() } else null,
                        isCurrentSearchResult = false
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }

                items(
                    count = lazyPagingItems.itemCount,
                    key = lazyPagingItems.itemKey { item ->
                        when (item) {
                            is MessageUiModel.MessageItem -> "msg_${item.message.chatId}_${item.message.messageId}"
                            is MessageUiModel.DateHeader -> "date_${item.epochDay}"
                        }
                    },
                    contentType = lazyPagingItems.itemContentType { item ->
                        when (item) {
                            is MessageUiModel.MessageItem -> "message"
                            is MessageUiModel.DateHeader -> "date"
                        }
                    }
                ) { index ->
                    val item = lazyPagingItems[index] ?: return@items
                    when (item) {
                        is MessageUiModel.MessageItem -> {
                            val message = item.message

                            val olderItem = if (index + 1 < lazyPagingItems.itemCount) lazyPagingItems.peek(index + 1) else null
                            val olderMessage = (olderItem as? MessageUiModel.MessageItem)?.message

                            val newerItem = if (index - 1 >= 0) lazyPagingItems.peek(index - 1) else null
                            val newerMessage = (newerItem as? MessageUiModel.MessageItem)?.message
                                ?: if (index == 0) sendingMessages.lastOrNull()?.message else null

                            val currentDay = messageDayEpochDay(message.timestamp)
                            val olderDay = olderMessage?.let { messageDayEpochDay(it.timestamp) }
                            val newerDay = newerMessage?.let { messageDayEpochDay(it.timestamp) }

                            val isGroupedWithOlder = olderMessage?.let {
                                shouldClusterMessages(message, it, currentDay, olderDay ?: -1)
                            } == true
                            val isGroupedWithNewer = newerMessage?.let {
                                shouldClusterMessages(message, it, currentDay, newerDay ?: -1)
                            } == true
                            val clusterPosition = when {
                                isGroupedWithOlder && isGroupedWithNewer -> MsgBubbleClusterPosition.Middle
                                isGroupedWithOlder -> MsgBubbleClusterPosition.Bottom
                                isGroupedWithNewer -> MsgBubbleClusterPosition.Top
                                else -> MsgBubbleClusterPosition.Single
                            }

                            val showAvatar = !isPersonalChat && !message.isOutgoing && clusterPosition != MsgBubbleClusterPosition.Top && clusterPosition != MsgBubbleClusterPosition.Middle
                            val showSenderName = !isPersonalChat && !message.isOutgoing && clusterPosition != MsgBubbleClusterPosition.Bottom && clusterPosition != MsgBubbleClusterPosition.Middle

                            val onReplyAction = remember(message.messageId) {
                                { viewModel.selectReplyMessage(message) }
                            }
                            val swipeModifier = replySwipeModifier(
                                onReply = onReplyAction
                            )
                            val sender = (item.sender?.id ?: message.senderId)?.let { users[it] } ?: item.sender
                            val replySender = (item.replySender?.id ?: item.replyToMessage?.senderId)?.let { users[it] } ?: item.replySender

                            val senderId = sender?.id
                            val avatarClick = remember(senderId, onUserProfileClick) {
                                senderId?.let { userId -> { onUserProfileClick(userId) } }
                            }
                            val itemKey = "msg_${message.chatId}_${message.messageId}"
                            val isFocused = focusedMessage?.key == itemKey
                            val isSelected = selectedItems.containsKey(itemKey)
                            val itemMessages = item.mediaGroupMessages ?: listOf(message)
                            val trimmedHighlightQuery = if (isSearchActive) {
                                searchQuery.trim().takeIf { it.isNotEmpty() }
                            } else {
                                null
                            }
                            val activeHighlightId = highlightedReplyMessageId ?: focusedMessageId
                            val isCurrentSearchMatch = if (item.mediaGroupMessages != null) {
                                activeHighlightId != null && item.mediaGroupMessages.any { it.messageId == activeHighlightId }
                            } else {
                                message.messageId == activeHighlightId
                            }
                            val onToggleSelection = remember(itemKey, itemMessages) {
                                { toggleItemSelection(itemKey, itemMessages) }
                            }
                            val onOpenFocusMenu = remember(
                                itemKey,
                                item,
                                sender,
                                replySender,
                                isPersonalChat,
                                showAvatar,
                                showSenderName,
                                clusterPosition,
                                trimmedHighlightQuery,
                                isCurrentSearchMatch
                            ) {
                                {
                                    val coords = messageCoordinates[itemKey]
                                    val bounds = if (coords != null && coords.isAttached) {
                                        coords.boundsInRoot()
                                    } else {
                                        Rect.Zero
                                    }
                                    hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                    isFocusOverlayReady = false
                                    focusedMessage = MessageFocusTarget(
                                        key = itemKey,
                                        message = message,
                                        mediaGroupMessages = item.mediaGroupMessages,
                                        sender = sender,
                                        replyToMessage = item.replyToMessage,
                                        replySender = replySender,
                                        isPersonalMsg = isPersonalChat,
                                        showAvatar = showAvatar,
                                        showSenderName = showSenderName,
                                        clusterPosition = clusterPosition,
                                        sendStatus = item.sendStatus,
                                        highlightQuery = trimmedHighlightQuery,
                                        isCurrentSearchResult = isCurrentSearchMatch,
                                        boundsInRoot = bounds
                                    )
                                }
                            }
                            val onRowLongClick = if (isSelectionMode) onToggleSelection else onOpenFocusMenu
                            val onRowClick: (() -> Unit)? = if (isSelectionMode) onToggleSelection else null
                            val onReplyJump = remember(message.replyMsgId) {
                                message.replyMsgId?.let { replyId -> { jumpToMessage(replyId) } }
                            }
                            val topGap = if (isGroupedWithOlder) 1.dp else 6.dp
                            val bottomGap = if (isGroupedWithNewer) 1.dp else 6.dp
                            val rowInteractionSource = remember(itemKey) { MutableInteractionSource() }
                            val rowSelectionBg = if (isSelected) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                            } else {
                                androidx.compose.ui.graphics.Color.Transparent
                            }
                            DisposableEffect(itemKey) {
                                onDispose { messageCoordinates.remove(itemKey) }
                            }
                            val bubbleModifier = (if (isSelectionMode) Modifier else swipeModifier)
                                .onPlaced { coords ->
                                    messageCoordinates[itemKey] = coords
                                }
                                .then(
                                    if (isFocused && isFocusOverlayReady) {
                                        Modifier.graphicsLayer { alpha = 0f }
                                    } else {
                                        Modifier
                                    }
                                )
                            val onSingleMediaClick = remember(message.messageId, onMediaClick) {
                                { onMediaClick(message.messageId) }
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(rowSelectionBg)
                                    .combinedClickable(
                                        interactionSource = rowInteractionSource,
                                        indication = null,
                                        onClick = { onRowClick?.invoke() },
                                        onLongClick = onRowLongClick
                                    )
                                    .padding(
                                        start = listStartPadding,
                                        end = listEndPadding,
                                        top = topGap,
                                        bottom = bottomGap
                                    )
                            ) {
                                if (item.mediaGroupMessages != null) {
                                    MediaGroupBubble(
                                        messages = item.mediaGroupMessages,
                                        sender = sender,
                                        availableWidth = bubbleAvailableWidth,
                                        modifier = bubbleModifier,
                                        isPersonalMsg = isPersonalChat,
                                        showAvatar = showAvatar,
                                        showSenderName = showSenderName,
                                        clusterPosition = clusterPosition,
                                        onAvatarClick = avatarClick,
                                        onClick = onRowClick,
                                        onLongClick = onRowLongClick,
                                        onMediaClick = onMediaClick,
                                        highlightQuery = trimmedHighlightQuery,
                                        isCurrentSearchResult = isCurrentSearchMatch,
                                        isSelectionMode = isSelectionMode,
                                        isSelected = isSelected
                                    )
                                } else {
                                    MsgBubble(
                                        msg = message,
                                        sender = sender,
                                        availableWidth = bubbleAvailableWidth,
                                        replyToMessage = item.replyToMessage,
                                        replySender = replySender,
                                        modifier = bubbleModifier,
                                        isPersonalMsg = isPersonalChat,
                                        showAvatar = showAvatar,
                                        showSenderName = showSenderName,
                                        clusterPosition = clusterPosition,
                                        voicePlaybackState = voicePlaybackState,
                                        videoNotePlaybackState = videoNotePlaybackState,
                                        onAvatarClick = avatarClick,
                                        onClick = onRowClick,
                                        onLongClick = onRowLongClick,
                                        onReplyClick = onReplyJump,
                                        onMediaClick = onSingleMediaClick,
                                        sendStatus = item.sendStatus,
                                        highlightQuery = trimmedHighlightQuery,
                                        isCurrentSearchResult = isCurrentSearchMatch,
                                        isSelectionMode = isSelectionMode,
                                        isSelected = isSelected
                                    )
                                }
                            }
                        }
                        is MessageUiModel.DateHeader -> {
                            MessageDateDivider(timestamp = item.timestamp)
                        }
                    }
                }

                when (lazyPagingItems.loadState.append) {
                    is LoadState.Loading -> {
                        item(key = "loading_indicator_append", contentType = "loading") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 16.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(24.dp),
                                    strokeWidth = 2.dp
                                )
                            }
                        }
                    }
                    is LoadState.Error -> {
                        item(key = "error_indicator_append", contentType = "error") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Button(
                                    onClick = { lazyPagingItems.retry() },
                                    colors = ButtonDefaults.textButtonColors()
                                ) {
                                    Text(
                                        text = stringResource(R.string.action_retry),
                                        fontSize = 13.sp
                                    )
                                }
                            }
                        }
                    }
                    else -> Unit
                }
            }

            Spacer(
                modifier = Modifier
                    .height(8.dp)
            )
        }

        AnimatedVisibility(
            visible = showScrollToBottom && !isSearchActive,
            enter = fadeIn(animationSpec = tween(150)) + scaleIn(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)),
            exit = fadeOut(animationSpec = tween(150)) + scaleOut(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .imePadding()
                .navigationBarsPadding()
                .padding(
                    bottom = animatedBottomPadding + 8.dp,
                    end = horizontalContentPadding + 4.dp
                )
        ) {
            SmallFloatingActionButton(
                onClick = {
                    coroutineScope.launch {
                        listState.animateScrollToItem(0)
                    }
                },
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
                contentColor = MaterialTheme.colorScheme.primary,
                shape = CircleShape,
                elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 3.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.KeyboardArrowDown,
                    contentDescription = "Scroll to bottom"
                )
            }
        }

        if (isSelectionMode) {
            SelectionTopBar(
                selectedCount = selectedItems.size,
                backdrop = backdrop,
                onCancelClick = { selectedItems = emptyMap() }
            )
        } else {
            uiState.chat?.let { chat ->
                GroupScreenBar(
                    chat = chat,
                    backdrop = backdrop,
                    isSearchActive = isSearchActive,
                    searchQuery = searchQuery,
                    searchResultCount = searchResults.size,
                    currentSearchIndex = currentSearchIndex,
                    onSearchQueryChange = viewModel::onSearchQueryChange,
                    onSearchToggle = viewModel::toggleSearch,
                    onPrevSearchResult = viewModel::prevSearchResult,
                    onNextSearchResult = viewModel::nextSearchResult,
                    onBackClick = onBackClick,
                    onAvatarClick = {
                        onChatProfileClick(chat.id)
                    }
                )
            }
        }

        AnimatedVisibility(
            visible = uiState.pinnedMessage != null && !isSearchActive && !isSelectionMode,
            enter = fadeIn(animationSpec = tween(180)) + slideInVertically(initialOffsetY = { -it / 2 }),
            exit = fadeOut(animationSpec = tween(140)) + slideOutVertically(targetOffsetY = { -it / 2 }),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(top = 66.dp, start = 16.dp, end = 16.dp)
        ) {
            uiState.pinnedMessage?.let { pinned ->
                PinnedMessageBanner(
                    message = pinned,
                    backdrop = backdrop,
                    onClick = { jumpToMessage(pinned.messageId) },
                    onUnpinClick = {
                        viewModel.unpinMessage(pinned.messageId) { ok ->
                            val msgRes = if (ok) {
                                R.string.message_unpin_success
                            } else {
                                R.string.message_unpin_failed
                            }
                            Toast.makeText(context, context.getString(msgRes), Toast.LENGTH_SHORT).show()
                        }
                    }
                )
            }
        }

        AnimatedVisibility(
            visible = !isSearchActive && !isSelectionMode,
            enter = fadeIn(animationSpec = tween(200, delayMillis = 60)) + slideInVertically(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
                ),
                initialOffsetY = { it }
            ),
            exit = fadeOut(animationSpec = tween(150)) + slideOutVertically(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
                ),
                targetOffsetY = { it }
            ),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .imePadding()
                .navigationBarsPadding()
                .padding(bottom = 16.dp, start = horizontalContentPadding, end = horizontalContentPadding)
        ) {
            MessageInput(
                modifier = Modifier.onSizeChanged {
                    if (it.height > 0 && !isSearchActive && !isSelectionMode) {
                        composerHeightPx = it.height
                    }
                },
                text = uiState.messageText,
                backdrop = backdrop,
                replyMessage = selectedReplyMessage,
                replySender = selectedReplySender,
                editingMessage = uiState.editingMessage,
                pendingMedia = uiState.pendingMedia,
                onTextChange = viewModel::onMessageChange,
                onAttachmentClick = {
                    hasMediaPermission = context.hasMediaAccessPermission()
                    attachmentSheetVisible = true
                },
                onSendClick = {
                    if (uiState.editingMessage != null) {
                        viewModel.submitEditMessage { ok ->
                            if (!ok) {
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.message_edit_failed),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    } else {
                        viewModel.sendMessage()
                        coroutineScope.launch {
                            listState.animateScrollToItem(0)
                        }
                    }
                },
                onRemovePendingMedia = viewModel::removePendingMedia,
                onCancelReply = viewModel::clearReplyMessage,
                onCancelEdit = viewModel::cancelEditingMessage
            )
        }

        AnimatedVisibility(
            visible = isSelectionMode,
            enter = fadeIn(animationSpec = tween(180)) + slideInVertically(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
                ),
                initialOffsetY = { it }
            ),
            exit = fadeOut(animationSpec = tween(140)) + slideOutVertically(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
                ),
                targetOffsetY = { it }
            ),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 16.dp, start = horizontalContentPadding, end = horizontalContentPadding)
        ) {
            val canCopySelection = remember(selectedItems) {
                selectedItems.values.any { group ->
                    val head = group.lastOrNull() ?: return@any false
                    val groupList = group.takeIf { it.size > 1 }
                    MessageActionsHelper.extractCopyableText(head, groupList) != null ||
                        MessageActionsHelper.hasLocalMedia(head, groupList)
                }
            }
            SelectionBottomBar(
                canCopy = canCopySelection,
                backdrop = backdrop,
                onForwardClick = {
                    forwardMessages = selectedItems.values.flatten()
                },
                onCopyClick = {
                    val copied = MessageActionsHelper.copyMessagesToClipboard(
                        context = context,
                        groups = selectedItems.values.toList()
                    )
                    if (copied) {
                        Toast.makeText(
                            context,
                            context.getString(R.string.profile_value_copied),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    selectedItems = emptyMap()
                },
                onDeleteClick = {
                    deleteBatchMessages = selectedItems.values.flatten()
                }
            )
        }
        }

        if (attachmentSheetVisible) {
            AttachmentSheet(
                backdrop = backdrop,
                hasMediaPermission = hasMediaPermission,
                onDismissRequest = { attachmentSheetVisible = false },
                onGrantMediaPermissionClick = {
                    mediaPermissionLauncher.launch(context.requiredMediaPermissions())
                },
                onMediaClick = { item ->
                    attachmentSheetVisible = false
                    coroutineScope.launch {
                        context.addPendingMediaFromGalleryItem(
                            item = item,
                            viewModel = viewModel
                        )
                    }
                },
                onFileClick = {
                    attachmentSheetVisible = false
                    documentPickerLauncher.launch(arrayOf("*/*"))
                },
                onLocationClick = {
                    attachmentSheetVisible = false
                    if (context.hasAnyLocationPermission()) {
                        coroutineScope.launch {
                            context.sendCurrentLocationOrNotify(viewModel)
                        }
                    } else {
                        locationPermissionLauncher.launch(
                            arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION
                            )
                        )
                    }
                }
            )
        }

        focusedMessage?.let { target ->
            val isTargetPinned = uiState.chat?.pinnedMessageId == target.message.messageId
            MessageFocusOverlay(
                target = target,
                isPinned = isTargetPinned,
                availableWidth = bubbleAvailableWidth,
                horizontalContentPadding = horizontalContentPadding,
                voicePlaybackState = voicePlaybackState,
                videoNotePlaybackState = videoNotePlaybackState,
                onProgressChange = { focusOverlayProgress.floatValue = it },
                onLayoutReady = { isFocusOverlayReady = true },
                onReplyClick = { message ->
                    viewModel.selectReplyMessage(message)
                },
                onEditClick = { message ->
                    viewModel.startEditingMessage(message)
                },
                onForwardClick = { item ->
                    forwardMessages = item.mediaGroupMessages ?: listOf(item.message)
                },
                onPinToggleClick = { message ->
                    if (isTargetPinned) {
                        viewModel.unpinMessage(message.messageId) { ok ->
                            val msgRes = if (ok) {
                                R.string.message_unpin_success
                            } else {
                                R.string.message_unpin_failed
                            }
                            Toast.makeText(context, context.getString(msgRes), Toast.LENGTH_SHORT).show()
                        }
                    } else {
                        viewModel.pinMessage(message) { ok ->
                            val msgRes = if (ok) {
                                R.string.message_pin_success
                            } else {
                                R.string.message_pin_failed
                            }
                            Toast.makeText(context, context.getString(msgRes), Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                onCopyClick = { item ->
                    val copied = MessageActionsHelper.copyMessageToClipboard(
                        context = context,
                        message = item.message,
                        mediaGroupMessages = item.mediaGroupMessages
                    )
                    if (copied) {
                        Toast.makeText(
                            context,
                            context.getString(R.string.profile_value_copied),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                },
                onShareClick = { item ->
                    val shared = MessageActionsHelper.shareMessage(
                        context = context,
                        message = item.message,
                        mediaGroupMessages = item.mediaGroupMessages
                    )
                    if (!shared) {
                        Toast.makeText(
                            context,
                            context.getString(R.string.message_share_unavailable),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                },
                onSaveClick = { item ->
                    coroutineScope.launch {
                        val saved = MessageActionsHelper.saveMediaToDevice(
                            context = context,
                            message = item.message,
                            mediaGroupMessages = item.mediaGroupMessages
                        )
                        val msgRes = if (saved) {
                            R.string.message_saved_success
                        } else {
                            R.string.message_saved_failed
                        }
                        Toast.makeText(context, context.getString(msgRes), Toast.LENGTH_SHORT).show()
                    }
                },
                onDetailsClick = { item ->
                    detailsTarget = item
                },
                onSelectClick = { item ->
                    selectedItems = mapOf(
                        item.key to (item.mediaGroupMessages ?: listOf(item.message))
                    )
                },
                onReplyJumpClick = { replyId ->
                    jumpToMessage(replyId)
                },
                onDeleteClick = { item ->
                    if (item.mediaGroupMessages != null && item.mediaGroupMessages.size > 1) {
                        deleteBatchMessages = item.mediaGroupMessages
                    } else {
                        deleteMessage = item.message
                    }
                },
                onDismissFinished = {
                    focusOverlayProgress.floatValue = 0f
                    isFocusOverlayReady = false
                    focusedMessage = null
                }
            )
        }

        forwardMessages?.let { messagesToForward ->
            val allChats by viewModel.allChats.collectAsState(initial = emptyList())
            ForwardChatSheet(
                chats = allChats,
                onDismissRequest = { forwardMessages = null },
                onChatSelected = { targetChat ->
                    forwardMessages = null
                    selectedItems = emptyMap()
                    viewModel.forwardMessages(
                        targetChatId = targetChat.id,
                        messages = messagesToForward
                    ) { forwardedCount ->
                        val msgRes = if (forwardedCount > 0) {
                            R.string.forward_success
                        } else {
                            R.string.forward_failed
                        }
                        Toast.makeText(context, context.getString(msgRes), Toast.LENGTH_SHORT).show()
                    }
                }
            )
        }

        detailsTarget?.let { target ->
            MessageDetailsDialog(
                message = target.message,
                sender = target.sender,
                onDismissRequest = { detailsTarget = null }
            )
        }

        if (deleteMessage != null) {
            DeleteMessageDialog(
                onDismissRequest = { deleteMessage = null },
                onDeleteForMe = {
                    deleteMessage?.let(viewModel::deleteMessageForMe)
                    deleteMessage = null
                },
                onDeleteForEveryone = {
                    deleteMessage?.let(viewModel::deleteMessageForEveryone)
                    deleteMessage = null
                }
            )
        }

        deleteBatchMessages?.let { batch ->
            DeleteMessageDialog(
                title = stringResource(R.string.message_delete_selected_title, batch.distinctBy { it.messageId }.size),
                onDismissRequest = { deleteBatchMessages = null },
                onDeleteForMe = {
                    viewModel.deleteMessagesForMe(batch)
                    deleteBatchMessages = null
                    selectedItems = emptyMap()
                },
                onDeleteForEveryone = {
                    viewModel.deleteMessagesForEveryone(batch)
                    deleteBatchMessages = null
                    selectedItems = emptyMap()
                }
            )
        }
    }
    }
}

/** Проверяет, выданы ли приложению какие-либо разрешения на определение местоположения. */
private fun Context.hasAnyLocationPermission(): Boolean {
    return ContextCompat.checkSelfPermission(
        this,
        Manifest.permission.ACCESS_FINE_LOCATION
    ) == PackageManager.PERMISSION_GRANTED || ContextCompat.checkSelfPermission(
        this,
        Manifest.permission.ACCESS_COARSE_LOCATION
    ) == PackageManager.PERMISSION_GRANTED
}

/** Показывает короткий toast с результатом работы геолокации. */
private fun Context.showLocationToast(messageResId: Int) {
    Toast.makeText(this, getString(messageResId), Toast.LENGTH_SHORT).show()
}

/** Показывает короткий toast для операций с файлами. */
private fun Context.showUploadToast(messageResId: Int) {
    Toast.makeText(this, getString(messageResId), Toast.LENGTH_SHORT).show()
}

/** Подготавливает файл из галереи и добавляет его в pending-список композера. */
private suspend fun Context.addPendingMediaFromGalleryItem(
    item: AttachmentGalleryItem,
    viewModel: GroupViewModel
) {
    val preparedMedia = runCatching {
        withContext(Dispatchers.IO) {
            prepareVisualMediaForUpload(
                contentResolver = contentResolver,
                cacheDir = cacheDir,
                uri = item.contentUri
            )
        }
    }.getOrNull()

    if (preparedMedia == null) {
        showUploadToast(R.string.media_prepare_failed)
        return
    }

    viewModel.addPendingMedia(
        listOf(
            ComposerMediaItem(
                localPath = preparedMedia.localPath,
                mimeType = preparedMedia.mimeType,
                fileName = preparedMedia.fileName
            )
        )
    )
}

/** Разрешает геолокацию, отправляет координаты и сообщает пользователю результат. */
private suspend fun Context.sendCurrentLocationOrNotify(viewModel: GroupViewModel) {
    val location = resolveCurrentLocation()
    if (location == null) {
        showLocationToast(R.string.location_unavailable)
        return
    }

    val appContext = applicationContext
    showLocationToast(R.string.location_resolved_sending)

    viewModel.sendLocationInBackground(
        latitude = location.latitude,
        longitude = location.longitude
    ) { sent ->
        if (sent) {
            appContext.showLocationToast(R.string.location_sent_success)
        } else {
            appContext.showLocationToast(R.string.location_send_failed)
        }
    }
}

/** Возвращает runtime-permissions, достаточные для чтения фото и видео из MediaStore. */
private fun Context.requiredMediaPermissions(): Array<String> {
    return when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO
        )

        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }
}

/** Проверяет, может ли приложение показать локальную галерею внутри шторки вложений. */
private fun Context.hasMediaAccessPermission(): Boolean {
    return when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.READ_MEDIA_IMAGES
            ) == PackageManager.PERMISSION_GRANTED || ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.READ_MEDIA_VIDEO
            ) == PackageManager.PERMISSION_GRANTED || ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            ) == PackageManager.PERMISSION_GRANTED
        }

        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.READ_MEDIA_IMAGES
            ) == PackageManager.PERMISSION_GRANTED || ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.READ_MEDIA_VIDEO
            ) == PackageManager.PERMISSION_GRANTED
        }

        else -> {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }
}

private const val LOCATION_MAX_AGE_MS = 2 * 60 * 1000L

/** Пытается получить наиболее актуальную геолокацию пользователя. */
@SuppressLint("MissingPermission")
private suspend fun Context.resolveCurrentLocation(): Location? {
    val locationManager = getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
    val providers = buildList<String> {
        if (runCatching { locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)) {
            add(LocationManager.GPS_PROVIDER)
        }
        if (runCatching { locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false)) {
            add(LocationManager.NETWORK_PROVIDER)
        }
    }

    if (providers.isEmpty()) {
        return null
    }

    val nowMs = System.currentTimeMillis()
    providers.asSequence()
        .mapNotNull { provider -> runCatching { locationManager.getLastKnownLocation(provider) }.getOrNull() }
        .filter { nowMs - it.time <= LOCATION_MAX_AGE_MS }
        .maxByOrNull { it.time }
        ?.let { return it }

    providers.forEach { provider ->
        withTimeoutOrNull(4_000L) {
            locationManager.awaitCurrentLocationCompat(
                provider = provider,
                context = this@resolveCurrentLocation
            )
        }?.let { return it }
    }

    return null
}

/** Совместимый способ получить текущее местоположение через `LocationManagerCompat`. */
@SuppressLint("MissingPermission")
private suspend fun LocationManager.awaitCurrentLocationCompat(
    provider: String,
    context: Context
): Location? = suspendCancellableCoroutine { continuation ->
    val cancellationSignal = CancellationSignal()
    continuation.invokeOnCancellation { cancellationSignal.cancel() }

    runCatching {
        LocationManagerCompat.getCurrentLocation(
            this,
            provider,
            cancellationSignal,
            context.mainExecutor
        ) { location ->
            if (continuation.isActive) {
                continuation.resume(location)
            }
        }
    }.onFailure {
        if (continuation.isActive) {
            continuation.resume(null)
        }
    }
}

/** Локальная модель подготовленного файла для отправки фото или видео. */
private data class PreparedVisualMedia(
    val localPath: String,
    val mimeType: String,
    val fileName: String
)

/** Локальная модель подготовленного файла для отправки документом. */
private data class PreparedUploadFile(
    val localPath: String,
    val mimeType: String
)

private val safeUploadExtensionRegex = Regex("[^A-Za-z0-9]")

private fun sanitizeUploadExtension(raw: String?): String {
    return raw.orEmpty()
        .trim()
        .removePrefix(".")
        .replace(safeUploadExtensionRegex, "")
        .lowercase()
        .take(16)
        .ifBlank { "bin" }
}

/** Копирует выбранный медиафайл во внутренний cache, чтобы безопасно отправить его позже. */
private fun prepareVisualMediaForUpload(
    contentResolver: ContentResolver,
    cacheDir: File,
    uri: Uri
): PreparedVisualMedia? {
    val mimeType = contentResolver.getType(uri)?.takeIf {
        it.startsWith("image/") || it.startsWith("video/")
    } ?: return null
    val displayName = contentResolver.queryDisplayName(uri)
    val rawExtension = displayName
        ?.substringAfterLast('.', "")
        ?.takeIf { it.isNotBlank() }
        ?: mimeType.substringAfter('/', "").substringBefore(';')
    val extension = sanitizeUploadExtension(rawExtension)
    val uploadsDir = File(cacheDir, "uploads").apply { mkdirs() }
    val targetFile = File(
        uploadsDir,
        "upload_${System.nanoTime()}.$extension"
    )

    contentResolver.openInputStream(uri)?.use { input ->
        targetFile.outputStream().use { output ->
            input.copyTo(output)
        }
    } ?: throw IOException("Unable to open selected media")

    return PreparedVisualMedia(
        localPath = targetFile.absolutePath,
        mimeType = mimeType,
        fileName = displayName ?: targetFile.name
    )
}

/** Копирует выбранный файл во внутренний cache, чтобы безопасно отправить его позже. */
private fun prepareFileForUpload(
    contentResolver: ContentResolver,
    cacheDir: File,
    uri: Uri
): PreparedUploadFile? {
    val mimeType = contentResolver.getType(uri) ?: "application/octet-stream"
    val displayName = contentResolver.queryDisplayName(uri)
    val rawExtension = displayName
        ?.substringAfterLast('.', "")
        ?.takeIf { it.isNotBlank() }
        ?: mimeType.substringAfter('/', "").substringBefore(';').takeIf { it.isNotBlank() }
    val extension = sanitizeUploadExtension(rawExtension)
    val safeBaseName = displayName
        ?.substringBeforeLast('.', displayName)
        ?.replace(Regex("""[\\/:*?"<>|.]"""), "_")
        ?.takeIf { it.isNotBlank() }
        ?.take(64)
        ?: "file"
    val uploadsDir = File(cacheDir, "uploads").apply { mkdirs() }
    val targetFile = File(
        uploadsDir,
        "${safeBaseName}_${System.nanoTime()}.$extension"
    )

    contentResolver.openInputStream(uri)?.use { input ->
        targetFile.outputStream().use { output ->
            input.copyTo(output)
        }
    } ?: throw IOException("Unable to open selected file")

    return PreparedUploadFile(
        localPath = targetFile.absolutePath,
        mimeType = mimeType
    )
}

/** Возвращает отображаемое имя файла для выбранного URI. */
private fun ContentResolver.queryDisplayName(uri: Uri): String? {
    return query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (!cursor.moveToFirst()) return@use null
        cursor.getStringOrNull(OpenableColumns.DISPLAY_NAME)
    }
}

/** Безопасно читает строковое значение колонки курсора. */
private fun Cursor.getStringOrNull(columnName: String): String? {
    val index = getColumnIndex(columnName)
    if (index == -1 || isNull(index)) return null
    return getString(index)
}

/** Добавляет модификатор свайпа вправо для выбора ответа на сообщение. */
@Composable
private fun replySwipeModifier(onReply: () -> Unit): Modifier {
    val density = LocalDensity.current
    val triggerDistancePx = remember(density) { with(density) { 72.dp.toPx() } }
    val maxOffsetPx = remember(density) { with(density) { 96.dp.toPx() } }
    val currentOnReply by rememberUpdatedState(onReply)
    var offsetX by remember { mutableFloatStateOf(0f) }

    return Modifier
        .graphicsLayer { translationX = offsetX }
        .pointerInput(Unit) {
            detectHorizontalDragGestures(
                onHorizontalDrag = { change, dragAmount ->
                    val nextOffset = (offsetX + dragAmount).coerceIn(0f, maxOffsetPx)
                    if (nextOffset != offsetX) {
                        offsetX = nextOffset
                    }
                    change.consume()
                },
                onDragEnd = {
                    val shouldReply = offsetX >= triggerDistancePx
                    offsetX = 0f
                    if (shouldReply) {
                        currentOnReply()
                    }
                },
                onDragCancel = {
                    offsetX = 0f
                }
            )
        }
}

/** Диалог удаления сообщения с выбором локального или серверного удаления. */
@Composable
private fun DeleteMessageDialog(
    onDismissRequest: () -> Unit,
    onDeleteForMe: () -> Unit,
    onDeleteForEveryone: () -> Unit,
    title: String? = null
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = {
            Text(text = title ?: stringResource(R.string.message_delete_title))
        },
        text = {
            Box(
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.0f),
                            shape = RoundedCornerShape(20.dp)
                        )
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = stringResource(R.string.message_delete_description),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        TextButton(
                            onClick = onDeleteForMe,
                            modifier = Modifier
                                .weight(1f)
                                .background(
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    shape = RoundedCornerShape(16.dp)
                                )
                        ) {
                            Text(
                                text = stringResource(R.string.message_delete_for_me),
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }

                        TextButton(
                            onClick = onDeleteForEveryone,
                            modifier = Modifier
                                .weight(1f)
                                .background(
                                    color = MaterialTheme.colorScheme.errorContainer,
                                    shape = RoundedCornerShape(16.dp)
                                )
                        ) {
                            Text(
                                text = stringResource(R.string.message_delete_for_everyone),
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }

                    TextButton(
                        onClick = onDismissRequest,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                shape = RoundedCornerShape(16.dp)
                            )
                    ) {
                        Text(
                            text = stringResource(R.string.message_delete_cancel),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        },
        dismissButton = {},
        confirmButton = {}
    )
}

@Preview(showBackground = true, backgroundColor = 0xFFF3F5F7)
@Composable
private fun DeleteMessageDialogPreview() {
    BotgramTheme {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        ) {
            DeleteMessageDialog(
                onDismissRequest = {},
                onDeleteForMe = {},
                onDeleteForEveryone = {}
            )
        }
    }
}
