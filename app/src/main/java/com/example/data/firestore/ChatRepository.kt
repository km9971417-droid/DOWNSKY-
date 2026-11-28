package com.example.data.firestore

import com.example.data.model.ChatMessage
import com.example.data.model.ChatSession
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class ChatRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    private fun requireUserId(expectedUserId: String): String {
        val uid = auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
        check(uid == expectedUserId) { "Signed-in user changed; refusing cross-user operation." }
        return uid
    }

    fun observeChats(userId: String): Flow<List<ChatSession>> = flow {
        if (userId.isBlank() || auth.currentUser?.uid != userId) {
            emit(emptyList())
            return@flow
        }
        val path = "users/$userId/chats"
        emitAll(
            db.collection("users")
                .document(userId)
                .collection("chats")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        ChatSession::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeMessages(userId: String, chatId: String): Flow<List<ChatMessage>> = flow {
        if (userId.isBlank() || chatId.isBlank() || auth.currentUser?.uid != userId) {
            emit(emptyList())
            return@flow
        }
        val path = "users/$userId/chats/$chatId/messages"
        emitAll(
            db.collection("users")
                .document(userId)
                .collection("chats")
                .document(chatId)
                .collection("messages")
                .orderBy("createdAt", Query.Direction.ASCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        ChatMessage::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun createChat(
        userId: String,
        title: String,
        preview: String
    ): Result<String> {
        var docPath = "users/$userId/chats"
        return try {
            val uid = requireUserId(userId)
            val chatRef = db.collection("users").document(uid).collection("chats").document()
            docPath = chatRef.path
            val safeTitle = title.trim().ifBlank { "New Conversation" }.take(120)
            val safePreview = preview.trim().take(300)
            val payload = mapOf(
                "userId" to uid,
                "title" to safeTitle,
                "lastMessagePreview" to safePreview,
                "messageCount" to 0L,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            chatRef.set(payload).await()
            Result.success(chatRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun addMessageAndTouchChat(
        userId: String,
        chatId: String,
        role: String,
        messageType: String,
        content: String,
        imagePrompt: String? = null,
        localImageFileName: String? = null,
        newMessageCount: Long,
        previewText: String
    ): Result<String> {
        var docPath = "users/$userId/chats/$chatId/messages"
        return try {
            val uid = requireUserId(userId)
            require(chatId.isNotBlank()) { "Chat ID must not be blank" }
            val chatRef = db.collection("users").document(uid).collection("chats").document(chatId)
            val msgRef = chatRef.collection("messages").document()
            docPath = msgRef.path

            val safeRole = if (role == ChatMessage.ROLE_MODEL) ChatMessage.ROLE_MODEL else ChatMessage.ROLE_USER
            val safeType = if (messageType == ChatMessage.TYPE_IMAGE) ChatMessage.TYPE_IMAGE else ChatMessage.TYPE_TEXT
            val safeContent = content.take(40000)
            val safePrompt = imagePrompt?.trim()?.take(2000)?.takeIf { it.isNotEmpty() }
            val safeFile = localImageFileName?.trim()?.take(255)?.takeIf { it.isNotEmpty() }

            val msgPayload = mapOf(
                "userId" to uid,
                "role" to safeRole,
                "messageType" to safeType,
                "content" to safeContent,
                "imagePrompt" to safePrompt,
                "localImageFileName" to safeFile,
                "createdAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }

            msgRef.set(msgPayload).await()

            val safePreview = previewText.trim().take(300)
            val safeCount = newMessageCount.coerceIn(0L, 10000L)
            chatRef.update(
                mapOf(
                    "lastMessagePreview" to safePreview,
                    "messageCount" to safeCount,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            Result.success(msgRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteChat(userId: String, chatId: String): Result<List<String>> {
        val chatPath = "users/$userId/chats/$chatId"
        return try {
            val uid = requireUserId(userId)
            require(chatId.isNotBlank()) { "Chat ID must not be blank" }
            val chatRef = db.collection("users").document(uid).collection("chats").document(chatId)
            val messagesSnap = chatRef.collection("messages").get().await()
            val localFiles = messagesSnap.documents.mapNotNull { it.getString("localImageFileName") }

            messagesSnap.documents.chunked(400).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { doc -> batch.delete(doc.reference) }
                batch.commit().await()
            }
            chatRef.delete().await()
            Result.success(localFiles)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, chatPath)
            Result.failure(e)
        }
    }
}
