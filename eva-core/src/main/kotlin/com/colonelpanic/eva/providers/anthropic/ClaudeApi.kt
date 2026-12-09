package com.colonelpanic.eva.providers.anthropic

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.core.jsonMapper
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.models.beta.messages.BetaOutputConfig
import com.anthropic.models.beta.messages.BetaTool
import com.colonelpanic.eva.providers.HistoryItem
import com.colonelpanic.eva.providers.ProviderToolDefinition
import com.colonelpanic.eva.providers.openai.ModelKind
import com.colonelpanic.eva.providers.openai.toOpenAiMessages
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

object ClaudeModels {
    /** Text model for typed turns when the person picks Claude without naming a model. */
    const val TEXT = "claude-opus-5-5"

    const val BASE_URL = "https://api.anthropic.com"
    const val ACCOUNT_LABEL = "Claude API key"

    /** Server-side refusal fallback; only these models accept the `fallbacks` parameter. */
    const val FALLBACK_BETA = "server-side-fallback-2026-07-01"
    private val FALLBACK_MODELS = setOf("claude-fable-5-2", "claude-fable-5-1", "claude-opus-5-5", "claude-opus-5", "claude-sonnet-5-5")

    /** Non-streaming requests stay under the SDK's HTTP timeout at this size. */
    const val MAX_TOKENS = 16_000L

    /** EVA's model setting names the provider: any Claude model id routes to Anthropic. */
    fun owns(model: String): Boolean = model.trim().startsWith("claude-")

    fun acceptsFallbacks(model: String): Boolean = model in FALLBACK_MODELS

    /** Claude's thinking cannot be switched off on current models, so `none` asks for the least. */
    fun effort(reasoningEffort: String): BetaOutputConfig.Effort =
        when (reasoningEffort) {
            "none", "minimal", "low" -> BetaOutputConfig.Effort.LOW
            "medium" -> BetaOutputConfig.Effort.MEDIUM
            "high" -> BetaOutputConfig.Effort.HIGH
            "xhigh" -> BetaOutputConfig.Effort.XHIGH
            else -> BetaOutputConfig.Effort.MAX
        }
}

/** An API key from the Claude Console; requests are billed to its organization, including Max or Ultra plan credits. */
class ClaudeAccess(
    private val key: String,
    val baseUrl: String = ClaudeModels.BASE_URL,
) {
    val label = ClaudeModels.ACCOUNT_LABEL

    fun client(): AnthropicClient =
        AnthropicOkHttpClient
            .builder()
            .apiKey(key)
            .baseUrl(baseUrl)
            .build()
}

/** Anthropic error bodies carry `error.message`; the hint says what the person can change. */
internal fun claudeErrorMessage(
    error: AnthropicServiceException,
    what: String,
    model: String? = null,
): String {
    val code = error.statusCode()
    val message = (error.apiMessage().orElse(null) ?: error.message.orEmpty()).trim().take(300)
    val hint =
        when {
            code == 401 -> {
                " Check the Claude API key in Settings."
            }

            message.contains("credit balance", ignoreCase = true) -> {
                " The key's organization has no credits. Max and Ultra plans include monthly API credits once you " +
                    "link a Console organization under claude.ai Settings → Billing → API credits; use a key from that organization."
            }

            code == 404 && model != null -> {
                " Choose another Claude model; this key cannot use $model."
            }

            code == 429 -> {
                " The organization hit its rate or spend limit; try again shortly or raise the limit in the Claude Console."
            }

            code == 529 -> {
                " Anthropic is overloaded; try again shortly."
            }

            else -> {
                ""
            }
        }
    return "Claude rejected $what ($code): $message$hint"
}

/** Lists the key's models. Claude has no live voice API, so every model belongs to the text leg. */
class ClaudeModelCatalog(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    suspend fun load(access: ClaudeAccess): Map<ModelKind, List<String>> =
        runInterruptible(ioDispatcher) {
            access.client().use { client ->
                val ids =
                    try {
                        client
                            .models()
                            .list()
                            .autoPager()
                            .map { it.id() }
                    } catch (error: AnthropicServiceException) {
                        error(claudeErrorMessage(error, "the model list"))
                    }
                mapOf(ModelKind.TEXT to ids.filter(ClaudeModels::owns).sorted().distinct(), ModelKind.REALTIME to emptyList())
            }
        }
}

private inline fun <T> AnthropicClient.use(block: (AnthropicClient) -> T): T =
    try {
        block(this)
    } finally {
        close()
    }

/** Claude tool names allow letters, digits, underscores and dashes, so EVA's protocol-safe names fit. */
internal fun claudeTool(
    name: String,
    tool: ProviderToolDefinition,
): BetaTool {
    val schema = tool.inputSchema
    val inputSchema =
        BetaTool.InputSchema
            .builder()
            .apply {
                (schema["properties"] as? JsonObject)?.let { properties ->
                    properties(
                        BetaTool.InputSchema.Properties
                            .builder()
                            .putAllAdditionalProperties(properties.mapValues { jsonValue(it.value) })
                            .build(),
                    )
                }
                (schema["required"] as? JsonArray)?.let { required -> required(required.map { (it as JsonPrimitive).content }) }
                schema
                    .filterKeys { it !in setOf("type", "properties", "required") }
                    .forEach { (key, value) -> putAdditionalProperty(key, jsonValue(value)) }
            }.build()
    return BetaTool
        .builder()
        .name(name)
        .description(tool.description)
        .inputSchema(inputSchema)
        .build()
}

internal fun jsonValue(element: JsonElement): JsonValue = JsonValue.from(plain(element))

private fun plain(element: JsonElement): Any? =
    when (element) {
        is JsonNull -> {
            null
        }

        is JsonObject -> {
            element.mapValues { plain(it.value) }
        }

        is JsonArray -> {
            element.map(::plain)
        }

        is JsonPrimitive -> {
            if (element.isString) {
                element.content
            } else {
                element.booleanOrNull ?: element.longOrNull ?: element.doubleOrNull ?: element.content
            }
        }
    }

internal fun JsonValue.toJsonObject(): JsonObject =
    (Json.parseToJsonElement(jsonMapper().writeValueAsString(this)) as? JsonObject) ?: JsonObject(emptyMap())

internal data class ClaudeTurn(
    val assistant: Boolean,
    val text: String,
)

/**
 * Claude has only user and assistant turns. EVA's own notes travel as user text that says it is
 * EVA speaking, which the history wording already does, and neighbouring turns of the same role
 * merge so the conversation alternates.
 */
internal fun claudeHistory(items: List<HistoryItem>): List<ClaudeTurn> {
    val turns = mutableListOf<ClaudeTurn>()
    for (message in items.flatMap { it.toOpenAiMessages() }) {
        val assistant = message.role == "assistant"
        val last = turns.lastOrNull()
        if (last != null && last.assistant == assistant) {
            turns[turns.lastIndex] = last.copy(text = last.text + "\n\n" + message.text)
        } else {
            turns += ClaudeTurn(assistant, message.text)
        }
    }
    return turns
}
