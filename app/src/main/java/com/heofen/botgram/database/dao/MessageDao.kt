package com.heofen.botgram.database.dao

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.heofen.botgram.database.tables.Message
import kotlinx.coroutines.flow.Flow

/** DAO для истории сообщений и локально скачанных вложений. */
@Dao
interface MessageDao {
    /** Возвращает поток сообщений чата от самых новых к старым (под reverseLayout LazyColumn). */
    @Query("SELECT * FROM messages WHERE chatId = :chatId ORDER BY timestamp DESC")
    fun getChatMessages(chatId: Long): Flow<List<Message>>

    /** Возвращает PagingSource сообщений чата от самых новых к старым. */
    @Query("SELECT * FROM messages WHERE chatId = :chatId ORDER BY timestamp DESC, messageId DESC")
    fun getChatMessagesPaging(chatId: Long): PagingSource<Int, Message>

    /** Возвращает сообщения чата с текстом или подписью для Unicode-регистронезависимого поиска. */
    @Query("""
        SELECT * FROM messages 
        WHERE chatId = :chatId 
          AND (text IS NOT NULL OR caption IS NOT NULL)
        ORDER BY timestamp DESC, messageId DESC
    """)
    suspend fun getSearchableMessages(chatId: Long): List<Message>
    /** Возвращает медиасообщения чата (фото, видео). */
    @Query("SELECT * FROM messages WHERE chatId = :chatId AND type IN ('PHOTO', 'VIDEO', 'ANIMATION') ORDER BY timestamp ASC")
    fun getMediaMessagesForChat(chatId: Long): Flow<List<Message>>

    /** Возвращает сообщения из одного media group. */
    @Query("SELECT * FROM messages WHERE mediaGroupId = :groupId ORDER BY messageId ASC")
    fun getMediaGroup(groupId: String): Flow<List<Message>>

    /** Возвращает сообщения из одного media group списком (для Paging mapping). */
    @Query("SELECT * FROM messages WHERE mediaGroupId = :groupId ORDER BY messageId ASC")
    suspend fun getMediaGroupList(groupId: String): List<Message>

    /** Ищет конкретное сообщение по составному ключу. */
    @Query("SELECT * FROM messages WHERE chatId = :chatId AND messageId = :messageId")
    suspend fun getMessage(chatId: Long, messageId: Long): Message?

    /** Возвращает все сообщения чата, на которые есть ответы, одним запросом для кеша. */
    @Query("""
        SELECT DISTINCT r.* FROM messages r
        INNER JOIN messages m ON m.chatId = r.chatId AND m.replyMsgId = r.messageId
        WHERE m.chatId = :chatId
    """)
    suspend fun getReplyTargetsForChat(chatId: Long): List<Message>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(message: Message)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(messages: List<Message>)

    @Query("""
        UPDATE messages 
        SET isEdited = :isEdited, 
            editedAt = :editedAt, 
            text = :text,
            caption = :caption
        WHERE chatId = :chatId AND messageId = :messageId
    """)
    suspend fun updateMessage(
        chatId: Long,
        messageId: Long,
        text: String?,
        caption: String?,
        isEdited: Boolean,
        editedAt: Long?
    )

    @Query("UPDATE messages SET fileLocalPath = :localPath WHERE chatId = :chatId AND messageId = :messageId")
    suspend fun updateFilePath(chatId: Long, messageId: Long, localPath: String)

    @Query("SELECT * FROM messages WHERE fileUniqueId = :uniqueId AND fileLocalPath IS NOT NULL LIMIT 1")
    suspend fun findDownloadedByUniqueId(uniqueId: String): Message?

    @Query("SELECT * FROM messages WHERE chatId = :chatId ORDER BY timestamp DESC LIMIT 1")
    suspend fun getLastMessage(chatId: Long): Message?

    @Query("DELETE FROM messages WHERE chatId = :chatId AND timestamp < :beforeTimestamp")
    suspend fun deleteOldMessages(chatId: Long, beforeTimestamp: Long)

    @Query("DELETE FROM messages WHERE chatId = :chatId AND messageId = :messageId")
    suspend fun deleteMessage(chatId: Long, messageId: Long)

    @Query("SELECT EXISTS(SELECT * FROM messages WHERE fileUniqueId = :fileUniqueId)")
    suspend fun fileExists(fileUniqueId: String): Boolean

    /** Помечает сообщение как прочитанное. */
    @Query("UPDATE messages SET readStatus = 1 WHERE chatId = :chatId AND messageId = :msgId")
    suspend fun readMessage(chatId: Long, msgId: Long)
}
