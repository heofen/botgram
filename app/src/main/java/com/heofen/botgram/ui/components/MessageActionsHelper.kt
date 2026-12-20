package com.heofen.botgram.ui.components

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.heofen.botgram.MessageType
import com.heofen.botgram.database.tables.Message
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Утилиты локальных действий над сообщениями: шаринг, сохранение через MediaStore и форматирование. */
object MessageActionsHelper {

    fun extractCopyableText(
        message: Message,
        mediaGroupMessages: List<Message>? = null
    ): String? {
        return if (mediaGroupMessages != null) {
            mediaGroupMessages.firstNotNullOfOrNull { it.caption?.takeIf(String::isNotBlank) }
        } else if (message.type == MessageType.TEXT) {
            message.text?.takeIf(String::isNotBlank)
        } else {
            message.caption?.takeIf(String::isNotBlank)
        }
    }

    fun localMediaMessages(
        message: Message,
        mediaGroupMessages: List<Message>? = null
    ): List<Message> {
        val candidates = mediaGroupMessages ?: listOf(message)
        return candidates.filter { msg ->
            val path = msg.fileLocalPath
            !path.isNullOrBlank() && File(path).isFile
        }
    }

    fun hasLocalMedia(
        message: Message,
        mediaGroupMessages: List<Message>? = null
    ): Boolean = localMediaMessages(message, mediaGroupMessages).isNotEmpty()

    /** Копирует одно сообщение (текст и/или локальные медиа через `FileProvider` URI) в буфер обмена. */
    fun copyMessageToClipboard(
        context: Context,
        message: Message,
        mediaGroupMessages: List<Message>? = null
    ): Boolean = copyMessagesToClipboard(
        context = context,
        groups = listOf(mediaGroupMessages ?: listOf(message))
    )

    /** Копирует одно или несколько сообщений (текст и/или локальные медиа) в буфер обмена. */
    fun copyMessagesToClipboard(
        context: Context,
        groups: List<List<Message>>
    ): Boolean {
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return false
        val orderedGroups = groups.sortedBy { group -> group.minOfOrNull { it.timestamp } ?: 0L }

        val combinedText = orderedGroups
            .mapNotNull { group ->
                val head = group.lastOrNull() ?: return@mapNotNull null
                extractCopyableText(head, group.takeIf { it.size > 1 })
            }
            .joinToString("\n\n")
            .takeIf(String::isNotBlank)

        val mediaItems = orderedGroups.flatMap { group ->
            val head = group.lastOrNull() ?: return@flatMap emptyList()
            localMediaMessages(head, group.takeIf { it.size > 1 })
        }

        if (mediaItems.isNotEmpty()) {
            val uriEntries = mediaItems.mapNotNull { item ->
                val file = File(item.fileLocalPath ?: return@mapNotNull null)
                runCatching {
                    FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        file
                    ) to resolveMimeType(item)
                }.onFailure {
                    Log.e("MessageActionsHelper", "Failed to build clipboard URI for ${file.name}", it)
                }.getOrNull()
            }

            if (uriEntries.isNotEmpty()) {
                val mimeTypes = buildList {
                    uriEntries.forEach { add(it.second) }
                    if (combinedText != null) add(ClipDescription.MIMETYPE_TEXT_PLAIN)
                }.distinct().toTypedArray()

                val firstUri = uriEntries.first().first
                val clip = ClipData(
                    "message",
                    mimeTypes,
                    ClipData.Item(combinedText, null, firstUri)
                )
                uriEntries.drop(1).forEach { (uri, _) ->
                    clip.addItem(ClipData.Item(uri))
                }
                clipboard.setPrimaryClip(clip)
                return true
            }
        }

        if (combinedText != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("message", combinedText))
            return true
        }

        return false
    }

    /** Запускает системный `ACTION_SEND` / `ACTION_SEND_MULTIPLE` для медиа или текста. Возвращает false, если нечего отправлять. */
    fun shareMessage(
        context: Context,
        message: Message,
        mediaGroupMessages: List<Message>? = null
    ): Boolean {
        val mediaItems = localMediaMessages(message, mediaGroupMessages)
        val text = extractCopyableText(message, mediaGroupMessages)

        if (mediaItems.isNotEmpty()) {
            return runCatching {
                val uris = ArrayList<Uri>(mediaItems.size)
                val mimeTypes = mutableSetOf<String>()
                mediaItems.forEach { item ->
                    val file = File(item.fileLocalPath!!)
                    uris.add(
                        FileProvider.getUriForFile(
                            context,
                            "${context.packageName}.fileprovider",
                            file
                        )
                    )
                    mimeTypes.add(resolveMimeType(item))
                }
                val resolvedMime = when {
                    mimeTypes.size == 1 -> mimeTypes.first()
                    mimeTypes.all { it.startsWith("image/") } -> "image/*"
                    mimeTypes.all { it.startsWith("video/") } -> "video/*"
                    else -> "*/*"
                }
                val intent = if (uris.size == 1) {
                    Intent(Intent.ACTION_SEND).apply {
                        type = resolvedMime
                        putExtra(Intent.EXTRA_STREAM, uris.first())
                        if (!text.isNullOrBlank()) putExtra(Intent.EXTRA_TEXT, text)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                } else {
                    Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                        type = resolvedMime
                        putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                        if (!text.isNullOrBlank()) putExtra(Intent.EXTRA_TEXT, text)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                }
                context.startActivity(Intent.createChooser(intent, null))
                true
            }.onFailure {
                Log.e("MessageActionsHelper", "Failed to share media", it)
            }.getOrDefault(false)
        }

        if (!text.isNullOrBlank()) {
            return runCatching {
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                context.startActivity(Intent.createChooser(intent, null))
                true
            }.onFailure {
                Log.e("MessageActionsHelper", "Failed to share text", it)
            }.getOrDefault(false)
        }

        return false
    }

    /** Сохраняет локальные медиа/файлы сообщения в MediaStore (API 29+). */
    suspend fun saveMediaToDevice(
        context: Context,
        message: Message,
        mediaGroupMessages: List<Message>? = null
    ): Boolean = withContext(Dispatchers.IO) {
        val mediaItems = localMediaMessages(message, mediaGroupMessages)
        if (mediaItems.isEmpty()) return@withContext false

        val resolver = context.contentResolver
        var savedAny = false
        for (item in mediaItems) {
            val sourceFile = File(item.fileLocalPath ?: continue)
            if (!sourceFile.isFile) continue

            val mimeType = resolveMimeType(item)
            val displayName = buildDisplayName(item, sourceFile)
            val (collectionUri, relativePath) = when (item.type) {
                MessageType.PHOTO, MessageType.ANIMATION, MessageType.STICKER ->
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI to "${Environment.DIRECTORY_PICTURES}/Botgram"
                MessageType.VIDEO, MessageType.VIDEO_NOTE ->
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI to "${Environment.DIRECTORY_MOVIES}/Botgram"
                MessageType.AUDIO, MessageType.VOICE ->
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to "${Environment.DIRECTORY_MUSIC}/Botgram"
                else ->
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI to "${Environment.DIRECTORY_DOWNLOADS}/Botgram"
            }

            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }

            val insertedUri = runCatching { resolver.insert(collectionUri, values) }.getOrNull()
                ?: continue

            val copied = runCatching {
                resolver.openOutputStream(insertedUri)?.use { out ->
                    sourceFile.inputStream().use { input ->
                        input.copyTo(out)
                    }
                } ?: error("OutputStream is null")

                val doneValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                resolver.update(insertedUri, doneValues, null, null)
                true
            }.onFailure {
                Log.e("MessageActionsHelper", "Failed to save ${sourceFile.name}", it)
                runCatching { resolver.delete(insertedUri, null, null) }
            }.getOrDefault(false)

            if (copied) savedAny = true
        }
        savedAny
    }

    private fun buildDisplayName(message: Message, sourceFile: File): String {
        val rawName = message.fileName?.takeIf(String::isNotBlank)
        if (rawName != null) return rawName
        val ext = message.fileExtension?.trimStart('.')?.takeIf(String::isNotBlank)
            ?: sourceFile.extension.takeIf(String::isNotBlank)
            ?: when (message.type) {
                MessageType.PHOTO -> "jpg"
                MessageType.VIDEO, MessageType.VIDEO_NOTE -> "mp4"
                MessageType.ANIMATION -> "gif"
                MessageType.VOICE -> "ogg"
                MessageType.AUDIO -> "mp3"
                MessageType.STICKER -> "webp"
                else -> "bin"
            }
        return "botgram_${message.messageId}.$ext"
    }

    fun resolveMimeType(message: Message): String {
        val ext = message.fileExtension?.trimStart('.')?.lowercase(Locale.ROOT)
            ?: message.fileName?.substringAfterLast('.', "")?.lowercase(Locale.ROOT)
        val fromExt = ext?.takeIf(String::isNotBlank)?.let {
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(it)
        }
        if (!fromExt.isNullOrBlank()) return fromExt

        return when (message.type) {
            MessageType.PHOTO -> "image/jpeg"
            MessageType.ANIMATION -> "image/gif"
            MessageType.STICKER -> "image/webp"
            MessageType.VIDEO, MessageType.VIDEO_NOTE -> "video/mp4"
            MessageType.AUDIO -> "audio/mpeg"
            MessageType.VOICE -> "audio/ogg"
            else -> "*/*"
        }
    }

    fun formatFileSize(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.getDefault(), "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.getDefault(), "%.1f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.getDefault(), "%.2f GB", gb)
    }

    fun formatDuration(seconds: Long): String {
        val mins = seconds / 60
        val secs = seconds % 60
        val hours = mins / 60
        return if (hours > 0) {
            String.format(Locale.getDefault(), "%d:%02d:%02d", hours, mins % 60, secs)
        } else {
            String.format(Locale.getDefault(), "%d:%02d", mins, secs)
        }
    }
}
