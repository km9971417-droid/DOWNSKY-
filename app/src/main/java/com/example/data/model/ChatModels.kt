package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class ChatSession(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val lastMessagePreview: String = "",
    val messageCount: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ChatMessage(
    @DocumentId val id: String = "",
    val userId: String = "",
    val role: String = ROLE_USER,
    val messageType: String = TYPE_TEXT,
    val content: String = "",
    val imagePrompt: String? = null,
    val localImageFileName: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null
) {
    fun isUserMessage(): Boolean = role == ROLE_USER
    fun isImageMessage(): Boolean = messageType == TYPE_IMAGE

    companion object {
        const val ROLE_USER = "user"
        const val ROLE_MODEL = "model"
        const val TYPE_TEXT = "text"
        const val TYPE_IMAGE = "image"
    }
}

enum class ComposerMode {
    ASK,
    IMAGE
}

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}
