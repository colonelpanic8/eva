package com.colonelpanic.eva.audio.gemini

import android.util.Base64
import com.colonelpanic.eva.audio.PeerConnectionState
import com.colonelpanic.eva.audio.PeerEvent
import com.colonelpanic.eva.audio.PeerLink
import com.colonelpanic.eva.providers.gemini.GeminiLiveWire
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.Timer
import kotlin.concurrent.schedule

/**
 * A Gemini Live call presented as a [PeerLink], so the media controller's focus, routing, cues and
 * failure handling apply unchanged. There is no SDP: "gathering" completes when the socket opens.
 * The link owns microphone and speaker audio and renews the socket through session resumption when
 * Gemini asks it to go away or the connection drops.
 */
internal class GeminiLivePeerLink(
    private val client: OkHttpClient,
    private val request: () -> Request,
    private val capture: PcmCapture,
    private val player: PcmPlayer,
) : PeerLink {
    private val eventChannel = Channel<PeerEvent>(Channel.UNLIMITED)
    private val messageChannel = Channel<String>(Channel.UNLIMITED)
    override val events: Flow<PeerEvent> = eventChannel.receiveAsFlow()
    override val messages: Flow<String> = messageChannel.receiveAsFlow()
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    private val timer = Timer("eva-gemini-link", true)

    private var socket: WebSocket? = null
    private var generation = 0
    private var opened = false
    private var ready = false
    private var closed = false
    private var setup: JsonObject? = null
    private var resumeHandle: String? = null
    private var renewing = false

    /** Renewals since the last socket Gemini accepted; a long call renews many times, but not in a row. */
    private var failedRenewals = 0
    private val held = ArrayDeque<String>()

    @Volatile
    private var audioAllowed = false

    @Volatile
    private var microphoneEnabled = false
    private var streamEnded = true

    override suspend fun createLocalOffer() {
        connect()
    }

    private fun connect() {
        synchronized(lock) {
            if (closed) return
            val id = ++generation
            ready = false
            socket = client.newWebSocket(request(), Listener(id))
        }
    }

    override fun localDescription(): String? = if (opened) LOCAL_DESCRIPTION else null

    override suspend fun setRemoteAnswer(sdp: String) {
        eventChannel.trySend(PeerEvent.ConnectionChanged(PeerConnectionState.CONNECTED))
        eventChannel.trySend(PeerEvent.RemoteAudioTrack)
    }

    override fun send(text: String): Boolean {
        val message = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
        if (message?.containsKey(GeminiLiveWire.START_AUDIO) == true) {
            audioAllowed = true
            startAudio()
            return true
        }
        synchronized(lock) {
            if (closed) return false
            if (message?.containsKey("setup") == true) {
                setup = message
                return socket?.send(text) ?: false
            }
            // While a renewed socket is being set up, messages wait for it rather than failing.
            if (!ready && setup != null && opened) {
                held += text
                return true
            }
            return socket?.send(text) ?: false
        }
    }

    private fun startAudio() {
        player.start { speaking -> messageChannel.trySend(GeminiLiveWire.playback(speaking)) }
        capture.start(
            onChunk = ::sendAudio,
            onError = { reason -> eventChannel.trySend(PeerEvent.Error(reason)) },
        )
    }

    private fun sendAudio(pcm: ByteArray) {
        val live = synchronized(lock) { socket.takeIf { ready && !closed } } ?: return
        if (!audioAllowed) return
        if (!microphoneEnabled) {
            if (!streamEnded) {
                streamEnded = true
                live.send(AUDIO_STREAM_END)
            }
            return
        }
        streamEnded = false
        val data = Base64.encodeToString(pcm, Base64.NO_WRAP)
        live.send("""{"realtimeInput":{"audio":{"mimeType":"audio/pcm;rate=$CAPTURE_RATE","data":"$data"}}}""")
    }

    override fun setMicrophoneEnabled(enabled: Boolean) {
        microphoneEnabled = enabled
    }

    override fun setPlaybackEnabled(enabled: Boolean) {
        player.setMuted(!enabled)
    }

    override fun close() {
        val current =
            synchronized(lock) {
                if (closed) return
                closed = true
                socket
            }
        capture.stop()
        player.close()
        current?.close(NORMAL_CLOSURE, "EVA ended the call")
        timer.cancel()
        eventChannel.close()
        messageChannel.close()
    }

    private fun receive(text: String) {
        val message = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
        if (message.containsKey("setupComplete")) {
            val renewed =
                synchronized(lock) {
                    ready = true
                    val renewed = renewing
                    renewing = false
                    failedRenewals = 0
                    while (held.isNotEmpty()) socket?.send(held.removeFirst())
                    renewed
                }
            if (renewed) {
                eventChannel.trySend(PeerEvent.ConnectionChanged(PeerConnectionState.CONNECTED))
                messageChannel.trySend(GeminiLiveWire.reconnected)
                return
            }
        }
        (message["sessionResumptionUpdate"] as? JsonObject)?.let { update ->
            val resumable = (update["resumable"] as? JsonPrimitive)?.booleanOrNull == true
            val handle = (update["newHandle"] as? JsonPrimitive)?.content
            if (resumable && !handle.isNullOrBlank()) synchronized(lock) { resumeHandle = handle }
            return
        }
        if (message.containsKey("goAway")) {
            renew("Gemini asked EVA to reconnect")
            return
        }
        val content = message["serverContent"] as? JsonObject
        if ((content?.get("interrupted") as? JsonPrimitive)?.booleanOrNull == true) player.flush()
        messageChannel.trySend(if (content?.get("modelTurn") != null) playAndStrip(message, content).toString() else text)
    }

    /** Plays the turn's audio here and forwards the turn without it, so base64 audio never reaches logs. */
    private fun playAndStrip(
        message: JsonObject,
        content: JsonObject,
    ): JsonObject {
        val turn = content["modelTurn"] as JsonObject
        val parts =
            (turn["parts"] as? JsonArray).orEmpty().map { part ->
                val inline = (part as? JsonObject)?.get("inlineData") as? JsonObject
                val data = (inline?.get("data") as? JsonPrimitive)?.content
                if (inline == null || data == null) {
                    part
                } else {
                    val pcm = Base64.decode(data, Base64.DEFAULT)
                    player.write(pcm)
                    buildJsonObject { put(GeminiLiveWire.PLAYED_BYTES, pcm.size) }
                }
            }
        val stripped = JsonObject(turn + ("parts" to JsonArray(parts)))
        return JsonObject(message + ("serverContent" to JsonObject(content + ("modelTurn" to stripped))))
    }

    /**
     * Opens a new socket that resumes the session. Without a handle there is nothing to resume, so
     * the call fails with the reason rather than silently starting a conversation without its history.
     */
    private fun renew(reason: String) {
        val handle =
            synchronized(lock) {
                if (closed) return
                resumeHandle
            }
        if (handle == null || failedRenewals >= MAX_FAILED_RENEWALS) {
            eventChannel.trySend(PeerEvent.Error("$reason, and the session could not be resumed."))
            return
        }
        synchronized(lock) {
            failedRenewals++
            renewing = true
        }
        eventChannel.trySend(PeerEvent.ConnectionChanged(PeerConnectionState.DISCONNECTED))
        val previous = synchronized(lock) { socket }
        connect()
        previous?.close(NORMAL_CLOSURE, "Renewed")
    }

    private fun resumedSetup(handle: String): String {
        val original = checkNotNull(setup)["setup"]!!.jsonObject
        val renewed =
            JsonObject(
                original - "historyConfig" + ("sessionResumption" to buildJsonObject { put("handle", handle) }),
            )
        return JsonObject(mapOf<String, JsonElement>("setup" to renewed)).toString()
    }

    private inner class Listener(
        private val id: Int,
    ) : WebSocketListener() {
        private fun current() = synchronized(lock) { id == generation && !closed }

        override fun onOpen(
            webSocket: WebSocket,
            response: Response,
        ) {
            if (!current()) return
            if (!opened) {
                opened = true
                eventChannel.trySend(PeerEvent.IceGatheringComplete)
                eventChannel.trySend(PeerEvent.EventsChannelOpen)
                return
            }
            val handle = synchronized(lock) { resumeHandle }
            if (handle != null && setup != null) webSocket.send(resumedSetup(handle))
        }

        override fun onMessage(
            webSocket: WebSocket,
            text: String,
        ) {
            if (current()) receive(text)
        }

        // Gemini sends its JSON in binary frames.
        override fun onMessage(
            webSocket: WebSocket,
            bytes: ByteString,
        ) {
            if (current()) receive(bytes.utf8())
        }

        override fun onClosing(
            webSocket: WebSocket,
            code: Int,
            reason: String,
        ) {
            webSocket.close(NORMAL_CLOSURE, null)
            if (!current()) return
            ended("Gemini closed the voice connection ($code${reason.takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty()})")
        }

        override fun onFailure(
            webSocket: WebSocket,
            t: Throwable,
            response: Response?,
        ) {
            if (!current()) return
            val detail =
                response?.let {
                    "HTTP ${it.code}${runCatching { it.body.string() }.getOrNull()?.take(300)?.let { body ->
                        ": $body"
                    }.orEmpty()}"
                }
                    ?: t.message
                    ?: t::class.simpleName
            ended("The Gemini voice connection failed ($detail)")
        }

        private fun ended(reason: String) {
            val canResume = synchronized(lock) { opened && (ready || renewing) && resumeHandle != null }
            if (canResume) {
                timer.schedule(RENEW_DELAY_MILLIS) { renew(reason) }
            } else {
                eventChannel.trySend(PeerEvent.Error(reason))
            }
        }
    }

    private companion object {
        const val LOCAL_DESCRIPTION = "gemini-live"
        const val NORMAL_CLOSURE = 1000
        const val MAX_FAILED_RENEWALS = 3
        const val RENEW_DELAY_MILLIS = 250L
        const val AUDIO_STREAM_END = """{"realtimeInput":{"audioStreamEnd":true}}"""
    }
}
