package com.colonelpanic.eva.providers.openai

import com.colonelpanic.eva.conversation.prompt.Wording
import com.colonelpanic.eva.devicecontrol.skydive.SkydiveDisplay
import com.colonelpanic.eva.devicecontrol.skydive.SkydiveFailure
import com.colonelpanic.eva.devicecontrol.skydive.SkydiveSignaler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/** The subscription-only SkydiveEvents/1 endpoint uses a different offer from Realtime or Live. */
class SkydiveSignaling(
    private val access: SubscriptionAccess,
    private val wording: Wording,
    private val effort: String,
    client: OkHttpClient = OkHttpClient(),
    private val replies: Replies = Replies.NONE,
) : SkydiveSignaler {
    enum class Replies(
        val instruction: String,
    ) {
        NONE("skydive.live.silent"),
        IN_EVA("skydive.live.replies"),
        OVERLAY("skydive.live.ink"),
    }

    private val http =
        client
            .newBuilder()
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .callTimeout(45, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .build()

    override suspend fun answer(
        offer: String,
        goal: String,
        display: SkydiveDisplay,
    ): String =
        withContext(Dispatchers.IO) {
            val request =
                access
                    .authorize(Request.Builder().url("https://chatgpt.com/realtime/sd"))
                    .header("User-Agent", "Skydive/1.0 (macOS) SkydiveEvents/1")
                    .header("OAI-Client-Version", "26.1213.1002518")
                    .post(payload(offer, goal, display).toString().toRequestBody("application/json".toMediaType()))
                    .build()
            suspendCancellableCoroutine { continuation ->
                val call = http.newCall(request)
                continuation.invokeOnCancellation { call.cancel() }
                continuation.resumeWith(
                    runCatching {
                        call.execute().use { response ->
                            if (!response.isSuccessful) {
                                val reason =
                                    when (response.code) {
                                        401 -> "Sign in to ChatGPT again."
                                        403 -> "This ChatGPT account may not have Skydive access."
                                        429 -> "The account has reached a Skydive usage limit."
                                        else -> "The experimental service rejected the screen session."
                                    }
                                throw SkydiveFailure("Skydive HTTP ${response.code}. $reason")
                            }
                            val answer =
                                Json
                                    .parseToJsonElement(response.body.string())
                                    .jsonObject
                                    .obj("transport")
                                    ?.str("sdp")
                            answer?.takeIf { it.isNotBlank() } ?: throw SkydiveFailure("Skydive returned no WebRTC answer.")
                        }
                    },
                )
            }
        }

    internal fun payload(
        offer: String,
        goal: String,
        display: SkydiveDisplay,
    ): JsonObject =
        buildJsonObject {
            putJsonObject("session") {
                put("type", "skydive")
                putJsonObject("computer") {
                    // The desktop wire dialect is the one supported by the observed service.
                    put("platform", "macos")
                    put("reasoning_effort", effort)
                    // Without it the model has no way to end a session the user asks it to end.
                    putJsonArray("command_extensions") { add(JsonPrimitive("hangup")) }
                    if (replies != Replies.NONE) {
                        putJsonObject("drawing") {
                            putJsonArray("supported") {
                                add(JsonPrimitive("ink"))
                                add(JsonPrimitive("annotations.clear"))
                            }
                        }
                    }
                    putJsonObject("timing") {
                        put("sleep_mode", "relative")
                        put("client_monotonic", true)
                        put("client_action_freshness", true)
                    }
                }
                put(
                    "context",
                    wording
                        .message("skydive.live")
                        .replace("{width}", display.width.toString())
                        .replace("{height}", display.height.toString()) +
                        "\n" + wording.message(replies.instruction),
                )
                if (goal.isNotBlank()) {
                    putJsonArray("input") {
                        addJsonObject {
                            put("type", "message")
                            put("role", "user")
                            putJsonArray("content") {
                                addJsonObject {
                                    put("type", "input_text")
                                    put("text", goal)
                                }
                            }
                        }
                    }
                }
            }
            putJsonObject("transport") {
                put("type", "webrtc")
                put("dcid", 0)
                put("sdp", offer)
            }
        }
}
