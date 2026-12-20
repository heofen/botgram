package com.heofen.botgram.database.tables

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Сущность пользователя Telegram, сохранённая локально. */
@Entity(
    tableName = "users",
    indices = [Index(value = ["avatarFileUniqueId"])]
)
data class User(
    @PrimaryKey
    val id: Long,
    val firstName: String,
    val lastName: String?,
    val username: String?,
    val languageCode: String?,
    val bio: String?,

    val avatarFileId: String?,
    val avatarFileUniqueId: String?,
    val avatarLocalPath: String?,

    val canWriteMsgToPm: Boolean = false
)
