package com.example.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.PlacideAiService
import com.example.model.AssistantMode
import com.example.model.ChatMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

private const val TAG = "AssistantViewModel"
private const val MAX_IMAGE_DIMENSION = 1280

data class AssistantUiState(
    val activeMode: AssistantMode = AssistantMode.CHAT,
    val messages: List<ChatMessage> = emptyList(),
    val inputText: String = "",
    val attachedBitmap: Bitmap? = null,
    val isGenerating: Boolean = false,
    val isDarkTheme: Boolean = true,
    val isListening: Boolean = false,
    val transientNotice: String? = null
)

class AssistantViewModel(
    private val aiService: PlacideAiService = PlacideAiService()
) : ViewModel() {

    private val _uiState = MutableStateFlow(AssistantUiState())
    val uiState: StateFlow<AssistantUiState> = _uiState.asStateFlow()

    private var activeJob: Job? = null
    private var lastSubmittedPrompt: String? = null
    private var lastSubmittedMode: AssistantMode = AssistantMode.CHAT
    private var lastSubmittedBitmap: Bitmap? = null

    fun selectMode(mode: AssistantMode) {
        _uiState.update { it.copy(activeMode = mode) }
    }

    fun updateInputText(text: String) {
        _uiState.update { it.copy(inputText = text) }
    }

    fun applyStarterPrompt(mode: AssistantMode, prefillOnly: Boolean = false) {
        _uiState.update { state ->
            state.copy(
                activeMode = mode,
                inputText = if (prefillOnly) mode.starterPrompt else state.inputText
            )
        }
        if (!prefillOnly) {
            sendMessage(promptOverride = mode.starterPrompt)
        }
    }

    fun setListening(listening: Boolean) {
        _uiState.update { it.copy(isListening = listening) }
    }

    fun applyVoiceTranscription(spokenText: String, isFinal: Boolean) {
        if (spokenText.isBlank()) return
        _uiState.update { state ->
            state.copy(
                inputText = spokenText.trim(),
                isListening = if (isFinal) false else state.isListening
            )
        }
    }

    fun showNotice(message: String) {
        _uiState.update { it.copy(transientNotice = message) }
    }

    fun consumeNotice() {
        _uiState.update { it.copy(transientNotice = null) }
    }

    fun toggleTheme() {
        _uiState.update { it.copy(isDarkTheme = !it.isDarkTheme) }
    }

    fun startNewConversation() {
        activeJob?.cancel()
        _uiState.update {
            it.copy(
                messages = emptyList(),
                inputText = "",
                attachedBitmap = null,
                isGenerating = false
            )
        }
    }

    fun clearAttachment() {
        _uiState.update { it.copy(attachedBitmap = null) }
    }

    fun attachImageUri(context: Context, uri: Uri) {
        viewModelScope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                decodeAndScaleBitmap(context, uri)
            }
            if (bitmap != null) {
                _uiState.update { it.copy(attachedBitmap = bitmap) }
            } else {
                showNotice("Impossible de charger l'image sélectionnée.")
            }
        }
    }

    fun sendMessage(promptOverride: String? = null) {
        val currentState = _uiState.value
        if (currentState.isGenerating) return

        val prompt = (promptOverride ?: currentState.inputText).trim()
        val bitmap = currentState.attachedBitmap
        if (prompt.isEmpty() && bitmap == null) return

        val effectivePrompt = if (prompt.isEmpty()) "Analyse cette image." else prompt
        val mode = currentState.activeMode

        lastSubmittedPrompt = effectivePrompt
        lastSubmittedMode = mode
        lastSubmittedBitmap = bitmap

        val userMessage = ChatMessage(
            id = UUID.randomUUID().toString(),
            isUser = true,
            text = effectivePrompt,
            mode = mode,
            attachmentBitmap = bitmap
        )

        val assistantMessageId = UUID.randomUUID().toString()
        val placeholderMessage = ChatMessage(
            id = assistantMessageId,
            isUser = false,
            text = "",
            mode = mode,
            isStreaming = mode != AssistantMode.IMAGE,
            isGeneratingImage = mode == AssistantMode.IMAGE
        )

        val historySnapshot = currentState.messages

        _uiState.update {
            it.copy(
                messages = it.messages + userMessage + placeholderMessage,
                inputText = if (promptOverride == null) "" else it.inputText,
                attachedBitmap = null,
                isGenerating = true,
                isListening = false
            )
        }

        activeJob = viewModelScope.launch {
            if (mode == AssistantMode.IMAGE) {
                executeImageGeneration(assistantMessageId, effectivePrompt, bitmap)
            } else {
                executeTextStreaming(assistantMessageId, mode, historySnapshot, effectivePrompt, bitmap)
            }
        }
    }

    fun retryLastMessage() {
        val prompt = lastSubmittedPrompt ?: return
        val currentMessages = _uiState.value.messages
        val cleaned = if (currentMessages.lastOrNull()?.isError == true) {
            currentMessages.dropLast(1)
        } else {
            currentMessages
        }
        val assistantMessageId = UUID.randomUUID().toString()
        val mode = lastSubmittedMode
        val placeholderMessage = ChatMessage(
            id = assistantMessageId,
            isUser = false,
            text = "",
            mode = mode,
            isStreaming = mode != AssistantMode.IMAGE,
            isGeneratingImage = mode == AssistantMode.IMAGE
        )
        _uiState.update {
            it.copy(
                messages = cleaned + placeholderMessage,
                isGenerating = true
            )
        }
        activeJob = viewModelScope.launch {
            if (mode == AssistantMode.IMAGE) {
                executeImageGeneration(assistantMessageId, prompt, lastSubmittedBitmap)
            } else {
                executeTextStreaming(assistantMessageId, mode, cleaned.dropLast(1), prompt, lastSubmittedBitmap)
            }
        }
    }

    private suspend fun executeTextStreaming(
        assistantMessageId: String,
        mode: AssistantMode,
        history: List<ChatMessage>,
        prompt: String,
        bitmap: Bitmap?
    ) {
        try {
            val fullReply = aiService.streamChatReply(
                mode = mode,
                historyMessages = history,
                userPrompt = prompt,
                attachedBitmap = bitmap
            ) { accumulatedText ->
                updateAssistantMessage(assistantMessageId) { msg ->
                    msg.copy(text = accumulatedText, isStreaming = true)
                }
            }

            if (fullReply.isNotBlank()) {
                updateAssistantMessage(assistantMessageId) { msg ->
                    msg.copy(text = fullReply, isStreaming = false, isError = false)
                }
            } else {
                updateAssistantMessage(assistantMessageId) { msg ->
                    msg.copy(
                        text = "Le modèle n'a renvoyé aucune réponse.",
                        isStreaming = false,
                        isError = true
                    )
                }
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Text generation timed out", e)
            updateAssistantMessage(assistantMessageId) { msg ->
                msg.copy(
                    text = "La réponse a expiré après plusieurs tentatives. Veuillez réessayer.",
                    isStreaming = false,
                    isError = true
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Text generation failed", e)
            updateAssistantMessage(assistantMessageId) { msg ->
                msg.copy(
                    text = e.localizedMessage ?: "Une erreur est survenue lors de la génération.",
                    isStreaming = false,
                    isError = true
                )
            }
        } finally {
            _uiState.update { it.copy(isGenerating = false) }
        }
    }

    private suspend fun executeImageGeneration(
        assistantMessageId: String,
        prompt: String,
        referenceBitmap: Bitmap?
    ) {
        try {
            val generatedBitmap = aiService.generateImage(prompt, referenceBitmap)
            if (generatedBitmap != null) {
                updateAssistantMessage(assistantMessageId) { msg ->
                    msg.copy(
                        text = prompt,
                        generatedBitmap = generatedBitmap,
                        isGeneratingImage = false,
                        isError = false
                    )
                }
            } else {
                updateAssistantMessage(assistantMessageId) { msg ->
                    msg.copy(
                        text = "Aucune image n'a été renvoyée par le modèle.",
                        isGeneratingImage = false,
                        isError = true
                    )
                }
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Image generation timed out after 60s", e)
            updateAssistantMessage(assistantMessageId) { msg ->
                msg.copy(
                    text = "La génération d'image a expiré après 60 secondes. Veuillez réessayer.",
                    isGeneratingImage = false,
                    isError = true
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Image generation failed", e)
            updateAssistantMessage(assistantMessageId) { msg ->
                msg.copy(
                    text = e.localizedMessage ?: "Échec de la génération d'image.",
                    isGeneratingImage = false,
                    isError = true
                )
            }
        } finally {
            _uiState.update { it.copy(isGenerating = false) }
        }
    }

    private fun updateAssistantMessage(
        id: String,
        transform: (ChatMessage) -> ChatMessage
    ) {
        _uiState.update { state ->
            state.copy(
                messages = state.messages.map { msg ->
                    if (msg.id == id) transform(msg) else msg
                }
            )
        }
    }

    private fun decodeAndScaleBitmap(context: Context, uri: Uri): Bitmap? {
        return try {
            val raw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                    decoder.isMutableRequired = false
                }
            } else {
                @Suppress("DEPRECATION")
                MediaStore.Images.Media.getBitmap(context.contentResolver, uri)
            }
            val maxDim = maxOf(raw.width, raw.height)
            if (maxDim <= MAX_IMAGE_DIMENSION) {
                raw
            } else {
                val scale = MAX_IMAGE_DIMENSION.toFloat() / maxDim.toFloat()
                val width = (raw.width * scale).toInt().coerceAtLeast(1)
                val height = (raw.height * scale).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(raw, width, height, true)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to decode attached image", e)
            null
        }
    }
}
