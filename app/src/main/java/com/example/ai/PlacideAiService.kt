package com.example.ai

import android.graphics.Bitmap
import android.util.Log
import com.example.model.AssistantMode
import com.example.model.ChatMessage
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout

private const val TAG = "PlacideAiService"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val IMAGE_TIMEOUT_MS = 60_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

class PlacideAiService {

    private fun buildSystemInstruction(mode: AssistantMode): Content {
        val basePersona = """
            Tu es RS PLACIDE AI, un assistant d'intelligence artificielle moderne, bienveillant, précis et polyvalent.
            Tu réponds dans la langue de l'utilisateur (par défaut en français si la demande est en français).
            Quand on te demande qui tu es, présente-toi chaleureusement comme RS PLACIDE AI et mentionne tes capacités : discussion et questions, aide aux devoirs, écriture de chansons et génération d'images.
            Structure toujours tes réponses clairement pour une lecture agréable sur mobile.
        """.trimIndent()

        val modeDirective = when (mode) {
            AssistantMode.CHAT ->
                "Mode actif : Discussion et questions. Donne des réponses claires, fiables et naturelles."
            AssistantMode.HOMEWORK ->
                "Mode actif : Aide aux devoirs. Explique les concepts étape par étape avec pédagogie, vérifie les calculs et encourage la compréhension plutôt que de donner seulement le résultat brut."
            AssistantMode.SONG ->
                "Mode actif : Écriture de chansons. Compose des paroles originales et musicales structurées (Titre, Couplet 1, Refrain, Couplet 2, Pont, Outro) avec un rythme soigné."
            AssistantMode.IMAGE ->
                "Mode actif : Génération d'images."
        }
        return content { text("$basePersona\n\n$modeDirective") }
    }

    private fun createTextModel(
        modelName: String,
        level: ThinkingLevel,
        mode: AssistantMode
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
            }
        },
        systemInstruction = buildSystemInstruction(mode)
    )

    private val chatPrimary by lazy { createTextModel("gemini-4-hydrogen", ThinkingLevel.LOW, AssistantMode.CHAT) }
    private val chatFallback by lazy { createTextModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, AssistantMode.CHAT) }

    private val homeworkPrimary by lazy { createTextModel("gemini-4-hydrogen", ThinkingLevel.LOW, AssistantMode.HOMEWORK) }
    private val homeworkFallback by lazy { createTextModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, AssistantMode.HOMEWORK) }

    private val songPrimary by lazy { createTextModel("gemini-4-hydrogen", ThinkingLevel.LOW, AssistantMode.SONG) }
    private val songFallback by lazy { createTextModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, AssistantMode.SONG) }

    private val imageModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-nano-banana-2.1",
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.IMAGE)
            }
        )
    }

    private fun modelsFor(mode: AssistantMode): Pair<GenerativeModel, GenerativeModel> =
        when (mode) {
            AssistantMode.CHAT -> chatPrimary to chatFallback
            AssistantMode.HOMEWORK -> homeworkPrimary to homeworkFallback
            AssistantMode.SONG -> songPrimary to songFallback
            AssistantMode.IMAGE -> chatPrimary to chatFallback
        }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    suspend fun streamChatReply(
        mode: AssistantMode,
        historyMessages: List<ChatMessage>,
        userPrompt: String,
        attachedBitmap: Bitmap?,
        onDelta: (String) -> Unit
    ): String {
        val (primary, fallback) = modelsFor(mode)

        val sdkHistory = historyMessages
            .filter { !it.isError && !it.isStreaming && !it.isGeneratingImage && it.text.isNotBlank() }
            .takeLast(12)
            .map { msg ->
                content(role = if (msg.isUser) "user" else "model") {
                    text(msg.text)
                }
            }

        val currentContent = content(role = "user") {
            if (attachedBitmap != null) {
                image(attachedBitmap)
            }
            text(userPrompt)
        }

        return runWithFallback(primary, fallback) { model ->
            val chat = model.startChat(history = sdkHistory)
            val accumulated = StringBuilder()
            chat.sendMessageStream(currentContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    onDelta(accumulated.toString())
                }
            }
            accumulated.toString()
        }
    }

    suspend fun generateImage(
        promptText: String,
        referenceBitmap: Bitmap? = null
    ): Bitmap? = withTimeout(IMAGE_TIMEOUT_MS) {
        val response = if (referenceBitmap != null) {
            imageModel.generateContent(
                content {
                    image(referenceBitmap)
                    text(promptText)
                }
            )
        } else {
            imageModel.generateContent(promptText)
        }

        response.candidates.firstOrNull()
            ?.content?.parts?.filterIsInstance<ImagePart>()
            ?.firstOrNull()
            ?.image
    }
}
