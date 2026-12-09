package com.colonelpanic.eva.providers.gemini

import com.colonelpanic.eva.providers.HistoryItem
import com.colonelpanic.eva.providers.ProviderToolDefinition
import com.colonelpanic.eva.providers.openai.ModelKind
import com.colonelpanic.eva.providers.openai.obj
import com.colonelpanic.eva.providers.openai.str
import com.colonelpanic.eva.providers.openai.toOpenAiMessages
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

object GeminiModels {
    /** Text model for typed turns when the person picks Gemini without naming a model. */
    const val TEXT = "gemini-4-hydrogen"

    /** Native-audio model for Live voice sessions. */
    const val LIVE = "gemini-4-live"

    const val BASE_URL = "https://generativelanguage.googleapis.com"
    const val LIVE_URL =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
    const val ACCOUNT_LABEL = "Gemini API key"

    /** Live's default voice. */
    const val VOICE = "Puck"

    /** EVA's model setting names the provider: any Gemini model id routes to Google. */
    fun owns(model: String): Boolean = model.trim().removePrefix("models/").startsWith("gemini-")

    /**
     * Gemini thinks in levels rather than efforts. Gemini 4 text models cannot think less than
     * LOW, so `none` maps there, and `max` has nothing beyond XHIGH.
     */
    fun thinkingLevel(effort: String): String =
        when (effort) {
            "none", "minimal", "low" -> "LOW"
            "medium" -> "MEDIUM"
            "high" -> "HIGH"
            else -> "XHIGH"
        }
}

/** An API key from Google AI Studio; requests are billed to its project (including plan credits). */
class GeminiAccess(
    private val key: String,
    val baseUrl: String = GeminiModels.BASE_URL,
    val liveUrl: String = GeminiModels.LIVE_URL,
) {
    val label = GeminiModels.ACCOUNT_LABEL

    fun authorize(builder: Request.Builder): Request.Builder = builder.header("x-goog-api-key", key)

    /** Browsers cannot set headers on a WebSocket handshake, but OkHttp can, so the key stays out of the URL. */
    fun liveRequest(): Request = authorize(Request.Builder().url(liveUrl)).build()

    fun generateUrl(model: String): String = "$baseUrl/v1beta/models/${model.removePrefix("models/")}:generateContent"
}

internal class GeminiHttpException(
    val statusCode: Int,
    message: String,
) : IllegalStateException(message)

/** Google error bodies carry `error.message` and `error.status`; fall back to the raw body. */
internal fun geminiErrorMessage(
    code: Int,
    body: String,
    what: String,
    model: String? = null,
): String {
    val error = runCatching { Json.parseToJsonElement(body).jsonObject.obj("error") }.getOrNull()
    val message = (error?.str("message") ?: body).trim().take(300)
    val hint =
        when {
            code == 400 && message.contains("API key not valid", ignoreCase = true) -> {
                " Check the Gemini API key in Settings."
            }

            code == 404 && model != null -> {
                " Choose another Gemini model; this key cannot use $model."
            }

            code == 429 -> {
                " The key's quota or credits ran out. Free keys have small daily limits; Google AI Pro and Ultra " +
                    "credits apply only after you claim them in AI Studio and link billing to this key."
            }

            code == 403 -> {
                " Enable the Generative Language API for this key's project, or create a new key in AI Studio."
            }

            else -> {
                ""
            }
        }
    return "Gemini rejected $what ($code): $message$hint"
}

internal suspend fun geminiPost(
    client: OkHttpClient,
    access: GeminiAccess,
    model: String,
    payload: JsonObject,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
): JsonObject {
    val request =
        access
            .authorize(Request.Builder().url(access.generateUrl(model)))
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()
    return withContext(ioDispatcher) {
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            try {
                val result =
                    call.execute().use {
                        val text = it.body.string()
                        if (!it.isSuccessful) throw GeminiHttpException(it.code, geminiErrorMessage(it.code, text, "the request", model))
                        Json.parseToJsonElement(text).jsonObject
                    }
                if (continuation.isActive) continuation.resume(result)
            } catch (e: Exception) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }
        }
    }
}

/** Lists the key's models, sorted into the text and Live legs by the methods each supports. */
class GeminiModelCatalog(
    private val client: OkHttpClient = OkHttpClient(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    suspend fun load(access: GeminiAccess): Map<ModelKind, List<String>> =
        withContext(ioDispatcher) {
            val entries = mutableListOf<JsonObject>()
            var token: String? = null
            do {
                val url =
                    "${access.baseUrl}/v1beta/models"
                        .toHttpUrl()
                        .newBuilder()
                        .addQueryParameter("pageSize", "1000")
                        .apply { token?.let { addQueryParameter("pageToken", it) } }
                        .build()
                val body =
                    client.newCall(access.authorize(Request.Builder().url(url)).build()).execute().use { response ->
                        val text = response.body.string()
                        check(response.isSuccessful) { geminiErrorMessage(response.code, text, "the model list") }
                        Json.parseToJsonElement(text).jsonObject
                    }
                body["models"]?.jsonArray?.mapNotNullTo(entries) { it as? JsonObject }
                token = body.str("nextPageToken")?.takeIf { it.isNotBlank() }
            } while (token != null)
            classify(entries)
        }

    companion object {
        fun classify(entries: List<JsonObject>): Map<ModelKind, List<String>> {
            fun methods(entry: JsonObject) =
                (entry["supportedGenerationMethods"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.content }
                    .orEmpty()

            fun id(entry: JsonObject) = entry.str("name")?.removePrefix("models/")
            val gemini = entries.filter { id(it)?.let(GeminiModels::owns) == true }
            val live = gemini.filter { "bidiGenerateContent" in methods(it) }.mapNotNull(::id)
            val text =
                gemini
                    .filter { "generateContent" in methods(it) }
                    .mapNotNull(::id)
                    .filterNot { id -> id in live || NON_TEXT_HINTS.any { id.contains(it) } }
            return mapOf(ModelKind.TEXT to text.sorted().distinct(), ModelKind.REALTIME to live.sorted().distinct())
        }

        private val NON_TEXT_HINTS = listOf("tts", "image", "embedding", "live", "audio", "transcribe", "robotics", "computer-use")
    }
}

/** Gemini function names allow letters, digits, underscores, dots, colons and dashes, so EVA's protocol-safe names fit. */
internal fun functionDeclarations(
    named: Map<String, ProviderToolDefinition>,
    nonBlocking: Boolean = false,
): JsonArray =
    JsonArray(
        listOf(
            buildJsonObject {
                put(
                    "functionDeclarations",
                    JsonArray(
                        named.map { (name, tool) ->
                            buildJsonObject {
                                put("name", name)
                                put("description", tool.description)
                                put("parametersJsonSchema", tool.inputSchema)
                                if (nonBlocking) put("behavior", "NON_BLOCKING")
                            }
                        },
                    ),
                )
            },
        ),
    )

internal fun textPart(text: String): JsonObject = buildJsonObject { put("text", text) }

internal fun content(
    role: String,
    parts: List<JsonElement>,
): JsonObject =
    buildJsonObject {
        put("role", role)
        put("parts", JsonArray(parts))
    }

/**
 * Gemini has only user and model turns. EVA's own notes travel as user text that says it is
 * EVA speaking, which the history wording already does, and neighbouring turns of the same role
 * merge so the conversation alternates.
 */
internal fun geminiHistory(items: List<HistoryItem>): List<JsonObject> =
    mergeTurns(
        items.flatMap { item ->
            item.toOpenAiMessages().map { message ->
                content(if (message.role == "assistant") "model" else "user", listOf(textPart(message.text)))
            }
        },
    )

internal fun mergeTurns(turns: List<JsonObject>): List<JsonObject> {
    val merged = mutableListOf<JsonObject>()
    for (turn in turns) {
        val last = merged.lastOrNull()
        if (last != null && last.str("role") == turn.str("role")) {
            merged[merged.lastIndex] =
                content(checkNotNull(turn.str("role")), last["parts"]!!.jsonArray + turn["parts"]!!.jsonArray)
        } else {
            merged += turn
        }
    }
    return merged
}
