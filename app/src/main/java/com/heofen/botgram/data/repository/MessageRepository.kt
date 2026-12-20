package com.heofen.botgram.data.repository

import android.util.Log
import androidx.paging.PagingSource
import com.heofen.botgram.data.MediaManager
import com.heofen.botgram.data.remote.OutgoingVisualMedia
import com.heofen.botgram.data.remote.TelegramIncomingMessage
import com.heofen.botgram.data.remote.TelegramGateway
import com.heofen.botgram.data.sync.MessageSyncStore
import com.heofen.botgram.database.dao.MessageDao
import com.heofen.botgram.database.tables.Message
import com.heofen.botgram.utils.toDbMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Репозиторий сообщений: отправка, удаление, кеширование файлов и синхронизация. */
class MessageRepository(
    private val messageDao: MessageDao,
    private val gateway: TelegramGateway,
    private val mediaManager: MediaManager
) : MessageSyncStore {

    /** Ограничивает число одновременных скачиваний медиа, чтобы не перегружать сеть и диск. */
    private val downloadSemaphore = Semaphore(permits = 3)
    private val writeMutex = Mutex()
    private val downloadMutexes = ConcurrentHashMap<String, Mutex>()

    fun getChatMessages(chatId: Long): Flow<List<Message>> =
        messageDao.getChatMessages(chatId)

    fun getChatMessagesPaging(chatId: Long): PagingSource<Int, Message> =
        messageDao.getChatMessagesPaging(chatId)

    suspend fun searchMessages(chatId: Long, query: String): List<Message> {
        val normalizedQuery = query.trim()
        if (normalizedQuery.isEmpty()) return emptyList()
        return com.heofen.botgram.utils.PerfLogger.measureSuspend(
            key = "db.search",
            detail = "len=${normalizedQuery.length}",
            logThresholdMs = 10f
        ) {
            withContext(Dispatchers.IO) {
                messageDao.getSearchableMessages(chatId).filter { message ->
                    message.text?.contains(normalizedQuery, ignoreCase = true) == true ||
                        message.caption?.contains(normalizedQuery, ignoreCase = true) == true
                }
            }
        }
    }

    fun getMediaMessagesForChat(chatId: Long): Flow<List<Message>> =
        messageDao.getMediaMessagesForChat(chatId)

    fun getMediaGroup(groupId: String): Flow<List<Message>> =
        messageDao.getMediaGroup(groupId)

    suspend fun getMediaGroupList(groupId: String): List<Message> =
        messageDao.getMediaGroupList(groupId)

    suspend fun getMessage(chatId: Long, messageId: Long): Message? =
        messageDao.getMessage(chatId, messageId)

    suspend fun getReplyTargetsForChat(chatId: Long): List<Message> =
        messageDao.getReplyTargetsForChat(chatId)

    suspend fun insertMessage(message: Message) =
        messageDao.insert(message)

    suspend fun insertAll(messages: List<Message>) =
        messageDao.insertAll(messages)

    suspend fun updateMessage(
        chatId: Long,
        messageId: Long,
        text: String?,
        caption: String?,
        isEdited: Boolean,
        editedAt: Long?
    ) = messageDao.updateMessage(chatId, messageId, text, caption, isEdited, editedAt)

    suspend fun updateFilePath(chatId: Long, messageId: Long, localPath: String) =
        writeMutex.withLock {
            messageDao.updateFilePath(chatId, messageId, localPath)
        }

    suspend fun findCachedMedia(fileUniqueId: String): Message? =
        messageDao.findDownloadedByUniqueId(fileUniqueId)

    override suspend fun getLastMessage(chatId: Long): Message? =
        messageDao.getLastMessage(chatId)

    override suspend fun upsertRemoteMessage(
        message: TelegramIncomingMessage,
        isOutgoing: Boolean,
        readStatus: Boolean
    ): Message = writeMutex.withLock {
        // При повторной синхронизации сохраняем локально важные поля вроде пути к файлу.
        val existing = getMessage(message.chatId, message.messageId)
        val incoming = message.toDbMessage(
            isOutgoing = existing?.isOutgoing ?: isOutgoing,
            readStatus = existing?.readStatus ?: readStatus
        )
        val merged = mergeRemoteMessageWithLocalState(
            incoming = incoming,
            existing = existing
        )
        messageDao.insert(merged)
        merged
    }

    suspend fun deleteOldMessages(chatId: Long, beforeTimestamp: Long) =
        messageDao.deleteOldMessages(chatId, beforeTimestamp)

    suspend fun deleteMessageForMe(chatId: Long, messageId: Long) =
        messageDao.deleteMessage(chatId, messageId)

    suspend fun deleteMessageForEveryone(chatId: Long, messageId: Long): Boolean {
        return try {
            val deleted = gateway.deleteMessage(chatId = chatId, messageId = messageId)
            if (deleted) {
                messageDao.deleteMessage(chatId, messageId)
            }
            deleted
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("MessageRepository", "Error deleting message for everyone: ${e.message}", e)
            false
        }
    }

    suspend fun editMessageText(chatId: Long, messageId: Long, newText: String): Message? {
        return try {
            val edited = gateway.editMessageText(
                chatId = chatId,
                messageId = messageId,
                text = newText
            )
            val editedAt = edited.editedAt ?: System.currentTimeMillis()
            messageDao.updateMessage(
                chatId = chatId,
                messageId = messageId,
                text = edited.text ?: newText,
                caption = edited.caption,
                isEdited = true,
                editedAt = editedAt
            )
            messageDao.getMessage(chatId, messageId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("MessageRepository", "Error editing message text: ${e.message}", e)
            null
        }
    }

    suspend fun editMessageCaption(chatId: Long, messageId: Long, newCaption: String): Message? {
        return try {
            val edited = gateway.editMessageCaption(
                chatId = chatId,
                messageId = messageId,
                caption = newCaption
            )
            val existing = messageDao.getMessage(chatId, messageId)
            val editedAt = edited.editedAt ?: System.currentTimeMillis()
            messageDao.updateMessage(
                chatId = chatId,
                messageId = messageId,
                text = existing?.text ?: edited.text,
                caption = edited.caption ?: newCaption,
                isEdited = true,
                editedAt = editedAt
            )
            messageDao.getMessage(chatId, messageId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("MessageRepository", "Error editing message caption: ${e.message}", e)
            null
        }
    }

    suspend fun forwardMessage(
        targetChatId: Long,
        fromChatId: Long,
        messageId: Long
    ): Message? {
        return try {
            val forwarded = gateway.forwardMessage(
                chatId = targetChatId,
                fromChatId = fromChatId,
                messageId = messageId
            )
            val existingSource = messageDao.getMessage(fromChatId, messageId)
            val dbMessage = forwarded.toDbMessage(
                isOutgoing = true,
                readStatus = true
            ).let { msg ->
                if (msg.fileLocalPath == null && existingSource?.fileLocalPath != null) {
                    msg.copy(fileLocalPath = existingSource.fileLocalPath)
                } else {
                    msg
                }
            }
            messageDao.insert(dbMessage)
            dbMessage
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("MessageRepository", "Error forwarding message: ${e.message}", e)
            null
        }
    }

    suspend fun fileExists(fileUniqueId: String): Boolean =
        messageDao.fileExists(fileUniqueId)

    suspend fun sendTextMessage(
        chatId: Long,
        text: String,
        replyToMessageId: Long? = null
    ): Message? {
        return try {
            val sentMessage = gateway.sendTextMessage(
                chatId = chatId,
                text = text,
                replyToMessageId = replyToMessageId
            )
            val dbMessage = sentMessage.toDbMessage(isOutgoing = true, readStatus = true)
            messageDao.insert(dbMessage)
            Log.i("MessageRepository", "Message sent: ${sentMessage.messageId}")
            dbMessage
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("MessageRepository", "Error sending message: ${e.message}")
            null
        }
    }

    suspend fun sendLocationMessage(
        chatId: Long,
        latitude: Double,
        longitude: Double,
        replyToMessageId: Long? = null
    ): Message? {
        return try {
            val sentMessage = gateway.sendLocationMessage(
                chatId = chatId,
                latitude = latitude,
                longitude = longitude,
                replyToMessageId = replyToMessageId
            )
            val dbMessage = sentMessage.toDbMessage(isOutgoing = true, readStatus = true)
            messageDao.insert(dbMessage)
            Log.i("MessageRepository", "Location sent: ${sentMessage.messageId}")
            dbMessage
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("MessageRepository", "Error sending location: ${e.message}", e)
            null
        }
    }

    suspend fun sendVisualMediaMessage(
        chatId: Long,
        localFile: File,
        mimeType: String,
        caption: String? = null,
        replyToMessageId: Long? = null
    ): Message? {
        return try {
            val sentMessage = when {
                mimeType.startsWith("image/") -> gateway.sendPhotoMessage(
                    chatId = chatId,
                    file = localFile,
                    mimeType = mimeType,
                    caption = caption,
                    replyToMessageId = replyToMessageId
                )
                mimeType.startsWith("video/") -> gateway.sendVideoMessage(
                    chatId = chatId,
                    file = localFile,
                    mimeType = mimeType,
                    caption = caption,
                    replyToMessageId = replyToMessageId
                )
                else -> {
                    Log.w("MessageRepository", "Unsupported visual media mime type: $mimeType")
                    return null
                }
            }

            val dbMessage = sentMessage.toDbMessage(isOutgoing = true, readStatus = true).copy(
                fileLocalPath = localFile.absolutePath,
                fileName = sentMessage.fileName ?: localFile.name,
                fileExtension = sentMessage.fileExtension
                    ?: localFile.extension.takeIf { it.isNotBlank() }
            )
            messageDao.insert(dbMessage)
            Log.i("MessageRepository", "Visual media sent: ${sentMessage.messageId}")
            dbMessage
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("MessageRepository", "Error sending visual media: ${e.message}", e)
            null
        }
    }

    suspend fun sendDocumentMessage(
        chatId: Long,
        localFile: File,
        mimeType: String,
        caption: String? = null,
        replyToMessageId: Long? = null
    ): Message? {
        return try {
            val sentMessage = gateway.sendDocumentMessage(
                chatId = chatId,
                file = localFile,
                mimeType = mimeType,
                caption = caption,
                replyToMessageId = replyToMessageId
            )

            val dbMessage = sentMessage.toDbMessage(isOutgoing = true, readStatus = true).copy(
                fileLocalPath = localFile.absolutePath,
                fileName = sentMessage.fileName ?: localFile.name,
                fileExtension = sentMessage.fileExtension
                    ?: localFile.extension.takeIf { it.isNotBlank() }
            )
            messageDao.insert(dbMessage)
            Log.i("MessageRepository", "Document sent: ${sentMessage.messageId}")
            dbMessage
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("MessageRepository", "Error sending document: ${e.message}", e)
            null
        }
    }

    suspend fun sendVisualMediaMessages(
        chatId: Long,
        media: List<OutgoingVisualMedia>,
        caption: String? = null,
        replyToMessageId: Long? = null
    ): List<Message> {
        if (media.isEmpty()) return emptyList()
        if (media.size == 1) {
            return listOfNotNull(
                sendVisualMediaMessage(
                    chatId = chatId,
                    localFile = media.first().file,
                    mimeType = media.first().mimeType,
                    caption = caption,
                    replyToMessageId = replyToMessageId
                )
            )
        }

        return try {
            val sentMessages = gateway.sendVisualMediaGroup(
                chatId = chatId,
                media = media,
                caption = caption,
                replyToMessageId = replyToMessageId
            )
            val dbMessages = sentMessages.mapIndexed { index, sentMessage ->
                val localFile = media.getOrNull(index)?.file
                sentMessage.toDbMessage(isOutgoing = true, readStatus = true).copy(
                    fileLocalPath = localFile?.absolutePath,
                    fileName = sentMessage.fileName ?: localFile?.name,
                    fileExtension = sentMessage.fileExtension
                        ?: localFile?.extension?.takeIf { it.isNotBlank() }
                )
            }
            messageDao.insertAll(dbMessages)
            Log.i("MessageRepository", "Visual media group sent: ${dbMessages.size}")
            dbMessages
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("MessageRepository", "Error sending visual media group: ${e.message}", e)
            emptyList()
        }
    }

    suspend fun ensureMediaDownloaded(message: Message) {
        val fileId = message.fileId ?: return
        val fileUniqueId = message.fileUniqueId ?: return
        val ext = message.fileExtension ?: return

        val alreadyExists = message.fileLocalPath?.let { path ->
            withContext(Dispatchers.IO) { File(path).exists() }
        } == true
        if (alreadyExists) return

        // Сериализуем скачивания по fileUniqueId, чтобы не качать один файл параллельно.
        val mediaMutex = downloadMutexes.computeIfAbsent(fileUniqueId) { Mutex() }
        mediaMutex.withLock {
            val cached = findCachedMedia(fileUniqueId)
            val cachedPath = cached?.fileLocalPath
            if (cachedPath != null && withContext(Dispatchers.IO) { File(cachedPath).exists() }) {
                updateFilePath(message.chatId, message.messageId, cachedPath)
                return
            }

            downloadSemaphore.withPermit {
                try {
                    val localPath = mediaManager.getFile(
                        fileId = fileId,
                        fileExtension = ext,
                        fileUniqueId = fileUniqueId,
                        isAvatar = false
                    )
                    if (localPath != null) {
                        updateFilePath(message.chatId, message.messageId, localPath)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e("MessageRepository", "Media download failed: ${e.message}")
                }
            }
        }
    }
}

/** Сливает свежую серверную версию сообщения с уже существующим локальным состоянием. */
internal fun mergeRemoteMessageWithLocalState(
    incoming: Message,
    existing: Message?
): Message {
    if (existing == null) return incoming

    val preserveLocalFilePath = incoming.fileUniqueId == null || incoming.fileUniqueId == existing.fileUniqueId

    return incoming.copy(
        topicId = incoming.topicId ?: existing.topicId,
        senderId = incoming.senderId ?: existing.senderId,
        replyMsgId = incoming.replyMsgId ?: existing.replyMsgId,
        replyMsgTopicId = incoming.replyMsgTopicId ?: existing.replyMsgTopicId,
        fileName = incoming.fileName ?: existing.fileName,
        fileExtension = incoming.fileExtension ?: existing.fileExtension,
        fileId = incoming.fileId ?: existing.fileId,
        fileUniqueId = incoming.fileUniqueId ?: existing.fileUniqueId,
        fileLocalPath = if (preserveLocalFilePath) existing.fileLocalPath ?: incoming.fileLocalPath else incoming.fileLocalPath,
        fileSize = incoming.fileSize ?: existing.fileSize,
        width = incoming.width ?: existing.width,
        height = incoming.height ?: existing.height,
        duration = incoming.duration ?: existing.duration,
        thumbnailFileId = incoming.thumbnailFileId ?: existing.thumbnailFileId,
        latitude = incoming.latitude ?: existing.latitude,
        longitude = incoming.longitude ?: existing.longitude,
        isEdited = incoming.isEdited || existing.isEdited,
        editedAt = incoming.editedAt ?: existing.editedAt,
        mediaGroupId = incoming.mediaGroupId ?: existing.mediaGroupId,
        readStatus = existing.readStatus || incoming.readStatus,
        isOutgoing = existing.isOutgoing
    )
}
