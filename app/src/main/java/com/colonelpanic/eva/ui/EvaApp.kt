package com.colonelpanic.eva.ui

import androidx.activity.compose.BackHandler
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.colonelpanic.eva.audio.AudioFocusState
import com.colonelpanic.eva.audio.MediaControls
import com.colonelpanic.eva.audio.RealtimeMediaState
import com.colonelpanic.eva.conversation.ConversationEntry
import com.colonelpanic.eva.conversation.ConversationState
import com.colonelpanic.eva.conversation.EntryStatus
import com.colonelpanic.eva.conversation.ProviderStatus
import com.colonelpanic.eva.conversation.ThreadSummary
import com.colonelpanic.eva.providers.openai.OpenAiModels
import com.colonelpanic.eva.ui.about.AboutInfo
import com.colonelpanic.eva.ui.about.AboutScreen
import com.colonelpanic.eva.ui.prompt.PromptActions
import com.colonelpanic.eva.ui.prompt.PromptScreen
import com.colonelpanic.eva.ui.prompt.PromptUiState
import com.colonelpanic.eva.ui.settings.ChatGptSignIn
import com.colonelpanic.eva.ui.settings.ExtensionsScreen
import com.colonelpanic.eva.ui.settings.MemoryScreen
import com.colonelpanic.eva.ui.settings.MessagingScreen
import com.colonelpanic.eva.ui.settings.SettingsActions
import com.colonelpanic.eva.ui.settings.SettingsScreen
import com.colonelpanic.eva.ui.settings.SettingsUiState
import com.colonelpanic.eva.ui.settings.SkillsScreen
import com.colonelpanic.eva.ui.settings.testCallRequest
import com.colonelpanic.eva.ui.theme.EvaTheme
import kotlinx.coroutines.launch

internal enum class EvaDestination { CONVERSATION, ARCHIVE, RUNNING_WORK, EXTENSIONS, MESSAGING, MEMORY, SKILLS, PROMPT, SETTINGS, ABOUT }

/**
 * Top-level destinations behind a navigation drawer. A navigation library would only
 * add a dependency to express what one saved enum and a back press already do.
 */
@Composable
fun EvaApp(
    state: ConversationState,
    settings: SettingsUiState,
    settingsActions: SettingsActions,
    prompt: PromptUiState = PromptUiState(),
    promptActions: PromptActions = PromptActions(),
    about: AboutInfo = AboutInfo(),
    threads: List<ThreadSummary> = emptyList(),
    onNewThread: () -> Unit = {},
    onShowThread: (String) -> Unit = {},
    onStopTask: () -> Unit = {},
    tasks: kotlinx.coroutines.flow.StateFlow<List<com.colonelpanic.eva.conversation.TaskSnapshot>> =
        kotlinx.coroutines.flow
            .MutableStateFlow(
                emptyList(),
            ),
    runningWorkRequest: Int = 0,
    conversationRequest: Int = 0,
    onDictate: (DictationTarget) -> Unit = {},
    onStopWork: (String) -> Unit = {},
    onForceStopWork: (String) -> Unit = {},
    onStopAllWork: () -> Unit = {},
    onShareDiagnostics: (String) -> Unit = {},
    onSubmit: (String) -> Unit,
    onSkydive: (String?, String?, String?) -> Unit = { _, _, _ -> },
    onResumeSkydive: () -> Unit = {},
    onAnswer: (String, String) -> Unit = { _, answer -> onSubmit(answer) },
    onConnect: () -> Unit = {},
    onVoice: () -> Unit = {},
    onAssistant: () -> Unit = {},
    onDisconnect: () -> Unit = {},
    onToggleMicrophone: () -> Unit = {},
    onTogglePlayback: () -> Unit = {},
    denial: MicrophoneDenial? = null,
    onRetryMicrophone: () -> Unit = {},
    onDismissDenial: () -> Unit = {},
    onCallControl: (String, String, Map<String, String>) -> Unit = { _, _, _ -> },
) {
    var destination by rememberSaveable { mutableStateOf(EvaDestination.CONVERSATION) }
    androidx.compose.runtime.LaunchedEffect(runningWorkRequest) {
        if (runningWorkRequest > 0) destination = EvaDestination.RUNNING_WORK
    }
    androidx.compose.runtime.LaunchedEffect(conversationRequest) {
        if (conversationRequest > 0) destination = EvaDestination.CONVERSATION
    }
    var skydiveDraft by rememberSaveable(state.threadId, state.skydiveTurnId) { mutableStateOf<String?>(null) }
    var showScreenControl by rememberSaveable { mutableStateOf(false) }
    var draftRequest by rememberSaveable { mutableStateOf<String?>(null) }

    fun openScreenControl() {
        showScreenControl = true
        destination = EvaDestination.SETTINGS
    }
    val uriHandler = LocalUriHandler.current
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val openDrawer = { scope.launch { drawer.open() } }

    // The drawer registers its own back handler while open, so this one only sees a back
    // press away from the conversation with the drawer already closed.
    BackHandler(enabled = destination != EvaDestination.CONVERSATION) {
        destination = EvaDestination.CONVERSATION
    }

    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            EvaDrawerSheet(
                providerLabel = state.providerLabel,
                current = destination,
                onSelect = { selected ->
                    destination = selected
                    scope.launch { drawer.close() }
                },
            )
        },
    ) {
        when (destination) {
            EvaDestination.CONVERSATION -> {
                ConversationScreen(
                    state = state,
                    hasCredential = settings.hasCredential,
                    hasVoiceCredential = settings.hasVoiceCredential,
                    onSubmit = onSubmit,
                    onSkydive = onSkydive,
                    signedInToChatGpt = settings.account != null,
                    screenControlEnabled = settings.screenControlEnabled,
                    skydiveDraft = skydiveDraft,
                    onSkydiveDraftChange = { skydiveDraft = it },
                    skydiveVoice = settings.deviceTask.skydiveVoice,
                    onSkydiveVoiceChange = { settingsActions.onDeviceTaskChange(settings.deviceTask.copy(skydiveVoice = it)) },
                    onResumeSkydive = onResumeSkydive,
                    skydiveInkAvailable = settings.skydiveInkAvailable,
                    skydiveSignIn = {
                        ChatGptSignIn(
                            settings.signIn,
                            settingsActions.onSignIn,
                            settingsActions.onCancelSignIn,
                            "Skydive requires a ChatGPT account with access to the experimental service.",
                        )
                    },
                    onAnswer = onAnswer,
                    onStopTask = onStopTask,
                    onConnect = onConnect,
                    onVoice = onVoice,
                    onAssistant = onAssistant,
                    assistantEnabled = settings.isDeviceAssistant,
                    onDisconnect = onDisconnect,
                    onOpenDrawer = { openDrawer() },
                    onToggleMicrophone = onToggleMicrophone,
                    onTogglePlayback = onTogglePlayback,
                    denial = denial,
                    onRetryMicrophone = onRetryMicrophone,
                    onDismissDenial = onDismissDenial,
                    screenControl = settings.screenControlStatus,
                    screenControlRepairing = settings.screenControlRepairing,
                    onOpenScreenControl = ::openScreenControl,
                    onRepairScreenControl = { route -> settingsActions.onRepairScreenControl(route.backend, ::openScreenControl) },
                    onShareDiagnostics = onShareDiagnostics,
                    onClearContext = {
                        if (state.voiceMode) onDisconnect()
                        onNewThread()
                    },
                    onOpenExtensions = { destination = EvaDestination.EXTENSIONS },
                    onCallControl = onCallControl,
                    onDictate = onDictate,
                    draftRequest = draftRequest,
                    onDraftRequestTaken = { draftRequest = null },
                )
            }

            EvaDestination.ARCHIVE -> {
                ConversationsScreen(
                    threads = threads,
                    onNewThread = {
                        if (state.voiceMode) onDisconnect()
                        onNewThread()
                        destination = EvaDestination.CONVERSATION
                    },
                    onOpenDrawer = { openDrawer() },
                    onDictate = { onDictate(DictationTarget(openConversation = false)) },
                    onShowThread = { id ->
                        onShowThread(id)
                        destination = EvaDestination.CONVERSATION
                    },
                )
            }

            EvaDestination.RUNNING_WORK -> {
                val runningTasks by tasks.collectAsStateWithLifecycle()
                RunningWorkScreen(runningTasks, { openDrawer() }, onStopWork, onForceStopWork, onStopAllWork, onShareDiagnostics) { id ->
                    onShowThread(id)
                    destination = EvaDestination.CONVERSATION
                }
            }

            EvaDestination.EXTENSIONS -> {
                ExtensionsScreen(state = settings, actions = settingsActions, onOpenDrawer = { openDrawer() })
            }

            EvaDestination.MESSAGING -> {
                MessagingScreen(state = settings, actions = settingsActions, onOpenDrawer = { openDrawer() })
            }

            EvaDestination.MEMORY -> {
                MemoryScreen(state = settings, actions = settingsActions, onOpenDrawer = { openDrawer() })
            }

            EvaDestination.SKILLS -> {
                SkillsScreen(state = settings, actions = settingsActions, onOpenDrawer = { openDrawer() })
            }

            EvaDestination.PROMPT -> {
                PromptScreen(
                    state = prompt,
                    actions = promptActions,
                    onOpenDrawer = { openDrawer() },
                )
            }

            EvaDestination.SETTINGS -> {
                val runningTasks by tasks.collectAsStateWithLifecycle()
                SettingsScreen(
                    state = settings,
                    actions =
                        settingsActions.copy(onPlaceTestCall = { route ->
                            if (state.voiceMode) onDisconnect()
                            onNewThread()
                            draftRequest = testCallRequest(route)
                            destination = EvaDestination.CONVERSATION
                        }),
                    onOpenDrawer = { openDrawer() },
                    activeTaskCount = runningTasks.size,
                    onRunningWork = { destination = EvaDestination.RUNNING_WORK },
                    showScreenControl = showScreenControl,
                    onScreenControlShown = { showScreenControl = false },
                )
            }

            EvaDestination.ABOUT -> {
                AboutScreen(
                    info = about,
                    onOpenDrawer = { openDrawer() },
                    onOpenUrl = uriHandler::openUri,
                )
            }
        }
    }
}

internal const val VOICE_SESSION_LABEL = "Voice session · ask for a phone action or just talk"

internal fun composerHint(state: ConversationState): String {
    val voiceConnected = state.voiceMode && state.providerStatus == ProviderStatus.CONNECTED
    return when {
        state.errorMessage != null -> {
            "Sending is paused until you restart EVA."
        }

        state.isLoading -> {
            "Loading your action history…"
        }

        state.voiceOnAnotherThread -> {
            "The voice call is in another conversation. Return to it, or disconnect to use text here."
        }

        state.currentQuestion != null -> {
            "Answering: ${state.currentQuestion?.question}" +
                if (state.pendingQuestionCount > 1) " (${state.pendingQuestionCount} pending)" else ""
        }

        state.deviceTaskActive -> {
            "Add a correction or answer, or type stop."
        }

        state.foregroundWorking && !state.voiceMode -> {
            "EVA is working. Send a message to steer it."
        }

        state.isSubmitting || state.working -> {
            "Working on your last request…"
        }

        voiceConnected -> {
            "Speak to EVA, or disconnect to use text."
        }

        state.voiceMode -> {
            "Setting up voice…"
        }

        state.providerStatus != ProviderStatus.CONNECTED -> {
            "Type or dictate a task. EVA works on it in the background."
        }

        else -> {
            "Ask naturally. EVA chooses from available actions."
        }
    }
}

@Preview(name = "Empty", showBackground = true)
@Preview(name = "Empty dark", showBackground = true, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun EmptyPreview() {
    EvaTheme(dynamicColor = false) {
        EvaApp(
            state = ConversationState(isLoading = false),
            settings = previewSettings,
            settingsActions = SettingsActions(),
            onSubmit = {},
        )
    }
}

@Preview(name = "History", showBackground = true)
@Preview(name = "History dark", showBackground = true, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun HistoryPreview() {
    EvaTheme(dynamicColor = false) {
        EvaApp(
            state = ConversationState(entries = previewEntries, isLoading = false, isSubmitting = true),
            settings = previewSettings,
            settingsActions = SettingsActions(),
            onSubmit = {},
        )
    }
}

@Preview(name = "Voice session", showBackground = true)
@Preview(name = "Voice session dark", showBackground = true, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun VoiceSessionPreview() {
    EvaTheme(dynamicColor = false) {
        EvaApp(
            state =
                ConversationState(
                    entries = previewEntries.take(2),
                    isLoading = false,
                    providerStatus = ProviderStatus.CONNECTED,
                    providerLabel = "OpenAI · ${OpenAiModels.REALTIME}",
                    voiceMode = true,
                    mediaState = RealtimeMediaState.Connected(remoteAudio = true),
                    mediaControls = MediaControls(focus = AudioFocusState.HELD),
                ),
            settings = previewSettings,
            settingsActions = SettingsActions(),
            onSubmit = {},
        )
    }
}

@Preview(name = "Storage error", showBackground = true)
@Composable
private fun StorageErrorPreview() {
    EvaTheme(dynamicColor = false) {
        EvaApp(
            state =
                ConversationState(
                    entries = previewEntries.take(2),
                    isLoading = false,
                    errorMessage = "EVA could not safely read or save action history. Restart EVA before sending another request.",
                ),
            settings = previewSettings,
            settingsActions = SettingsActions(),
            onSubmit = {},
        )
    }
}

private val previewSettings = SettingsUiState(account = "ivan@example.com")

private val previewEntries =
    listOf(
        ConversationEntry(
            id = "1",
            request = "map Golden Gate Park",
            response = "Map search opened.",
            status = EntryStatus.HANDED_OFF,
            destination = "Golden Gate Park",
        ),
        ConversationEntry(
            id = "2",
            request = "set a timer for ten minutes",
            response = "Try ‘map <place>’, ‘navigate to <place>’, or ‘text <number>: <message>’.",
            status = EntryStatus.NOT_EXECUTED,
        ),
        ConversationEntry(
            id = "3",
            request = "map Ocean Beach",
            response = "EVA could not confirm whether the map request was opened. Check your map app before trying again.",
            status = EntryStatus.UNKNOWN,
            destination = "Ocean Beach",
        ),
        ConversationEntry(
            id = "4",
            request = "map Twin Peaks",
            response = "No app is available to open this map search. Install a map app and try again.",
            status = EntryStatus.FAILED,
            destination = "Twin Peaks",
        ),
        ConversationEntry(
            id = "5",
            request = "open maps to 1 Ferry Building",
            response = "Opening a map app…",
            status = EntryStatus.DISPATCHING,
            destination = "1 Ferry Building",
        ),
    )
