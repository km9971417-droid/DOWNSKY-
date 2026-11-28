package com.example.ui.chat

import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.R
import com.example.data.ai.AiAssistantRepository
import com.example.data.ai.LocalImageStorage
import com.example.data.firestore.ChatRepository
import com.example.data.model.ChatMessage
import com.example.data.model.ChatSession
import com.example.data.model.ComposerMode
import com.example.data.model.UiState
import com.example.voice.VoiceOutputManager
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModel(
    private val chatRepository: ChatRepository,
    private val aiRepository: AiAssistantRepository,
    private val imageStorage: LocalImageStorage,
    private val voiceManager: VoiceOutputManager,
    private val currentUserId: String
) : ViewModel() {

    private val _selectedChatId = MutableStateFlow<String?>(null)
    val selectedChatId: StateFlow<String?> = _selectedChatId.asStateFlow()

    private val _composerMode = MutableStateFlow(ComposerMode.ASK)
    val composerMode: StateFlow<ComposerMode> = _composerMode.asStateFlow()

    private val _autoSpeakEnabled = MutableStateFlow(false)
    val autoSpeakEnabled: StateFlow<Boolean> = _autoSpeakEnabled.asStateFlow()

    private val _streamingReply = MutableStateFlow<String?>(null)
    val streamingReply: StateFlow<String?> = _streamingReply.asStateFlow()

    private val _isGeneratingText = MutableStateFlow(false)
    val isGeneratingText: StateFlow<Boolean> = _isGeneratingText.asStateFlow()

    private val _isGeneratingImage = MutableStateFlow(false)
    val isGeneratingImage: StateFlow<Boolean> = _isGeneratingImage.asStateFlow()

    private val _actionError = MutableStateFlow<String?>(null)
    val actionError: StateFlow<String?> = _actionError.asStateFlow()

    private val _imageBitmaps = MutableStateFlow<Map<String, Bitmap>>(emptyMap())
    val imageBitmaps: StateFlow<Map<String, Bitmap>> = _imageBitmaps.asStateFlow()

    val speakingMessageId: StateFlow<String?> = voiceManager.speakingMessageId

    private var activeGenerationJob: Job? = null

    val chatsState: StateFlow<UiState<List<ChatSession>>> =
        chatRepository.observeChats(currentUserId)
            .map<List<ChatSession>, UiState<List<ChatSession>>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing chats", rootError)
                emit(UiState.Error(rootError.localizedMessage ?: "Failed to load past chats."))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = UiState.Loading
            )

    val messagesState: StateFlow<UiState<List<ChatMessage>>> =
        _selectedChatId
            .flatMapLatest { chatId ->
                if (chatId.isNullOrBlank()) {
                    flowOf(UiState.Success(emptyList()))
                } else {
                    chatRepository.observeMessages(currentUserId, chatId)
                        .map<List<ChatMessage>, UiState<List<ChatMessage>>> { messages ->
                            preloadImages(messages)
                            UiState.Success(messages)
                        }
                        .catch { error ->
                            val firestoreError = generateSequence(error) { it.cause }
                                .filterIsInstance<FirebaseFirestoreException>()
                                .firstOrNull()
                            if (firestoreError == null && error is CancellationException) throw error
                            val rootError = firestoreError ?: error
                            Log.w(TAG, "Error observing messages", rootError)
                            emit(UiState.Error(rootError.localizedMessage ?: "Failed to load messages."))
                        }
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = UiState.Success(emptyList())
            )

    private fun preloadImages(messages: List<ChatMessage>) {
        val missingFiles = messages
            .mapNotNull { it.localImageFileName }
            .filter { it.isNotBlank() && !_imageBitmaps.value.containsKey(it) }
            .distinct()

        if (missingFiles.isEmpty()) return
        viewModelScope.launch {
            missingFiles.forEach { fileName ->
                val bmp = imageStorage.loadBitmap(fileName)
                if (bmp != null) {
                    _imageBitmaps.update { it + (fileName to bmp) }
                }
            }
        }
    }

    fun startNewChat() {
        activeGenerationJob?.cancel()
        _isGeneratingText.value = false
        _isGeneratingImage.value = false
        _streamingReply.value = null
        _actionError.value = null
        voiceManager.stop()
        _selectedChatId.value = null
    }

    fun selectChat(chatId: String) {
        if (_selectedChatId.value == chatId) return
        activeGenerationJob?.cancel()
        _isGeneratingText.value = false
        _isGeneratingImage.value = false
        _streamingReply.value = null
        _actionError.value = null
        voiceManager.stop()
        _selectedChatId.value = chatId
    }

    fun setComposerMode(mode: ComposerMode) {
        _composerMode.value = mode
    }

    fun toggleAutoSpeak() {
        val next = !_autoSpeakEnabled.value
        _autoSpeakEnabled.value = next
        if (!next) {
            voiceManager.stop()
        }
    }

    fun speakMessage(messageId: String, content: String) {
        if (speakingMessageId.value == messageId) {
            voiceManager.stop()
        } else {
            voiceManager.speak(messageId, content)
        }
    }

    fun stopSpeaking() {
        voiceManager.stop()
    }

    fun clearError() {
        _actionError.value = null
    }

    fun deleteChat(chatId: String) {
        viewModelScope.launch {
            if (_selectedChatId.value == chatId) {
                startNewChat()
            }
            val result = chatRepository.deleteChat(currentUserId, chatId)
            result.onSuccess { localFiles ->
                imageStorage.deleteImages(localFiles)
            }.onFailure { err ->
                _actionError.value = err.localizedMessage ?: "Could not delete chat."
            }
        }
    }

    fun sendPrompt(rawInput: String) {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty() || _isGeneratingText.value || _isGeneratingImage.value) return

        val isSlashImagine = trimmed.startsWith("/imagine ", ignoreCase = true)
        val shouldGenerateImage = isSlashImagine || _composerMode.value == ComposerMode.IMAGE
        val effectivePrompt = if (isSlashImagine) {
            trimmed.removePrefix("/imagine").removePrefix("/IMAGINE").trim()
        } else {
            trimmed
        }

        if (effectivePrompt.isBlank()) {
            _actionError.value = "Please enter a description for the image."
            return
        }

        _actionError.value = null
        voiceManager.stop()

        val priorMessages = (messagesState.value as? UiState.Success)?.data.orEmpty()
        var currentCount = priorMessages.size.toLong()

        activeGenerationJob = viewModelScope.launch {
            val chatId = _selectedChatId.value ?: run {
                val title = buildChatTitle(effectivePrompt, shouldGenerateImage)
                val created = chatRepository.createChat(
                    userId = currentUserId,
                    title = title,
                    preview = effectivePrompt
                )
                created.getOrElse { err ->
                    _actionError.value = err.localizedMessage ?: "Failed to start conversation."
                    return@launch
                }.also { newId ->
                    _selectedChatId.value = newId
                }
            }

            currentCount += 1L
            val userSaveResult = chatRepository.addMessageAndTouchChat(
                userId = currentUserId,
                chatId = chatId,
                role = ChatMessage.ROLE_USER,
                messageType = ChatMessage.TYPE_TEXT,
                content = trimmed,
                newMessageCount = currentCount,
                previewText = trimmed
            )
            if (userSaveResult.isFailure) {
                _actionError.value = userSaveResult.exceptionOrNull()?.localizedMessage
                    ?: "Could not save your message."
                return@launch
            }

            if (shouldGenerateImage) {
                handleImageGeneration(
                    chatId = chatId,
                    imagePrompt = effectivePrompt,
                    nextCount = currentCount + 1L
                )
            } else {
                handleTextStreaming(
                    chatId = chatId,
                    history = priorMessages,
                    userPrompt = effectivePrompt,
                    nextCount = currentCount + 1L
                )
            }
        }
    }

    private suspend fun handleTextStreaming(
        chatId: String,
        history: List<ChatMessage>,
        userPrompt: String,
        nextCount: Long
    ) {
        _isGeneratingText.value = true
        _streamingReply.value = ""
        val buffer = StringBuilder()
        try {
            aiRepository.streamReply(history, userPrompt).collect { chunk ->
                buffer.append(chunk)
                _streamingReply.value = buffer.toString()
            }
            val fullText = buffer.toString().trim()
            if (fullText.isBlank()) {
                _actionError.value = "Gemini returned an empty response. Please try again."
                return
            }

            val saveResult = chatRepository.addMessageAndTouchChat(
                userId = currentUserId,
                chatId = chatId,
                role = ChatMessage.ROLE_MODEL,
                messageType = ChatMessage.TYPE_TEXT,
                content = fullText,
                newMessageCount = nextCount,
                previewText = fullText.lineSequence().firstOrNull().orEmpty()
            )
            saveResult.onSuccess { msgId ->
                if (_autoSpeakEnabled.value) {
                    voiceManager.speak(msgId, fullText)
                }
            }.onFailure { err ->
                _actionError.value = err.localizedMessage ?: "Failed to save AI response."
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Text generation failed", e)
            _actionError.value = e.localizedMessage
                ?: "Unable to reach Gemini right now. Please try again."
        } finally {
            _isGeneratingText.value = false
            _streamingReply.value = null
        }
    }

    private suspend fun handleImageGeneration(
        chatId: String,
        imagePrompt: String,
        nextCount: Long
    ) {
        _isGeneratingImage.value = true
        try {
            val bitmap = aiRepository.generateImage(imagePrompt)
            val fileName = imageStorage.saveBitmap(bitmap)
            _imageBitmaps.update { it + (fileName to bitmap) }

            val caption = "Generated image for: \"$imagePrompt\""
            val saveResult = chatRepository.addMessageAndTouchChat(
                userId = currentUserId,
                chatId = chatId,
                role = ChatMessage.ROLE_MODEL,
                messageType = ChatMessage.TYPE_IMAGE,
                content = caption,
                imagePrompt = imagePrompt,
                localImageFileName = fileName,
                newMessageCount = nextCount,
                previewText = "Image: $imagePrompt"
            )
            saveResult.onFailure { err ->
                _actionError.value = err.localizedMessage ?: "Failed to save generated image."
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Image generation failed", e)
            _actionError.value = e.localizedMessage
                ?: "Image generation failed. Please check your Firebase Blaze plan or try a different prompt."
        } finally {
            _isGeneratingImage.value = false
        }
    }

    fun prepareSignOut() {
        activeGenerationJob?.cancel()
        voiceManager.stop()
    }

    private fun buildChatTitle(prompt: String, isImage: Boolean): String {
        val prefix = if (isImage) "Image: " else ""
        val clean = prompt.replace(Regex("\\s+"), " ").trim()
        val combined = "$prefix$clean"
        return if (combined.length <= 48) combined else combined.take(45).trimEnd() + "…"
    }

    override fun onCleared() {
        super.onCleared()
        voiceManager.release()
    }

    companion object {
        private const val TAG = "ChatViewModel"
        private const val STOP_TIMEOUT_MILLIS = 5000L

        fun provideFactory(currentUserId: String): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                ChatViewModel(
                    chatRepository = ChatRepository(db),
                    aiRepository = AiAssistantRepository(),
                    imageStorage = LocalImageStorage(app),
                    voiceManager = VoiceOutputManager(app),
                    currentUserId = currentUserId
                )
            }
        }
    }
}
