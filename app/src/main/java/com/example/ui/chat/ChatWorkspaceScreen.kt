package com.example.ui.chat

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AddComment
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.R
import com.example.data.model.ChatMessage
import com.example.data.model.ChatSession
import com.example.data.model.ComposerMode
import com.example.data.model.UiState
import kotlinx.coroutines.launch

@Composable
fun ChatWorkspaceRoute(
    currentUserId: String,
    userEmail: String?,
    userDisplayName: String?,
    onSignOut: (CredentialManager) -> Unit,
    modifier: Modifier = Modifier
) {
    val viewModel: ChatViewModel = viewModel(
        key = currentUserId,
        factory = ChatViewModel.provideFactory(currentUserId)
    )
    val context = LocalContext.current
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val chatsState by viewModel.chatsState.collectAsStateWithLifecycle()
    val selectedChatId by viewModel.selectedChatId.collectAsStateWithLifecycle()
    val messagesState by viewModel.messagesState.collectAsStateWithLifecycle()
    val composerMode by viewModel.composerMode.collectAsStateWithLifecycle()
    val autoSpeakEnabled by viewModel.autoSpeakEnabled.collectAsStateWithLifecycle()
    val streamingReply by viewModel.streamingReply.collectAsStateWithLifecycle()
    val isGeneratingText by viewModel.isGeneratingText.collectAsStateWithLifecycle()
    val isGeneratingImage by viewModel.isGeneratingImage.collectAsStateWithLifecycle()
    val actionError by viewModel.actionError.collectAsStateWithLifecycle()
    val imageBitmaps by viewModel.imageBitmaps.collectAsStateWithLifecycle()
    val speakingMessageId by viewModel.speakingMessageId.collectAsStateWithLifecycle()

    ChatWorkspaceScreen(
        chatsState = chatsState,
        selectedChatId = selectedChatId,
        messagesState = messagesState,
        composerMode = composerMode,
        autoSpeakEnabled = autoSpeakEnabled,
        streamingReply = streamingReply,
        isGeneratingText = isGeneratingText,
        isGeneratingImage = isGeneratingImage,
        actionError = actionError,
        imageBitmaps = imageBitmaps,
        speakingMessageId = speakingMessageId,
        userEmail = userEmail,
        userDisplayName = userDisplayName,
        onNewChat = viewModel::startNewChat,
        onSelectChat = viewModel::selectChat,
        onDeleteChat = viewModel::deleteChat,
        onModeChange = viewModel::setComposerMode,
        onToggleAutoSpeak = viewModel::toggleAutoSpeak,
        onToggleSpeakMessage = viewModel::speakMessage,
        onSendPrompt = viewModel::sendPrompt,
        onDismissError = viewModel::clearError,
        onSignOut = {
            viewModel.prepareSignOut()
            onSignOut(credentialManager)
        },
        modifier = modifier
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatWorkspaceScreen(
    chatsState: UiState<List<ChatSession>>,
    selectedChatId: String?,
    messagesState: UiState<List<ChatMessage>>,
    composerMode: ComposerMode,
    autoSpeakEnabled: Boolean,
    streamingReply: String?,
    isGeneratingText: Boolean,
    isGeneratingImage: Boolean,
    actionError: String?,
    imageBitmaps: Map<String, Bitmap>,
    speakingMessageId: String?,
    userEmail: String?,
    userDisplayName: String?,
    onNewChat: () -> Unit,
    onSelectChat: (String) -> Unit,
    onDeleteChat: (String) -> Unit,
    onModeChange: (ComposerMode) -> Unit,
    onToggleAutoSpeak: () -> Unit,
    onToggleSpeakMessage: (String, String) -> Unit,
    onSendPrompt: (String) -> Unit,
    onDismissError: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier
) {
    var inputText by rememberSaveable { mutableStateOf("") }
    var fullscreenBitmap by remember { mutableStateOf<Bitmap?>(null) }

    val activeTitle = remember(chatsState, selectedChatId) {
        val list = (chatsState as? UiState.Success)?.data.orEmpty()
        list.firstOrNull { it.id == selectedChatId }?.title?.takeIf { it.isNotBlank() }
            ?: "New Chat"
    }

    val firstName = remember(userDisplayName) {
        userDisplayName?.trim()?.substringBefore(' ').orEmpty()
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isExpandedLayout = maxWidth >= 720.dp
        val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
        val scope = rememberCoroutineScope()

        val workspaceBody: @Composable () -> Unit = {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                topBar = {
                    TopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface,
                            titleContentColor = MaterialTheme.colorScheme.onSurface
                        ),
                        navigationIcon = {
                            if (!isExpandedLayout) {
                                IconButton(
                                    onClick = { scope.launch { drawerState.open() } },
                                    modifier = Modifier.testTag("open_history_drawer_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Menu,
                                        contentDescription = "Open past chats"
                                    )
                                }
                            }
                        },
                        title = {
                            Text(
                                text = activeTitle,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        actions = {
                            // Auto-speak voice toggle
                            Surface(
                                onClick = onToggleAutoSpeak,
                                shape = RoundedCornerShape(20.dp),
                                color = if (autoSpeakEnabled) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                },
                                modifier = Modifier
                                    .padding(end = 4.dp)
                                    .testTag("voice_toggle_button")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        imageVector = if (autoSpeakEnabled) {
                                            Icons.AutoMirrored.Rounded.VolumeUp
                                        } else {
                                            Icons.AutoMirrored.Rounded.VolumeOff
                                        },
                                        contentDescription = if (autoSpeakEnabled) "Auto voice on" else "Auto voice off",
                                        tint = if (autoSpeakEnabled) {
                                            MaterialTheme.colorScheme.onSecondaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = if (autoSpeakEnabled) {
                                            stringResource(R.string.voice_on)
                                        } else {
                                            stringResource(R.string.voice_off)
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (autoSpeakEnabled) {
                                            MaterialTheme.colorScheme.onSecondaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                }
                            }

                            IconButton(
                                onClick = onNewChat,
                                modifier = Modifier.testTag("new_chat_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AddComment,
                                    contentDescription = stringResource(R.string.new_chat)
                                )
                            }
                        }
                    )
                },
                bottomBar = {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        ChatComposerBar(
                            inputText = inputText,
                            onInputChange = { inputText = it },
                            composerMode = composerMode,
                            onModeChange = onModeChange,
                            isBusy = isGeneratingText || isGeneratingImage,
                            errorMessage = actionError,
                            onDismissError = onDismissError,
                            onSend = {
                                val text = inputText
                                inputText = ""
                                onSendPrompt(text)
                            }
                        )
                    }
                }
            ) { innerPadding ->
                val listState = rememberLazyListState()
                val messages = (messagesState as? UiState.Success)?.data.orEmpty()

                LaunchedEffect(messages.size, streamingReply?.length, isGeneratingImage) {
                    val extraItems = (if (isGeneratingText) 1 else 0) + (if (isGeneratingImage) 1 else 0)
                    val total = messages.size + extraItems
                    if (total > 0) {
                        listState.animateScrollToItem(total - 1)
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentAlignment = Alignment.TopCenter
                ) {
                    when (messagesState) {
                        is UiState.Loading -> {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator()
                            }
                        }

                        is UiState.Error -> {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.errorContainer,
                                modifier = Modifier
                                    .padding(20.dp)
                                    .widthIn(max = 560.dp)
                            ) {
                                Text(
                                    text = messagesState.message,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.padding(16.dp)
                                )
                            }
                        }

                        is UiState.Success -> {
                            if (messages.isEmpty() && !isGeneratingText && !isGeneratingImage) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState()),
                                    contentAlignment = Alignment.Center
                                ) {
                                    EmptyWorkspaceView(
                                        firstName = firstName,
                                        onSelectStarter = { starter ->
                                            onModeChange(starter.mode)
                                            onSendPrompt(starter.prompt)
                                        }
                                    )
                                }
                            } else {
                                LazyColumn(
                                    state = listState,
                                    modifier = Modifier
                                        .widthIn(max = 840.dp)
                                        .fillMaxSize(),
                                    contentPadding = PaddingValues(
                                        horizontal = 16.dp,
                                        vertical = 16.dp
                                    ),
                                    verticalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    items(messages, key = { it.id }) { msg ->
                                        if (msg.isUserMessage()) {
                                            UserMessageBubble(message = msg)
                                        } else {
                                            val bmp = msg.localImageFileName?.let { imageBitmaps[it] }
                                            AssistantMessageCard(
                                                message = msg,
                                                bitmap = bmp,
                                                isSpeaking = speakingMessageId == msg.id,
                                                onToggleSpeak = {
                                                    onToggleSpeakMessage(msg.id, msg.content)
                                                },
                                                onImageClick = { fullscreenBitmap = it },
                                                onRegenerateImage = { prompt ->
                                                    onModeChange(ComposerMode.IMAGE)
                                                    onSendPrompt(prompt)
                                                }
                                            )
                                        }
                                    }

                                    if (isGeneratingText) {
                                        item(key = "streaming_indicator") {
                                            StreamingAssistantCard(
                                                partialText = streamingReply.orEmpty()
                                            )
                                        }
                                    }

                                    if (isGeneratingImage) {
                                        item(key = "image_generating_indicator") {
                                            ImageGeneratingCard()
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (isExpandedLayout) {
            Row(modifier = Modifier.fillMaxSize()) {
                ChatHistoryPane(
                    chatsState = chatsState,
                    selectedChatId = selectedChatId,
                    userEmail = userEmail,
                    userDisplayName = userDisplayName,
                    onNewChat = onNewChat,
                    onSelectChat = onSelectChat,
                    onDeleteChat = onDeleteChat,
                    onSignOut = onSignOut,
                    modifier = Modifier.width(288.dp)
                )
                VerticalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    workspaceBody()
                }
            }
        } else {
            ModalNavigationDrawer(
                drawerState = drawerState,
                drawerContent = {
                    ModalDrawerSheet(
                        modifier = Modifier.width(304.dp),
                        drawerContainerColor = MaterialTheme.colorScheme.surface
                    ) {
                        ChatHistoryPane(
                            chatsState = chatsState,
                            selectedChatId = selectedChatId,
                            userEmail = userEmail,
                            userDisplayName = userDisplayName,
                            onNewChat = {
                                scope.launch { drawerState.close() }
                                onNewChat()
                            },
                            onSelectChat = { chatId ->
                                scope.launch { drawerState.close() }
                                onSelectChat(chatId)
                            },
                            onDeleteChat = onDeleteChat,
                            onSignOut = {
                                scope.launch { drawerState.close() }
                                onSignOut()
                            }
                        )
                    }
                }
            ) {
                workspaceBody()
            }
        }
    }

    fullscreenBitmap?.let { bmp ->
        FullscreenImageDialog(
            bitmap = bmp,
            onDismiss = { fullscreenBitmap = null }
        )
    }
}
