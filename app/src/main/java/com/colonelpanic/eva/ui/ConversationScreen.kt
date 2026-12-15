package com.colonelpanic.eva.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.colonelpanic.eva.R
import com.colonelpanic.eva.call.CallCapabilities
import com.colonelpanic.eva.call.LegState
import com.colonelpanic.eva.conversation.ConversationState
import com.colonelpanic.eva.conversation.ProviderStatus
import com.colonelpanic.eva.conversation.groups
import com.colonelpanic.eva.devicecontrol.ScreenControlStatus

/**
 * The conversation, and almost nothing else. Configuration lives in settings, a live
 * session lives in the docked bar, and what is left of connecting is one row above the
 * composer.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConversationScreen(
    state: ConversationState,
    hasCredential: Boolean,
    hasVoiceCredential: Boolean = hasCredential,
    onSubmit: (String) -> Unit,
    onSkydive: (String?, String?, String?) -> Unit = { _, _, _ -> },
    signedInToChatGpt: Boolean = false,
    screenControlEnabled: Boolean = true,
    skydiveVoice: Boolean = true,
    skydiveInkAvailable: Boolean = false,
    skydiveSignIn: @Composable () -> Unit = {},
    onAnswer: (String, String) -> Unit = { _, answer -> onSubmit(answer) },
    onStopTask: () -> Unit = {},
    onConnect: () -> Unit,
    onVoice: () -> Unit,
    onAssistant: () -> Unit,
    assistantEnabled: Boolean,
    onDisconnect: () -> Unit,
    onOpenDrawer: () -> Unit,
    onToggleMicrophone: () -> Unit,
    onTogglePlayback: () -> Unit,
    denial: MicrophoneDenial?,
    onRetryMicrophone: () -> Unit,
    onDismissDenial: () -> Unit,
    screenControl: ScreenControlStatus = ScreenControlStatus(),
    screenControlRepairing: Set<String> = emptySet(),
    onOpenScreenControl: () -> Unit = {},
    onRepairScreenControl: (ScreenControlStatus.Route) -> Unit = {},
    onShareDiagnostics: (String) -> Unit = {},
    onClearContext: () -> Unit = {},
    onOpenExtensions: () -> Unit = {},
    onCallControl: (String, String, Map<String, String>) -> Unit = { _, _, _ -> },
    onDictate: (DictationTarget) -> Unit = {},
    /** Text placed in the composer for the user to review and send. */
    draftRequest: String? = null,
    onDraftRequestTaken: () -> Unit = {},
) {
    var draft by rememberSaveable { mutableStateOf("") }
    var skydiveSelected by rememberSaveable(state.threadId) { mutableStateOf(false) }
    var skydiveDraft by rememberSaveable(state.threadId, state.skydiveTurnId) { mutableStateOf("") }
    var draftQuestionId by rememberSaveable { mutableStateOf<String?>(null) }
    var draftQuestionText by rememberSaveable { mutableStateOf<String?>(null) }
    var whisperTaskId by rememberSaveable { mutableStateOf<String?>(null) }
    val whisperTarget =
        remember(state.entries, whisperTaskId) {
            whisperTaskId?.let { id -> state.entries.firstNotNullOfOrNull { entry -> entry.callTask?.takeIf { it.id == id && it.live } } }
        }
    val composerFocus = remember { FocusRequester() }
    LaunchedEffect(draftRequest) {
        draftRequest?.let {
            draft = it
            draftQuestionId = null
            draftQuestionText = null
            onDraftRequestTaken()
        }
    }
    val storageFailed = state.errorMessage != null
    val automaticCallTarget =
        state.entries
            .lastOrNull {
                it.callTask?.let { task ->
                    task.live && task.legState !is LegState.Ended
                } == true
            }?.callTask
    val whispering = whisperTarget != null && draftQuestionId == null
    val routesToCall = draftQuestionId == null && state.currentQuestion == null && (whispering || automaticCallTarget != null)
    val canSend =
        draft.isNotBlank() && !state.voiceOnAnotherThread && !storageFailed &&
            (state.acceptsTextInput || draftQuestionId != null || routesToCall) &&
            (
                hasCredential || state.providerStatus != ProviderStatus.DISCONNECTED ||
                    state.currentQuestion != null || state.deviceTaskActive
            )
    val listState = rememberLazyListState()
    val groups = remember(state.entries) { groups(state.entries) }
    val inSession = state.voiceMode && state.providerStatus != ProviderStatus.DISCONNECTED
    val canSelectSkydive =
        state.providerStatus == ProviderStatus.DISCONNECTED && !state.working &&
            !state.isLoading && !storageFailed && !routesToCall && draftQuestionId == null && state.currentQuestion == null
    val showSkydive = state.skydiveTurnId != null || (skydiveSelected && canSelectSkydive)
    BackHandler(enabled = showSkydive && state.skydiveTurnId == null) { skydiveSelected = false }

    val callControls =
        CallCardControls(
            onControl = onCallControl,
            whisperingTo = whisperTarget?.id,
            onWhisper = { id ->
                whisperTaskId = id
                if (id != null) composerFocus.requestFocus()
            },
            currentQuestionId = state.currentQuestion?.questionId,
            onAnswer = {
                whisperTaskId = null
                composerFocus.requestFocus()
            },
        )

    LaunchedEffect(state.entries.lastOrNull()?.id, showSkydive) {
        if (state.entries.isNotEmpty() || showSkydive) listState.scrollToItem(0)
    }

    fun send() {
        if (!canSend) return
        when {
            draftQuestionId != null -> onAnswer(checkNotNull(draftQuestionId), draft.trim())
            routesToCall && draft.trim().lowercase() in setOf("stop", "cancel", "stop call", "cancel call") -> onSubmit(draft.trim())
            whispering -> onCallControl(checkNotNull(whisperTarget).id, CallCapabilities.INSTRUCT, mapOf("text" to draft.trim()))
            else -> onSubmit(draft.trim())
        }
        draft = ""
        draftQuestionId = null
        draftQuestionText = null
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge)
                        Text(text = if (showSkydive) "Skydive" else state.providerLabel, style = MaterialTheme.typography.labelMedium)
                    }
                },
                navigationIcon = { MenuButton(onOpenDrawer) },
                actions = {
                    ScreenControlChip(
                        screenControl,
                        state.deviceTaskActive,
                        screenControlRepairing,
                        onOpenScreenControl,
                        onRepairScreenControl,
                    )
                    ThreadMenu(state.threadId, onShareDiagnostics) {
                        draft = ""
                        draftQuestionId = null
                        draftQuestionText = null
                        onClearContext()
                    }
                },
                colors = evaTopAppBarColors(),
            )
        },
        bottomBar = {
            Column {
                AnimatedVisibility(
                    visible = inSession,
                    enter = expandVertically(),
                    exit = shrinkVertically(),
                ) {
                    VoiceSessionBar(
                        state = state,
                        onDisconnect = onDisconnect,
                        onToggleMicrophone = onToggleMicrophone,
                        onTogglePlayback = onTogglePlayback,
                    )
                }
                state.providerMessage?.let { ProviderMessage(it) }
                if (state.working) {
                    WorkingRow(
                        onStop = onStopTask,
                        progress =
                            when {
                                state.skydiveTurnId == null -> state.deviceTaskProgress
                                state.deviceTaskActive -> "Skydive paused while EVA is open"
                                else -> "Skydive · Waiting for screen control"
                            },
                    )
                }
                if (state.waitingInputs.isNotEmpty()) WaitingInputs(state.waitingInputs)
                if (routesToCall) WhisperTarget()
                if (showSkydive) {
                    SkydiveComposer(
                        state,
                        signedInToChatGpt,
                        skydiveVoice,
                        skydiveInkAvailable,
                        screenControlEnabled,
                        screenControl,
                        onOpenScreenControl,
                        draft = skydiveDraft,
                        onDraftChange = { skydiveDraft = it },
                        onCancel = { skydiveSelected = false },
                        onSubmit = { text ->
                            skydiveSelected = false
                            skydiveDraft = ""
                            onSkydive(text, state.threadId, state.skydiveTurnId)
                        },
                        onDictate = onDictate,
                    )
                    return@Column
                }
                if (!inSession) {
                    ConnectBar(
                        state = state,
                        hasCredential = hasCredential,
                        hasVoiceCredential = hasVoiceCredential,
                        onConnect = onConnect,
                        onVoice = onVoice,
                        onAssistant = onAssistant,
                        assistantEnabled = assistantEnabled,
                        onDisconnect = onDisconnect,
                        denial = denial,
                        onRetryMicrophone = onRetryMicrophone,
                        onDismissDenial = onDismissDenial,
                        onSkydive = if (canSelectSkydive) ({ skydiveSelected = true }) else null,
                    )
                }
                Composer(
                    draft = draft,
                    onDraftChange = {
                        if (draft.isBlank() && whisperTarget == null) {
                            draftQuestionId = state.currentQuestion?.questionId
                            draftQuestionText = state.currentQuestion?.question
                        }
                        draft = it
                        if (it.isBlank()) {
                            draftQuestionId = null
                            draftQuestionText = null
                        }
                    },
                    enabled = !storageFailed && !state.voiceOnAnotherThread,
                    canSend = canSend,
                    supportingText =
                        when {
                            draftQuestionId != null && draftQuestionId != state.currentQuestion?.questionId -> {
                                "This question is no longer current: $draftQuestionText"
                            }

                            routesToCall -> {
                                "Only the call agent sees this; the other party does not hear it."
                            }

                            else -> {
                                composerHint(state)
                            }
                        },
                    placeholder = if (routesToCall) "Whisper to the call agent…" else "Ask EVA…",
                    focusRequester = composerFocus,
                    onSend = ::send,
                    onDictate =
                        if (inSession || routesToCall) {
                            null
                        } else {
                            { onDictate(DictationTarget(state.threadId, state.currentQuestion?.questionId)) }
                        },
                    dictateEnabled = !storageFailed && !state.isLoading,
                )
            }
        },
    ) { innerPadding ->
        if (state.isLoading) {
            LoadingHistory(Modifier.padding(innerPadding))
        } else {
            LazyColumn(
                state = listState,
                reverseLayout = true,
                modifier = Modifier.fillMaxSize().padding(innerPadding),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom),
            ) {
                state.errorMessage?.let { message ->
                    item(key = "storage-error") { StorageErrorBanner(message) }
                }
                if (showSkydive && state.skydiveTurnId == null) {
                    item(key = "skydive") {
                        SkydiveIntro(signedInToChatGpt, skydiveVoice, skydiveSignIn) { skydiveDraft = it }
                    }
                } else if (state.skydiveTurnId != null && state.skydiveReply != null) {
                    item(key = "skydive-reply") {
                        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.secondaryContainer) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Skydive · Last reply", style = MaterialTheme.typography.labelMedium)
                                SelectionContainer { Text(state.skydiveReply.orEmpty(), style = MaterialTheme.typography.bodyLarge) }
                            }
                        }
                    }
                } else if (state.entries.isEmpty() && !showSkydive) {
                    item(key = "empty") {
                        EmptyConversation(onSampleSelected = { draft = it }, enabled = !storageFailed)
                    }
                }
                items(groups.asReversed(), key = { it.entry.id }) { group ->
                    CompositionLocalProvider(LocalCallCardControls provides callControls) {
                        ConversationEntryItem(group.entry, group.children, onOpenExtensions)
                    }
                }
            }
        }
    }
}

@Composable
private fun SkydiveComposer(
    state: ConversationState,
    signedIn: Boolean,
    voice: Boolean,
    canDraw: Boolean,
    screenControlEnabled: Boolean,
    screenControl: ScreenControlStatus,
    onOpenScreenControl: () -> Unit,
    draft: String,
    onDraftChange: (String) -> Unit,
    onCancel: () -> Unit,
    onSubmit: (String?) -> Unit,
    onDictate: (DictationTarget) -> Unit,
) {
    val turn = state.skydiveTurnId
    val focus = remember { FocusRequester() }
    val setup =
        when {
            !screenControlEnabled -> {
                "Turn on screen control"
            }

            screenControl.routes.isNotEmpty() && screenControl.routes.all { it.health == ScreenControlStatus.Health.SETUP_NEEDED } -> {
                "Set up Shizuku or Portal"
            }

            else -> {
                null
            }
        }
    val enabled = signedIn && setup == null && (turn == null || state.deviceTaskActive)
    if (turn == null) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Screen sharing · Experimental", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            TextButton(onClick = onCancel) { Text("Cancel") }
        }
        Text(
            "Shares your screen" + (if (voice) " and microphone" else "") + " with OpenAI. Skydive can control this phone. " +
                "End the session from EVA or its notification.",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
    }
    if (setup != null || (turn == null && !canDraw)) {
        TextButton(onClick = onOpenScreenControl, modifier = Modifier.padding(horizontal = 8.dp)) {
            Text(setup ?: "Show replies over other apps")
        }
    }
    if (turn == null && enabled && voice && draft.isBlank()) {
        Button(onClick = { onSubmit(null) }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Text("Start listening")
        }
    }
    Composer(
        draft,
        onDraftChange,
        enabled,
        enabled && draft.isNotBlank(),
        supportingText = if (turn == null) "No EVA tools" else "Send a message or leave EVA to resume",
        placeholder = if (turn == null) "Type a request…" else "Tell Skydive…",
        focusRequester = focus,
        onSend = { if (enabled && draft.isNotBlank()) onSubmit(draft.trim()) },
        onDictate = { onDictate(DictationTarget(state.threadId, skydive = true, skydiveTurnId = turn)) },
        dictateEnabled = enabled,
        recipient = "Skydive",
    )
}

@Composable
private fun Composer(
    draft: String,
    onDraftChange: (String) -> Unit,
    enabled: Boolean,
    canSend: Boolean,
    supportingText: String,
    placeholder: String,
    focusRequester: FocusRequester,
    onSend: () -> Unit,
    onDictate: (() -> Unit)?,
    dictateEnabled: Boolean,
    recipient: String = "EVA",
) {
    Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
        Row(
            modifier =
                Modifier
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                    .padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 12.dp)
                    .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = draft,
                onValueChange = onDraftChange,
                enabled = enabled,
                singleLine = true,
                placeholder = { Text(placeholder) },
                supportingText = { Text(supportingText) },
                keyboardOptions =
                    KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        imeAction = ImeAction.Send,
                    ),
                keyboardActions = KeyboardActions(onSend = { onSend() }),
                modifier =
                    Modifier
                        .weight(1f)
                        .focusRequester(focusRequester)
                        .onPreviewKeyEvent { event ->
                            when (
                                composerKeyAction(
                                    event.nativeKeyEvent.keyCode,
                                    event.type == KeyEventType.KeyDown,
                                    event.isShiftPressed,
                                    canSend,
                                )
                            ) {
                                ComposerKeyAction.SEND -> {
                                    onSend()
                                    true
                                }

                                ComposerKeyAction.CONSUME -> {
                                    true
                                }

                                ComposerKeyAction.IGNORE -> {
                                    false
                                }
                            }
                        }.semantics { contentDescription = "Request to $recipient" },
            )
            if (onDictate != null) {
                IconButton(onClick = onDictate, enabled = dictateEnabled, modifier = Modifier.padding(bottom = 20.dp)) {
                    Icon(DictateIcon, contentDescription = "Dictate to $recipient")
                }
            }
            FilledIconButton(
                onClick = onSend,
                enabled = canSend,
                modifier = Modifier.padding(bottom = 20.dp),
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
            }
        }
    }
}

@Composable
private fun WhisperTarget() {
    Surface(color = MaterialTheme.colorScheme.tertiaryContainer, contentColor = MaterialTheme.colorScheme.onTertiaryContainer) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Whispering to the call agent", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun LoadingHistory(modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator(modifier = Modifier.size(28.dp).semantics { contentDescription = "Loading" })
            Text(
                text = "Loading your action history…",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ThreadMenu(
    threadId: String?,
    onShareDiagnostics: (String) -> Unit,
    onClearContext: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "Conversation options") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("New conversation") },
                enabled = threadId != null,
                onClick = {
                    open = false
                    onClearContext()
                },
            )
            DropdownMenuItem(
                text = { Text("Share diagnostics") },
                enabled = threadId != null,
                onClick = {
                    open = false
                    threadId?.let(onShareDiagnostics)
                },
            )
        }
    }
}
