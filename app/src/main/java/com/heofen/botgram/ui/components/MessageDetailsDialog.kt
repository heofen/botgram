package com.heofen.botgram.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.heofen.botgram.R
import com.heofen.botgram.database.tables.Message
import com.heofen.botgram.database.tables.User
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DETAILS_DATE_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm:ss", Locale.getDefault())

/** Диалог с локальной информацией о сообщении (ID, отправитель, тип, даты, параметры файла). */
@Composable
fun MessageDetailsDialog(
    message: Message,
    sender: User?,
    onDismissRequest: () -> Unit
) {
    val context = LocalContext.current
    val rows = remember(message, sender, context) {
        buildList {
            add(context.getString(R.string.message_details_id) to message.messageId.toString())
            add(context.getString(R.string.message_details_chat_id) to message.chatId.toString())
            val senderLabel = buildString {
                if (sender != null) {
                    append(sender.displayName())
                    if (!sender.username.isNullOrBlank()) {
                        append(" (@${sender.username})")
                    }
                } else if (message.senderId != null) {
                    append(message.senderId)
                }
            }
            if (senderLabel.isNotBlank()) {
                add(context.getString(R.string.message_details_sender) to senderLabel)
            }
            add(context.getString(R.string.message_details_type) to message.type.name)
            add(
                context.getString(R.string.message_details_sent) to
                    formatDetailsTimestamp(message.timestamp)
            )
            if (message.isEdited && message.editedAt != null) {
                add(
                    context.getString(R.string.message_details_edited) to
                        formatDetailsTimestamp(message.editedAt)
                )
            }
            if (message.replyMsgId != null) {
                add(
                    context.getString(R.string.message_details_reply_to) to
                        message.replyMsgId.toString()
                )
            }
            message.fileName?.takeIf(String::isNotBlank)?.let { name ->
                add(context.getString(R.string.message_details_file_name) to name)
            }
            val fileSize = message.fileSize
                ?: message.fileLocalPath?.let { path -> File(path).takeIf(File::isFile)?.length() }
            if (fileSize != null && fileSize > 0L) {
                add(
                    context.getString(R.string.message_details_file_size) to
                        MessageActionsHelper.formatFileSize(fileSize)
                )
            }
            if (message.width != null && message.height != null) {
                add(
                    context.getString(R.string.message_details_resolution) to
                        "${message.width}×${message.height}"
                )
            }
            if (message.duration != null && message.duration > 0L) {
                add(
                    context.getString(R.string.message_details_duration) to
                        MessageActionsHelper.formatDuration(message.duration)
                )
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = {
            Text(text = stringResource(R.string.message_details_title))
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                rows.forEachIndexed { index, (label, value) ->
                    MessageDetailRow(
                        label = label,
                        value = value,
                        onClick = {
                            val clipboard = context.getSystemService(ClipboardManager::class.java)
                            clipboard?.setPrimaryClip(ClipData.newPlainText(label, value))
                            Toast.makeText(
                                context,
                                context.getString(R.string.profile_value_copied),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    )
                    if (index < rows.lastIndex) {
                        HorizontalDivider(
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismissRequest) {
                Text(text = stringResource(R.string.message_details_close))
            }
        }
    )
}

@Composable
private fun MessageDetailRow(
    label: String,
    value: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 12.dp)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            ),
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
    }
}

private fun formatDetailsTimestamp(timestampMillis: Long): String {
    return Instant.ofEpochMilli(timestampMillis)
        .atZone(ZoneId.systemDefault())
        .format(DETAILS_DATE_FORMATTER)
}
