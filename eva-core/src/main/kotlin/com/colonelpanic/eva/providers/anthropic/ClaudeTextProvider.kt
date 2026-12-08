package com.colonelpanic.eva.providers.anthropic

import com.anthropic.client.AnthropicClient
import com.anthropic.errors.AnthropicException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.models.beta.messages.BetaContentBlockParam
import com.anthropic.models.beta.messages.BetaFallbacksParam
import com.anthropic.models.beta.messages.BetaMessage
import com.anthropic.models.beta.messages.BetaMessageParam
import com.anthropic.models.beta.messages.BetaOutputConfig
import com.anthropic.models.beta.messages.BetaStopReason
import com.anthropic.models.beta.messages.BetaThinkingConfigAdaptive
import com.anthropic.models.beta.messages.BetaToolResultBlockParam
import com.anthropic.models.beta.messages.BetaToolUnion
import com.anthropic.models.beta.messages.MessageCreateParams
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
import com.colonelpanic.eva.providers.openai.toolNames
import com.colonelpanic.eva.providers.wireOutcome
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runInterruptible
import java.util.UUID

/**
 * Typed turns over Claude's Messages API with tool use. Claude keeps no state, so the phone
 * resends the conversation; within a session the history is append-only and assistant turns are
 * replayed exactly as returned, which keeps their thinking blocks valid.
 */
class ClaudeTextProvider(
    private val access: ClaudeAccess,
    private val model: String = ClaudeModels.TEXT,
    private val reasoningEffort: String = "low",
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val catalog: ClaudeModelCatalog = ClaudeModelCatalog(ioDispatcher),
) : ConversationProvider {
    override suspend fun open(request: SessionOpenRequest): ConversationSession {
        require(request.catalog.tools.size <= CatalogAdmission.LIMIT) {
            "The session offers ${request.catalog.tools.size} tools, but at most ${CatalogAdmission.LIMIT} are allowed."
        }
        request.catalog.tools.forEach { ToolSchema.check(it.inputSchema) }
        val known = catalog.load(access)[ModelKind.TEXT].orEmpty()
        val id = model.trim()
        check(known.isEmpty() || id in known) {
            "This Claude API key cannot use $id. Choose another text model."
        }
        return ClaudeTextSession(access, id, reasoningEffort, request, toolNames(request.catalog.tools), ioDispatcher)
    }
}

private sealed interface Command {
    data class Respond(
        val inputId: String,
        val text: String?,
    ) : Command

    data class ToolResult(
        val result: CorrelatedToolResult,
    ) : Command
}

private class ClaudeTextSession(
    private val access: ClaudeAccess,
    private val model: String,
    reasoningEffort: String,
    private val request: SessionOpenRequest,
    private val tools: Map<String, ProviderToolDefinition>,
    private val ioDispatcher: CoroutineDispatcher,
) : ConversationSession {
    override val connectionEpoch: String = UUID.randomUUID().toString()
    private val sessionId = UUID.randomUUID().toString()
    private val client: AnthropicClient = access.client()
    private val commands = Channel<Command>(Channel.UNLIMITED)
    private var buffered: ConversationInput? = null
    private var continuationTurnId = request.continuation?.turnId
    private val history =
        claudeHistory(request.history)
            .map { if (it.assistant) BetaMessageParam.ofAssistant(it.text) else BetaMessageParam.ofUser(it.text) }
            .toMutableList()
    private val pending = mutableMapOf<String, CallIdentity>()
    private val toolParams = tools.map { (name, tool) -> claudeTool(name, tool) }
    private var effort: BetaOutputConfig.Effort? = ClaudeModels.effort(reasoningEffort)
    private val notices = mutableListOf<String>()

    override val events: Flow<ProviderEvent> =
        flow {
            emit(ProviderEvent.Account(access.label))
            emit(ProviderEvent.Connected(sessionId, request.catalog.revision, model))
            for (command in commands) {
                val response = command as? Command.Respond ?: continue
                emit(ProviderEvent.ResponseStarted(response.inputId, response.inputId))
                try {
                    response.text?.let { history += BetaMessageParam.ofUser(it) }
                    while (true) {
                        val message = post()
                        notices.forEach { emit(ProviderEvent.Notice(it)) }
                        notices.clear()
                        val answeredBy = message.model().asString()
                        if (answeredBy != model) {
                            emit(ProviderEvent.Notice("$model declined this request, so $answeredBy answered it."))
                        }
                        val stop = message.stopReason().orElse(null)
                        if (stop == BetaStopReason.REFUSAL) {
                            val category =
                                message
                                    .stopDetails()
                                    .flatMap { it.category() }
                                    .map { " ($it)" }
                                    .orElse("")
                            emit(ProviderEvent.Notice("Claude declined to answer$category."))
                            emit(ProviderEvent.ResponseEnded(response.inputId, "failed"))
                            break
                        }
                        if (message.content().isNotEmpty()) history += message.toParam()
                        val calls = message.content().mapNotNull { it.toolUse().orElse(null) }
                        if (calls.isEmpty()) {
                            val text = message.content().mapNotNull { it.text().orElse(null)?.text() }.joinToString("")
                            if (text.isNotBlank()) {
                                emit(ProviderEvent.AssistantText(response.inputId, text, stop == BetaStopReason.MAX_TOKENS))
                            }
                            val status =
                                when (stop) {
                                    null, BetaStopReason.END_TURN, BetaStopReason.STOP_SEQUENCE -> "completed"
                                    BetaStopReason.MAX_TOKENS -> "incomplete"
                                    else -> "failed"
                                }
                            if (status == "failed") emit(ProviderEvent.Notice("Claude stopped without finishing: ${stop?.asString()}."))
                            emit(ProviderEvent.ResponseEnded(response.inputId, status))
                            break
                        }
                        val order = mutableListOf<String>()
                        for (call in calls) {
                            val tool = tools[call.name()] ?: error("The model called a tool that was not advertised.")
                            val identity =
                                CallIdentity(
                                    connectionEpoch,
                                    sessionId,
                                    response.inputId,
                                    response.inputId,
                                    message.id(),
                                    request.catalog.revision,
                                    call.id(),
                                    ActionInitiator(
                                        if (request.continuation != null) InitiatorKind.TEXT_AGENT else InitiatorKind.USER_TYPED,
                                        inputId = response.inputId,
                                        responseId = message.id(),
                                        legId = request.continuation?.legId,
                                    ),
                                )
                            pending[call.id()] = identity
                            order += call.id()
                            emit(ProviderEvent.ToolCallReady(identity, tool.capabilityId, call._input().toJsonObject()))
                        }
                        val outputs = mutableMapOf<String, BetaContentBlockParam>()
                        while (pending.isNotEmpty()) {
                            val next = commands.receive()
                            val result =
                                (next as? Command.ToolResult)?.result ?: error("A new request arrived while a tool call was pending.")
                            check(pending.remove(result.call.callId) == result.call)
                            outputs[result.call.callId] =
                                BetaContentBlockParam.ofToolResult(
                                    BetaToolResultBlockParam
                                        .builder()
                                        .toolUseId(result.call.callId)
                                        .content(result.wireOutcome().toString())
                                        .build(),
                                )
                        }
                        // All results go back in one user turn, in call order.
                        history += BetaMessageParam.ofUserOfContentBlockParams(order.map { outputs.getValue(it) })
                    }
                } catch (error: IllegalStateException) {
                    emit(ProviderEvent.Failure(error.message ?: "The Claude request failed."))
                    break
                }
            }
            emit(ProviderEvent.Closed)
        }

    private suspend fun post(): BetaMessage {
        val requested = effort
        return try {
            send(requested)
        } catch (error: AnthropicServiceException) {
            // Older models refuse adaptive thinking or effort; that is a configuration mismatch, not a failed turn.
            val mismatch =
                error.statusCode() == 400 &&
                    listOf("thinking", "effort").any { error.apiMessage().orElse("").contains(it, ignoreCase = true) }
            if (requested == null || !mismatch) error(claudeErrorMessage(error, "the request", model))
            effort = null
            notices += "$model does not accept adaptive thinking at ${requested.asString()} effort, so it uses its own default."
            try {
                send(null)
            } catch (retry: AnthropicServiceException) {
                error(claudeErrorMessage(retry, "the request", model))
            }
        }
    }

    private suspend fun send(effort: BetaOutputConfig.Effort?): BetaMessage {
        val params =
            MessageCreateParams
                .builder()
                .model(model)
                .maxTokens(ClaudeModels.MAX_TOKENS)
                .system(request.instructions)
                .tools(toolParams.map(BetaToolUnion::ofBetaTool))
                .messages(history.toList())
                .apply {
                    if (effort != null) {
                        thinking(BetaThinkingConfigAdaptive.builder().build())
                        outputConfig(BetaOutputConfig.builder().effort(effort).build())
                    }
                    if (ClaudeModels.acceptsFallbacks(model)) {
                        addBeta(ClaudeModels.FALLBACK_BETA)
                        fallbacks(BetaFallbacksParam.ofDefault())
                    }
                }.build()
        return runInterruptible(ioDispatcher) {
            try {
                client.beta().messages().create(params)
            } catch (error: AnthropicServiceException) {
                throw error
            } catch (error: AnthropicException) {
                error("Could not reach Claude: ${error.message ?: error::class.simpleName}")
            }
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
            commands.send(Command.Respond(input.id, input.text))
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
        client.close()
    }
}
