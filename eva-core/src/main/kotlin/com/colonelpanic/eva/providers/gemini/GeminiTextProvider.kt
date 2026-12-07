package com.colonelpanic.eva.providers.gemini

import com.colonelpanic.eva.capability.ActionInitiator
import com.colonelpanic.eva.capability.CatalogAdmission
import com.colonelpanic.eva.capability.InitiatorKind
import com.colonelpanic.eva.capability.ToolSchema
import com.colonelpanic.eva.providers.CallIdentity
import com.colonelpanic.eva.providers.ConversationInput
import com.colonelpanic.eva.providers.ConversationProvider
import com.colonelpanic.eva.providers.ConversationSession
import com.colonelpanic.eva.providers.CorrelatedToolResult
import com.colonelpanic.eva.providers.ProviderEvent
import com.colonelpanic.eva.providers.ProviderToolDefinition
import com.colonelpanic.eva.providers.ResponseRequest
import com.colonelpanic.eva.providers.SessionOpenRequest
import com.colonelpanic.eva.providers.openai.ModelKind
import com.colonelpanic.eva.providers.openai.obj
import com.colonelpanic.eva.providers.openai.str
import com.colonelpanic.eva.providers.openai.toolNames
import com.colonelpanic.eva.providers.wireOutcome
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import java.util.UUID

/** Typed turns over Gemini's generateContent with function calling. Gemini keeps no state, so the phone resends the conversation. */
class GeminiTextProvider(
    private val access: GeminiAccess,
    private val model: String = GeminiModels.TEXT,
    private val reasoningEffort: String = "low",
    private val client: OkHttpClient = OkHttpClient(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val catalog: GeminiModelCatalog = GeminiModelCatalog(client, ioDispatcher),
) : ConversationProvider {
    override suspend fun open(request: SessionOpenRequest): ConversationSession {
        require(request.catalog.tools.size <= CatalogAdmission.LIMIT) {
            "The session offers ${request.catalog.tools.size} tools, but at most ${CatalogAdmission.LIMIT} are allowed."
        }
        request.catalog.tools.forEach { ToolSchema.check(it.inputSchema) }
        val known = catalog.load(access)[ModelKind.TEXT].orEmpty()
        val bare = model.removePrefix("models/")
        check(known.isEmpty() || bare in known) {
            "This Gemini API key cannot use $bare. Choose another text model."
        }
        return GeminiTextSession(access, bare, reasoningEffort, client, request, toolNames(request.catalog.tools), ioDispatcher)
    }
}

private sealed interface Command {
    data class Respond(
        val inputId: String,
        val turn: JsonObject?,
    ) : Command

    data class ToolResult(
        val result: CorrelatedToolResult,
    ) : Command
}

private class GeminiTextSession(
    private val access: GeminiAccess,
    private val model: String,
    reasoningEffort: String,
    private val client: OkHttpClient,
    private val request: SessionOpenRequest,
    private val tools: Map<String, ProviderToolDefinition>,
    private val ioDispatcher: CoroutineDispatcher,
) : ConversationSession {
    override val connectionEpoch: String = UUID.randomUUID().toString()
    private val sessionId = UUID.randomUUID().toString()
    private val commands = Channel<Command>(Channel.UNLIMITED)
    private var buffered: ConversationInput? = null
    private var continuationTurnId = request.continuation?.turnId
    private val history = geminiHistory(request.history).toMutableList()
    private val pending = mutableMapOf<String, CallIdentity>()
    private var thinkingLevel: String? = GeminiModels.thinkingLevel(reasoningEffort)
    private val notices = mutableListOf<String>()

    override val events: Flow<ProviderEvent> =
        flow {
            emit(ProviderEvent.Account(access.label))
            emit(ProviderEvent.Connected(sessionId, request.catalog.revision, model))
            for (command in commands) {
                val response = command as? Command.Respond ?: continue
                emit(ProviderEvent.ResponseStarted(response.inputId, response.inputId))
                try {
                    response.turn?.let { history += it }
                    var turnIndex = 0
                    while (true) {
                        val body = post()
                        notices.forEach { emit(ProviderEvent.Notice(it)) }
                        notices.clear()
                        val responseId = body.str("responseId") ?: "${response.inputId}:${turnIndex++}"
                        val candidate = (body["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject
                        if (candidate == null) {
                            val blocked = body.obj("promptFeedback")?.str("blockReason")
                            emit(ProviderEvent.Notice("Gemini returned no answer${blocked?.let { " (blocked: $it)" }.orEmpty()}."))
                            emit(ProviderEvent.ResponseEnded(response.inputId, "failed"))
                            break
                        }
                        val reply = candidate.obj("content")
                        val parts =
                            reply
                                ?.get("parts")
                                ?.jsonArray
                                .orEmpty()
                                .mapNotNull { it as? JsonObject }
                        if (reply != null && parts.isNotEmpty()) history += content("model", parts)
                        val calls = parts.mapNotNull { it.obj("functionCall") }
                        val finish = candidate.str("finishReason")
                        if (calls.isEmpty()) {
                            val text = parts.filter { it["thought"] == null }.mapNotNull { it.str("text") }.joinToString("")
                            if (text.isNotBlank()) {
                                emit(ProviderEvent.AssistantText(response.inputId, text, finish == "MAX_TOKENS"))
                            }
                            val status =
                                when (finish) {
                                    null, "STOP" -> "completed"
                                    "MAX_TOKENS" -> "incomplete"
                                    else -> "failed"
                                }
                            if (status == "failed") emit(ProviderEvent.Notice("Gemini stopped without finishing: $finish."))
                            emit(ProviderEvent.ResponseEnded(response.inputId, status))
                            break
                        }
                        val order = mutableListOf<String>()
                        for ((index, call) in calls.withIndex()) {
                            val name = call.str("name")
                            val tool = tools[name] ?: error("The model called a tool that was not advertised.")
                            val callId = call.str("id") ?: "$responseId:$index"
                            val identity =
                                CallIdentity(
                                    connectionEpoch,
                                    sessionId,
                                    response.inputId,
                                    response.inputId,
                                    responseId,
                                    request.catalog.revision,
                                    callId,
                                    ActionInitiator(
                                        if (request.continuation != null) InitiatorKind.TEXT_AGENT else InitiatorKind.USER_TYPED,
                                        inputId = response.inputId,
                                        responseId = responseId,
                                        legId = request.continuation?.legId,
                                    ),
                                )
                            pending[callId] = identity
                            order += callId
                            emit(ProviderEvent.ToolCallReady(identity, tool.capabilityId, call.obj("args") ?: JsonObject(emptyMap())))
                        }
                        val outputs = mutableMapOf<String, JsonObject>()
                        while (pending.isNotEmpty()) {
                            val next = commands.receive()
                            val result =
                                (next as? Command.ToolResult)?.result ?: error("A new request arrived while a tool call was pending.")
                            check(pending.remove(result.call.callId) == result.call)
                            val call = calls[order.indexOf(result.call.callId)]
                            outputs[result.call.callId] =
                                buildJsonObject {
                                    put(
                                        "functionResponse",
                                        buildJsonObject {
                                            call.str("id")?.let { put("id", it) }
                                            put("name", call.str("name"))
                                            put("response", result.wireOutcome())
                                        },
                                    )
                                }
                        }
                        // All results go back in one turn, in call order.
                        history += content("user", order.map { outputs.getValue(it) })
                    }
                } catch (error: IllegalStateException) {
                    emit(ProviderEvent.Failure(error.message ?: "The Gemini request failed."))
                    break
                }
            }
            emit(ProviderEvent.Closed)
        }

    private suspend fun post(): JsonObject {
        val level = thinkingLevel
        return try {
            geminiPost(client, access, model, payload(level), ioDispatcher)
        } catch (error: GeminiHttpException) {
            // Not every Gemini model accepts every thinking level; a refusal of the level is a configuration mismatch, not a failed turn.
            if (level == null || error.statusCode != 400 || !error.message.orEmpty().contains("thinking", ignoreCase = true)) throw error
            thinkingLevel = null
            notices += "$model does not accept thinking level $level, so it uses its own default for this conversation."
            geminiPost(client, access, model, payload(null), ioDispatcher)
        }
    }

    private fun payload(level: String?): JsonObject =
        buildJsonObject {
            put("systemInstruction", buildJsonObject { put("parts", JsonArray(listOf(textPart(request.instructions)))) })
            put("contents", JsonArray(mergeTurns(history)))
            if (tools.isNotEmpty()) {
                put("tools", functionDeclarations(tools))
                put("toolConfig", buildJsonObject { put("functionCallingConfig", buildJsonObject { put("mode", "AUTO") }) })
            }
            if (level != null) {
                put("generationConfig", buildJsonObject { put("thinkingConfig", buildJsonObject { put("thinkingLevel", level) }) })
            }
        }

    override suspend fun submit(input: ConversationInput) {
        check(buffered == null)
        require(input.text.isNotBlank()) { "A request must not be empty." }
        buffered = input
    }

    override suspend fun requestResponse(request: ResponseRequest) {
        val input = buffered
        if (input != null) {
            check(input.id == request.inputId)
            buffered = null
            commands.send(Command.Respond(input.id, content("user", listOf<JsonElement>(textPart(input.text)))))
            return
        }
        check(continuationTurnId == request.inputId)
        continuationTurnId = null
        commands.send(Command.Respond(request.inputId, null))
    }

    override suspend fun submitToolResult(result: CorrelatedToolResult) {
        check(result.call.connectionEpoch == connectionEpoch)
        commands.send(Command.ToolResult(result))
    }

    override suspend fun close() {
        commands.close()
    }
}
