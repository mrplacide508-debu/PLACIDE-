package com.example

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ai.configureAppCheck
import com.example.ui.AssistantViewModel
import com.example.ui.components.ComposerBar
import com.example.ui.components.MessageBubble
import com.example.ui.components.ModeSelectorRow
import com.example.ui.components.TopBrandBar
import com.example.ui.components.VoiceRecognizerController
import com.example.ui.components.WelcomeDashboard
import com.example.ui.components.shareGeneratedBitmap
import com.example.ui.theme.RSPlacideAITheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure Firebase App Check with launch intent before any UI or Firebase calls
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        setContent {
            val viewModel: AssistantViewModel = viewModel()
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()

            RSPlacideAITheme(darkTheme = uiState.isDarkTheme) {
                RSPlacideScreen(viewModel = viewModel)
            }
        }
    }
}

@Composable
fun RSPlacideScreen(
    viewModel: AssistantViewModel
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()

    val copiedMessage = stringResource(R.string.copied_snackbar)
    val micPermissionDeniedMessage = stringResource(R.string.mic_permission_denied)

    val voiceController = remember(context) {
        VoiceRecognizerController(
            context = context,
            onListeningChanged = { listening -> viewModel.setListening(listening) },
            onResult = { text, isFinal -> viewModel.applyVoiceTranscription(text, isFinal) },
            onErrorMessage = { msg -> viewModel.showNotice(msg) }
        )
    }

    DisposableEffect(voiceController) {
        onDispose {
            voiceController.release()
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            voiceController.startListening()
        } else {
            viewModel.showNotice(micPermissionDeniedMessage)
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.attachImageUri(context, uri)
        }
    }

    LaunchedEffect(uiState.transientNotice) {
        val notice = uiState.transientNotice
        if (notice != null) {
            snackbarHostState.showSnackbar(notice)
            viewModel.consumeNotice()
        }
    }

    val lastMessageTextLength = uiState.messages.lastOrNull()?.text?.length ?: 0
    LaunchedEffect(uiState.messages.size, lastMessageTextLength) {
        if (uiState.messages.isNotEmpty()) {
            listState.animateScrollToItem(uiState.messages.lastIndex)
        }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                TopBrandBar(
                    isDarkTheme = uiState.isDarkTheme,
                    hasMessages = uiState.messages.isNotEmpty(),
                    onToggleTheme = viewModel::toggleTheme,
                    onNewChat = viewModel::startNewConversation
                )
                ModeSelectorRow(
                    activeMode = uiState.activeMode,
                    onSelectMode = viewModel::selectMode
                )
            }
        },
        bottomBar = {
            ComposerBar(
                inputText = uiState.inputText,
                activeMode = uiState.activeMode,
                attachedBitmap = uiState.attachedBitmap,
                isGenerating = uiState.isGenerating,
                isListening = uiState.isListening,
                onInputChange = viewModel::updateInputText,
                onSendClick = { viewModel.sendMessage() },
                onMicrophoneClick = {
                    if (uiState.isListening) {
                        voiceController.stopListening()
                    } else {
                        val hasPermission = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                        if (hasPermission) {
                            voiceController.startListening()
                        } else {
                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    }
                },
                onAttachImageClick = {
                    photoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                onClearAttachment = viewModel::clearAttachment
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            if (uiState.messages.isEmpty()) {
                WelcomeDashboard(
                    onSelectCard = { mode ->
                        viewModel.applyStarterPrompt(mode = mode, prefillOnly = true)
                    },
                    onQuickTestClick = {
                        viewModel.applyStarterPrompt(
                            mode = com.example.model.AssistantMode.CHAT,
                            prefillOnly = false
                        )
                    }
                )
            } else {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp),
                    modifier = Modifier
                        .widthIn(max = 720.dp)
                        .fillMaxSize()
                ) {
                    items(
                        items = uiState.messages,
                        key = { it.id }
                    ) { message ->
                        MessageBubble(
                            message = message,
                            onCopyText = { text ->
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("RS PLACIDE AI", text))
                                viewModel.showNotice(copiedMessage)
                            },
                            onShareImage = { bitmap, prompt ->
                                shareGeneratedBitmap(context, bitmap, prompt)
                            },
                            onRetry = viewModel::retryLastMessage
                        )
                    }
                }
            }
        }
    }
}
