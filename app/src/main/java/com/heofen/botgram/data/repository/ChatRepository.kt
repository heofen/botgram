package com.heofen.botgram.data.repository

import com.heofen.botgram.MessageType
import com.heofen.botgram.data.MediaManager
import com.heofen.botgram.data.remote.AvatarFetchResult
import com.heofen.botgram.data.remote.TelegramChatMember
import com.heofen.botgram.data.remote.TelegramGateway
import com.heofen.botgram.data.sync.ChatSyncStore
import com.heofen.botgram.database.dao.ChatDao
import com.heofen.botgram.database.tables.Chat
import com.heofen.botgram.database.tables.ChatListItem
import com.heofen.botgram.utils.toDbChat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** Репозиторий чатов и списка диалогов. */
class ChatRepository(
    private val chatDao: ChatDao,
    private val mediaManager: MediaManager,
    private val gateway: TelegramGateway
) : ChatSyncStore {
    private val writeMutex = Mutex()

    /** Возвращает поток списка чатов для главного экрана. */
    fun getAllChats(): Flow<List<ChatListItem>> = chatDao.getAllChatListItems()

    /** Наблюдает за изменениями конкретного чата. */
    fun observeById(id: Long): Flow<Chat?> = chatDao.observeById(id)

    suspend fun getById(id: Long): Chat? = chatDao.getById(id)

    suspend fun chatExists(id: Long): Boolean = chatDao.chatExists(id)

    suspend fun insertChat(chat: Chat) = writeMutex.withLock { chatDao.insert(chat) }

    override suspend fun upsertChat(chat: Chat) = writeMutex.withLock {
        chatDao.upsert(chat.mergeStoredState())
    }

    override suspend fun updateLastMessage(chatId: Long, type: MessageType?, text: String?, time: Long?, senderId: Long?) =
        writeMutex.withLock {
            chatDao.updateLastMessage(chatId, type, text, time, senderId)
        }

    override suspend fun updateAvatar(
        chatId: Long,
        fileId: String?,
        fileUniqueId: String?,
        localPath: String?,
    ) = writeMutex.withLock {
        chatDao.updateAvatar(chatId, fileId, fileUniqueId, localPath)
    }

    /** Докачивает аватар чата, если он ещё не сохранён локально. */
    suspend fun loadAvatarIfMissing(chatId: Long) {
        val chat = chatDao.getById(chatId) ?: return

        if (chat.avatarLocalPath != null) {
            val exists = withContext(Dispatchers.IO) { File(chat.avatarLocalPath).exists() }
            if (exists) return
        }

        refreshAvatar(chatId)
    }

    /** Ищет чаты по названию и имени собеседника. */
    fun searchChats(query: String): Flow<List<ChatListItem>> = chatDao.searchChatListItems(query)

    /** Синхронизирует актуальный аватар чата с Telegram. */
    override suspend fun refreshAvatar(chatId: Long): AvatarFetchResult? {
        chatDao.getById(chatId) ?: return null
        val avatar = mediaManager.downloadChatAvatar(chatId) ?: return null
        return writeMutex.withLock {
            val current = chatDao.getById(chatId) ?: return@withLock null
            applyFetchedAvatar(chatId = chatId, current = current, avatar = avatar)
        }
    }

    /** Синхронизирует полную информацию о чате (включая описание и закреплённое сообщение). */
    suspend fun refreshChatInfo(chatId: Long) {
        val remoteChat = gateway.getChat(chatId) ?: return
        writeMutex.withLock {
            chatDao.updateDescription(chatId, remoteChat.description)
            chatDao.updatePinnedMessage(chatId, remoteChat.pinnedMessageId)
        }
    }

    /** Закрепляет сообщение через Telegram API и сохраняет его ID локально. */
    suspend fun pinMessage(chatId: Long, messageId: Long): Boolean {
        return try {
            val pinned = gateway.pinChatMessage(chatId = chatId, messageId = messageId)
            if (pinned) {
                writeMutex.withLock {
                    chatDao.updatePinnedMessage(chatId, messageId)
                }
            }
            pinned
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.e("ChatRepository", "Failed to pin message $messageId in $chatId", e)
            false
        }
    }

    /** Открепляет сообщение через Telegram API и очищает локальный ID закрепления. */
    suspend fun unpinMessage(chatId: Long, messageId: Long? = null): Boolean {
        return try {
            val unpinned = gateway.unpinChatMessage(chatId = chatId, messageId = messageId)
            if (unpinned) {
                writeMutex.withLock {
                    chatDao.updatePinnedMessage(chatId, null)
                }
            }
            unpinned
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.e("ChatRepository", "Failed to unpin message in $chatId", e)
            false
        }
    }

    /** Получает количество участников чата. */
    suspend fun getChatMemberCount(chatId: Long): Int? {
        return gateway.getChatMemberCount(chatId)
    }

    /** Получает список администраторов чата. */
    suspend fun getChatAdministrators(chatId: Long): List<TelegramChatMember>? {
        return gateway.getChatAdministrators(chatId)
    }

    private suspend fun applyFetchedAvatar(
        chatId: Long,
        current: Chat,
        avatar: AvatarFetchResult
    ): AvatarFetchResult {
        return when (avatar) {
            is AvatarFetchResult.Available -> {
                val localPath = avatar.localPath
                    ?: current.avatarLocalPath?.takeIf { current.avatarFileUniqueId == avatar.fileUniqueId }
                chatDao.updateAvatar(chatId, avatar.fileId, avatar.fileUniqueId, localPath)
                AvatarFetchResult.Available(
                    fileId = avatar.fileId,
                    fileUniqueId = avatar.fileUniqueId,
                    localPath = localPath
                )
            }

            AvatarFetchResult.Missing -> {
                chatDao.updateAvatar(chatId, null, null, null)
                AvatarFetchResult.Missing
            }
        }
    }

    /** Сохраняет локально ценные поля, если сервер прислал неполную версию чата. */
    private suspend fun Chat.mergeStoredState(): Chat {
        val current = chatDao.getById(id) ?: return this
        return copy(
            lastMessageType = current.lastMessageType,
            lastMessageText = current.lastMessageText,
            lastMessageTime = current.lastMessageTime,
            lastMessageSenderId = current.lastMessageSenderId,
            avatarFileId = avatarFileId ?: current.avatarFileId,
            avatarFileUniqueId = avatarFileUniqueId ?: current.avatarFileUniqueId,
            avatarLocalPath = avatarLocalPath ?: current.avatarLocalPath,
            description = description ?: current.description,
            pinnedMessageId = pinnedMessageId ?: current.pinnedMessageId
        )
    }
}
