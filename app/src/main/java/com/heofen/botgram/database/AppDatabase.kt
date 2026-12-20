package com.heofen.botgram.database

import android.content.Context
import androidx.room.migration.Migration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.sqlite.db.SupportSQLiteDatabase
import com.heofen.botgram.database.dao.ChatDao
import com.heofen.botgram.database.dao.MessageDao
import com.heofen.botgram.database.dao.UserDao
import com.heofen.botgram.database.tables.Chat
import com.heofen.botgram.database.tables.Message
import com.heofen.botgram.database.tables.User

/** Основная Room-база приложения. */
@Database(
    entities = [Message::class, Chat::class, User::class],
    version = 6,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    /** DAO сообщений. */
    abstract fun messageDao(): MessageDao
    /** DAO чатов. */
    abstract fun chatDao(): ChatDao
    /** DAO пользователей. */
    abstract fun userDao(): UserDao

    companion object {
        /** Миграция, добавляющая координаты в сущность сообщения. */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN latitude REAL")
                db.execSQL("ALTER TABLE messages ADD COLUMN longitude REAL")
            }
        }

        /** Миграция, добавляющая в профиль пользователя username и languageCode. */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE users ADD COLUMN username TEXT")
                db.execSQL("ALTER TABLE users ADD COLUMN languageCode TEXT")
            }
        }

        /** Миграция, добавляющая описание (bio) в сущность чата. */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chats ADD COLUMN description TEXT")
            }
        }

        /** Миграция, добавляющая вторичные индексы для ускорения пагинации, поиска reply и кеша медиа. */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_messages_chatId_timestamp_messageId` ON `messages` (`chatId`, `timestamp`, `messageId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_messages_mediaGroupId` ON `messages` (`mediaGroupId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_messages_fileUniqueId` ON `messages` (`fileUniqueId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_messages_chatId_replyMsgId` ON `messages` (`chatId`, `replyMsgId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_chats_lastMessageTime` ON `chats` (`lastMessageTime`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_users_avatarFileUniqueId` ON `users` (`avatarFileUniqueId`)")
            }
        }

        /** Миграция, добавляющая ID закреплённого сообщения в сущность чата. */
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chats ADD COLUMN pinnedMessageId INTEGER")
            }
        }

        @Volatile
        private var INSTANCE: AppDatabase? = null

        /** Возвращает singleton-экземпляр Room-базы. */
        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "botgram_database"
                ).addMigrations(
                    MIGRATION_1_2,
                    MIGRATION_2_3,
                    MIGRATION_3_4,
                    MIGRATION_4_5,
                    MIGRATION_5_6
                )
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
