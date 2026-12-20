package com.heofen.botgram.ui.screens.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.heofen.botgram.ChatType
import com.heofen.botgram.data.local.NotificationPreferences
import com.heofen.botgram.data.remote.TelegramChatMember
import com.heofen.botgram.data.repository.ChatRepository
import com.heofen.botgram.data.repository.UserRepository
import com.heofen.botgram.database.tables.Chat
import com.heofen.botgram.database.tables.User
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

data class ProfileUiState(
    val chat: Chat? = null,
    val user: User? = null,
    val membersCount: Int? = null,
    val admins: List<TelegramChatMember>? = null,
    val isLoading: Boolean = true
)

enum class ProfileTarget {
    CHAT,
    USER
}

@OptIn(ExperimentalCoroutinesApi::class)
class ProfileViewModel(
    private val target: ProfileTarget,
    private val profileId: Long,
    private val chatRepository: ChatRepository,
    private val userRepository: UserRepository,
    private val notificationPreferences: NotificationPreferences
) : ViewModel() {
    private var chatAvatarLoadRequested = false
    private var userAvatarLoadRequested = false
    private var userBioLoadRequested = false
    private var chatInfoLoadRequested = false
    private var groupDetailsLoadRequested = false
    private val adminAvatarLoadRequested = ConcurrentHashMap.newKeySet<Long>()
    private val adminAvatarFlows = ConcurrentHashMap<Long, Flow<String?>>()

    private val _uiState = MutableStateFlow(ProfileUiState())
    val uiState: StateFlow<ProfileUiState> = _uiState.asStateFlow()

    /** Идентификатор чата, к которому относится переключатель уведомлений. */
    private val notificationChatId: Long? = if (target == ProfileTarget.CHAT) profileId else null

    /**
     * Состояние переключателя уведомлений: true — уведомления включены.
     */
    val notificationsEnabled: StateFlow<Boolean?> = if (notificationChatId != null) {
        notificationPreferences
            .observeMuted(notificationChatId)
            .map { muted -> !muted }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = !notificationPreferences.isMuted(notificationChatId)
            )
    } else {
        MutableStateFlow<Boolean?>(null)
    }

    fun setNotificationsEnabled(enabled: Boolean) {
        val chatId = notificationChatId ?: return
        notificationPreferences.setMuted(chatId, !enabled)
    }

    init {
        observeProfile()
    }

    private fun observeProfile() {
        viewModelScope.launch {
            when (target) {
                ProfileTarget.CHAT -> {
                    chatRepository.observeById(profileId)
                        .flatMapLatest { chat ->
                            if (chat?.type == ChatType.PRIVATE) {
                                userRepository.observeById(chat.id).map { user -> chat to user }
                            } else {
                                flowOf(chat to null)
                            }
                        }
                        .collectLatest { (chat, user) ->
                            _uiState.update {
                                it.copy(
                                    chat = chat,
                                    user = user,
                                    isLoading = false
                                )
                            }

                            requestProfileAssets(chat, user)
                        }
                }

                ProfileTarget.USER -> {
                    userRepository.observeById(profileId)
                        .collectLatest { user ->
                            _uiState.update {
                                it.copy(
                                    chat = null,
                                    user = user,
                                    isLoading = false
                                )
                            }

                            requestProfileAssets(chat = null, user = user)
                        }
                }
            }
        }
    }

    private fun requestProfileAssets(chat: Chat?, user: User?) {
        // Для личных чатов аватар совпадает с аватаром пользователя — не скачиваем его дважды.
        if (chat != null && chat.type != ChatType.PRIVATE && !chatAvatarLoadRequested) {
            chatAvatarLoadRequested = true
            viewModelScope.launch(Dispatchers.IO) {
                chatRepository.refreshAvatar(chat.id)
            }
        }

        if (chat != null && chat.type != ChatType.PRIVATE && !chatInfoLoadRequested) {
            chatInfoLoadRequested = true
            viewModelScope.launch(Dispatchers.IO) {
                chatRepository.refreshChatInfo(chat.id)
            }
        }

        if (chat != null && chat.type != ChatType.PRIVATE && !groupDetailsLoadRequested) {
            groupDetailsLoadRequested = true
            viewModelScope.launch(Dispatchers.IO) {
                coroutineScope {
                    val countDeferred = async { chatRepository.getChatMemberCount(chat.id) }
                    val adminsDeferred = async { chatRepository.getChatAdministrators(chat.id) }
                    val count = countDeferred.await()
                    val admins = adminsDeferred.await()
                    _uiState.update {
                        it.copy(
                            membersCount = count,
                            admins = admins
                        )
                    }
                }
            }
        }

        val userId = user?.id ?: chat?.takeIf { it.type == ChatType.PRIVATE }?.id
        if (userId != null && !userAvatarLoadRequested) {
            userAvatarLoadRequested = true
            viewModelScope.launch(Dispatchers.IO) {
                userRepository.refreshAvatar(userId)
            }
        }

        val username = user?.username ?: chat?.takeIf { it.type == ChatType.PRIVATE }?.username
        if (userId != null && username != null && !userBioLoadRequested) {
            userBioLoadRequested = true
            viewModelScope.launch(Dispatchers.IO) {
                userRepository.refreshBio(userId = userId, username = username)
            }
        }
    }

    fun getAdminAvatar(adminId: Long): Flow<String?> {
        if (adminAvatarLoadRequested.add(adminId)) {
            viewModelScope.launch(Dispatchers.IO) {
                userRepository.loadAvatarIfMissing(adminId)
            }
        }
        return adminAvatarFlows.computeIfAbsent(adminId) {
            userRepository.observeById(adminId).map { it?.avatarLocalPath }
        }
    }
}
