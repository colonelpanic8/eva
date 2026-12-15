package com.colonelpanic.eva.ui.settings

import com.colonelpanic.eva.capability.CallEnding
import com.colonelpanic.eva.capability.extensions.ExtensionSettings
import com.colonelpanic.eva.conversation.prompt.VoiceCallMode
import com.colonelpanic.eva.data.MessagingPreferences
import com.colonelpanic.eva.data.configuration.ConfigurationStatus
import com.colonelpanic.eva.data.configuration.GitSshHostKeys
import com.colonelpanic.eva.messaging.MessagingApp
import com.colonelpanic.eva.providers.openai.OpenAiModels
import com.colonelpanic.eva.providers.openai.SignInState
import com.colonelpanic.eva.providers.spotify.SpotifyConnectState

/** One runtime grant the messaging screen reports. */
data class PermissionStatus(
    val label: String,
    val granted: Boolean,
)

/** One of EVA's own actions that can end a voice call, with what it declares. */
data class NativeCallEnding(
    val id: String,
    val title: String,
    val declared: CallEnding,
)

/** Everything the settings screens render, collected once by the activity. */
data class SettingsUiState(
    val stallPeriodSeconds: Int = 180,
    val configuration: ConfigurationStatus = ConfigurationStatus(),
    val messaging: MessagingPreferences =
        MessagingPreferences(),
    val messagingApps: List<MessagingApp> = emptyList(),
    val messagingPermissions: List<PermissionStatus> = emptyList(),
    /** Service name to the last connection check of its messaging bridge. */
    val messagingBridgeChecks: Map<String, String> = emptyMap(),
    /** Bridges whose token is missing on this device or was saved for another origin. */
    val messagingBridgesNeedingToken: Set<String> = emptySet(),
    /** Saved call keypad credentials, reference to label; never their values. */
    val callCredentials: Map<String, String> = emptyMap(),
    /** Call credentials whose value this phone does not hold. */
    val callCredentialsNeedingValue: Set<String> = emptySet(),
    val rememberedNumbers: Int = 0,
    val skills: com.colonelpanic.eva.data.SkillLibrary =
        com.colonelpanic.eva.data
            .SkillLibrary(),
    val skillImport: com.colonelpanic.eva.data.SkillImportState =
        com.colonelpanic.eva.data
            .SkillImportState(),
    val memories: com.colonelpanic.eva.data.Memories =
        com.colonelpanic.eva.data
            .Memories(),
    val plugins: com.colonelpanic.eva.adapters.declarative.PluginBrowserState =
        com.colonelpanic.eva.adapters.declarative
            .PluginBrowserState(),
    val packages: List<com.colonelpanic.eva.data.PackageConfigurationEntry> = emptyList(),
    val contentProviders: Map<String, com.colonelpanic.eva.adapters.android.ContentProviderAccess> = emptyMap(),
    val waitDefaults: Map<com.colonelpanic.eva.capability.InteractionMode, Long> = emptyMap(),
    val extensions: ExtensionSettings = ExtensionSettings(),
    /** Each declared extension credential's state on this phone, keyed by its `extension/<package>/<name>` reference. */
    val extensionCredentials: Map<String, com.colonelpanic.eva.data.ExtensionCredentialSettings.State> = emptyMap(),
    val extensionOverflow: Map<String, String> = emptyMap(),
    val catalogAdmission: com.colonelpanic.eva.capability.CatalogAdmission.Preview? = null,
    /** Extensions the user has told a refresh not to enable on its own; absent means it may. */
    val autoEnabled: Map<String, Boolean> = emptyMap(),
    val account: String? = null,
    val signIn: SignInState = SignInState.Idle,
    val hasApiKey: Boolean = false,
    val hasXaiApiKey: Boolean = false,
    val voiceSelection: com.colonelpanic.eva.data.VoiceProviderSettings.Selection =
        com.colonelpanic.eva.data.VoiceProviderSettings
            .Selection(),
    val hasGeminiApiKey: Boolean = false,
    val hasClaudeApiKey: Boolean = false,
    val hasHostLink: Boolean = false,
    val hasPortalToken: Boolean = false,
    val textModel: String = "",
    val realtimeModel: String = "",
    val availableTextModels: List<String> = emptyList(),
    val availableRealtimeModels: List<String> = emptyList(),
    val reasoningEffort: String = OpenAiModels.TEXT_REASONING_EFFORT,
    val voiceReasoningEffort: String = OpenAiModels.VOICE_REASONING_EFFORT,
    val voiceLookupRetries: Int = 5,
    /** The user's per-action choices; an absent action uses what it declares. */
    val callEndings: Map<String, CallEnding> = emptyMap(),
    val nativeCallEndings: List<NativeCallEnding> = emptyList(),
    /** Read from the prompt's call slot, which this switch edits. */
    val callMode: VoiceCallMode? = VoiceCallMode.ONE_REQUEST,
    val isDeviceAssistant: Boolean = false,
    val canSeeMediaSessions: Boolean = false,
    val canControlScreen: Boolean = false,
    val shizukuAccess: String? = null,
    val screenControlEnabled: Boolean = true,
    val skydiveInkAvailable: Boolean = false,
    val screenControlStatus: com.colonelpanic.eva.devicecontrol.ScreenControlStatus =
        com.colonelpanic.eva.devicecontrol
            .ScreenControlStatus(),
    /** Backends a repair is running for. */
    val screenControlRepairing: Set<String> = emptySet(),
    val deviceTask: com.colonelpanic.eva.data.configuration.DeviceTaskConfiguration =
        com.colonelpanic.eva.data.configuration
            .DeviceTaskConfiguration(),
    val webResearch: com.colonelpanic.eva.web.WebResearchConfiguration =
        com.colonelpanic.eva.web
            .WebResearchConfiguration(),
    val webResearchNotice: String? = null,
    val callAgent: com.colonelpanic.eva.call.CallAgentTuning =
        com.colonelpanic.eva.call
            .CallAgentTuning(),
    val twilioCalls: com.colonelpanic.eva.data.configuration.TwilioCallsConfiguration? = null,
    val twilioCallsKeySaved: Boolean = false,
    /** The last phone call check; null until one runs. */
    val callReadiness: com.colonelpanic.eva.call.CallReadiness? = null,
    val callReadinessChecking: Boolean = false,
    val spotifyClientId: String? = null,
    val spotifyAccount: String? = null,
    val spotifyPremium: Boolean? = null,
    val spotifyConnect: SpotifyConnectState = SpotifyConnectState.Idle,
    val dynamicColor: Boolean = false,
    val verboseLogging: Boolean = false,
    val wearGesture: com.colonelpanic.eva.wear.WearGestureConfiguration =
        com.colonelpanic.eva.wear
            .WearGestureConfiguration(),
    /** Whether a conversation is shown, so its diagnostics can be shared. */
    val hasCurrentThread: Boolean = false,
) {
    val hasVoiceCredential: Boolean
        get() =
            when {
                voiceSelection.provider == "grok" -> hasXaiApiKey
                hasHostLink -> true
                else -> hasCredential
            }

    val hasCredential: Boolean get() = account != null || hasApiKey || hasGeminiApiKey || hasClaudeApiKey || hasHostLink
}

/**
 * Saving a secret can be rejected, so those callbacks answer with the reason to show
 * and null when the value was stored. Silently discarding a bad paste is how the old
 * connection panel behaved, and it left nothing on screen to explain the failure.
 */
data class SettingsActions(
    val onStallPeriodSeconds: (Int) -> Unit = {},
    val onSelectConfigurationFolder: () -> Unit = {},
    val onReloadConfiguration: () -> Unit = {},
    val onGitEnabled: (Boolean) -> Unit = {},
    val onSaveGit: (String, String, String, String, String, String) -> String? = { _, _, _, _, _, _ -> null },
    val onClearGitToken: () -> Unit = {},
    val onRegenerateGitSshKey: () -> Unit = {},
    val onImportGitSshKey: (String) -> Unit = {},
    val onForgetGitHostKey: (GitSshHostKeys.Entry) -> Unit = {},
    val onMessagingEnable: (Boolean) -> Unit = {},
    val onMessagingReply: (String, Boolean) -> Unit = { _, _ -> },
    val onMessagingRefresh: () -> Unit = {},
    val onSaveMessagingBridge: (String, String, String, String) -> String? = { _, _, _, _ -> null },
    val onRemoveMessagingBridge: (String) -> Unit = {},
    val onCheckMessagingBridge: (String) -> Unit = {},
    /** Reference, label, value; a blank value keeps the saved one. */
    val onSaveCallCredential: (String, String, String) -> String? = { _, _, _ -> null },
    val onRemoveCallCredential: (String) -> Unit = {},
    val onForgetRememberedNumbers: () -> Unit = {},
    val onKeepMemory: (String) -> Unit = {},
    val onForgetMemory: (String) -> Unit = {},
    val onSkillEnable: (String, Boolean) -> Unit = { _, _ -> },
    val onSkillRemove: (String) -> Unit = {},
    val onSkillFetch: (String) -> Unit = {},
    /** Answers whether the pasted skill was installed; the importer state says why not. */
    val onSkillPaste: (String, String) -> Boolean = { _, _ -> false },
    val onOpenAppSettings: () -> Unit = {},
    val onRepositoryRefresh: () -> Unit = {},
    val onRepositoryRefreshNew: () -> Unit = {},
    val onRepositorySync: (String) -> Unit = {},
    val onRepositoryAdd: (String) -> Unit = {},
    val onRepositoryRemove: (String) -> Unit = {},
    val onExtensionAutoEnable: (String, Boolean) -> Unit = { _, _ -> },
    val onPluginFileImport: () -> Unit = {},
    val onPluginUrlPreview: (String) -> Unit = {},
    val onPluginInstall: () -> Unit = {},
    val onPluginRemove: (String) -> Unit = {},
    val onSavePackageServer: (String, String, String, String, String, String) -> String? = { _, _, _, _, _, _ -> null },
    val onClearPackageServer: (String, String) -> Unit = { _, _ -> },
    /** Saves a declared credential for an installed extension's entry key; returns why it failed, or null. */
    val onSaveExtensionCredential: (String, String, String) -> String? = { _, _, _ -> null },
    val onClearExtensionCredential: (String, String) -> Unit = { _, _ -> },
    /** Asks the extension behind an entry key whether the saved credential works. */
    val onCheckExtensionCredential: (String, String) -> Unit = { _, _ -> },
    val onSaveWait: (String, String) -> String? = { _, _ -> null },
    val onExtensionEnable: (String, Boolean) -> Unit = { _, _ -> },
    val onExtensionEnableAll: (String) -> Unit = {},
    val onExtensionMutation: (String, String, Boolean) -> Unit = { _, _, _ -> },
    val onContentPermission: (String) -> Unit = {},
    val onRefreshExtensions: () -> Unit = {},
    val onSignIn: () -> Unit = {},
    val onCancelSignIn: () -> Unit = {},
    val onSignOut: () -> Unit = {},
    val onSaveXaiApiKey: (String) -> String? = { null },
    val onClearXaiApiKey: () -> Unit = {},
    val onGrokConfiguration: (String, String, String) -> String? = { _, _, _ -> null },
    val onVoiceSelection: (com.colonelpanic.eva.data.VoiceProviderSettings.Selection) -> Unit = {},
    val onSaveApiKey: (String) -> String? = { null },
    val onClearApiKey: () -> Unit = {},
    val onSaveGeminiApiKey: (String) -> String? = { null },
    val onClearGeminiApiKey: () -> Unit = {},
    val onSaveClaudeApiKey: (String) -> String? = { null },
    val onClearClaudeApiKey: () -> Unit = {},
    val onSaveHostLink: (String) -> String? = { null },
    val onClearHostLink: () -> Unit = {},
    val onSelectTextModel: (String) -> Unit = {},
    val onSelectRealtimeModel: (String) -> Unit = {},
    val onSelectReasoningEffort: (String) -> Unit = {},
    val onSelectVoiceReasoningEffort: (String) -> Unit = {},
    val onVoiceLookupRetriesChange: (Int) -> Unit = {},
    val onCallEnding: (String, CallEnding?) -> Unit = { _, _ -> },
    val onEndAfterOneRequestChange: (Boolean) -> Unit = {},
    val onOpenAssistantSettings: () -> Unit = {},
    val onOpenMediaControlSettings: () -> Unit = {},
    val onScreenControlChange: (Boolean) -> Unit = {},
    val onDeviceTaskChange: (com.colonelpanic.eva.data.configuration.DeviceTaskConfiguration) -> Unit = {},
    val onWebResearchChange: (com.colonelpanic.eva.web.WebResearchConfiguration) -> Unit = {},
    val onCallAgentChange: (com.colonelpanic.eva.call.CallAgentTuning) -> Unit = {},
    /** Account SID, TwiML app SID, caller ID, API key SID and secret; returns why it was not saved. */
    val onSaveTwilioCalls: (String, String, String, String, String) -> String? = { _, _, _, _, _ -> null },
    val onRemoveTwilioCalls: () -> Unit = {},
    val onCheckCalls: () -> Unit = {},
    /** Opens a new conversation with a test call over the route ready to send. */
    val onPlaceTestCall: (route: String) -> Unit = {},
    val onPortalToken: (String) -> Unit = {},
    val onAllowShizuku: () -> Unit = {},
    /** Repairs a backend; the callback opens Screen control settings when the fix is there. */
    val onRepairScreenControl: (backend: String, openSettings: () -> Unit) -> Unit = { _, _ -> },
    val onSaveSpotifyClientId: (String) -> String? = { null },
    val onConnectSpotify: () -> String? = { null },
    val onCancelSpotifyConnect: () -> Unit = {},
    val onDisconnectSpotify: () -> Unit = {},
    val onDynamicColorChange: (Boolean) -> Unit = {},
    val onWearGestureEnabled: (Boolean) -> Unit = {},
    val onSyncWatch: () -> Unit = {},
    val onVerboseLogging: (Boolean) -> Unit = {},
    val onExportLogs: () -> Unit = {},
    val onShareThreadDiagnostics: () -> Unit = {},
)
