package com.example.model

import android.graphics.Bitmap
import androidx.annotation.StringRes
import com.example.R
import java.util.UUID

enum class AssistantMode(
    @StringRes val titleRes: Int,
    @StringRes val shortRes: Int,
    @StringRes val descriptionRes: Int,
    @StringRes val placeholderRes: Int,
    val starterPrompt: String
) {
    CHAT(
        titleRes = R.string.mode_chat_title,
        shortRes = R.string.mode_chat_short,
        descriptionRes = R.string.mode_chat_desc,
        placeholderRes = R.string.input_placeholder,
        starterPrompt = "Bonjour RS PLACIDE AI, qui es-tu ?"
    ),
    HOMEWORK(
        titleRes = R.string.mode_homework_title,
        shortRes = R.string.mode_homework_short,
        descriptionRes = R.string.mode_homework_desc,
        placeholderRes = R.string.input_placeholder_homework,
        starterPrompt = "Explique-moi étape par étape comment résoudre l'équation 3x + 7 = 22."
    ),
    SONG(
        titleRes = R.string.mode_song_title,
        shortRes = R.string.mode_song_short,
        descriptionRes = R.string.mode_song_desc,
        placeholderRes = R.string.input_placeholder_song,
        starterPrompt = "Écris-moi une chanson afropop joyeuse sur le courage, les rêves et l'avenir."
    ),
    IMAGE(
        titleRes = R.string.mode_image_title,
        shortRes = R.string.mode_image_short,
        descriptionRes = R.string.mode_image_desc,
        placeholderRes = R.string.input_placeholder_image,
        starterPrompt = "Une ville futuriste africaine illuminée au coucher du soleil, style cinématographique."
    )
}

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val isUser: Boolean,
    val text: String = "",
    val mode: AssistantMode = AssistantMode.CHAT,
    val attachmentBitmap: Bitmap? = null,
    val generatedBitmap: Bitmap? = null,
    val isStreaming: Boolean = false,
    val isGeneratingImage: Boolean = false,
    val isError: Boolean = false
)
