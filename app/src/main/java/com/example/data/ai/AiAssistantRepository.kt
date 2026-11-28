package com.example.data.ai

import android.graphics.Bitmap
import android.util.Log
import com.example.data.model.ChatMessage
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout

class AiAssistantRepository {

    private val chatModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = generationConfig {
                temperature = 0.7f
                maxOutputTokens = 4096
            },
            systemInstruction = content {
                text(
                    """
                    You are Lumina, a sharp, patient, and thorough AI assistant.
                    Always give complete, clear, well-structured answers so the user truly understands the topic rather than receiving vague or cut-off replies.
                    - Break complex concepts down step by step using numbered lists, clear headings, and concrete examples.
                    - When writing code or formulas, wrap them in clean fenced code blocks and explain how each part works.
                    - Keep your tone friendly, encouraging, and direct without unnecessary filler.
                    """.trimIndent()
                )
            }
        )
    }

    private val imageModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-nano-banana-2.1",
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.IMAGE)
            }
        )
    }

    fun streamReply(
        historyMessages: List<ChatMessage>,
        userPrompt: String
    ): Flow<String> = flow {
        val mappedHistory = historyMessages.takeLast(20).map { msg ->
            val role = if (msg.isUserMessage()) "user" else "model"
            val textBody = if (msg.isImageMessage()) {
                val p = msg.imagePrompt ?: msg.content
                "[Generated an image for prompt: $p]"
            } else {
                msg.content
            }
            content(role) { text(textBody) }
        }

        try {
            withTimeout(60_000L) {
                val chat = chatModel.startChat(history = mappedHistory)
                chat.sendMessageStream(userPrompt).collect { chunk ->
                    val chunkText = chunk.text.orEmpty()
                    if (chunkText.isNotEmpty()) {
                        emit(chunkText)
                    }
                }
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Chat streaming timed out", e)
            throw IllegalStateException("Response timed out after 60 seconds. Please try again.", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Chat streaming failed", e)
            throw e
        }
    }

    suspend fun generateImage(prompt: String): Bitmap {
        return try {
            withTimeout(60_000L) {
                val response = imageModel.generateContent(prompt)
                val imagePart = response.candidates.firstOrNull()
                    ?.content?.parts?.filterIsInstance<ImagePart>()
                    ?.firstOrNull()
                imagePart?.image
                    ?: throw IllegalStateException("The image model did not return an image. Please refine your prompt and try again.")
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Image generation timed out", e)
            throw IllegalStateException("Image generation timed out after 60 seconds. Please try again.", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Image generation failed", e)
            throw e
        }
    }

    companion object {
        private const val TAG = "AiAssistantRepo"
    }
}
