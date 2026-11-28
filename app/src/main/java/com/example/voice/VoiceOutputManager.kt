package com.example.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

class VoiceOutputManager(context: Context) {
    private val appContext = context.applicationContext

    private val _isReady = MutableStateFlow(false)
    val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    private val _speakingMessageId = MutableStateFlow<String?>(null)
    val speakingMessageId: StateFlow<String?> = _speakingMessageId.asStateFlow()

    private var tts: TextToSpeech? = null
    private var pendingSpeak: Pair<String, String>? = null

    init {
        tts = TextToSpeech(appContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val langResult = tts?.setLanguage(Locale.getDefault())
                if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts?.setLanguage(Locale.US)
                }
                tts?.setSpeechRate(1.02f)
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        // Active message tracking already set on speak call
                    }

                    override fun onDone(utteranceId: String?) {
                        if (utteranceId?.endsWith("_last") == true) {
                            _speakingMessageId.value = null
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        _speakingMessageId.value = null
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        Log.w(TAG, "TTS error code: $errorCode for $utteranceId")
                        _speakingMessageId.value = null
                    }
                })
                _isReady.value = true
                pendingSpeak?.let { (id, text) ->
                    pendingSpeak = null
                    speak(id, text)
                }
            } else {
                Log.e(TAG, "TextToSpeech initialization failed with status: $status")
                _isReady.value = false
            }
        }
    }

    fun speak(messageId: String, rawText: String) {
        val cleanText = sanitizeForSpeech(rawText)
        if (cleanText.isBlank()) return

        if (!_isReady.value) {
            pendingSpeak = messageId to cleanText
            return
        }

        val engine = tts ?: return
        engine.stop()
        _speakingMessageId.value = messageId

        val maxLen = TextToSpeech.getMaxSpeechInputLength().coerceAtMost(3500)
        val chunks = splitIntoChunks(cleanText, maxLen)
        chunks.forEachIndexed { index, chunk ->
            val queueMode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            val suffix = if (index == chunks.lastIndex) "_last" else "_$index"
            engine.speak(chunk, queueMode, null, "$messageId$suffix")
        }
    }

    fun stop() {
        pendingSpeak = null
        tts?.stop()
        _speakingMessageId.value = null
    }

    fun release() {
        pendingSpeak = null
        tts?.stop()
        tts?.shutdown()
        tts = null
        _speakingMessageId.value = null
    }

    private fun sanitizeForSpeech(raw: String): String {
        return raw
            .replace(Regex("```[\\s\\S]*?```"), " Code example omitted. ")
            .replace(Regex("`([^`]*)`"), "$1")
            .replace(Regex("\\*\\*([^*]*)\\*\\*"), "$1")
            .replace(Regex("\\*([^*]*)\\*"), "$1")
            .replace(Regex("(?m)^#{1,6}\\s+"), "")
            .replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun splitIntoChunks(text: String, maxLen: Int): List<String> {
        if (text.length <= maxLen) return listOf(text)
        val result = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            val end = (start + maxLen).coerceAtMost(text.length)
            if (end == text.length) {
                result.add(text.substring(start))
                break
            }
            val splitAt = text.lastIndexOf('.', end).takeIf { it > start + maxLen / 2 }
                ?: text.lastIndexOf(' ', end).takeIf { it > start + maxLen / 2 }
                ?: end
            result.add(text.substring(start, splitAt).trim())
            start = splitAt
            while (start < text.length && (text[start] == ' ' || text[start] == '.')) start++
        }
        return result.filter { it.isNotBlank() }
    }

    companion object {
        private const val TAG = "VoiceOutputManager"
    }
}
