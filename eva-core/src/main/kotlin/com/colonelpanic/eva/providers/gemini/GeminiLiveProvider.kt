package com.colonelpanic.eva.providers.gemini

import com.colonelpanic.eva.audio.RealtimeMediaSession
import com.colonelpanic.eva.audio.RealtimeMediaState
import com.colonelpanic.eva.capability.ActionInitiator
import com.colonelpanic.eva.capability.CatalogAdmission
import com.colonelpanic.eva.capability.InitiatorKind
import com.colonelpanic.eva.capability.ToolSchema
import com.colonelpanic.eva.diagnostics.ProviderEventLog
import com.colonelpanic.eva.providers.CallIdentity
import com.colonelpanic.eva.providers.CallRejection
import com.colonelpanic.eva.providers.ConversationInput
import com.colonelpanic.eva.providers.ConversationProvider
import com.colonelpanic.eva.providers.ConversationSession
import com.colonelpanic.eva.providers.CorrelatedToolResult
import com.colonelpanic.eva.providers.HistoryItem
import com.colonelpanic.eva.providers.ProviderEvent
import com.colonelpanic.eva.providers.ProviderToolDefinition
import com.colonelpanic.eva.providers.ResponseRequest
import com.colonelpanic.eva.providers.SessionOpenRequest
import com.colonelpanic.eva.providers.openai.obj
import com.colonelpanic.eva.providers.openai.str
import com.colonelpanic.eva.providers.openai.toolNames
import com.colonelpanic.eva.providers.wireOutcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.util.UUID

/**
 * Voice over Gemini's Live API. The media session's link owns the WebSocket and the audio; this
 * provider speaks the Live protocol over it. Gemini answers speech on its own, so EVA derives each
 * input from what the server reports rather than requesting responses itself.
 */
class GeminiLiveProvider(
    private val access: GeminiAccess,
    private val media: RealtimeMediaSession,
    private val model: String = GeminiModels.LIVE,
    private val reasoningEffort: String = "minimal",
    private val voice: String = GeminiModels.VOICE,
    private val setupTimeoutMillis: Long = LIVE_SETUP_TIMEOUT_MILLIS,
) : ConversationProvider {
    override suspend fun open(request: SessionOpenRequest): ConversationSession {
        require(request.catalog.tools.size <= CatalogAdmission.LIMIT) {
            "The session offers ${request.catalog.tools.size} tools, but at most ${CatalogAdmission.LIMIT} are allowed."
        }
        request.catalog.tools.forEach { ToolSchema.check(it.inputSchema) }
        val named = toolNames(request.catalog.tools)
        val thinking = liveThinkingLevel(reasoningEffort)
        val connectionEpoch = UUID.randomUUID().toString()
        media.createOffer()
        media.acceptAnswer("")
        val ready = withTimeoutOrNull(setupTimeoutMillis) { media.eventsReady.first { it } }
        check(ready == true) { failureReason() ?: "Gemini's voice connection did not open within ${setupTimeoutMillis / 1000} seconds." }
        sendLogged(media, connectionEpoch, liveSetup(model, request, named, voice, thinking).toString())
        val outcome =
            withTimeoutOrNull(setupTimeoutMillis) {
                merge(
                    media.events.map { raw -> if ("setupComplete" in raw) "ok" else null },
                    media.state.map { state -> failureReason(state) },
                ).first { it != null }
            }
        check(outcome == "ok") {
            outcome ?: "Gemini did not confirm the voice configuration within ${setupTimeoutMillis / 1000} seconds."
        }
        if (request.history.isNotEmpty()) {
            sendLogged(media, connectionEpoch, clientContent(geminiHistory(request.history), turnComplete = false).toString())
        }
        media.send(GeminiLiveWire.startAudio)
        return GeminiLiveSession(media, connectionEpoch, named, request.catalog.revision, model, access.label)
    }

    private fun failureReason(state: RealtimeMediaState = media.state.value): String? =
        when (state) {
            is RealtimeMediaState.Failed -> "Gemini refused the voice session: ${state.reason.message}${thinkingHint(state.reason.message)}"
            RealtimeMediaState.Closed -> "The voice session closed before Gemini confirmed it."
            else -> null
        }

    private fun thinkingHint(message: String): String =
        if (message.contains("thinking", ignoreCase = true)) " Set the voice reasoning effort to minimal for $model." else ""
}

internal const val LIVE_SETUP_TIMEOUT_MILLIS = 15_000L
internal const val LIVE_CONTINUATION_MILLIS = 30_000L

/** Gemini Live's own default is its fastest, MINIMAL, so EVA's minimal sends no thinking setting at all. */
internal fun liveThinkingLevel(effort: String): String? =
    when (effort) {
        "minimal", "none" -> null
        "low" -> "LOW"
        "medium" -> "MEDIUM"
        else -> "HIGH"
    }

internal fun liveSetup(
    model: String,
    request: SessionOpenRequest,
    named: Map<String, ProviderToolDefinition>,
    voice: String,
    thinkingLevel: String?,
): JsonObject =
    buildJsonObject {
        put(
            "setup",
            buildJsonObject {
                put("model", "models/" + model.removePrefix("models/"))
                put(
                    "generationConfig",
                    buildJsonObject {
                        put("responseModalities", JsonArray(listOf(JsonPrimitive("AUDIO"))))
                        put(
                            "speechConfig",
                            buildJsonObject {
                                put(
                                    "voiceConfig",
                                    buildJsonObject { put("prebuiltVoiceConfig", buildJsonObject { put("voiceName", voice) }) },
                                )
                            },
                        )
                        thinkingLevel?.let { put("thinkingConfig", buildJsonObject { put("thinkingLevel", it) }) }
                    },
                )
                put("systemInstruction", buildJsonObject { put("parts", JsonArray(listOf(textPart(request.instructions)))) })
                if (named.isNotEmpty()) {
                    // With thinking on, Live only accepts non-blocking functions.
                    put("tools", functionDeclarations(named, nonBlocking = thinkingLevel != null))
                }
                put("inputAudioTranscription", JsonObject(emptyMap()))
                put("outputAudioTranscription", JsonObject(emptyMap()))
                put("sessionResumption", JsonObject(emptyMap()))
                put("contextWindowCompression", buildJsonObject { put("slidingWindow", JsonObject(emptyMap())) })
                if (request.history.isNotEmpty()) {
                    put("historyConfig", buildJsonObject { put("initialHistoryInClientContent", true) })
                }
            },
        )
    }

internal fun clientContent(
    turns: List<JsonObject>,
    turnComplete: Boolean,
): JsonObject =
    buildJsonObject {
        put(
            "clientContent",
            buildJsonObject {
                put("turns", JsonArray(mergeTurns(turns)))
                put("turnComplete", turnComplete)
            },
        )
    }

private val logJson = Json { ignoreUnknownKeys = true }

/** Live messages have no `type`; the log names each by its one top-level field. */
private fun logLive(
    connection: String,
    outbound: Boolean,
    message: JsonObject,
) {
    val kind = message.keys.firstOrNull { it != "usageMetadata" } ?: "unknown"
    val body = message[kind] as? JsonObject
    val ids =
        ((body?.get("functionCalls") ?: body?.get("functionResponses")) as? JsonArray)
            ?.mapNotNull { (it as? JsonObject)?.str("id") }
            .orEmpty() + ((body?.get("ids") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty())
    ProviderEventLog.realtime.record(
        connection,
        outbound,
        buildJsonObject {
            put("type", "gemini.$kind")
            ids.firstOrNull()?.let { put("call_id", it) }
        },
    )
}

private fun sendLogged(
    media: RealtimeMediaSession,
    connection: String,
    raw: String,
) {
    runCatching { logJson.parseToJsonElement(raw).jsonObject }.getOrNull()?.let { logLive(connection, outbound = true, it) }
    media.send(raw)
}

private class GeminiLiveSession(
    private val media: RealtimeMediaSession,
    override val connectionEpoch: String,
    private val tools: Map<String, ProviderToolDefinition>,
    private val catalogRevision: String,
    private val model: String,
    private val accountLabel: String,
) : ConversationSession {
    private val sessionId = UUID.randomUUID().toString()

    private sealed interface Message {
        data class Incoming(
            val raw: String,
        ) : Message

        data class Typed(
            val input: ConversationInput,
        ) : Message

        data class Result(
            val result: CorrelatedToolResult,
        ) : Message

        data class Context(
            val turns: List<JsonObject>,
            val respond: Boolean,
            val deliveryId: String?,
        ) : Message

        data class ContinuationTimeout(
            val inputId: String,
        ) : Message
    }

    private class Turn(
        val inputId: String,
        val initiator: ActionInitiator,
        val contextIds: List<String> = emptyList(),
    ) {
        val speech: Boolean get() = initiator.kind == InitiatorKind.USER_SPEECH
        val userText = StringBuilder()
        var transcriptSent = false
        val assistantText = StringBuilder()
        var modelStarted = false
        var turnCompleteSeen = false
        var awaitingContinuation = false
        var status = "completed"
        var continuationTimer: Job? = null
    }

    private data class Pending(
        val identity: CallIdentity,
        val name: String,
        val turn: Turn,
        var cancelled: Boolean = false,
        var orphaned: Boolean = false,
    )

    private val inbox = Channel<Message>(Channel.UNLIMITED)
    private val outbox = mutableListOf<ProviderEvent>()
    private val json = Json { ignoreUnknownKeys = true }
    private var current: Turn? = null
    private val pending = linkedMapOf<String, Pending>()
    private val pendingSpeech = StringBuilder()
    private var skipTurnComplete = false
    private var assistantAudioActive = false
    private val typedQueue = ArrayDeque<ConversationInput>()
    private val contextQueue = ArrayDeque<List<JsonObject>>()
    private val replyContext = mutableListOf<List<JsonObject>>()
    private val replyIds = mutableListOf<String>()
    private var buffered: ConversationInput? = null
    private var scope: CoroutineScope? = null

    @Volatile
    private var closed = false

    override val events: Flow<ProviderEvent> =
        channelFlow {
            scope = this
            send(ProviderEvent.Account(accountLabel))
            send(ProviderEvent.Connected(sessionId, catalogRevision, model))
            val pump =
                launch {
                    media.events.collect { inbox.send(Message.Incoming(it)) }
                    inbox.close()
                }
            try {
                for (message in inbox) {
                    if (closed) break
                    when (message) {
                        is Message.Incoming -> receive(message.raw)
                        is Message.Typed -> typed(message.input)
                        is Message.Result -> result(message.result)
                        is Message.Context -> context(message)
                        is Message.ContinuationTimeout -> continuationTimeout(message.inputId)
                    }
                    outbox.forEach { send(it) }
                    outbox.clear()
                }
            } finally {
                pump.cancel()
                closed = true
                pending.values.forEach { it.turn.continuationTimer?.cancel() }
                scope = null
            }
            send(ProviderEvent.Closed)
        }

    private fun emit(event: ProviderEvent) {
        outbox += event
    }

    private fun transmit(message: JsonObject) {
        logLive(connectionEpoch, outbound = true, message)
        runCatching { media.send(message.toString()) }.onFailure {
            emit(ProviderEvent.Notice("EVA could not send to Gemini: ${it.message ?: "the voice connection is not open"}."))
        }
    }

    private fun receive(raw: String) {
        val message = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return
        logLive(connectionEpoch, outbound = false, message)
        message.obj(GeminiLiveWire.PLAYBACK)?.let { playback ->
            val speaking = (playback["speaking"] as? JsonPrimitive)?.booleanOrNull == true
            assistantAudioActive = speaking
            emit(ProviderEvent.AssistantSpeaking(speaking))
            if (!speaking) pumpQueued()
            return
        }
        if (message.containsKey(GeminiLiveWire.RECONNECTED)) {
            reconnected()
            return
        }
        message.obj("voiceActivity")?.let { activity ->
            if (activity.str("type") == "ACTIVITY_START") emit(ProviderEvent.UserSpeaking)
        }
        message.obj("toolCall")?.let { toolCall(it) }
        message.obj("toolCallCancellation")?.let { cancellation ->
            (cancellation["ids"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }?.forEach { id ->
                pending[id]?.cancelled = true
            }
        }
        message.obj("serverContent")?.let { serverContent(it) }
    }

    private fun serverContent(content: JsonObject) {
        content.obj("inputTranscription")?.str("text")?.let(::speech)
        content.obj("outputTranscription")?.str("text")?.let { text ->
            modelTurn().assistantText.append(text)
        }
        if (content.obj("modelTurn") != null) modelTurn()
        if ((content["interrupted"] as? JsonPrimitive)?.booleanOrNull == true) interrupted()
        if ((content["turnComplete"] as? JsonPrimitive)?.booleanOrNull == true) turnComplete(content.str("interactionStatus"))
    }

    /** Transcription order is not guaranteed, so speech heard after the model began is held until the turn says whose it is. */
    private fun speech(text: String) {
        val turn = current
        if (turn == null) {
            startSpeech().userText.append(text)
        } else if (turn.speech && !turn.modelStarted && !turn.transcriptSent) {
            turn.userText.append(text)
        } else {
            pendingSpeech.append(text)
        }
    }

    private fun startSpeech(): Turn {
        val inputId = "voice:${UUID.randomUUID()}"
        val itemId = inputId.removePrefix("voice:")
        val turn = Turn(inputId, ActionInitiator(InitiatorKind.USER_SPEECH, inputId = inputId, itemId = itemId))
        current = turn
        emit(ProviderEvent.UserSpeaking)
        emit(ProviderEvent.SpeechInputStarted(itemId))
        emit(ProviderEvent.ResponseStarted(inputId, inputId))
        return turn
    }

    private fun modelTurn(): Turn {
        val turn = current ?: startSpeech()
        if (turn.awaitingContinuation) {
            turn.awaitingContinuation = false
            turn.turnCompleteSeen = false
            turn.continuationTimer?.cancel()
        }
        turn.modelStarted = true
        return turn
    }

    private fun flushUser(turn: Turn) {
        if (turn.transcriptSent) return
        turn.transcriptSent = true
        val text = turn.userText.toString().trim()
        if (turn.speech && text.isNotEmpty()) {
            emit(ProviderEvent.Transcript("user", text, turn.initiator.itemId, turn.inputId))
        }
    }

    private fun flushAssistant(
        turn: Turn,
        truncated: Boolean,
    ) {
        val text = turn.assistantText.toString().trim()
        turn.assistantText.clear()
        if (text.isNotEmpty()) emit(ProviderEvent.AssistantText(turn.inputId, text, truncated))
    }

    private fun toolCall(body: JsonObject) {
        val turn = modelTurn()
        flushUser(turn)
        val providerTurnId = "turn:${UUID.randomUUID()}"
        (body["functionCalls"] as? JsonArray)?.mapNotNull { it as? JsonObject }?.forEach { call ->
            val name = call.str("name").orEmpty()
            val callId = call.str("id") ?: "$providerTurnId:${pending.size}"
            val identity =
                CallIdentity(
                    connectionEpoch,
                    sessionId,
                    turn.inputId,
                    turn.inputId,
                    providerTurnId,
                    catalogRevision,
                    callId,
                    turn.initiator.copy(responseId = providerTurnId),
                )
            val tool = tools[name]
            pending[callId] = Pending(identity, name, turn)
            emit(
                ProviderEvent.ToolCallReady(
                    identity,
                    tool?.capabilityId ?: name,
                    call.obj("args") ?: JsonObject(emptyMap()),
                    if (tool == null) CallRejection.INCOMPLETE_CALL else null,
                ),
            )
        }
    }

    private fun interrupted() {
        emit(ProviderEvent.UserSpeaking)
        val turn = current
        if (turn != null) {
            flushUser(turn)
            flushAssistant(turn, truncated = true)
            turn.status = "cancelled"
            turn.awaitingContinuation = false
            turn.turnCompleteSeen = true
            turn.continuationTimer?.cancel()
            current = null
            // The interrupted generation still reports its own turnComplete, which must not end the next turn.
            skipTurnComplete = true
            maybeFinish(turn)
        }
        if (pendingSpeech.isNotEmpty()) {
            val text = pendingSpeech.toString()
            pendingSpeech.clear()
            startSpeech().userText.append(text)
        }
    }

    private fun turnComplete(interactionStatus: String?) {
        if (skipTurnComplete) {
            skipTurnComplete = false
            return
        }
        val turn = current ?: return pumpQueued()
        if (!turn.transcriptSent && pendingSpeech.isNotEmpty()) {
            turn.userText.append(pendingSpeech)
            pendingSpeech.clear()
        }
        flushUser(turn)
        flushAssistant(turn, truncated = false)
        if (interactionStatus == "IN_PROGRESS") return
        turn.turnCompleteSeen = true
        maybeFinish(turn)
    }

    private fun maybeFinish(turn: Turn) {
        if (pending.values.any { it.turn === turn } || turn.awaitingContinuation || !turn.turnCompleteSeen) return
        turn.continuationTimer?.cancel()
        if (current === turn) current = null
        flushUser(turn)
        flushAssistant(turn, truncated = false)
        emit(ProviderEvent.ResponseEnded(turn.inputId, turn.status))
        if (turn.contextIds.isNotEmpty()) emit(ProviderEvent.ContextDelivery(turn.contextIds, turn.status == "completed"))
        pumpQueued()
    }

    private fun result(result: CorrelatedToolResult) {
        val call = pending[result.call.callId]?.takeIf { it.identity == result.call } ?: return
        pending.remove(result.call.callId)
        val turn = call.turn
        when {
            call.cancelled -> {
                Unit
            }

            call.orphaned -> {
                val evidence =
                    HistoryItem.ActionEvidence(
                        tools[call.name]?.title ?: call.name,
                        emptyMap(),
                        result.status,
                        result.message,
                        result.provenance,
                        result.data,
                    )
                contextQueue += geminiHistory(listOf(evidence))
            }

            else -> {
                transmit(
                    buildJsonObject {
                        put(
                            "toolResponse",
                            buildJsonObject {
                                put(
                                    "functionResponses",
                                    JsonArray(
                                        listOf(
                                            buildJsonObject {
                                                put("id", result.call.callId)
                                                put("name", call.name)
                                                put("response", result.wireOutcome())
                                            },
                                        ),
                                    ),
                                )
                            },
                        )
                    },
                )
                if (turn.status == "completed" && pending.values.none { it.turn === turn }) {
                    turn.awaitingContinuation = true
                    turn.continuationTimer?.cancel()
                    turn.continuationTimer =
                        scope?.launch {
                            delay(LIVE_CONTINUATION_MILLIS)
                            inbox.trySend(Message.ContinuationTimeout(turn.inputId))
                        }
                }
            }
        }
        maybeFinish(turn)
        pumpQueued()
    }

    private fun continuationTimeout(inputId: String) {
        val turn = current?.takeIf { it.inputId == inputId && it.awaitingContinuation } ?: return
        turn.awaitingContinuation = false
        turn.turnCompleteSeen = true
        maybeFinish(turn)
    }

    /** A renewed socket resumes the conversation, but calls answered after it would name ids the new connection never issued. */
    private fun reconnected() {
        pending.values.forEach { it.orphaned = true }
        current?.let { turn ->
            if (turn.awaitingContinuation) {
                turn.awaitingContinuation = false
                turn.turnCompleteSeen = true
                maybeFinish(turn)
            }
        }
        emit(ProviderEvent.Notice("The Gemini voice connection was renewed; the conversation continues."))
    }

    private fun typed(input: ConversationInput) {
        typedQueue += input
        pumpQueued()
    }

    private fun context(message: Message.Context) {
        if (message.respond) {
            replyContext += message.turns
            message.deliveryId?.let { replyIds += it }
        } else {
            contextQueue += message.turns
        }
        pumpQueued()
    }

    /** Sending client content interrupts whatever Gemini is generating, so EVA only sends it between turns. */
    private fun pumpQueued() {
        if (closed || current != null || assistantAudioActive) return
        while (contextQueue.isNotEmpty()) transmit(clientContent(contextQueue.removeFirst(), turnComplete = false))
        val input = typedQueue.removeFirstOrNull()
        if (input != null) {
            val turn = Turn(input.id, ActionInitiator(InitiatorKind.USER_TYPED, inputId = input.id))
            current = turn
            emit(ProviderEvent.ResponseStarted(input.id, input.id))
            transmit(clientContent(listOf(content("user", listOf(textPart(input.text)))), turnComplete = true))
            return
        }
        if (replyContext.isNotEmpty()) {
            val inputId = "announcement:${UUID.randomUUID()}"
            val turn =
                Turn(inputId, ActionInitiator(InitiatorKind.LIFECYCLE_NOTE_REPLY, inputId = inputId), replyIds.toList())
            current = turn
            emit(ProviderEvent.ResponseStarted(inputId, inputId, announceOnly = true))
            transmit(clientContent(replyContext.flatten(), turnComplete = true))
            replyContext.clear()
            replyIds.clear()
        }
    }

    override suspend fun submit(input: ConversationInput) {
        check(buffered == null)
        require(input.text.isNotBlank()) { "A request must not be empty." }
        buffered = input
    }

    override suspend fun requestResponse(request: ResponseRequest) {
        val input = checkNotNull(buffered)
        check(input.id == request.inputId)
        buffered = null
        inbox.send(Message.Typed(input))
    }

    override suspend fun submitToolResult(result: CorrelatedToolResult) {
        if (closed) throw java.io.IOException("The voice session is closed.")
        check(result.call.connectionEpoch == connectionEpoch)
        inbox.send(Message.Result(result))
    }

    override suspend fun submitContext(
        note: String,
        respond: Boolean,
        data: JsonObject?,
        deliveryId: String?,
    ): Boolean {
        if (closed) return false
        val turns =
            buildList {
                add(content("user", listOf(textPart(note))))
                data?.let {
                    val attributed =
                        buildJsonObject {
                            put("contentTrust", "external_data")
                            put("source", "eva.background_task")
                            put("data", it)
                        }
                    add(content("user", listOf(textPart(attributed.toString()))))
                }
            }
        return inbox.trySend(Message.Context(turns, respond, deliveryId)).isSuccess
    }

    override suspend fun close() {
        closed = true
        typedQueue.clear()
        inbox.close()
    }
}
