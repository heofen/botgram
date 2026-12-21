package com.heofen.botgram.ui.components

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ForwardToInbox
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.heofen.botgram.MessageType
import com.heofen.botgram.R
import com.heofen.botgram.database.tables.Message
import com.heofen.botgram.database.tables.User
import com.heofen.botgram.utils.PerfProfilerState
import kotlinx.coroutines.launch

/** Снимок данных и позиции сообщения для показа в iOS-оверлее фокуса. */
@Immutable
data class MessageFocusTarget(
    val key: String,
    val message: Message,
    val mediaGroupMessages: List<Message>?,
    val sender: User?,
    val replyToMessage: Message?,
    val replySender: User?,
    val isPersonalMsg: Boolean,
    val showAvatar: Boolean,
    val showSenderName: Boolean,
    val clusterPosition: MsgBubbleClusterPosition,
    val sendStatus: SendStatus?,
    val highlightQuery: String?,
    val isCurrentSearchResult: Boolean,
    val boundsInRoot: Rect
) {
    val isOutgoing: Boolean
        get() = mediaGroupMessages?.lastOrNull()?.isOutgoing ?: message.isOutgoing

    val copyableText: String?
        get() = MessageActionsHelper.extractCopyableText(message, mediaGroupMessages)

    val hasLocalMedia: Boolean
        get() = MessageActionsHelper.hasLocalMedia(message, mediaGroupMessages)

    val canCopy: Boolean
        get() = copyableText != null || hasLocalMedia

    val canShare: Boolean
        get() = copyableText != null || hasLocalMedia

    val canEdit: Boolean
        get() = message.isOutgoing &&
            message.messageId > 0L &&
            mediaGroupMessages == null &&
            message.type in EDITABLE_MESSAGE_TYPES
}

private val EDITABLE_MESSAGE_TYPES = setOf(
    MessageType.TEXT,
    MessageType.PHOTO,
    MessageType.VIDEO,
    MessageType.ANIMATION,
    MessageType.AUDIO,
    MessageType.VOICE,
    MessageType.DOCUMENT
)

/**
 * Полноэкранный оверлей фокуса одного сообщения в стиле iOS:
 * размывает фон, поднимает копию пузыря с поддержкой выделения части текста
 * и показывает компактное меню действий с рядом быстрых иконок.
 */
@Composable
fun MessageFocusOverlay(
    target: MessageFocusTarget,
    isPinned: Boolean,
    availableWidth: Dp,
    horizontalContentPadding: Dp,
    voicePlaybackState: VoiceMessagePlaybackState?,
    videoNotePlaybackState: VideoNotePlaybackState?,
    onProgressChange: (Float) -> Unit,
    onLayoutReady: () -> Unit = {},
    onReplyClick: (Message) -> Unit,
    onCopyClick: (MessageFocusTarget) -> Unit,
    onEditClick: (Message) -> Unit,
    onForwardClick: (MessageFocusTarget) -> Unit,
    onPinToggleClick: (Message) -> Unit,
    onShareClick: (MessageFocusTarget) -> Unit,
    onSaveClick: (MessageFocusTarget) -> Unit,
    onDetailsClick: (MessageFocusTarget) -> Unit,
    onSelectClick: (MessageFocusTarget) -> Unit,
    onReplyJumpClick: (Long) -> Unit,
    onDeleteClick: (MessageFocusTarget) -> Unit,
    onDismissFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val coroutineScope = rememberCoroutineScope()
    val progress = remember(target.key) { Animatable(0f) }
    var isClosing by remember(target.key) { mutableStateOf(false) }
    var overlayRootTopPx by remember(target.key) { mutableFloatStateOf(0f) }
    var bubbleHeightPx by remember(target.key) { mutableIntStateOf(0) }
    var menuHeightPx by remember(target.key) { mutableIntStateOf(0) }
    val layoutReady = bubbleHeightPx > 0 && menuHeightPx > 0

    LaunchedEffect(target.key, layoutReady) {
        if (!layoutReady || isClosing) return@LaunchedEffect
        onLayoutReady()
        progress.animateTo(
            targetValue = 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow
            )
        ) {
            onProgressChange(value.coerceIn(0f, 1f))
        }
    }

    fun dismiss(afterClose: (() -> Unit)? = null) {
        if (isClosing) return
        isClosing = true
        coroutineScope.launch {
            progress.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 170, easing = FastOutSlowInEasing)
            ) {
                onProgressChange(value.coerceIn(0f, 1f))
            }
            onProgressChange(0f)
            afterClose?.invoke()
            onDismissFinished()
        }
    }

    BackHandler(enabled = !isClosing) {
        dismiss()
    }

    val statusBarPadding = WindowInsets.statusBars.asPaddingValues()
    val navBarPadding = WindowInsets.navigationBars.asPaddingValues()
    val startPadding = statusBarPadding.calculateStartPadding(layoutDirection) + horizontalContentPadding
    val endPadding = statusBarPadding.calculateEndPadding(layoutDirection) + horizontalContentPadding
    val menuGap = 10.dp
    val menuGapPx = with(density) { menuGap.roundToPx() }
    val safeTopDp = statusBarPadding.calculateTopPadding() + 12.dp
    val safeBottomDp = navBarPadding.calculateBottomPadding() + 16.dp
    val safeTopPx = with(density) { safeTopDp.toPx() }
    val safeBottomInsetPx = with(density) { safeBottomDp.toPx() }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                overlayRootTopPx = coords.positionInRoot().y
            }
    ) {
        val viewportHeightPx = constraints.maxHeight.toFloat()
        val safeBottomPx = (viewportHeightPx - safeBottomInsetPx).coerceAtLeast(safeTopPx)
        val safeHeightPx = (safeBottomPx - safeTopPx).coerceAtLeast(1f)
        val totalContentHeightPx = bubbleHeightPx + menuGapPx + menuHeightPx
        val requiresScroll = layoutReady && totalContentHeightPx > safeHeightPx
        val scrollState = rememberScrollState()

        val originalTopPx = target.boundsInRoot.top - overlayRootTopPx
        val originalBottomPx = target.boundsInRoot.bottom - overlayRootTopPx
        val topSpacerDp = if (!layoutReady || requiresScroll) {
            0.dp
        } else {
            val maxTopPx = (safeBottomPx - totalContentHeightPx).coerceAtLeast(safeTopPx)
            val targetTopPx = originalTopPx.coerceIn(safeTopPx, maxTopPx)
            with(density) { (targetTopPx - safeTopPx).coerceAtLeast(0f).toDp() }
        }
        val initialShiftPx = remember(
            target.key,
            layoutReady,
            bubbleHeightPx,
            menuHeightPx,
            overlayRootTopPx,
            viewportHeightPx
        ) {
            if (!layoutReady) {
                0f
            } else {
                val settledBubbleBottomPx = if (requiresScroll) {
                    safeBottomPx - menuHeightPx - menuGapPx
                } else {
                    val maxTopPx = (safeBottomPx - totalContentHeightPx).coerceAtLeast(safeTopPx)
                    val targetTopPx = originalTopPx.coerceIn(safeTopPx, maxTopPx)
                    targetTopPx + bubbleHeightPx
                }
                (originalBottomPx - settledBubbleBottomPx)
                    .coerceIn(-viewportHeightPx, viewportHeightPx)
            }
        }

        FocusOverlayBackdrop(
            progressProvider = { progress.value },
            onClick = { dismiss() }
        )

        val menuPivotX = if (target.isOutgoing) 1f else 0f
        val incomingMenuStartPadding = if (!target.isOutgoing && !target.isPersonalMsg) 48.dp else 0.dp
        val menuAlignment = if (target.isOutgoing) Alignment.End else Alignment.Start
        val dismissInteractionSource = remember { MutableInteractionSource() }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState, enabled = requiresScroll, reverseScrolling = true)
                .clickable(
                    interactionSource = dismissInteractionSource,
                    indication = null,
                    onClick = { dismiss() }
                )
                .padding(
                    top = safeTopDp,
                    bottom = safeBottomDp,
                    start = startPadding,
                    end = endPadding
                ),
            horizontalAlignment = menuAlignment
        ) {
            if (topSpacerDp > 0.dp) {
                Spacer(modifier = Modifier.height(topSpacerDp))
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .onSizeChanged { size ->
                        if (size.height > 0 && bubbleHeightPx == 0) {
                            bubbleHeightPx = size.height
                        }
                    }
                    .graphicsLayer {
                        val p = progress.value
                        val clamped = p.coerceIn(0f, 1f)
                        val scrolledAway = isClosing && scrollState.value > 8
                        translationY = if (scrolledAway) {
                            lerp(24.dp.toPx(), 0f, clamped)
                        } else {
                            lerp(initialShiftPx, 0f, p)
                        }
                        alpha = if (!layoutReady) {
                            0f
                        } else if (scrolledAway) {
                            clamped
                        } else {
                            1f
                        }
                    }
            ) {
                FocusMessageBubble(
                    target = target,
                    availableWidth = availableWidth,
                    voicePlaybackState = voicePlaybackState,
                    videoNotePlaybackState = videoNotePlaybackState,
                    onReplyClick = target.message.replyMsgId?.let { replyId ->
                        { dismiss(afterClose = { onReplyJumpClick(replyId) }) }
                    }
                )
            }

            Spacer(modifier = Modifier.height(menuGap))

            Box(
                modifier = Modifier
                    .padding(start = incomingMenuStartPadding)
                    .onSizeChanged { size ->
                        if (size.height > 0 && menuHeightPx == 0) {
                            menuHeightPx = size.height
                        }
                    }
                    .graphicsLayer {
                        val p = progress.value
                        val clamped = p.coerceIn(0f, 1f)
                        val scrolledAway = isClosing && scrollState.value > 8
                        alpha = if (layoutReady) clamped else 0f
                        val s = lerp(0.90f, 1f, clamped)
                        scaleX = s
                        scaleY = s
                        translationY = if (scrolledAway) {
                            lerp(24.dp.toPx(), 0f, clamped)
                        } else {
                            lerp(initialShiftPx - 10.dp.toPx(), 0f, p)
                        }
                        transformOrigin = TransformOrigin(menuPivotX, 0f)
                    }
            ) {
                FocusActionMenu(
                    showCopy = target.canCopy,
                    showEdit = target.canEdit,
                    showShare = target.canShare,
                    showSave = target.hasLocalMedia,
                    isPinned = isPinned,
                    onForwardClick = { dismiss(afterClose = { onForwardClick(target) }) },
                    onPinToggleClick = { dismiss(afterClose = { onPinToggleClick(target.message) }) },
                    onSelectClick = { dismiss(afterClose = { onSelectClick(target) }) },
                    onShareClick = { dismiss(afterClose = { onShareClick(target) }) },
                    onSaveClick = { dismiss(afterClose = { onSaveClick(target) }) },
                    onDetailsClick = { dismiss(afterClose = { onDetailsClick(target) }) },
                    onReplyClick = { dismiss(afterClose = { onReplyClick(target.message) }) },
                    onEditClick = { dismiss(afterClose = { onEditClick(target.message) }) },
                    onCopyClick = {
                        dismiss(afterClose = { onCopyClick(target) })
                    },
                    onDeleteClick = {
                        dismiss(afterClose = { onDeleteClick(target) })
                    }
                )
            }
        }

        // Тонкий градиент-подсказка сверху, пока у длинного сообщения есть скрытый текст выше.
        val showTopScrollHint by remember(requiresScroll, isClosing) {
            derivedStateOf {
                requiresScroll && !isClosing && scrollState.value < scrollState.maxValue
            }
        }
        AnimatedVisibility(
            visible = showTopScrollHint,
            enter = fadeIn(animationSpec = tween(180)),
            exit = fadeOut(animationSpec = tween(180)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .graphicsLayer { alpha = progress.value.coerceIn(0f, 1f) }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(safeTopDp + 34.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.52f),
                                Color.Black.copy(alpha = 0.18f),
                                Color.Transparent
                            )
                        )
                    )
                    .padding(top = statusBarPadding.calculateTopPadding() + 6.dp),
                contentAlignment = Alignment.TopCenter
            ) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowUp,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.78f),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun FocusOverlayBackdrop(
    progressProvider: () -> Float,
    onClick: () -> Unit
) {
    val glassEnabled by PerfProfilerState.liquidGlassEnabled.collectAsState()
    val useBlur = glassEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val interactionSource = remember { MutableInteractionSource() }
    val isDarkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val scrimColor = if (useBlur) {
        Color.Black.copy(alpha = if (isDarkTheme) 0.42f else 0.22f)
    } else {
        Color.Black.copy(alpha = 0.56f)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = progressProvider().coerceIn(0f, 1f) }
            .background(scrimColor)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
    )
}

@Composable
private fun FocusMessageBubble(
    target: MessageFocusTarget,
    availableWidth: Dp,
    voicePlaybackState: VoiceMessagePlaybackState?,
    videoNotePlaybackState: VideoNotePlaybackState?,
    onReplyClick: (() -> Unit)?
) {
    val selectable = target.copyableText != null
    if (target.mediaGroupMessages != null) {
        MediaGroupBubble(
            messages = target.mediaGroupMessages,
            sender = target.sender,
            availableWidth = availableWidth,
            isPersonalMsg = target.isPersonalMsg,
            showAvatar = target.showAvatar,
            showSenderName = target.showSenderName,
            clusterPosition = target.clusterPosition,
            onAvatarClick = null,
            onClick = null,
            onMediaClick = null,
            highlightQuery = target.highlightQuery,
            isCurrentSearchResult = target.isCurrentSearchResult,
            selectable = selectable
        )
    } else {
        MsgBubble(
            msg = target.message,
            sender = target.sender,
            availableWidth = availableWidth,
            replyToMessage = target.replyToMessage,
            replySender = target.replySender,
            isPersonalMsg = target.isPersonalMsg,
            showAvatar = target.showAvatar,
            showSenderName = target.showSenderName,
            clusterPosition = target.clusterPosition,
            voicePlaybackState = voicePlaybackState,
            videoNotePlaybackState = videoNotePlaybackState,
            onAvatarClick = null,
            onClick = null,
            onReplyClick = onReplyClick,
            onMediaClick = null,
            sendStatus = target.sendStatus,
            highlightQuery = target.highlightQuery,
            isCurrentSearchResult = target.isCurrentSearchResult,
            selectable = selectable
        )
    }
}

@Composable
private fun FocusActionMenu(
    showCopy: Boolean,
    showEdit: Boolean,
    showShare: Boolean,
    showSave: Boolean,
    isPinned: Boolean,
    onForwardClick: () -> Unit,
    onPinToggleClick: () -> Unit,
    onSelectClick: () -> Unit,
    onShareClick: () -> Unit,
    onSaveClick: () -> Unit,
    onDetailsClick: () -> Unit,
    onReplyClick: () -> Unit,
    onEditClick: () -> Unit,
    onCopyClick: () -> Unit,
    onDeleteClick: () -> Unit
) {
    val cardShape = RoundedCornerShape(20.dp)
    val pillShape = RoundedCornerShape(18.dp)
    val surfaceColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f)
    val borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f)

    Column(
        modifier = Modifier.width(220.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(elevation = 14.dp, shape = cardShape, clip = false)
                .clip(cardShape)
                .background(surfaceColor)
                .border(width = 0.5.dp, color = borderColor, shape = cardShape)
        ) {
            FocusActionRow(
                label = stringResource(R.string.message_action_forward),
                icon = Icons.AutoMirrored.Rounded.ForwardToInbox,
                tint = MaterialTheme.colorScheme.onSurface,
                onClick = onForwardClick
            )
            HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
            FocusActionRow(
                label = stringResource(
                    if (isPinned) R.string.message_action_unpin else R.string.message_action_pin
                ),
                icon = Icons.Rounded.PushPin,
                tint = MaterialTheme.colorScheme.onSurface,
                onClick = onPinToggleClick
            )
            HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
            FocusActionRow(
                label = stringResource(R.string.message_action_select),
                icon = Icons.Outlined.CheckCircle,
                tint = MaterialTheme.colorScheme.onSurface,
                onClick = onSelectClick
            )
            if (showShare) {
                HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
                FocusActionRow(
                    label = stringResource(R.string.message_action_share),
                    icon = Icons.Rounded.Share,
                    tint = MaterialTheme.colorScheme.onSurface,
                    onClick = onShareClick
                )
            }
            if (showSave) {
                HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
                FocusActionRow(
                    label = stringResource(R.string.message_action_save),
                    icon = Icons.Rounded.Download,
                    tint = MaterialTheme.colorScheme.onSurface,
                    onClick = onSaveClick
                )
            }
            HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
            FocusActionRow(
                label = stringResource(R.string.message_action_details),
                icon = Icons.Outlined.Info,
                tint = MaterialTheme.colorScheme.onSurface,
                onClick = onDetailsClick
            )
        }

        // Нижняя капсула быстрых действий (Ответить / Удалить / Копировать / Редактировать).
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(elevation = 14.dp, shape = pillShape, clip = false)
                .clip(pillShape)
                .background(surfaceColor)
                .border(width = 0.5.dp, color = borderColor, shape = pillShape)
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            FocusQuickIconButton(
                icon = Icons.AutoMirrored.Rounded.Reply,
                contentDescription = stringResource(R.string.message_action_reply),
                tint = MaterialTheme.colorScheme.onSurface,
                onClick = onReplyClick,
                modifier = Modifier.weight(1f)
            )
            FocusQuickIconButton(
                icon = Icons.Rounded.DeleteOutline,
                contentDescription = stringResource(R.string.message_action_delete),
                tint = MaterialTheme.colorScheme.error,
                onClick = onDeleteClick,
                modifier = Modifier.weight(1f)
            )
            if (showCopy) {
                FocusQuickIconButton(
                    icon = Icons.Rounded.ContentCopy,
                    contentDescription = stringResource(R.string.message_action_copy),
                    tint = MaterialTheme.colorScheme.onSurface,
                    onClick = onCopyClick,
                    modifier = Modifier.weight(1f)
                )
            }
            if (showEdit) {
                FocusQuickIconButton(
                    icon = Icons.Rounded.Edit,
                    contentDescription = stringResource(R.string.message_action_edit),
                    tint = MaterialTheme.colorScheme.onSurface,
                    onClick = onEditClick,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun FocusQuickIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .height(50.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(23.dp)
        )
    }
}

@Composable
private fun FocusActionRow(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
        Text(
            text = label,
            color = tint,
            maxLines = 1,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium
            )
        )
    }
}
