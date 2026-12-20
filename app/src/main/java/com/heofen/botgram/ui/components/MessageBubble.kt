package com.heofen.botgram.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.heofen.botgram.MessageType
import com.heofen.botgram.database.tables.Message
import com.heofen.botgram.database.tables.User
import java.io.File
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.ui.layout.ContentScale
import com.heofen.botgram.ui.theme.BotgramTheme
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max

/** Положение пузыря сообщения внутри визуального кластера соседних сообщений. */
enum class MsgBubbleClusterPosition {
    Single,
    Top,
    Middle,
    Bottom
}

/** Статус отправки исходящего сообщения для optimistic UI. */
enum class SendStatus { SENDING, FAILED }

private object MsgBubbleTokens {
    val BubbleCornerRadius = 12.dp
    val BubbleHorizontalPadding = 12.dp
    val BubbleVerticalPadding = 8.dp
    val AttachmentBubblePadding = 8.dp
    val TimestampEnd = 8.dp
    val TimestampBottom = 8.dp
    val TimestampReservedWidth = 40.dp
    val TimestampReservedHeight = 16.dp
    val TextBottomAir = 4.dp
    val CaptionTopSpacing = 6.dp
    val AttachmentBottomReserve = 28.dp
    val InlineMetaGap = 4.dp
    val SingleLineBottomInset = 2.dp
    val VisualMediaMetaGap = 2.dp
    val VisualMediaMetaHorizontalPadding = 7.dp
    val VisualMediaMetaVerticalPadding = 2.dp
    val VisualMediaMetaCornerRadius = 7.dp
    val VisualMediaFooterHorizontalPadding = 8.dp
    val VisualMediaFooterTopPadding = 7.dp
    val VisualMediaFooterMetaEnd = 8.dp
    val VisualMediaFooterMetaBottom = 7.dp
    val VisualMediaFooterTextToMetaGap = 4.dp
    val VisualMediaFooterMinHeight = 26.dp
}

/** Разделитель по дате между сообщениями разных календарных дней. */
@Composable
fun MessageDateDivider(timestamp: Long) {
    val day = remember(timestamp) {
        Instant.ofEpochMilli(timestamp)
            .atZone(ZoneId.systemDefault())
            .toLocalDate()
    }
    val formatter = remember(day) {
        val currentYear = LocalDate.now(ZoneId.systemDefault()).year
        if (day.year == currentYear) {
            DateTimeFormatter.ofPattern("d MMMM", Locale.getDefault())
        } else {
            DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.getDefault())
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.92f))
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(16.dp)
                )
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Text(
                text = day.format(formatter),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** Колбэк для нажатий на `#хэштеги` в тексте сообщений. */
val LocalMessageHashtagClick = staticCompositionLocalOf<((String) -> Unit)?> { null }

@Composable
private fun SelectionCheckIndicator(
    visible: Boolean,
    selected: Boolean,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = visible,
        enter = expandHorizontally(expandFrom = Alignment.Start) + fadeIn(),
        exit = shrinkHorizontally(shrinkTowards = Alignment.Start) + fadeOut(),
        modifier = modifier
    ) {
        val bgColor by animateColorAsState(
            targetValue = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
            animationSpec = spring(stiffness = Spring.StiffnessMedium),
            label = "selectionCheckBg"
        )
        val borderColor by animateColorAsState(
            targetValue = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)
            },
            animationSpec = spring(stiffness = Spring.StiffnessMedium),
            label = "selectionCheckBorder"
        )
        Box(
            modifier = Modifier
                .padding(end = 8.dp)
                .size(22.dp)
                .clip(CircleShape)
                .background(bgColor)
                .border(width = 1.5.dp, color = borderColor, shape = CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

/** Универсальный пузырь сообщения с поддержкой reply, медиа и метаданных. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MsgBubble(
    msg: Message,
    sender: User?,
    availableWidth: Dp,
    replyToMessage: Message? = null,
    replySender: User? = null,
    modifier: Modifier = Modifier,
    isPersonalMsg: Boolean = false,
    showAvatar: Boolean = !isPersonalMsg && !msg.isOutgoing,
    showSenderName: Boolean = !isPersonalMsg && !msg.isOutgoing,
    clusterPosition: MsgBubbleClusterPosition = MsgBubbleClusterPosition.Single,
    voicePlaybackState: VoiceMessagePlaybackState? = null,
    videoNotePlaybackState: VideoNotePlaybackState? = null,
    onAvatarClick: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    onReplyClick: (() -> Unit)? = null,
    onMediaClick: (() -> Unit)? = null,
    sendStatus: SendStatus? = null,
    highlightQuery: String? = null,
    isCurrentSearchResult: Boolean = false,
    selectable: Boolean = false,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false
) {
    val isMediaBubble = msg.type.isRichMediaBubble()
    val isVisualMediaBubble = msg.type.isVisualMediaBubble()
    val hasBodyText = when (msg.type) {
        MessageType.TEXT -> !msg.text.isNullOrBlank()
        else -> !msg.caption.isNullOrBlank()
    }
    val showStandaloneVisualMedia = isVisualMediaBubble && !hasBodyText && msg.replyMsgId == null
    val showChrome = !msg.type.isDetachedBubble() && !showStandaloneVisualMedia
    val showMediaMetaOverlay = isVisualMediaBubble && !hasBodyText
    val bodyHorizontalPadding = if (showChrome) MsgBubbleTokens.BubbleHorizontalPadding else 4.dp
    val bodyTopPadding = if (showChrome && msg.replyMsgId == null && !isMediaBubble) {
        MsgBubbleTokens.BubbleVerticalPadding
    } else {
        0.dp
    }
    val baseContainerColor = if (msg.isOutgoing) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.primaryContainer
    }
    val containerColor = if (highlightQuery != null || isCurrentSearchResult) {
        val activeTint = lerp(
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.tertiary,
            0.18f
        )
        val animated by animateColorAsState(
            targetValue = if (isCurrentSearchResult) {
                lerp(baseContainerColor, activeTint, 0.65f)
            } else {
                baseContainerColor
            },
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow
            ),
            label = "containerColor"
        )
        animated
    } else {
        baseContainerColor
    }
    val contentColor = if (msg.isOutgoing) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onPrimaryContainer
    }
    val metaColor = if (showChrome) {
        contentColor.copy(alpha = 0.72f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val showBubbleBorder = showChrome && msg.type != MessageType.VOICE
    val bubbleShape = remember(msg.isOutgoing, clusterPosition, showChrome) {
        msgBubbleShape(
            isOutgoing = msg.isOutgoing,
            position = clusterPosition,
            showChrome = showChrome
        )
    }
    val mediaShape = remember(msg.replyMsgId, hasBodyText, showMediaMetaOverlay) {
        mediaContentShape(
            hasContentAbove = msg.replyMsgId != null,
            hasContentBelow = hasBodyText || !showMediaMetaOverlay
        )
    }

    val maxBubbleWidth = when {
        msg.type == MessageType.VIDEO_NOTE || msg.type.isStickerType() -> 220.dp
        else -> availableWidth * 0.7f
    }

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.Start
    ) {
        SelectionCheckIndicator(
            visible = isSelectionMode,
            selected = isSelected,
            modifier = Modifier.align(Alignment.CenterVertically)
        )
        if (msg.isOutgoing) {
            Spacer(modifier = Modifier.weight(1f))
        }
        if (!isPersonalMsg && !msg.isOutgoing) {
            Box(
                modifier = Modifier.width(40.dp),
                contentAlignment = Alignment.BottomStart
            ) {
                if (showAvatar) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .then(
                                if (onAvatarClick != null && !isSelectionMode) {
                                    Modifier.clickable(onClick = onAvatarClick)
                                } else {
                                    Modifier
                                }
                            )
                    ) {
                        UserAvatar(
                            user = sender,
                            modifier = Modifier.fillMaxSize(),
                            fallbackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
        }

        Column(
            modifier = Modifier.widthIn(max = maxBubbleWidth),
            horizontalAlignment = if (msg.isOutgoing) Alignment.End else Alignment.Start
        ) {
            if (showSenderName) {
                SenderNameBadge(sender = sender)
            }

            Box(
                modifier = Modifier
                    .clip(bubbleShape)
                    .then(
                        if (showBubbleBorder) {
                            Modifier.border(
                                width = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                                shape = bubbleShape
                            )
                        } else Modifier
                    )
                    .background(
                        color = if (showChrome) containerColor else Color.Transparent,
                        shape = bubbleShape
                    )
                    .then(
                        if (onClick != null || onLongClick != null) {
                            Modifier.combinedClickable(
                                onClick = { onClick?.invoke() },
                                onLongClick = onLongClick
                            )
                        } else Modifier
                    )
            ) {
                val bubbleContent: @Composable () -> Unit = {
                    MessageBubbleContent(
                        msg = msg,
                        replyToMessage = replyToMessage,
                        replySender = replySender,
                        showChrome = showChrome,
                        showMediaMetaOverlay = showMediaMetaOverlay,
                        bodyHorizontalPadding = bodyHorizontalPadding,
                        bodyTopPadding = bodyTopPadding,
                        containerColor = containerColor,
                        contentColor = contentColor,
                        metaColor = metaColor,
                        mediaShape = mediaShape,
                        voicePlaybackState = voicePlaybackState,
                        videoNotePlaybackState = videoNotePlaybackState,
                        sendStatus = sendStatus,
                        onMediaClick = if (isSelectionMode) null else onMediaClick,
                        onReplyClick = if (isSelectionMode) null else onReplyClick,
                        highlightQuery = highlightQuery,
                        isCurrentSearchResult = isCurrentSearchResult
                    )
                }
                if (selectable) {
                    SelectionContainer {
                        bubbleContent()
                    }
                } else {
                    bubbleContent()
                }
            }
        }
    }
}
/** Пузырь для медиагруппы: мозаика фото/видео, подпись и мета. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MediaGroupBubble(
    messages: List<Message>,
    sender: User?,
    availableWidth: Dp,
    modifier: Modifier = Modifier,
    isPersonalMsg: Boolean = false,
    showAvatar: Boolean = !isPersonalMsg && !messages.first().isOutgoing,
    showSenderName: Boolean = !isPersonalMsg && !messages.first().isOutgoing,
    clusterPosition: MsgBubbleClusterPosition = MsgBubbleClusterPosition.Single,
    onAvatarClick: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    onMediaClick: ((Long) -> Unit)? = null,
    highlightQuery: String? = null,
    isCurrentSearchResult: Boolean = false,
    selectable: Boolean = false,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false
) {
    val lastMsg = messages.last()
    val isOutgoing = lastMsg.isOutgoing
    val caption = messages.firstNotNullOfOrNull { it.caption?.ifBlank { null } }
    val hasCaption = !caption.isNullOrBlank()
    val baseContainerColor = if (isOutgoing) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.primaryContainer
    }
    val containerColor = if (highlightQuery != null || isCurrentSearchResult) {
        val activeTint = lerp(
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.tertiary,
            0.18f
        )
        val animated by animateColorAsState(
            targetValue = if (isCurrentSearchResult) {
                lerp(baseContainerColor, activeTint, 0.65f)
            } else {
                baseContainerColor
            },
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow
            ),
            label = "mediaGroupContainerColor"
        )
        animated
    } else {
        baseContainerColor
    }
    val contentColor = if (isOutgoing) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onPrimaryContainer
    }
    val metaColor = visualMediaMetaColor(containerColor, contentColor)
    val bubbleShape = remember(isOutgoing, clusterPosition) {
        msgBubbleShape(isOutgoing = isOutgoing, position = clusterPosition, showChrome = true)
    }
    val maxBubbleWidth = availableWidth * 0.75f

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.Start
    ) {
        SelectionCheckIndicator(
            visible = isSelectionMode,
            selected = isSelected,
            modifier = Modifier.align(Alignment.CenterVertically)
        )
        if (isOutgoing) {
            Spacer(modifier = Modifier.weight(1f))
        }
        if (!isPersonalMsg && !isOutgoing) {
            Box(
                modifier = Modifier.width(40.dp),
                contentAlignment = Alignment.BottomStart
            ) {
                if (showAvatar) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .then(
                                if (onAvatarClick != null && !isSelectionMode) Modifier.clickable(onClick = onAvatarClick)
                                else Modifier
                            )
                    ) {
                        UserAvatar(
                            user = sender,
                            modifier = Modifier.fillMaxSize(),
                            fallbackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
        }

        Column(
            modifier = Modifier.widthIn(max = maxBubbleWidth),
            horizontalAlignment = if (isOutgoing) Alignment.End else Alignment.Start
        ) {
            if (showSenderName) {
                SenderNameBadge(sender = sender)
            }

            Box(
                modifier = Modifier
                    .clip(bubbleShape)
                    .background(containerColor)
                    .border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.10f),
                        shape = bubbleShape
                    )
                    .then(
                        if (onClick != null || onLongClick != null) {
                            Modifier.combinedClickable(
                                onClick = { onClick?.invoke() },
                                onLongClick = onLongClick
                            )
                        } else Modifier
                    )
            ) {
                Column(modifier = Modifier.wrapContentWidth()) {
                    MediaGroupGrid(
                        messages = messages,
                        onMediaClick = if (isSelectionMode) null else onMediaClick
                    )
                    if (hasCaption) {
                        val captionContent: @Composable () -> Unit = {
                            MediaCaptionFooter(
                                msg = lastMsg,
                                text = caption.orEmpty(),
                                textColor = contentColor,
                                metaColor = metaColor,
                                highlightQuery = highlightQuery,
                                isCurrentSearchResult = isCurrentSearchResult
                            )
                        }
                        if (selectable) {
                            SelectionContainer {
                                captionContent()
                            }
                        } else {
                            captionContent()
                        }
                    } else {
                        MediaMetaFooter(
                            msg = lastMsg,
                            metaColor = metaColor
                        )
                    }
                }
            }
        }
    }
}

/** Небольшой бейдж с именем отправителя для групповых чатов. */
@Composable
private fun SenderNameBadge(sender: User?) {
    Spacer(modifier = Modifier.height(6.dp))
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.20f))
    ) {
        DisableSelection {
            Text(
                text = sender.displayName(),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 4.dp)
            )
        }
    }
    Spacer(modifier = Modifier.height(4.dp))
}

/** Собирает содержимое пузыря: reply, основной контент и метаданные. */
@Composable
private fun MessageBubbleContent(
    msg: Message,
    replyToMessage: Message?,
    replySender: User?,
    showChrome: Boolean,
    showMediaMetaOverlay: Boolean,
    bodyHorizontalPadding: Dp,
    bodyTopPadding: Dp,
    containerColor: Color,
    contentColor: Color,
    metaColor: Color,
    mediaShape: RoundedCornerShape,
    voicePlaybackState: VoiceMessagePlaybackState?,
    videoNotePlaybackState: VideoNotePlaybackState?,
    sendStatus: SendStatus? = null,
    onMediaClick: (() -> Unit)? = null,
    onReplyClick: (() -> Unit)? = null,
    highlightQuery: String? = null,
    isCurrentSearchResult: Boolean = false
) {
    val replyPadding = Modifier.padding(
        start = if (showChrome) 12.dp else 4.dp,
        end = if (showChrome) 12.dp else 4.dp,
        top = if (showChrome) 9.dp else 2.dp
    )

    if (msg.replyMsgId != null) {
        ReplyAwareBubbleLayout(
            reply = {
                ReplyPreview(
                    replyMessage = replyToMessage,
                    replySender = replySender,
                    isOutgoing = msg.isOutgoing,
                    onClick = onReplyClick,
                    modifier = replyPadding
                )
            },
            body = {
                BubbleBodyContent(
                    msg = msg,
                    showChrome = showChrome,
                    showMediaMetaOverlay = showMediaMetaOverlay,
                    bodyHorizontalPadding = bodyHorizontalPadding,
                    bodyTopPadding = bodyTopPadding,
                    containerColor = containerColor,
                    contentColor = contentColor,
                    metaColor = metaColor,
                    mediaShape = mediaShape,
                    voicePlaybackState = voicePlaybackState,
                    videoNotePlaybackState = videoNotePlaybackState,
                    sendStatus = sendStatus,
                    onMediaClick = onMediaClick,
                    highlightQuery = highlightQuery,
                    isCurrentSearchResult = isCurrentSearchResult
                )
            }
        )
    } else {
        BubbleBodyContent(
            msg = msg,
            showChrome = showChrome,
            showMediaMetaOverlay = showMediaMetaOverlay,
            bodyHorizontalPadding = bodyHorizontalPadding,
            bodyTopPadding = bodyTopPadding,
            containerColor = containerColor,
            contentColor = contentColor,
            metaColor = metaColor,
            mediaShape = mediaShape,
            voicePlaybackState = voicePlaybackState,
            videoNotePlaybackState = videoNotePlaybackState,
            sendStatus = sendStatus,
            onMediaClick = onMediaClick,
            highlightQuery = highlightQuery,
            isCurrentSearchResult = isCurrentSearchResult
        )
    }
}

/** Раскладывает reply-превью и тело сообщения в один пузырь фиксированной ширины. */
@Composable
private fun ReplyAwareBubbleLayout(
    reply: @Composable () -> Unit,
    body: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    Layout(
        modifier = modifier,
        content = {
            reply()
            body()
        }
    ) { measurables, constraints ->
        val bodyPlaceable = measurables[1].measure(constraints)
        val targetWidth = bodyPlaceable.width.coerceIn(constraints.minWidth, constraints.maxWidth)
        val replyPlaceable = measurables[0].measure(
            constraints.copy(
                minWidth = targetWidth,
                maxWidth = targetWidth
            )
        )
        val spacing = 4.dp.roundToPx()
        val width = max(replyPlaceable.width, bodyPlaceable.width)
        val height = replyPlaceable.height + spacing + bodyPlaceable.height

        layout(width, height) {
            replyPlaceable.placeRelative(0, 0)
            bodyPlaceable.placeRelative(0, replyPlaceable.height + spacing)
        }
    }
}

/** Вычисляет визуальное представление сообщения по его типу. */
@Composable
private fun BubbleBodyContent(
    msg: Message,
    showChrome: Boolean,
    showMediaMetaOverlay: Boolean,
    bodyHorizontalPadding: Dp,
    bodyTopPadding: Dp,
    containerColor: Color,
    contentColor: Color,
    metaColor: Color,
    mediaShape: RoundedCornerShape,
    voicePlaybackState: VoiceMessagePlaybackState?,
    videoNotePlaybackState: VideoNotePlaybackState?,
    sendStatus: SendStatus? = null,
    onMediaClick: (() -> Unit)? = null,
    highlightQuery: String? = null,
    isCurrentSearchResult: Boolean = false
) {
    val isVisualMediaBubble = msg.type.isVisualMediaBubble()
    val hasCaption = msg.type != MessageType.TEXT && !msg.caption.isNullOrBlank()
    val showPinnedMeta = !isVisualMediaBubble &&
        !showMediaMetaOverlay &&
        msg.type != MessageType.TEXT &&
        msg.type != MessageType.VOICE &&
        msg.type != MessageType.VIDEO_NOTE

    val bodyContent: @Composable () -> Unit = {
        when (msg.type) {
            MessageType.TEXT -> {
                msg.text?.takeIf { it.isNotBlank() }?.let {
                    MessageTextWithPinnedMeta(
                        text = it,
                        msg = msg,
                        textColor = contentColor,
                        metaColor = metaColor,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                            fontSize = 16.sp,
                            lineHeight = 22.sp
                        ),
                        minHeight = 0.dp,
                        sendStatus = sendStatus,
                        highlightQuery = highlightQuery,
                        isCurrentSearchResult = isCurrentSearchResult,
                        modifier = Modifier.padding(
                            start = bodyHorizontalPadding,
                            end = bodyHorizontalPadding,
                            top = bodyTopPadding
                        )
                    )
                }
            }

            MessageType.PHOTO -> VisualMediaBubbleLayout(
                msg = msg,
                showChrome = showChrome,
                bubbleColor = containerColor,
                contentColor = contentColor,
                highlightQuery = highlightQuery,
                isCurrentSearchResult = isCurrentSearchResult,
                media = {
                    MediaMessage(
                        msg = msg,
                        icon = Icons.Default.Image,
                        label = "Photo",
                        shape = mediaShape,
                        showMetaOverlay = false,
                        onClick = onMediaClick
                    )
                }
            )

            MessageType.VIDEO,
            MessageType.ANIMATION -> VisualMediaBubbleLayout(
                msg = msg,
                showChrome = showChrome,
                bubbleColor = containerColor,
                contentColor = contentColor,
                highlightQuery = highlightQuery,
                isCurrentSearchResult = isCurrentSearchResult,
                media = {
                    VideoMessage(
                        msg = msg,
                        label = if (msg.type == MessageType.ANIMATION) "GIF" else "Video",
                        shape = mediaShape,
                        showMetaOverlay = false,
                        onClick = onMediaClick
                    )
                }
            )

            MessageType.VIDEO_NOTE -> VideoNoteMessage(
                msg = msg,
                playbackState = videoNotePlaybackState
            )

            MessageType.AUDIO -> AudioMessage(
                msg = msg,
                modifier = Modifier.padding(horizontal = MsgBubbleTokens.AttachmentBubblePadding)
            )

            MessageType.VOICE -> VoiceMessage(
                msg = msg,
                playbackState = voicePlaybackState,
                modifier = Modifier.padding(
                    horizontal = MsgBubbleTokens.AttachmentBubblePadding,
                    vertical = MsgBubbleTokens.BubbleVerticalPadding
                )
            )

            MessageType.DOCUMENT -> DocumentMessage(
                msg = msg,
                modifier = Modifier.padding(horizontal = MsgBubbleTokens.AttachmentBubblePadding)
            )

            MessageType.STICKER,
            MessageType.ANIMATED_STICKER,
            MessageType.VIDEO_STICKER -> StickerMessage(msg)

            MessageType.CONTACT -> ContactMessage(
                msg = msg,
                modifier = Modifier.padding(horizontal = MsgBubbleTokens.AttachmentBubblePadding)
            )

            MessageType.LOCATION -> LocationMessage(msg)
        }

        if (!isVisualMediaBubble && msg.type != MessageType.TEXT && hasCaption) {
            Spacer(modifier = Modifier.height(MsgBubbleTokens.CaptionTopSpacing))
            CaptionTextBlock(
                text = msg.caption,
                textColor = if (showChrome) contentColor else MaterialTheme.colorScheme.onSurface,
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 15.sp,
                    lineHeight = 20.sp
                ),
                highlightQuery = highlightQuery,
                isCurrentSearchResult = isCurrentSearchResult,
                modifier = Modifier.padding(
                    start = bodyHorizontalPadding,
                    end = bodyHorizontalPadding
                )
            )
        }
        if (showPinnedMeta && msg.caption.isNullOrBlank()) {
            Spacer(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(MsgBubbleTokens.AttachmentBottomReserve)
            )
        }
    }

    if (showPinnedMeta) {
        BubbleMetaAnchoredBox(
            msg = msg,
            metaColor = metaColor,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.wrapContentWidth()) {
                bodyContent()
            }
        }
    } else {
        Column(modifier = Modifier.wrapContentWidth()) {
            bodyContent()
        }
    }
}

@Composable
private fun VisualMediaBubbleLayout(
    msg: Message,
    showChrome: Boolean,
    bubbleColor: Color,
    contentColor: Color,
    highlightQuery: String? = null,
    isCurrentSearchResult: Boolean = false,
    media: @Composable () -> Unit
) {
    val hasCaption = !msg.caption.isNullOrBlank()

    Column(modifier = Modifier.wrapContentWidth()) {
        media()
        when {
            hasCaption -> {
                MediaCaptionFooter(
                    msg = msg,
                    text = msg.caption.orEmpty(),
                    textColor = contentColor,
                    metaColor = visualMediaMetaColor(bubbleColor, contentColor),
                    highlightQuery = highlightQuery,
                    isCurrentSearchResult = isCurrentSearchResult
                )
            }

            showChrome -> {
                MediaMetaFooter(
                    msg = msg,
                    metaColor = visualMediaMetaColor(bubbleColor, contentColor)
                )
            }

            else -> {
                Spacer(modifier = Modifier.height(MsgBubbleTokens.VisualMediaMetaGap))
                Box(modifier = Modifier.fillMaxWidth()) {
                    DetachedMediaMetaPill(
                        msg = msg,
                        backgroundColor = bubbleColor,
                        contentColor = visualMediaMetaColor(bubbleColor, contentColor),
                        modifier = Modifier.align(Alignment.CenterEnd)
                    )
                }
            }
        }
    }
}

@Composable
private fun MediaMetaFooter(
    msg: Message,
    metaColor: Color,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = MsgBubbleTokens.VisualMediaFooterMinHeight)
    ) {
        Text(
            text = formatMessageTime(msg.timestamp),
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium
            ),
            color = metaColor,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(
                    top = MsgBubbleTokens.VisualMediaFooterTopPadding,
                    end = MsgBubbleTokens.VisualMediaFooterMetaEnd,
                    bottom = MsgBubbleTokens.VisualMediaFooterMetaBottom
                )
        )
    }
}

private val MESSAGE_ENTITY_REGEX = Regex(
    pattern = "(https?://[^\\s<>()]+|www\\.[^\\s<>()]+|t\\.me/[A-Za-z0-9_/+\\-]+|@[A-Za-z0-9_]{3,32}|#[\\p{L}\\p{N}_]{2,64})",
    option = RegexOption.IGNORE_CASE
)

/** Собирает `AnnotatedString` с подсветкой поиска и кликабельными ссылками, `@username` и `#хэштегами`. */
@Composable
private fun rememberRichMessageText(
    text: String,
    highlightQuery: String?,
    isCurrentSearchResult: Boolean,
    defaultColor: Color
): AnnotatedString {
    val activeHighlightBg = MaterialTheme.colorScheme.primary
    val activeHighlightFg = MaterialTheme.colorScheme.onPrimary
    val inactiveHighlightBg = MaterialTheme.colorScheme.primary.copy(alpha = 0.24f)
    val linkColor = MaterialTheme.colorScheme.primary
    val uriHandler = LocalUriHandler.current
    val onHashtagClick = LocalMessageHashtagClick.current

    return remember(
        text,
        highlightQuery,
        isCurrentSearchResult,
        defaultColor,
        activeHighlightBg,
        activeHighlightFg,
        inactiveHighlightBg,
        linkColor,
        uriHandler,
        onHashtagClick
    ) {
        buildRichMessageAnnotatedString(
            text = text,
            query = highlightQuery,
            isCurrent = isCurrentSearchResult,
            defaultColor = defaultColor,
            activeHighlightBg = activeHighlightBg,
            activeHighlightFg = activeHighlightFg,
            inactiveHighlightBg = inactiveHighlightBg,
            linkColor = linkColor,
            onUrlClick = { url -> runCatching { uriHandler.openUri(url) } },
            onTagClick = onHashtagClick
        )
    }
}

private fun buildRichMessageAnnotatedString(
    text: String,
    query: String?,
    isCurrent: Boolean,
    defaultColor: Color,
    activeHighlightBg: Color,
    activeHighlightFg: Color,
    inactiveHighlightBg: Color,
    linkColor: Color,
    onUrlClick: (String) -> Unit,
    onTagClick: ((String) -> Unit)?
): AnnotatedString {
    val hasQuery = !query.isNullOrBlank() && text.contains(query, ignoreCase = true)
    val entityMatches = MESSAGE_ENTITY_REGEX.findAll(text).toList()
    if (!hasQuery && entityMatches.isEmpty()) {
        return AnnotatedString(text)
    }

    val highlightBackground = if (isCurrent) activeHighlightBg else inactiveHighlightBg
    val highlightTextColor = if (isCurrent) activeHighlightFg else defaultColor

    return buildAnnotatedString {
        append(text)

        entityMatches.forEach { match ->
            val raw = match.value
            val start = match.range.first
            val end = match.range.last + 1
            when {
                raw.startsWith("@") -> {
                    val username = raw.removePrefix("@")
                    val url = "https://t.me/$username"
                    addLink(
                        clickable = LinkAnnotation.Clickable(
                            tag = "mention",
                            styles = TextLinkStyles(
                                style = SpanStyle(color = linkColor)
                            ),
                            linkInteractionListener = { onUrlClick(url) }
                        ),
                        start = start,
                        end = end
                    )
                }
                raw.startsWith("#") -> {
                    if (onTagClick != null) {
                        addLink(
                            clickable = LinkAnnotation.Clickable(
                                tag = "hashtag",
                                styles = TextLinkStyles(
                                    style = SpanStyle(color = linkColor)
                                ),
                                linkInteractionListener = { onTagClick(raw) }
                            ),
                            start = start,
                            end = end
                        )
                    } else {
                        addStyle(SpanStyle(color = linkColor), start, end)
                    }
                }
                else -> {
                    val normalizedUrl = if (
                        raw.startsWith("http://", ignoreCase = true) ||
                        raw.startsWith("https://", ignoreCase = true)
                    ) raw else "https://$raw"
                    addLink(
                        clickable = LinkAnnotation.Clickable(
                            tag = "url",
                            styles = TextLinkStyles(
                                style = SpanStyle(
                                    color = linkColor,
                                    textDecoration = TextDecoration.Underline
                                )
                            ),
                            linkInteractionListener = { onUrlClick(normalizedUrl) }
                        ),
                        start = start,
                        end = end
                    )
                }
            }
        }

        if (hasQuery) {
            val needle = query!!
            var startIndex = 0
            while (startIndex < text.length) {
                val matchIndex = text.indexOf(needle, startIndex, ignoreCase = true)
                if (matchIndex == -1) break
                val matchEnd = (matchIndex + needle.length).coerceAtMost(text.length)
                if (matchEnd <= matchIndex) break
                addStyle(
                    SpanStyle(
                        background = highlightBackground,
                        color = highlightTextColor,
                        fontWeight = FontWeight.SemiBold
                    ),
                    start = matchIndex,
                    end = matchEnd
                )
                startIndex = matchEnd
            }
        }
    }
}

@Composable
private fun CaptionTextBlock(
    text: String,
    textStyle: TextStyle,
    textColor: Color,
    highlightQuery: String? = null,
    isCurrentSearchResult: Boolean = false,
    modifier: Modifier = Modifier
) {
    val annotatedText = rememberRichMessageText(
        text = text,
        highlightQuery = highlightQuery,
        isCurrentSearchResult = isCurrentSearchResult,
        defaultColor = textColor
    )
    Text(
        text = annotatedText,
        style = textStyle,
        color = textColor,
        modifier = modifier.padding(
            end = MsgBubbleTokens.TimestampReservedWidth,
            bottom = MsgBubbleTokens.TimestampReservedHeight
        )
    )
}

@Composable
private fun MediaCaptionFooter(
    msg: Message,
    text: String,
    textColor: Color,
    metaColor: Color,
    highlightQuery: String? = null,
    isCurrentSearchResult: Boolean = false,
    modifier: Modifier = Modifier
) {
    val annotatedText = rememberRichMessageText(
        text = text,
        highlightQuery = highlightQuery,
        isCurrentSearchResult = isCurrentSearchResult,
        defaultColor = textColor
    )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = MsgBubbleTokens.VisualMediaFooterMinHeight)
            .padding(
                start = MsgBubbleTokens.VisualMediaFooterHorizontalPadding,
                end = MsgBubbleTokens.VisualMediaFooterHorizontalPadding,
                top = MsgBubbleTokens.VisualMediaFooterTopPadding
            )
    ) {
        Text(
            text = annotatedText,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 14.sp,
                lineHeight = 18.sp
            ),
            color = textColor,
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    end = MsgBubbleTokens.TimestampReservedWidth,
                    bottom = MsgBubbleTokens.VisualMediaFooterMetaBottom
                )
        )
        DisableSelection {
            Text(
                text = formatMessageTime(msg.timestamp),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium
                ),
                color = metaColor,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(
                        end = MsgBubbleTokens.VisualMediaFooterMetaEnd,
                        bottom = MsgBubbleTokens.VisualMediaFooterMetaBottom
                    )
            )
        }
    }
}

/** Рисует текст сообщения с закреплённым временем в правом нижнем углу. */
@Composable
private fun MessageTextWithPinnedMeta(
    text: String,
    msg: Message,
    textStyle: TextStyle,
    textColor: Color,
    metaColor: Color,
    minHeight: Dp = 0.dp,
    sendStatus: SendStatus? = null,
    highlightQuery: String? = null,
    isCurrentSearchResult: Boolean = false,
    modifier: Modifier = Modifier
) {
    val annotatedText = rememberRichMessageText(
        text = text,
        highlightQuery = highlightQuery,
        isCurrentSearchResult = isCurrentSearchResult,
        defaultColor = textColor
    )
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val metaLabel = remember(msg.isEdited, msg.timestamp) { buildMessageMetaLabel(msg) }
    val metaTextStyle = MaterialTheme.typography.labelSmall.copy(
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium
    )

    BoxWithConstraints(modifier = modifier) {
        val availableWidthPx = with(density) { maxWidth.roundToPx() }
        val textToMetaGapPx = with(density) { MsgBubbleTokens.InlineMetaGap.roundToPx() }
        val timestampEndPx = with(density) { MsgBubbleTokens.TimestampEnd.roundToPx() }
        val metaTextLayout = remember(metaLabel, metaTextStyle) {
            textMeasurer.measure(
                text = AnnotatedString(metaLabel),
                style = metaTextStyle
            )
        }
        val inlineMetaContentWidthPx = remember(msg.isOutgoing, sendStatus, metaTextLayout.size.width, density) {
            metaTextLayout.size.width + when {
                sendStatus != null -> with(density) { 4.dp.roundToPx() + 8.dp.roundToPx() }
                else -> 0
            }
        }
        val inlineMetaReserveWidthPx = inlineMetaContentWidthPx + textToMetaGapPx + timestampEndPx
        val inlineMetaContentHeightPx = remember(metaTextLayout.size.height, density) {
            max(metaTextLayout.size.height, with(density) { 14.dp.roundToPx() })
        }
        val baseLayout = remember(text, textStyle, availableWidthPx) {
            com.heofen.botgram.utils.PerfLogger.measure(
                key = "bubble.measure",
                detail = "base len=${text.length}",
                logThresholdMs = 2.5f
            ) {
                textMeasurer.measure(
                    text = AnnotatedString(text),
                    style = textStyle,
                    constraints = Constraints(maxWidth = availableWidthPx)
                )
            }
        }
        val baseLastLineWidthPx = remember(baseLayout) {
            val lastLineIndex = baseLayout.lineCount - 1
            baseLayout.getLineRight(lastLineIndex) - baseLayout.getLineLeft(lastLineIndex)
        }
        val inlineBubbleWidthPx = remember(baseLayout, baseLastLineWidthPx, inlineMetaReserveWidthPx) {
            max(
                baseLayout.size.width,
                ceil(baseLastLineWidthPx + inlineMetaReserveWidthPx).toInt()
            )
        }
        val inlineTextLayout = remember(text, textStyle, inlineBubbleWidthPx, baseLayout) {
            if (inlineBubbleWidthPx == baseLayout.size.width) {
                baseLayout
            } else {
                com.heofen.botgram.utils.PerfLogger.measure(
                    key = "bubble.measure",
                    detail = "inline len=${text.length}",
                    logThresholdMs = 2.5f
                ) {
                    textMeasurer.measure(
                        text = AnnotatedString(text),
                        style = textStyle,
                        constraints = Constraints(maxWidth = inlineBubbleWidthPx)
                    )
                }
            }
        }
        val inlineLastLineWidthPx = remember(inlineTextLayout) {
            val lastLineIndex = inlineTextLayout.lineCount - 1
            inlineTextLayout.getLineRight(lastLineIndex) - inlineTextLayout.getLineLeft(lastLineIndex)
        }
        val inlineLastLineBottomPx = remember(inlineTextLayout) {
            val lastLineIndex = inlineTextLayout.lineCount - 1
            ceil(inlineTextLayout.getLineBottom(lastLineIndex)).toInt()
        }
        val canInlineMeta = remember(text, inlineBubbleWidthPx, availableWidthPx, inlineLastLineWidthPx) {
            if (text.isBlank() || text.endsWith('\n')) {
                false
            } else {
                inlineBubbleWidthPx <= availableWidthPx &&
                    ceil(inlineLastLineWidthPx + inlineMetaReserveWidthPx).toInt() <= inlineBubbleWidthPx
            }
        }
        val inlineBubbleWidthDp = with(density) { inlineBubbleWidthPx.toDp() }
        val inlineMetaXOffsetPx = inlineBubbleWidthPx - inlineMetaContentWidthPx - timestampEndPx
        val inlineMetaYOffsetPx = max(0, inlineLastLineBottomPx - inlineMetaContentHeightPx)
        val inlineBottomInset = if (inlineTextLayout.lineCount > 1) {
            MsgBubbleTokens.TimestampBottom
        } else {
            MsgBubbleTokens.SingleLineBottomInset
        }

        if (canInlineMeta) {
            Box(
                modifier = Modifier
                    .width(inlineBubbleWidthDp)
                    .defaultMinSize(minHeight = minHeight)
                    .padding(bottom = inlineBottomInset)
            ) {
                Text(
                    text = annotatedText,
                    style = textStyle,
                    color = textColor,
                    modifier = Modifier.fillMaxWidth()
                )
                MessageMetaContent(
                    msg = msg,
                    color = metaColor,
                    sendStatus = sendStatus,
                    modifier = Modifier.offset {
                        IntOffset(
                            x = inlineMetaXOffsetPx,
                            y = inlineMetaYOffsetPx
                        )
                    }
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .defaultMinSize(minHeight = minHeight)
                    .widthIn(max = maxWidth)
            ) {
                Text(
                    text = annotatedText,
                    style = textStyle,
                    color = textColor
                )
                Spacer(modifier = Modifier.height(2.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            end = MsgBubbleTokens.TimestampEnd,
                            bottom = MsgBubbleTokens.TimestampBottom
                        )
                ) {
                    MessageMetaContent(
                        msg = msg,
                        color = metaColor,
                        sendStatus = sendStatus,
                        modifier = Modifier.align(Alignment.CenterEnd)
                    )
                }
            }
        }
    }
}

@Composable
private fun BubbleMetaAnchoredBox(
    msg: Message,
    metaColor: Color,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    Box(modifier = modifier) {
        content()
        MessageMetaContent(
            msg = msg,
            color = metaColor,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(
                    end = MsgBubbleTokens.TimestampEnd,
                    bottom = MsgBubbleTokens.TimestampBottom
                )
        )
    }
}

/** Собирает подпись времени и признака редактирования. */
private fun buildMessageMetaLabel(msg: Message): String {
    val formattedDate = formatMessageTime(msg.timestamp)
    return if (msg.isEdited) "edited $formattedDate" else formattedDate
}

/** Отрисовывает компактный блок времени и статуса отправки. */
@Composable
internal fun MessageMetaContent(
    msg: Message,
    color: Color,
    sendStatus: SendStatus? = null,
    modifier: Modifier = Modifier
) {
    val metaLabel = remember(msg.isEdited, msg.timestamp) { buildMessageMetaLabel(msg) }

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (sendStatus != null) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(
                        when (sendStatus) {
                            SendStatus.SENDING -> Color(0xFFFFB800)
                            SendStatus.FAILED -> Color(0xFFE53935)
                        }
                    )
            )
            Spacer(modifier = Modifier.width(4.dp))
        }

        DisableSelection {
            Text(
                text = metaLabel,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.End,
                color = color
            )
        }
    }
}

/** Бейдж метаданных поверх визуального медиа. */
@Composable
internal fun MediaMetaBadge(
    msg: Message,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0x99353535))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically
    ) {
        DisableSelection {
            Text(
                text = formatMessageTime(msg.timestamp),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = Color.White
            )
        }
    }
}

@Composable
private fun DetachedMediaMetaPill(
    msg: Message,
    backgroundColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier
) {
    DisableSelection {
        Text(
            text = formatMessageTime(msg.timestamp),
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium
            ),
            color = contentColor,
            modifier = modifier
                .clip(RoundedCornerShape(MsgBubbleTokens.VisualMediaMetaCornerRadius))
                .background(backgroundColor)
                .padding(
                    horizontal = MsgBubbleTokens.VisualMediaMetaHorizontalPadding,
                    vertical = MsgBubbleTokens.VisualMediaMetaVerticalPadding
                )
        )
    }
}

/** Превью сообщения, на которое сделан ответ. */
@Composable
private fun ReplyPreview(
    replyMessage: Message?,
    replySender: User?,
    isOutgoing: Boolean,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val accentColor = if (isOutgoing) {
        MaterialTheme.colorScheme.secondary
    } else {
        MaterialTheme.colorScheme.primary
    }
    val highlightColor = if (isOutgoing) {
        MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.10f)
    } else {
        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.10f)
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(highlightColor)
            .then(
                if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
            )
            .padding(start = 8.dp, end = 8.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(2.dp)
                .height(30.dp)
                .clip(RoundedCornerShape(50.dp))
                .background(accentColor)
        )
        Spacer(modifier = Modifier.width(6.dp))
        DisableSelection {
            Column(
                verticalArrangement = Arrangement.spacedBy(1.dp)
            ) {
                Text(
                    text = replySender.displayName(defaultName = "Reply"),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = accentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = replyMessage.replyPreviewText(),
                    style = MaterialTheme.typography.bodySmall.copy(
                        lineHeight = 16.sp
                    ),
                    color = if (isOutgoing) {
                        MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.78f)
                    } else {
                        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f)
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/** Вычисляет форму пузыря в зависимости от направления и позиции в кластере. */
private fun msgBubbleShape(
    isOutgoing: Boolean,
    position: MsgBubbleClusterPosition,
    showChrome: Boolean
): RoundedCornerShape {
    if (!showChrome) return RoundedCornerShape(0.dp)
    return RoundedCornerShape(MsgBubbleTokens.BubbleCornerRadius)
}

/** Подбирает форму вложенного медиа с учётом текста сверху и снизу. */
private fun mediaContentShape(
    hasContentAbove: Boolean,
    hasContentBelow: Boolean
): RoundedCornerShape {
    val large = 12.dp
    val inner = 3.dp
    return RoundedCornerShape(
        topStart = if (hasContentAbove) inner else large,
        topEnd = if (hasContentAbove) inner else large,
        bottomEnd = if (hasContentBelow) inner else large,
        bottomStart = if (hasContentBelow) inner else large
    )
}

/** Определяет, нужно ли рисовать отдельный хромированный пузырь для типа сообщения. */
private fun MessageType.isDetachedBubble(): Boolean =
    this == MessageType.STICKER ||
        this == MessageType.ANIMATED_STICKER ||
        this == MessageType.VIDEO_STICKER ||
        this == MessageType.VIDEO_NOTE

/** Определяет, относится ли сообщение к стикерам. */
private fun MessageType.isStickerType(): Boolean =
    this == MessageType.STICKER ||
        this == MessageType.ANIMATED_STICKER ||
        this == MessageType.VIDEO_STICKER

/** Определяет, использует ли сообщение медиа-пузырь расширенного формата. */
private fun MessageType.isRichMediaBubble(): Boolean =
    this == MessageType.PHOTO ||
        this == MessageType.VIDEO ||
        this == MessageType.ANIMATION ||
        this == MessageType.LOCATION

/** Определяет, относится ли сообщение к визуальным медиа для overlay-метаданных. */
private fun MessageType.isVisualMediaBubble(): Boolean =
    this == MessageType.PHOTO ||
        this == MessageType.VIDEO ||
        this == MessageType.ANIMATION

private val MESSAGE_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

/** Форматирует время сообщения для UI. */
private fun formatMessageTime(timestamp: Long): String {
    val instant = Instant.ofEpochMilli(timestamp)
    val dateTime = LocalDateTime.ofInstant(instant, ZoneId.systemDefault())
    return MESSAGE_TIME_FORMATTER.format(dateTime)
}

private fun visualMediaMetaColor(
    bubbleColor: Color,
    contentColor: Color
): Color = if (bubbleColor.luminance() > 0.60f) {
    contentColor.copy(alpha = 0.45f)
} else {
    Color.White.copy(alpha = 0.82f)
}

/** Возвращает отображаемое имя пользователя с fallback-значением. */
fun User?.displayName(defaultName: String = "Unknown"): String =
    listOfNotNull(this?.firstName, this?.lastName)
        .joinToString(" ")
        .ifBlank { defaultName }

/** Возвращает короткий текст для превью сообщения в блоке ответа. */
fun Message?.replyPreviewText(): String =
    when (this?.type) {
        null -> "Original message"
        MessageType.TEXT -> this.text?.ifBlank { "Message" } ?: "Message"
        MessageType.PHOTO -> this.caption?.ifBlank { "Photo" } ?: "Photo"
        MessageType.VIDEO -> this.caption?.ifBlank { "Video" } ?: "Video"
        MessageType.ANIMATION -> this.caption?.ifBlank { "GIF" } ?: "GIF"
        MessageType.AUDIO -> this.fileName ?: "Audio"
        MessageType.VOICE -> "Voice message"
        MessageType.VIDEO_NOTE -> "Video note"
        MessageType.DOCUMENT -> this.fileName ?: "Document"
        MessageType.STICKER,
        MessageType.ANIMATED_STICKER,
        MessageType.VIDEO_STICKER -> "Sticker"
        MessageType.CONTACT -> this.text ?: "Contact"
        MessageType.LOCATION -> "Location"
    }

@Composable
@Preview
fun MsgBubblePreview() {
    val msg = Message(
        messageId = 1,
        chatId = 123456L,
        topicId = null,
        senderId = 789012L,
        type = MessageType.TEXT,
        timestamp = 1734357600000L,
        text = "Привет! Как дела?",
        caption = null,
        replyMsgId = null,
        replyMsgTopicId = null,
        fileName = null,
        fileExtension = null,
        fileId = null,
        fileUniqueId = null,
        fileLocalPath = null,
        fileSize = null,
        width = null,
        height = null,
        duration = null,
        thumbnailFileId = null,
        latitude = null,
        longitude = null,
        isEdited = false,
        editedAt = null,
        mediaGroupId = null,
        readStatus = true,
        isOutgoing = false
    )
    val user = User(
        id = 1,
        firstName = "Геннадий",
        lastName = null,
        username = null,
        languageCode = null,
        bio = null,
        avatarFileId = null,
        avatarFileUniqueId = null,
        avatarLocalPath = null
    )

    BotgramTheme {
        MsgBubble(msg = msg, sender = user, availableWidth = 360.dp)
    }
}
