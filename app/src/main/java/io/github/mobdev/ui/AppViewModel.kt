package io.github.mobdev.ui

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.github.mobdev.data.ApiError
import io.github.mobdev.data.ApiException
import io.github.mobdev.data.ChatRepository
import io.github.mobdev.data.SessionState
import io.github.mobdev.data.api.ChatMessage
import io.github.mobdev.data.cache.ChatCacheStore
import io.github.mobdev.data.cache.PendingMessageStore
import io.github.mobdev.data.cache.PendingTextMessage
import io.github.mobdev.data.cache.isLocalMessage
import io.github.mobdev.data.cache.localId
import io.github.mobdev.data.cache.mergeMessages
import io.github.mobdev.data.cache.toChatMessage
import io.github.mobdev.data.network.ChatWebSocketClient
import io.github.mobdev.data.network.NetworkModule
import io.github.mobdev.data.network.NetworkMonitor
import io.github.mobdev.data.network.TokenHolder
import io.github.mobdev.data.session.SessionStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val PAGE_SIZE = 20
private const val PENDING_FLUSH_MAX_ATTEMPTS = 8

class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext
    private val tokenHolder = TokenHolder()
    private val sessionStore = SessionStore(appContext)
    private val chatCacheStore = ChatCacheStore(appContext)
    private val pendingMessageStore = PendingMessageStore(appContext)
    private val networkMonitor = NetworkMonitor(appContext)
    private val repository = ChatRepository(
        api = NetworkModule.createApi(tokenHolder),
        sessionStore = sessionStore,
        tokenHolder = tokenHolder
    )
    private val webSocketClient = ChatWebSocketClient()
    private val flushMutex = Mutex()
    private var pendingFlushJob: Job? = null

    private val _uiState = MutableStateFlow(AppUiState())
    val uiState: StateFlow<AppUiState> = _uiState.asStateFlow()

    init {
        bootstrap()
        observeNetwork()
    }

    fun onLoginChanged(value: String) {
        _uiState.update { it.copy(loginInput = value) }
    }

    fun onPasswordChanged(value: String) {
        _uiState.update { it.copy(passwordInput = value) }
    }

    fun onRegistrationNameChanged(value: String) {
        _uiState.update { it.copy(registrationNameInput = value) }
    }

    fun showRegistration() {
        _uiState.update { it.copy(authMode = AuthMode.Registration, registrationError = null) }
    }

    fun showLogin() {
        _uiState.update { it.copy(authMode = AuthMode.Login, registrationError = null) }
    }

    fun login() {
        val name = uiState.value.loginInput.trim()
        val password = uiState.value.passwordInput
        if (name.isBlank() || password.isBlank()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, loginError = null) }
            runCatching { repository.login(name, password) }
                .onSuccess {
                    _uiState.update {
                        it.copy(
                            isAuthorized = true,
                            isLoading = false,
                            username = name
                        )
                    }
                    restoreCachedData()
                    connectWebSocket(name)
                    refreshChannels()
                    schedulePendingFlush()
                }
                .onFailure { handleLoginError(it) }
        }
    }

    fun register() {
        val name = uiState.value.registrationNameInput.trim()
        if (name.isBlank()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, registrationError = null) }
            runCatching { repository.register(name) }
                .onSuccess { password ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            authMode = AuthMode.Login,
                            loginInput = name,
                            passwordInput = password,
                            registeredPassword = password
                        )
                    }
                }
                .onFailure { handleRegistrationError(it) }
        }
    }

    fun refreshChannels() {
        viewModelScope.launch {
            _uiState.update { it.copy(isChannelsLoading = true, errorMessage = null) }
            runCatching { repository.loadChannels() }
                .onSuccess { channels ->
                    chatCacheStore.saveChannels(channels)
                    _uiState.update {
                        it.copy(
                            channels = channels,
                            isChannelsLoading = false
                        )
                    }
                    schedulePendingFlush()
                }
                .onFailure { error ->
                    val cached = chatCacheStore.loadChannels()
                    if (cached.isNotEmpty()) {
                        _uiState.update {
                            it.copy(
                                channels = cached,
                                isChannelsLoading = false
                            )
                        }
                    } else {
                        handleRepositoryError(error) { state -> state.copy(isChannelsLoading = false) }
                    }
                }
        }
    }

    fun openChat(chat: String) {
        viewModelScope.launch {
            val cached = chatCacheStore.loadMessages(chat)
            val current = uiState.value.messagesByChat[chat]
            val messages = when {
                !current.isNullOrEmpty() -> current
                cached.isNotEmpty() -> cached
                else -> emptyList()
            }
            _uiState.update {
                it.copy(
                    selectedChat = chat,
                    errorMessage = null,
                    messagesByChat = if (messages.isNotEmpty()) {
                        it.messagesByChat + (chat to messages)
                    } else {
                        it.messagesByChat
                    }
                )
            }
            schedulePendingFlush()
            loadMessages(chat, reset = messages.isEmpty())
        }
    }

    fun closeChat() {
        _uiState.update { it.copy(selectedChat = null) }
    }

    fun loadMore() {
        val state = uiState.value
        val chat = state.selectedChat ?: return
        if (!state.canLoadMoreByChat.getOrDefault(chat, true)) return
        val oldestId = state.messagesByChat[chat]
            .orEmpty()
            .firstOrNull()
            ?.id
            ?.toLongOrNull()
            ?: return
        loadMessages(chat, reset = false, lastKnownId = oldestId, reverse = true)
    }

    fun sendMessage() {
        val state = uiState.value
        val chat = state.selectedChat ?: return
        val text = state.outgoingText.trim()
        val username = state.username ?: return
        if (text.isBlank()) return
        viewModelScope.launch {
            if (!networkMonitor.isCurrentlyOnline()) {
                queueTextMessage(from = username, to = chat, text = text)
                return@launch
            }
            _uiState.update { it.copy(isSending = true) }
            runCatching { repository.sendTextMessage(from = username, to = chat, text = text) }
                .onSuccess {
                    _uiState.update { it.copy(isSending = false, outgoingText = "") }
                    loadMessages(chat = chat, reset = true)
                }
                .onFailure { error ->
                    if ((error as? ApiException)?.error == ApiError.Network) {
                        queueTextMessage(from = username, to = chat, text = text)
                        _uiState.update { it.copy(isSending = false) }
                    } else {
                        handleRepositoryError(error) { stateCopy -> stateCopy.copy(isSending = false) }
                    }
                }
        }
    }

    fun sendImage(uri: Uri) {
        val state = uiState.value
        val chat = state.selectedChat ?: return
        val username = state.username ?: return
        if (!networkMonitor.isCurrentlyOnline()) {
            _uiState.update { it.copy(errorMessage = UiError.PhotoNetwork) }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isSending = true, errorMessage = null) }
            runCatching {
                val payload = readUriPayload(uri)
                repository.sendImageMessage(
                    from = username,
                    to = chat,
                    imageBytes = payload.bytes,
                    fileName = payload.fileName,
                    mimeType = payload.mimeType
                )
            }
                .onSuccess {
                    _uiState.update { it.copy(isSending = false) }
                    loadMessages(chat = chat, reset = true)
                }
                .onFailure { handleImageSendError(it) { stateCopy -> stateCopy.copy(isSending = false) } }
        }
    }

    fun onOutgoingTextChanged(value: String) {
        _uiState.update { it.copy(outgoingText = value) }
    }

    fun openImage(path: String) {
        _uiState.update { it.copy(fullScreenImagePath = path) }
    }

    fun closeImage() {
        _uiState.update { it.copy(fullScreenImagePath = null) }
    }

    fun handleBack(isLandscape: Boolean) {
        val state = uiState.value
        when {
            state.fullScreenImagePath != null -> closeImage()
            isLandscape && state.selectedChat != null -> closeChat()
            !isLandscape && state.selectedChat != null -> closeChat()
        }
    }

    fun logout() {
        viewModelScope.launch {
            repository.logout()
            webSocketClient.disconnect()
            chatCacheStore.clear()
            pendingMessageStore.clear()
            _uiState.update {
                it.copy(
                    isAuthorized = false,
                    selectedChat = null,
                    messagesByChat = emptyMap(),
                    channels = emptyList(),
                    fullScreenImagePath = null,
                    pendingMessageCount = 0
                )
            }
        }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun clearInfoMessage() {
        _uiState.update { it.copy(infoMessage = null) }
    }

    fun clearLoginError() {
        _uiState.update { it.copy(loginError = null) }
    }

    fun clearRegisteredPassword() {
        _uiState.update { it.copy(registeredPassword = null) }
    }

    fun showCreateChannelDialog() {
        _uiState.update { it.copy(isCreateChannelDialogVisible = true) }
    }

    fun hideCreateChannelDialog() {
        _uiState.update {
            it.copy(
                isCreateChannelDialogVisible = false,
                createChannelNameInput = "",
                createChannelFirstMessageInput = ""
            )
        }
    }

    fun onCreateChannelNameChanged(value: String) {
        _uiState.update { it.copy(createChannelNameInput = value) }
    }

    fun onCreateChannelFirstMessageChanged(value: String) {
        _uiState.update { it.copy(createChannelFirstMessageInput = value) }
    }

    fun createChannel() {
        val state = uiState.value
        val username = state.username ?: return
        val rawName = state.createChannelNameInput.trim()
        val message = state.createChannelFirstMessageInput.trim()
        if (rawName.isBlank()) {
            _uiState.update { it.copy(errorMessage = UiError.ChannelNameRequired) }
            return
        }
        if (message.isBlank()) {
            _uiState.update { it.copy(errorMessage = UiError.ChannelMessageRequired) }
            return
        }
        val channelName = if (rawName.endsWith("@channel")) rawName else "$rawName@channel"
        viewModelScope.launch {
            if (!networkMonitor.isCurrentlyOnline()) {
                queueTextMessage(from = username, to = channelName, text = message)
                _uiState.update {
                    val channels = if (channelName in it.channels) it.channels else (it.channels + channelName).sorted()
                    it.copy(
                        channels = channels,
                        selectedChat = channelName,
                        createChannelNameInput = "",
                        createChannelFirstMessageInput = "",
                        isCreateChannelDialogVisible = false,
                        infoMessage = UiInfo.MessageQueued
                    )
                }
                chatCacheStore.saveChannels(uiState.value.channels)
                return@launch
            }
            _uiState.update { it.copy(isSending = true) }
            runCatching { repository.sendTextMessage(from = username, to = channelName, text = message) }
                .onSuccess {
                    _uiState.update {
                        val channels = if (channelName in it.channels) it.channels else (it.channels + channelName).sorted()
                        it.copy(
                            isSending = false,
                            channels = channels,
                            selectedChat = channelName,
                            createChannelNameInput = "",
                            createChannelFirstMessageInput = "",
                            isCreateChannelDialogVisible = false
                        )
                    }
                    chatCacheStore.saveChannels(uiState.value.channels)
                    loadMessages(channelName, reset = true)
                }
                .onFailure { error ->
                    if ((error as? ApiException)?.error == ApiError.Network) {
                        queueTextMessage(from = username, to = channelName, text = message)
                        _uiState.update {
                            val channels = if (channelName in it.channels) it.channels else (it.channels + channelName).sorted()
                            it.copy(
                                isSending = false,
                                channels = channels,
                                selectedChat = channelName,
                                createChannelNameInput = "",
                                createChannelFirstMessageInput = "",
                                isCreateChannelDialogVisible = false,
                                infoMessage = UiInfo.MessageQueued
                            )
                        }
                        chatCacheStore.saveChannels(uiState.value.channels)
                    } else {
                        handleRepositoryError(error) { stateCopy -> stateCopy.copy(isSending = false) }
                    }
                }
        }
    }

    private suspend fun readUriPayload(uri: Uri): SelectedImage = withContext(Dispatchers.IO) {
        val resolver = getApplication<Application>().contentResolver
        val mimeType = resolver.getType(uri)
            ?.takeIf { it.startsWith("image/") }
            ?: "image/jpeg"
        val fileName = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                val columnIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (columnIndex >= 0 && cursor.moveToFirst()) {
                    cursor.getString(columnIndex)
                } else {
                    null
                }
            } ?: "upload.jpg"
        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("Unable to read selected image")
        SelectedImage(fileName = fileName, mimeType = mimeType, bytes = bytes)
    }

    private fun bootstrap() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val session = repository.bootstrapSession()
            _uiState.update {
                it.copy(
                    loginInput = session.name.orEmpty(),
                    passwordInput = session.password.orEmpty()
                )
            }
            tryAutoLogin(session)
        }
    }

    private suspend fun tryAutoLogin(session: SessionState) {
        val name = session.name
        val password = session.password
        if (name.isNullOrBlank() || password.isNullOrBlank()) {
            _uiState.update { it.copy(isLoading = false, isAuthorized = false) }
            return
        }
        runCatching { repository.login(name, password) }
            .onSuccess {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isAuthorized = true,
                        username = name
                    )
                }
                restoreCachedData()
                connectWebSocket(name)
                refreshChannels()
                schedulePendingFlush()
            }
            .onFailure {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isAuthorized = false
                    )
                }
            }
    }

    private fun loadMessages(
        chat: String,
        reset: Boolean,
        lastKnownId: Long = 0L,
        reverse: Boolean = false
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(isMessagesLoading = true, errorMessage = null) }
            runCatching {
                repository.loadMessages(
                    chat = chat,
                    limit = PAGE_SIZE,
                    lastKnownId = lastKnownId,
                    reverse = reverse
                )
            }.onSuccess { incoming ->
                var merged = emptyList<ChatMessage>()
                _uiState.update { state ->
                    val current = if (reset) {
                        state.messagesByChat[chat].orEmpty().filter(::isLocalMessage)
                    } else {
                        state.messagesByChat[chat].orEmpty()
                    }
                    merged = mergeMessages(current, incoming, prepend = reverse)
                    state.copy(
                        isMessagesLoading = false,
                        messagesByChat = state.messagesByChat + (chat to merged),
                        canLoadMoreByChat = state.canLoadMoreByChat + (chat to (incoming.size >= PAGE_SIZE))
                    )
                }
                chatCacheStore.saveMessages(chat, merged.filterNot(::isLocalMessage))
                schedulePendingFlush()
            }.onFailure { error ->
                val cached = chatCacheStore.loadMessages(chat)
                if (cached.isNotEmpty()) {
                    _uiState.update { state ->
                        val pending = state.messagesByChat[chat].orEmpty().filter(::isLocalMessage)
                        state.copy(
                            isMessagesLoading = false,
                            messagesByChat = state.messagesByChat + (chat to mergeMessages(cached, pending))
                        )
                    }
                } else {
                    _uiState.update { it.copy(isMessagesLoading = false) }
                    val isNetworkError = (error as? ApiException)?.error == ApiError.Network
                    if (!isNetworkError) {
                        handleRepositoryError(error) { state -> state.copy(isMessagesLoading = false) }
                    }
                }
            }
        }
    }

    private fun handleLoginError(throwable: Throwable) {
        val loginError = when ((throwable as? ApiException)?.error) {
            ApiError.InvalidCredentials,
            ApiError.Unauthorized -> LoginError.InvalidCredentials
            else -> LoginError.Generic
        }
        _uiState.update { it.copy(isLoading = false, loginError = loginError) }
    }

    private fun handleRepositoryError(throwable: Throwable, fallback: (AppUiState) -> AppUiState) {
        val apiError = (throwable as? ApiException)?.error
        if (apiError == ApiError.Unauthorized) {
            viewModelScope.launch {
                repository.clearSessionToken()
            }
            webSocketClient.disconnect()
            _uiState.update {
                fallback(
                    it.copy(
                        isAuthorized = false,
                        selectedChat = null,
                        fullScreenImagePath = null,
                        errorMessage = null
                    )
                )
            }
            return
        }
        val message = when (apiError) {
            ApiError.Network -> UiError.Network
            else -> UiError.Generic
        }
        _uiState.update { state ->
            fallback(state).copy(errorMessage = message)
        }
    }

    private fun connectWebSocket(username: String) {
        val token = repository.currentToken() ?: return
        webSocketClient.connect(
            username = username,
            token = token
        ) { message ->
            viewModelScope.launch {
                val chatName = message.to
                var updatedMessages = emptyList<ChatMessage>()
                var updatedChannels = emptyList<String>()
                _uiState.update { state ->
                    val existing = state.messagesByChat[chatName].orEmpty()
                    updatedChannels = if (chatName in state.channels) {
                        state.channels
                    } else {
                        (state.channels + chatName).sorted()
                    }
                    updatedMessages = mergeMessages(existing, listOf(message))
                    state.copy(
                        channels = updatedChannels,
                        messagesByChat = state.messagesByChat + (chatName to updatedMessages)
                    )
                }
                chatCacheStore.saveMessages(chatName, updatedMessages.filterNot(::isLocalMessage))
                chatCacheStore.saveChannels(updatedChannels)
            }
        }
    }

    private fun observeNetwork() {
        viewModelScope.launch {
            networkMonitor.isOnline.collect { online ->
                _uiState.update { it.copy(isOnline = online) }
                if (online && uiState.value.isAuthorized) {
                    syncWhenOnline()
                }
            }
        }
    }

    private fun schedulePendingFlush() {
        if (uiState.value.pendingMessageCount == 0) return
        pendingFlushJob?.cancel()
        pendingFlushJob = viewModelScope.launch {
            repeat(PENDING_FLUSH_MAX_ATTEMPTS) { attempt ->
                if (!isActive || uiState.value.pendingMessageCount == 0) return@launch
                if (uiState.value.isAuthorized && networkMonitor.isCurrentlyOnline()) {
                    flushPendingMessages()
                    if (uiState.value.pendingMessageCount == 0) return@launch
                }
                delay(if (attempt == 0) 1_000L else 4_000L)
            }
        }
    }

    private suspend fun restoreCachedData() {
        val cachedChannels = chatCacheStore.loadChannels()
        val cachedMessages = chatCacheStore.loadAllMessages()
        val pending = pendingMessageStore.loadAll()
        val messagesWithPending = applyPendingMessages(cachedMessages, pending)
        _uiState.update { state ->
            state.copy(
                channels = cachedChannels.ifEmpty { state.channels },
                messagesByChat = messagesWithPending.ifEmpty { state.messagesByChat },
                pendingMessageCount = pending.size
            )
        }
    }

    private suspend fun syncWhenOnline() {
        delay(500)
        uiState.value.username?.let { connectWebSocket(it) }
        flushPendingMessages()
        if (!uiState.value.isChannelsLoading) {
            refreshChannels()
        }
        uiState.value.selectedChat?.let { chat ->
            loadMessages(chat, reset = false)
        }
        schedulePendingFlush()
    }

    private suspend fun flushPendingMessages() {
        flushMutex.withLock {
            val pending = pendingMessageStore.loadAll()
            if (pending.isEmpty()) {
                reconcilePendingUi(emptyList())
                return
            }
            val affectedChats = mutableSetOf<String>()
            for (message in pending) {
                val result = runCatching {
                    repository.sendTextMessage(from = message.from, to = message.to, text = message.text)
                }
                if (result.isSuccess) {
                    pendingMessageStore.remove(message.localId)
                    removeLocalMessage(message.to, message.localId)
                    affectedChats += message.to
                }
            }
            val remaining = pendingMessageStore.loadAll()
            reconcilePendingUi(remaining)
            if (affectedChats.isNotEmpty()) {
                affectedChats.forEach { chat ->
                    loadMessages(chat, reset = false)
                }
            }
        }
    }

    private suspend fun reconcilePendingUi(pending: List<PendingTextMessage>) {
        val pendingIds = pending.map { localId(it.localId) }.toSet()
        _uiState.update { state ->
            val updatedMessages = state.messagesByChat.mapValues { (_, messages) ->
                messages.filter { message ->
                    !isLocalMessage(message) || message.id in pendingIds
                }
            }
            state.copy(
                messagesByChat = updatedMessages,
                pendingMessageCount = pending.size
            )
        }
    }

    private suspend fun queueTextMessage(from: String, to: String, text: String) {
        val pending = PendingTextMessage.create(from = from, to = to, text = text)
        pendingMessageStore.enqueue(pending)
        val optimistic = pending.toChatMessage()
        var updatedMessages = emptyList<ChatMessage>()
        _uiState.update { state ->
            val existing = state.messagesByChat[to].orEmpty()
            updatedMessages = mergeMessages(existing, listOf(optimistic))
            state.copy(
                outgoingText = if (state.selectedChat == to) "" else state.outgoingText,
                pendingMessageCount = state.pendingMessageCount + 1,
                infoMessage = UiInfo.MessageQueued,
                messagesByChat = state.messagesByChat + (to to updatedMessages)
            )
        }
        chatCacheStore.saveMessages(to, updatedMessages.filterNot(::isLocalMessage))
        schedulePendingFlush()
    }

    private suspend fun removeLocalMessage(chat: String, localMessageId: String) {
        var updatedMessages = emptyList<ChatMessage>()
        _uiState.update { state ->
            updatedMessages = state.messagesByChat[chat].orEmpty()
                .filterNot { it.id == localId(localMessageId) }
            state.copy(messagesByChat = state.messagesByChat + (chat to updatedMessages))
        }
        chatCacheStore.saveMessages(chat, updatedMessages.filterNot(::isLocalMessage))
    }

    private fun applyPendingMessages(
        messagesByChat: Map<String, List<ChatMessage>>,
        pending: List<PendingTextMessage>
    ): Map<String, List<ChatMessage>> {
        if (pending.isEmpty()) return messagesByChat
        return pending.fold(messagesByChat) { acc, message ->
            val chat = message.to
            val existing = acc[chat].orEmpty()
            acc + (chat to mergeMessages(existing, listOf(message.toChatMessage())))
        }
    }

    private fun handleRegistrationError(throwable: Throwable) {
        val apiError = (throwable as? ApiException)?.error
        val registrationError = when (apiError) {
            is ApiError.Http -> if (apiError.code == 409) RegistrationError.NameTaken else RegistrationError.Generic
            ApiError.Network -> RegistrationError.Network
            else -> RegistrationError.Generic
        }
        _uiState.update { it.copy(isLoading = false, registrationError = registrationError) }
    }

    override fun onCleared() {
        webSocketClient.disconnect()
        super.onCleared()
    }

    private fun handleImageSendError(throwable: Throwable, fallback: (AppUiState) -> AppUiState) {
        val apiError = (throwable as? ApiException)?.error
        if (apiError == ApiError.Unauthorized) {
            handleRepositoryError(throwable, fallback)
            return
        }
        val message = when {
            throwable is IllegalStateException -> UiError.PhotoRead
            apiError == ApiError.Network -> UiError.PhotoNetwork
            apiError is ApiError.Http -> UiError.PhotoHttp(apiError.code)
            else -> UiError.PhotoGeneric
        }
        _uiState.update { state ->
            fallback(state).copy(errorMessage = message)
        }
    }

    class Factory(private val application: Application) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
            return AppViewModel(application) as T
        }
    }
}

data class AppUiState(
    val isLoading: Boolean = false,
    val isOnline: Boolean = true,
    val isAuthorized: Boolean = false,
    val loginInput: String = "",
    val passwordInput: String = "",
    val registrationNameInput: String = "",
    val username: String? = null,
    val authMode: AuthMode = AuthMode.Login,
    val loginError: LoginError? = null,
    val registrationError: RegistrationError? = null,
    val registeredPassword: String? = null,
    val channels: List<String> = emptyList(),
    val selectedChat: String? = null,
    val messagesByChat: Map<String, List<ChatMessage>> = emptyMap(),
    val canLoadMoreByChat: Map<String, Boolean> = emptyMap(),
    val outgoingText: String = "",
    val isChannelsLoading: Boolean = false,
    val isMessagesLoading: Boolean = false,
    val isSending: Boolean = false,
    val isCreateChannelDialogVisible: Boolean = false,
    val createChannelNameInput: String = "",
    val createChannelFirstMessageInput: String = "",
    val fullScreenImagePath: String? = null,
    val pendingMessageCount: Int = 0,
    val errorMessage: UiError? = null,
    val infoMessage: UiInfo? = null
)

sealed interface UiInfo {
    data object MessageQueued : UiInfo
}

enum class LoginError {
    InvalidCredentials,
    Generic
}

enum class RegistrationError {
    NameTaken,
    Network,
    Generic
}

enum class AuthMode {
    Login,
    Registration
}

sealed interface UiError {
    data object Network : UiError
    data object Generic : UiError
    data object PhotoNetwork : UiError
    data object PhotoRead : UiError
    data class PhotoHttp(val code: Int) : UiError
    data object PhotoGeneric : UiError
    data object ChannelNameRequired : UiError
    data object ChannelMessageRequired : UiError
}

private data class SelectedImage(
    val fileName: String,
    val mimeType: String,
    val bytes: ByteArray
)
