package com.heofen.botgram

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.heofen.botgram.data.auth.TelegramTokenValidator
import com.heofen.botgram.data.local.NotificationPreferences
import com.heofen.botgram.data.local.TokenManager
import com.heofen.botgram.data.remote.telegramapi.HttpTelegramGateway
import com.heofen.botgram.database.AppDatabase
import com.heofen.botgram.di.SessionManager
import com.heofen.botgram.services.GetUpdates
import com.heofen.botgram.services.MessageNotifier
import com.heofen.botgram.ui.BotgramNavHost
import com.heofen.botgram.ui.screens.login.LoginScreen
import com.heofen.botgram.ui.theme.BotgramTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject
import java.io.File

/**
 * Корневая `Activity`, которая выбирает между экраном логина и основной навигацией.
 */
class MainActivity : ComponentActivity() {
    private val sessionManager: SessionManager by inject()
    private val tokenManager: TokenManager by inject()
    private val tokenValidator: TelegramTokenValidator by inject()
    private val database: AppDatabase by inject()
    private val notificationPreferences: NotificationPreferences by inject()

    private val pendingChatId = mutableStateOf<Long?>(null)

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* решение пользователя сохраняется системой; UI не реагирует на отказ */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        pendingChatId.value = extractChatId(intent)

        val token = tokenManager.getToken()

        if (token.isNullOrBlank()) {
            setContent {
                BotgramTheme {
                    LoginScreen(
                        onCheckToken = { inputToken ->
                            withContext(Dispatchers.IO) {
                                try {
                                    // Проверяем токен через Telegram API до сохранения.
                                    val isValid = tokenValidator.validate(inputToken)
                                    if (isValid) {
                                        tokenManager.saveToken(inputToken)
                                        sessionManager.clearSession()
                                        Log.i("Login", "Token is valid. Saved.")
                                    } else {
                                        Log.w("Login", "Telegram API returned invalid token")
                                    }
                                    isValid
                                } catch (e: Exception) {
                                    Log.e("Login", "Network error: ${e.message}")
                                    false
                                }
                            }
                        },
                        onLoginSuccess = ::restartApp
                    )
                }
            }
            return
        }

        startUpdateService()
        ensureNotificationPermission()

        setContent {
            BotgramTheme {
                BotgramNavHost(
                    onLogOut = ::logOut,
                    pendingChatId = pendingChatId.value,
                    onPendingChatHandled = { pendingChatId.value = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractChatId(intent)?.let { pendingChatId.value = it }
    }

    private fun extractChatId(intent: Intent?): Long? {
        if (intent == null || !intent.hasExtra(MessageNotifier.EXTRA_CHAT_ID)) return null
        return intent.getLongExtra(MessageNotifier.EXTRA_CHAT_ID, 0L).takeIf { it != 0L }
    }

    /** Запрашивает разрешение на показ уведомлений начиная с Android 13. */
    private fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun restartApp() {
        val restartIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        finish()
        startActivity(restartIntent)
    }

    /** Очищает токен, базу, настройки уведомлений, кеш и session-scoped зависимости, затем перезапускает приложение. */
    private fun logOut() {
        stopService(Intent(applicationContext, GetUpdates::class.java))
        tokenManager.clearToken()
        sessionManager.clearSession()
        notificationPreferences.clearAll()
        applicationContext.getSharedPreferences(HttpTelegramGateway.SYNC_PREFS_NAME, MODE_PRIVATE)
            .edit().clear().apply()
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                runCatching { database.clearAllTables() }
                listOf("media", "avatars", "uploads").forEach { folder ->
                    runCatching { File(cacheDir, folder).deleteRecursively() }
                }
            }
            restartApp()
        }
    }

    /** Запускает foreground-сервис, отвечающий за long polling Telegram API. */
    private fun startUpdateService() {
        val intent = Intent(this, GetUpdates::class.java)
        ContextCompat.startForegroundService(this, intent)
    }
}
