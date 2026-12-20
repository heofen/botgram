package com.heofen.botgram.ui.screens.group

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.paging.filter
import androidx.paging.insertHeaderItem
import androidx.paging.insertSeparators
import androidx.paging.map
import com.heofen.botgram.data.local.ActiveChatTracker
import com.heofen.botgram.data.remote.OutgoingVisualMedia
import com.heofen.botgram.data.repository.ChatRepository
import com.heofen.botgram.data.repository.MessageRepository
import com.heofen.botgram.data.repository.UserRepository
import com.heofen.botgram.database.tables.Chat
import com.heofen.botgram.database.tables.Message
import com.heofen.botgram.database.tables.User
import com.heofen.botgram.MessageType
import com.heofen.botgram.ui.components.MsgBubbleClusterPosition
import com.heofen.botgram.ui.components.SendStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

/** Элемент списка сообщений для UI (сообщение или заголовок с датой). */
@androidx.compose.runtime.Immutable
sealed class MessageUiModel {
    @androidx.compose.runtime.Immutable
    data class MessageItem(
        val message: Message,
        val sender: User?,
        val replyToMessage: Message?,
        val replySender: User?,
        val sendStatus: SendStatus? = null,
        val mediaGroupMessages: List<Message>? = null
    ) : MessageUiModel() {
        val messageId: Long get() = message.messageId
        val chatId: Long get() = message.chatId
    }

    @androidx.compose.runtime.Immutable
    data class DateHeader(
        val date: LocalDate,
        val timestamp: Long
    ) : MessageUiModel() {
        val epochDay: Long get() = date.toEpochDay()
    }
}

/** Оптимистичное сообщение в процессе отправки или с ошибкой. */
@androidx.compose.runtime.Immutable
data class PendingMessageEntry(
    val localId: String,
    val message: Message,
    val status: SendStatus
)

/** Состояние экрана переписки. */
@androidx.compose.runtime.Immutable
data class GroupUiState(
    val chat: Chat? = null,
    val isLoading: Boolean = true,
    val messageText: String = "",
    val replyToMessageId: Long? = null,
    val replyMessage: Message? = null,
    val replySender: User? = null,
    val editingMessage: Message? = null,
    val pinnedMessage: Message? = null,
    val pendingMedia: List<ComposerMediaItem> = emptyList()
)

/** Медиафайл, выбранный пользователем перед отправкой. */
@androidx.compose.runtime.Immutable
data class ComposerMediaItem(
    val localPath: String,
    val mimeType: String,
    val fileName: String
)

/** ViewModel экрана переписки: загрузка истории, отправка сообщений и удаление. */
class GroupViewModel(
    val chatId: Long,
    private val chatRepository: ChatRepository,
    private val messageRepository: MessageRepository,
    private val userRepository: UserRepository,
    val activeChatTracker: ActiveChatTracker
) : ViewModel() {
    private val mediaLoadRequested = java.util.concurrent.ConcurrentHashMap.newKeySet<Pair<Long, Long>>()
    private val userAvatarLoadRequested = java.util.concurrent.ConcurrentHashMap.newKeySet<Long>()
    private val replyMessageCache = java.util.concurrent.ConcurrentHashMap<Long, Message>()
    private val mediaGroupCache = java.util.concurrent.ConcurrentHashMap<String, List<Message>>()
    private val userCache = java.util.concurrent.ConcurrentHashMap<Long, User>()
    @Volatile
    private var repliesPreloaded = false
    private var chatAvatarLoadRequested = false
    private var chatInfoRefreshRequested = false
    private var tempMessageIdCounter = -1L
    val allChats: Flow<List<com.heofen.botgram.database.tables.ChatListItem>> = chatRepository.getAllChats()
    private val _sendingMessages = MutableStateFlow<List<PendingMessageEntry>>(emptyList())
    val sendingMessages: StateFlow<List<PendingMessageEntry>> = _sendingMessages.asStateFlow()

    private val _users = MutableStateFlow<Map<Long, User>>(emptyMap())
    val users: StateFlow<Map<Long, User>> = _users.asStateFlow()

    private val _isSearchActive = MutableStateFlow(false)
    val isSearchActive: StateFlow<Boolean> = _isSearchActive.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _searchResults = MutableStateFlow<List<Message>>(emptyList())
    val searchResults: StateFlow<List<Message>> = _searchResults.asStateFlow()

    private val _currentSearchIndex = MutableStateFlow(0)
    val currentSearchIndex: StateFlow<Int> = _currentSearchIndex.asStateFlow()

    private var searchJob: Job? = null

    val messagesFlow: Flow<PagingData<MessageUiModel>> = Pager<Int, Message>(
        config = PagingConfig(
            pageSize = 40,
            initialLoadSize = 40,
            prefetchDistance = 20,
            enablePlaceholders = false
        ),
        pagingSourceFactory = { messageRepository.getChatMessagesPaging(chatId) }
    ).flow
    .map { pagingData: PagingData<Message> ->
        if (!repliesPreloaded) {
            repliesPreloaded = true
            com.heofen.botgram.utils.PerfLogger.measureSuspend(
                key = "db.replyPreload",
                logThresholdMs = 10f
            ) {
                messageRepository.getReplyTargetsForChat(chatId).forEach { target ->
                    replyMessageCache[target.messageId] = target
                }
            }
        }

        val mappedData = pagingData.map { message: Message ->
            replyMessageCache[message.messageId] = message
            com.heofen.botgram.utils.PerfLogger.measureSuspend(
                key = "msg.map",
                detail = "id=${message.messageId} type=${message.type}",
                logThresholdMs = 8f
            ) {
                val sender = message.senderId?.let { userId ->
                    val cached = userCache[userId] ?: _users.value[userId]
                    val user = cached ?: com.heofen.botgram.utils.PerfLogger.measureSuspend(
                        key = "db.user",
                        logThresholdMs = 5f
                    ) {
                        userRepository.getById(userId)?.also { userCache[userId] = it }
                    }
                    if (userAvatarLoadRequested.add(userId)) {
                        viewModelScope.launch(Dispatchers.IO) {
                            userRepository.loadAvatarIfMissing(userId)
                            val updated = userRepository.getById(userId)
                            if (updated != null && updated != userCache[userId]) {
                                userCache[userId] = updated
                                _users.update { it + (userId to updated) }
                            }
                        }
                    }
                    user
                }

                val replyTo = message.replyMsgId?.let { replyId ->
                    replyMessageCache[replyId] ?: com.heofen.botgram.utils.PerfLogger.measureSuspend(
                        key = "db.reply",
                        logThresholdMs = 5f
                    ) {
                        messageRepository.getMessage(chatId, replyId)?.also {
                            replyMessageCache[replyId] = it
                        }
                    }
                }
                val replySender = replyTo?.senderId?.let { userId ->
                    userCache[userId] ?: _users.value[userId] ?: com.heofen.botgram.utils.PerfLogger.measureSuspend(
                        key = "db.user",
                        logThresholdMs = 5f
                    ) {
                        userRepository.getById(userId)?.also { userCache[userId] = it }
                    }
                }

                val mediaGroupMessages = message.mediaGroupId?.let { groupId ->
                    val list = mediaGroupCache[groupId] ?: com.heofen.botgram.utils.PerfLogger.measureSuspend(
                        key = "db.mediaGroup",
                        logThresholdMs = 5f
                    ) {
                        messageRepository.getMediaGroupList(groupId).also {
                            mediaGroupCache[groupId] = it
                        }
                    }
                    if (list.size > 1) list else null
                }

                val key = message.chatId to message.messageId
                if (mediaLoadRequested.add(key)) {
                    viewModelScope.launch(Dispatchers.IO) {
                        messageRepository.ensureMediaDownloaded(message)
                    }
                }

                MessageUiModel.MessageItem(
                    message = message,
                    sender = sender,
                    replyToMessage = replyTo,
                    replySender = replySender,
                    mediaGroupMessages = mediaGroupMessages
                )
            }
        }

        val filteredData = mappedData.filter { item ->
            val mediaGroupId = item.message.mediaGroupId
            if (mediaGroupId != null && item.mediaGroupMessages != null) {
                val representativeId = item.mediaGroupMessages.lastOrNull()?.messageId
                item.message.messageId == representativeId
            } else {
                true
            }
        }

        filteredData.insertSeparators { before, after ->
            if (after == null) {
                if (before != null) {
                    val date = Instant.ofEpochMilli(before.message.timestamp)
                        .atZone(SYSTEM_ZONE_ID)
                        .toLocalDate()
                    MessageUiModel.DateHeader(date = date, timestamp = before.message.timestamp)
                } else {
                    null
                }
            } else if (before != null) {
                val beforeDay = messageDayEpochDay(before.message.timestamp)
                val afterDay = messageDayEpochDay(after.message.timestamp)
                if (beforeDay != afterDay) {
                    val date = Instant.ofEpochMilli(before.message.timestamp)
                        .atZone(SYSTEM_ZONE_ID)
                        .toLocalDate()
                    MessageUiModel.DateHeader(date = date, timestamp = before.message.timestamp)
                } else {
                    null
                }
            } else {
                null
            }
        }
    }.flowOn(Dispatchers.IO).cachedIn(viewModelScope)

    private val _uiState = MutableStateFlow(GroupUiState())
    val uiState: StateFlow<GroupUiState> = _uiState.asStateFlow()


    init {
        observeGroupData()
    }

    /** Обновляет текст в поле ввода сообщения. */
    fun onMessageChange(text: String) {
        _uiState.update { it.copy(messageText = text) }
    }

    /** Переключает режим поиска по чату. */
    fun toggleSearch(active: Boolean) {
        _isSearchActive.value = active
        if (!active) {
            _searchQuery.value = ""
            _searchResults.value = emptyList()
            _currentSearchIndex.value = 0
            searchJob?.cancel()
        }
    }

    /** Обновляет поисковый запрос и ищет сообщения с задержкой 250мс. */
    fun onSearchQueryChange(query: String) {
        _searchQuery.value = query
        searchJob?.cancel()
        if (query.isBlank()) {
            _searchResults.value = emptyList()
            _currentSearchIndex.value = 0
            return
        }
        searchJob = viewModelScope.launch {
            delay(250)
            val results = messageRepository.searchMessages(chatId, query.trim())
            _searchResults.value = results
            _currentSearchIndex.value = 0
        }
    }

    /** Переход к предыдущему (более старому) найденному сообщению (вверх по списку). */
    fun prevSearchResult() {
        val list = _searchResults.value
        if (list.isNotEmpty()) {
            _currentSearchIndex.update { (it + 1) % list.size }
        }
    }

    /** Переход к следующему (более новому) найденному сообщению (вниз по списку). */
    fun nextSearchResult() {
        val list = _searchResults.value
        if (list.isNotEmpty()) {
            _currentSearchIndex.update { if (it - 1 < 0) list.size - 1 else it - 1 }
        }
    }

    fun selectReplyMessage(message: Message) {
        viewModelScope.launch {
            val sender = message.senderId?.let { userId ->
                _users.value[userId] ?: userRepository.getById(userId)?.also { user ->
                    _users.update { it + (userId to user) }
                }
            }
            _uiState.update {
                it.copy(
                    replyToMessageId = message.messageId,
                    replyMessage = message,
                    replySender = sender,
                    editingMessage = null
                )
            }
        }
    }

    fun clearReplyMessage() {
        _uiState.update {
            it.copy(
                replyToMessageId = null,
                replyMessage = null,
                replySender = null
            )
        }
    }

    fun startEditingMessage(message: Message) {
        val initialText = if (message.type == MessageType.TEXT) {
            message.text.orEmpty()
        } else {
            message.caption.orEmpty()
        }
        _uiState.update {
            it.copy(
                editingMessage = message,
                messageText = initialText,
                replyToMessageId = null,
                replyMessage = null,
                replySender = null
            )
        }
    }

    fun cancelEditingMessage() {
        _uiState.update {
            it.copy(
                editingMessage = null,
                messageText = ""
            )
        }
    }

    fun submitEditMessage(onResult: (Boolean) -> Unit = {}) {
        val state = _uiState.value
        val target = state.editingMessage ?: return
        val newText = state.messageText.trim()
        if (target.type == MessageType.TEXT && newText.isBlank()) return

        _uiState.update { it.copy(editingMessage = null, messageText = "") }
        viewModelScope.launch {
            val updated = if (target.type == MessageType.TEXT) {
                messageRepository.editMessageText(target.chatId, target.messageId, newText)
            } else {
                messageRepository.editMessageCaption(target.chatId, target.messageId, newText)
            }
            if (updated != null) {
                replyMessageCache[updated.messageId] = updated
                if (_uiState.value.pinnedMessage?.messageId == updated.messageId) {
                    _uiState.update { it.copy(pinnedMessage = updated) }
                }
                refreshLastMessage(target.chatId)
                onResult(true)
            } else {
                onResult(false)
            }
        }
    }

    fun sendMessage() {
        val state = _uiState.value
        if (state.editingMessage != null) {
            submitEditMessage()
            return
        }
        val text = state.messageText.trim()
        val replyToMessageId = state.replyToMessageId
        val pendingMedia = state.pendingMedia
        if (text.isBlank() && pendingMedia.isEmpty()) return

        if (pendingMedia.isNotEmpty()) {
            sendMediaMessages(text.ifBlank { null }, pendingMedia.toList(), replyToMessageId)
        } else {
            sendTextOptimistic(text, replyToMessageId)
        }
    }

    private fun sendTextOptimistic(text: String, replyToMessageId: Long?) {
        val localId = System.nanoTime().toString()
        val tempId = tempMessageIdCounter--
        val now = System.currentTimeMillis()
        val tempMessage = Message(
            messageId = tempId,
            chatId = chatId,
            topicId = null,
            senderId = null,
            type = MessageType.TEXT,
            timestamp = now,
            text = text,
            caption = null,
            replyMsgId = replyToMessageId,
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
            readStatus = false,
            isOutgoing = true
        )

        _uiState.update {
            it.copy(
                messageText = "",
                replyToMessageId = null,
                replyMessage = null,
                replySender = null
            )
        }
        _sendingMessages.update { it + PendingMessageEntry(localId, tempMessage, SendStatus.SENDING) }

        viewModelScope.launch {
            val sentMessage = messageRepository.sendTextMessage(
                chatId = chatId,
                text = text,
                replyToMessageId = replyToMessageId
            )
            if (sentMessage != null) {
                _sendingMessages.update { list -> list.filterNot { it.localId == localId } }
                chatRepository.updateLastMessage(
                    chatId = sentMessage.chatId,
                    type = sentMessage.type,
                    text = sentMessage.text ?: sentMessage.caption,
                    time = sentMessage.timestamp,
                    senderId = sentMessage.senderId
                )
            } else {
                _sendingMessages.update { list ->
                    list.map { if (it.localId == localId) it.copy(status = SendStatus.FAILED) else it }
                }
            }
        }
    }

    /** Повторяет отправку неудавшегося текстового сообщения. */
    fun retryPendingMessage(localId: String) {
        val entry = _sendingMessages.value.firstOrNull { it.localId == localId && it.status == SendStatus.FAILED }
            ?: return
        val text = entry.message.text ?: return
        val replyToMessageId = entry.message.replyMsgId

        _sendingMessages.update { list ->
            list.map { if (it.localId == localId) it.copy(status = SendStatus.SENDING) else it }
        }

        viewModelScope.launch {
            val sentMessage = messageRepository.sendTextMessage(
                chatId = chatId,
                text = text,
                replyToMessageId = replyToMessageId
            )
            if (sentMessage != null) {
                _sendingMessages.update { list -> list.filterNot { it.localId == localId } }
                chatRepository.updateLastMessage(
                    chatId = sentMessage.chatId,
                    type = sentMessage.type,
                    text = sentMessage.text ?: sentMessage.caption,
                    time = sentMessage.timestamp,
                    senderId = sentMessage.senderId
                )
            } else {
                _sendingMessages.update { list ->
                    list.map { if (it.localId == localId) it.copy(status = SendStatus.FAILED) else it }
                }
            }
        }
    }

    /** Удаляет неудавшееся сообщение из локальной очереди отправки. */
    fun removePendingMessage(localId: String) {
        _sendingMessages.update { list -> list.filterNot { it.localId == localId } }
    }

    private fun sendMediaMessages(caption: String?, mediaItems: List<ComposerMediaItem>, replyToMessageId: Long?) {
        _uiState.update {
            it.copy(
                messageText = "",
                replyToMessageId = null,
                replyMessage = null,
                replySender = null,
                pendingMedia = emptyList()
            )
        }
        viewModelScope.launch {
            try {
                val sentMessages = messageRepository.sendVisualMediaMessages(
                    chatId = chatId,
                    media = mediaItems.map {
                        OutgoingVisualMedia(file = File(it.localPath), mimeType = it.mimeType)
                    },
                    caption = caption,
                    replyToMessageId = replyToMessageId
                )
                if (sentMessages.isEmpty()) {
                    // Возвращаем черновик и выбранные вложения, чтобы пользователь не потерял их при ошибке.
                    _uiState.update { current ->
                        current.copy(
                            messageText = current.messageText.ifBlank { caption.orEmpty() },
                            pendingMedia = (mediaItems + current.pendingMedia).distinctBy { it.localPath }
                        )
                    }
                    return@launch
                }
                sentMessages.lastOrNull()?.let { lastSentMessage ->
                    chatRepository.updateLastMessage(
                        chatId = lastSentMessage.chatId,
                        type = lastSentMessage.type,
                        text = lastSentMessage.text ?: lastSentMessage.caption,
                        time = lastSentMessage.timestamp,
                        senderId = lastSentMessage.senderId
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("GroupViewModel", "Failed to send media", e)
                _uiState.update { current ->
                    current.copy(
                        messageText = current.messageText.ifBlank { caption.orEmpty() },
                        pendingMedia = (mediaItems + current.pendingMedia).distinctBy { it.localPath }
                    )
                }
            }
        }
    }

    fun sendLocationInBackground(
        latitude: Double,
        longitude: Double,
        onResult: (Boolean) -> Unit
    ) {
        viewModelScope.launch {
            onResult(sendLocation(latitude, longitude))
        }
    }

    suspend fun sendLocation(latitude: Double, longitude: Double): Boolean {
        val replyToMessageId = _uiState.value.replyToMessageId

        return try {
            val sentMessage = messageRepository.sendLocationMessage(
                chatId = chatId,
                latitude = latitude,
                longitude = longitude,
                replyToMessageId = replyToMessageId
            )
            if (sentMessage != null) {
                _uiState.update {
                    it.copy(
                        messageText = "",
                        replyToMessageId = null,
                        replyMessage = null,
                        replySender = null
                    )
                }
                chatRepository.updateLastMessage(
                    chatId = sentMessage.chatId,
                    type = sentMessage.type,
                    text = sentMessage.text ?: sentMessage.caption,
                    time = sentMessage.timestamp,
                    senderId = sentMessage.senderId
                )
                true
            } else {
                false
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("GroupViewModel", "Failed to send location", e)
            false
        }
    }

    fun sendDocumentInBackground(
        localPath: String,
        mimeType: String,
        onResult: (Boolean) -> Unit
    ) {
        viewModelScope.launch {
            onResult(sendDocument(localPath, mimeType))
        }
    }

    suspend fun sendDocument(localPath: String, mimeType: String): Boolean {
        val state = _uiState.value
        val caption = state.messageText.trim().ifBlank { null }
        val replyToMessageId = state.replyToMessageId
        val localFile = File(localPath)

        return try {
            val sentMessage = messageRepository.sendDocumentMessage(
                chatId = chatId,
                localFile = localFile,
                mimeType = mimeType,
                caption = caption,
                replyToMessageId = replyToMessageId
            )
            if (sentMessage != null) {
                _uiState.update {
                    it.copy(
                        messageText = "",
                        replyToMessageId = null,
                        replyMessage = null,
                        replySender = null
                    )
                }
                chatRepository.updateLastMessage(
                    chatId = sentMessage.chatId,
                    type = sentMessage.type,
                    text = sentMessage.text ?: sentMessage.caption ?: sentMessage.fileName,
                    time = sentMessage.timestamp,
                    senderId = sentMessage.senderId
                )
                true
            } else {
                kotlinx.coroutines.withContext(Dispatchers.IO) { localFile.delete() }
                false
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("GroupViewModel", "Failed to send document", e)
            kotlinx.coroutines.withContext(Dispatchers.IO) { localFile.delete() }
            false
        }
    }

    fun addPendingMedia(items: List<ComposerMediaItem>) {
        if (items.isEmpty()) return
        _uiState.update { state ->
            // Исключаем дубликаты по локальному пути файла.
            val existing = state.pendingMedia.mapTo(mutableSetOf()) { it.localPath }
            state.copy(
                pendingMedia = state.pendingMedia + items.filter { existing.add(it.localPath) }
            )
        }
    }

    fun removePendingMedia(localPath: String) {
        _uiState.update { state ->
            state.copy(
                pendingMedia = state.pendingMedia.filterNot { it.localPath == localPath }
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { File(localPath).delete() }
        }
    }

    fun deleteMessageForMe(message: Message) {
        viewModelScope.launch {
            try {
                messageRepository.deleteMessageForMe(message.chatId, message.messageId)
                refreshLastMessage()
            } catch (e: Exception) {
                Log.e("GroupViewModel", "Failed to delete message locally", e)
            }
        }
    }

    fun deleteMessageForEveryone(message: Message) {
        viewModelScope.launch {
            try {
                val deleted = messageRepository.deleteMessageForEveryone(
                    chatId = message.chatId,
                    messageId = message.messageId
                )
                if (deleted) {
                    refreshLastMessage()
                } else {
                    Log.w("GroupViewModel", "Message was not deleted for everyone: ${message.messageId}")
                }
            } catch (e: Exception) {
                Log.e("GroupViewModel", "Failed to delete message for everyone", e)
            }
        }
    }

    fun deleteMessagesForMe(messages: List<Message>) {
        if (messages.isEmpty()) return
        viewModelScope.launch {
            try {
                messages.distinctBy { it.messageId }.forEach { msg ->
                    messageRepository.deleteMessageForMe(msg.chatId, msg.messageId)
                }
                refreshLastMessage()
            } catch (e: Exception) {
                Log.e("GroupViewModel", "Failed to delete selected messages locally", e)
            }
        }
    }

    fun deleteMessagesForEveryone(messages: List<Message>) {
        if (messages.isEmpty()) return
        viewModelScope.launch {
            try {
                var deletedAny = false
                messages.distinctBy { it.messageId }.forEach { msg ->
                    val deleted = messageRepository.deleteMessageForEveryone(
                        chatId = msg.chatId,
                        messageId = msg.messageId
                    )
                    if (deleted) deletedAny = true
                }
                if (deletedAny) {
                    refreshLastMessage()
                }
            } catch (e: Exception) {
                Log.e("GroupViewModel", "Failed to delete selected messages for everyone", e)
            }
        }
    }

    suspend fun findMessageById(messageId: Long): Message? {
        return replyMessageCache[messageId] ?: messageRepository.getMessage(chatId, messageId)?.also {
            replyMessageCache[messageId] = it
        }
    }

    fun forwardMessages(
        targetChatId: Long,
        messages: List<Message>,
        onResult: (Int) -> Unit
    ) {
        if (messages.isEmpty()) {
            onResult(0)
            return
        }
        val ordered = messages.distinctBy { it.messageId }.sortedBy { it.timestamp }
        viewModelScope.launch {
            var forwardedCount = 0
            for (msg in ordered) {
                val result = messageRepository.forwardMessage(
                    targetChatId = targetChatId,
                    fromChatId = msg.chatId,
                    messageId = msg.messageId
                )
                if (result != null) forwardedCount++
            }
            if (forwardedCount > 0) {
                refreshLastMessage(targetChatId)
            }
            onResult(forwardedCount)
        }
    }

    fun pinMessage(message: Message, onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            val pinned = chatRepository.pinMessage(chatId, message.messageId)
            if (pinned) {
                _uiState.update { it.copy(pinnedMessage = message) }
            }
            onResult(pinned)
        }
    }

    fun unpinMessage(messageId: Long? = null, onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            val unpinned = chatRepository.unpinMessage(chatId, messageId)
            if (unpinned) {
                _uiState.update { it.copy(pinnedMessage = null) }
            }
            onResult(unpinned)
        }
    }

    /** Подписывается на чат. */
    private fun observeGroupData() {
        viewModelScope.launch {
            launch {
                chatRepository.observeById(chatId).collect { chat ->
                    _uiState.update { it.copy(chat = chat, isLoading = false) }

                    if (chat != null) {
                        if (!chatAvatarLoadRequested) {
                            chatAvatarLoadRequested = true
                            launch(Dispatchers.IO) {
                                chatRepository.loadAvatarIfMissing(chatId)
                            }
                        }
                        if (!chatInfoRefreshRequested) {
                            chatInfoRefreshRequested = true
                            launch(Dispatchers.IO) {
                                chatRepository.refreshChatInfo(chatId)
                            }
                        }
                        val pinnedId = chat.pinnedMessageId
                        if (pinnedId == null) {
                            if (_uiState.value.pinnedMessage != null) {
                                _uiState.update { it.copy(pinnedMessage = null) }
                            }
                        } else if (_uiState.value.pinnedMessage?.messageId != pinnedId) {
                            launch(Dispatchers.IO) {
                                val pinned = findMessageById(pinnedId)
                                _uiState.update { state ->
                                    if (state.chat?.pinnedMessageId == pinnedId) {
                                        state.copy(pinnedMessage = pinned)
                                    } else state
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /** Пересчитывает summary последнего сообщения после изменений в истории. */
    private suspend fun refreshLastMessage(targetChatId: Long = chatId) {
        val lastMessage = messageRepository.getLastMessage(targetChatId)
        chatRepository.updateLastMessage(
            chatId = targetChatId,
            type = lastMessage?.type,
            text = lastMessage?.text ?: lastMessage?.caption,
            time = lastMessage?.timestamp,
            senderId = lastMessage?.senderId
        )
    }
}

internal const val MESSAGE_CLUSTER_WINDOW_MS = 5 * 60 * 1000L

/** Решает, нужно ли визуально склеить соседние сообщения в один кластер. */
internal fun shouldClusterMessages(
    current: Message,
    neighbour: Message,
    currentDay: Long,
    neighbourDay: Long
): Boolean {
    if (current.isOutgoing != neighbour.isOutgoing) return false
    if (current.senderId != neighbour.senderId) return false
    if (currentDay != neighbourDay) return false

    return abs(current.timestamp - neighbour.timestamp) <= MESSAGE_CLUSTER_WINDOW_MS
}

private val SYSTEM_ZONE_ID: ZoneId = ZoneId.systemDefault()

/** Возвращает день сообщения как количество дней с эпохи — дешевле, чем сравнивать LocalDate. */
internal fun messageDayEpochDay(timestamp: Long): Long =
    Instant.ofEpochMilli(timestamp).atZone(SYSTEM_ZONE_ID).toLocalDate().toEpochDay()
