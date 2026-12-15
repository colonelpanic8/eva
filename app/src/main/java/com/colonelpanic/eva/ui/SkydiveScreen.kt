package com.colonelpanic.eva.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.colonelpanic.eva.capability.InitiatorKind
import com.colonelpanic.eva.conversation.ConversationState
import com.colonelpanic.eva.devicecontrol.ScreenControlStatus
import com.colonelpanic.eva.ui.settings.copyToClipboard

internal val SkydiveIcon =
    ImageVector
        .Builder("Skydive", 22.dp, 22.dp, 24f, 24f)
        .addPath(
            addPathNodes(
                "M2,8V4Q2,2 4,2H8V4H4V8Z M16,2H20Q22,2 22,4V8H20V4H16Z M2,16H4V20H8V22H4Q2,22 2,20Z " +
                    "M8,7L21,12L15.8,14.1L21,19.3L19.3,21L14.1,15.8L12,21Z",
            ),
            fill = SolidColor(Color.Black),
        ).build()

internal fun Context.openSkydiveOverlaySettings() {
    try {
        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:$packageName".toUri()))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, "Allow EVA to display over other apps in Android settings.", Toast.LENGTH_LONG).show()
    }
}

@Composable
internal fun SkydiveScreen(
    state: ConversationState,
    signedIn: Boolean,
    signIn: @Composable () -> Unit,
    voice: Boolean,
    onVoiceChange: (Boolean) -> Unit,
    canDraw: Boolean,
    screenControlEnabled: Boolean,
    screenControl: ScreenControlStatus,
    onOpenScreenControl: () -> Unit,
    onResume: () -> Unit,
    onEnd: () -> Unit,
    draft: String,
    onDraftChange: (String) -> Unit,
    onSubmit: (String?) -> Unit,
    onDictate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val active = state.skydiveTurnId != null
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
    val ready = signedIn && setup == null
    val showInput = if (active) state.deviceTaskActive else ready
    val writable = state.errorMessage == null
    val focus = remember { FocusRequester() }
    SkydiveLayout(
        modifier = modifier,
        hasControls = active || ready,
        details = { area, compact ->
            val gap = if (compact) 10.dp else 20.dp
            key(state.skydiveTurnId) {
                Column(
                    modifier =
                        area
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = gap),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(gap, Alignment.CenterVertically),
                ) {
                    state.errorMessage?.let { StorageErrorBanner(it) }
                    if (active) {
                        SkydiveSession(state, compact)
                    } else {
                        SkydiveIntro(voice, onVoiceChange, canDraw, compact)
                        when {
                            !signedIn -> {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { signIn() }
                            }

                            setup != null -> {
                                Button(onClick = onOpenScreenControl) { Text(setup) }
                            }

                            else -> {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                                    listOf("Explain this screen", "Open the Clock app").forEach { sample ->
                                        SuggestionChip(onClick = { onDraftChange(sample) }, label = { Text(sample) })
                                    }
                                }
                            }
                        }
                    }
                    if (state.waitingInputs.isNotEmpty()) WaitingInputs(state.waitingInputs)
                    state.providerMessage?.let { ProviderMessage(it) }
                }
            }
        },
        controls = {
            if (active) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedButton(
                        onClick = onEnd,
                        modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text("End Skydive") }
                    Button(onClick = onResume, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null)
                        Text(if (state.deviceTaskActive) "Resume" else "Back to app", Modifier.padding(start = 6.dp))
                    }
                }
            } else if (ready) {
                Text(
                    if (voice) {
                        "Share your screen and microphone with OpenAI. Open EVA to pause."
                    } else {
                        "Share your screen with OpenAI. Open EVA to pause."
                    },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyMedium.copy(lineBreak = LineBreak.Heading),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (voice && draft.isBlank()) {
                    Button(
                        onClick = { onSubmit(null) },
                        modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth().heightIn(min = 52.dp),
                    ) {
                        Icon(DictateIcon, contentDescription = null)
                        Text("Start listening", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
            if (showInput) {
                Composer(
                    draft = draft,
                    onDraftChange = onDraftChange,
                    enabled = writable,
                    canSend = draft.isNotBlank() && writable,
                    supportingText = null,
                    placeholder = if (active) "Ask a follow-up…" else "Type a request…",
                    focusRequester = focus,
                    onSend = { if (draft.isNotBlank() && writable) onSubmit(draft.trim()) },
                    onDictate = onDictate,
                    dictateEnabled = writable,
                    recipient = "Skydive",
                    maxLines = 3,
                )
            }
        },
    )
}

@Composable
private fun SkydiveLayout(
    modifier: Modifier,
    hasControls: Boolean,
    details: @Composable (Modifier, Boolean) -> Unit,
    controls: @Composable () -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val compact = maxHeight < 640.dp
        val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (hasControls && landscape && maxWidth >= 640.dp) {
            Row(Modifier.widthIn(max = 1120.dp).fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                details(Modifier.weight(1f).fillMaxHeight(), compact)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { controls() }
            }
        } else {
            val keyboardFillsScreen = maxHeight < 320.dp && WindowInsets.ime.getBottom(LocalDensity.current) > 0
            Column(Modifier.widthIn(max = 560.dp).fillMaxSize(), verticalArrangement = Arrangement.Bottom) {
                if (!hasControls || !keyboardFillsScreen) details(Modifier.weight(1f), compact)
                Column(Modifier.verticalScroll(rememberScrollState())) { controls() }
            }
        }
    }
}

@Composable
private fun SkydiveIntro(
    voice: Boolean,
    onVoiceChange: (Boolean) -> Unit,
    canDraw: Boolean,
    compact: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!compact) {
            Icon(
                SkydiveIcon,
                contentDescription = null,
                tint = colors.onSecondaryContainer,
                modifier = Modifier.background(colors.secondaryContainer, CircleShape).padding(18.dp).size(40.dp),
            )
            Text("Control your phone", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        }
        Text(
            "EVA returns to your last app. Ask about the screen or have Skydive tap, type and swipe for you.",
            style = if (compact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
    Surface(color = colors.surfaceContainerLow, shape = MaterialTheme.shapes.large) {
        Column {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .toggleable(value = voice, role = Role.Switch, onValueChange = onVoiceChange)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Icon(DictateIcon, contentDescription = null, tint = colors.primary)
                Column(Modifier.weight(1f)) {
                    Text("Live microphone", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (voice) "Ask follow-ups out loud" else "Type or dictate a request",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
                Switch(checked = voice, onCheckedChange = null)
            }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = colors.outlineVariant)
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Icon(SkydiveIcon, contentDescription = null, tint = colors.primary)
                Column(Modifier.weight(1f)) {
                    Text("Replies", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (canDraw) "Text and drawings over your app" else "In EVA and the notification",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
                if (canDraw) {
                    Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = colors.secondary)
                } else if (Build.VERSION.SDK_INT >= 26) {
                    TextButton(onClick = { context.openSkydiveOverlaySettings() }) { Text("Show on screen") }
                }
            }
        }
    }
}

@Composable
private fun SkydiveSession(
    state: ConversationState,
    compact: Boolean,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val waiting = !state.deviceTaskActive
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (waiting) {
            CircularProgressIndicator(modifier = Modifier.size(36.dp))
        } else if (!compact) {
            Row(
                Modifier.background(colors.secondaryContainer, CircleShape).padding(22.dp).size(28.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(2) { Box(Modifier.size(6.dp, 22.dp).background(colors.onSecondaryContainer, CircleShape)) }
            }
        }
        Text(
            if (waiting) "Waiting for screen control" else "Sharing paused",
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        if (!compact || waiting || state.skydiveReply == null) {
            Text(
                if (waiting) {
                    "Skydive will start in your other app when screen control is available."
                } else {
                    "Skydive can’t see your screen or hear you in EVA. Resume or send a follow-up to return to your app."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
    state.skydiveReply?.let { reply ->
        var copied by remember(reply) { mutableStateOf(false) }
        Surface(shape = MaterialTheme.shapes.large, color = colors.surfaceContainerLow) {
            Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 12.dp, bottom = 18.dp, top = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Latest reply",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.secondary,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { copied = copyToClipboard(context, reply, "Skydive reply") }) {
                        Text(if (copied) "Copied" else "Copy")
                    }
                }
                SelectionContainer { Text(reply, style = MaterialTheme.typography.bodyLarge) }
            }
        }
    }
    val steps =
        state.entries
            .firstOrNull { it.parentId == state.skydiveTurnId && it.initiator?.kind == InitiatorKind.SKYDIVE }
            ?.deviceSteps
            .orEmpty()
    if (steps.isNotEmpty()) {
        var expanded by rememberSaveable { mutableStateOf(false) }
        Column(Modifier.fillMaxWidth()) {
            TextButton(onClick = { expanded = !expanded }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(if (expanded) "Hide phone actions" else "Show phone actions")
                Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, contentDescription = null)
            }
            if (expanded) DeviceSteps(steps, running = false, expanded = true)
        }
    }
}
