package com.colonelpanic.eva.providers.gemini

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Messages the Live media link and the Live provider exchange alongside Gemini's own. The link
 * owns the socket and the audio, so it reports what only it can observe; none of these reach Google.
 */
object GeminiLiveWire {
    /** Link → provider: `{"evaPlayback":{"speaking":true}}` when assistant audio starts or drains. */
    const val PLAYBACK = "evaPlayback"

    /** Link → provider: the socket was replaced through session resumption; calls in flight were lost. */
    const val RECONNECTED = "evaReconnected"

    /** Provider → link: history is in place, so microphone audio may flow. */
    const val START_AUDIO = "evaStartAudio"

    /** Replaces base64 audio the link has already played, so the provider and logs never hold it. */
    const val PLAYED_BYTES = "evaPlayedBytes"

    fun playback(speaking: Boolean): String = buildJsonObject { put(PLAYBACK, buildJsonObject { put("speaking", speaking) }) }.toString()

    val reconnected: String = buildJsonObject { put(RECONNECTED, JsonObject(emptyMap())) }.toString()

    val startAudio: String = buildJsonObject { put(START_AUDIO, JsonObject(emptyMap())) }.toString()
}
