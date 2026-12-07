package com.colonelpanic.eva.providers.gemini

import com.colonelpanic.eva.audio.MediaControls
import com.colonelpanic.eva.audio.MediaFailure
import com.colonelpanic.eva.audio.MediaTimeline
import com.colonelpanic.eva.audio.RealtimeMediaSession
import com.colonelpanic.eva.audio.RealtimeMediaState
import com.colonelpanic.eva.capability.InitiatorKind
import com.colonelpanic.eva.providers.ConversationInput
import com.colonelpanic.eva.providers.ConversationSession
import com.colonelpanic.eva.providers.CorrelatedToolResult
import com.colonelpanic.eva.providers.HistoryItem
import com.colonelpanic.eva.providers.ProviderEvent
import com.colonelpanic.eva.providers.ProviderToolCatalog
import com.colonelpanic.eva.providers.ProviderToolDefinition
import com.colonelpanic.eva.providers.ResponseRequest
import com.colonelpanic.eva.providers.SessionOpenRequest
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiLiveProviderTest {
    private val schema =
        Json
            .parseToJsonElement(
                """{"type":"object","properties":{"destination":{"type":"string"}},"required":["destination"],"additionalProperties":false}""",
            ).jsonObject
    private val catalog =
        ProviderToolCatalog("rev-1", listOf(ProviderToolDefinition("eva.android.maps.search", "Search maps", "Open a map search", schema)))
    private val access = GeminiAccess("AIza-test-key-0123456789")

    private class FakeMedia(
        private val rejectSetup: String? = null,
    ) : RealtimeMediaSession {
        override val state = MutableStateFlow<RealtimeMediaState>(RealtimeMediaState.Idle)
        override val controls = MutableStateFlow(MediaControls())
        override val timeline = MutableStateFlow(MediaTimeline())
        val incoming = Channel<String>(Channel.UNLIMITED)
        override val events = incoming.receiveAsFlow()
        override val eventsReady = MutableStateFlow(false)
        val sent = mutableListOf<JsonObject>()

        override suspend fun createOffer(): String {
            state.value = RealtimeMediaState.OfferReady("gemini-live")
            return "gemini-live"
        }

        override suspend fun acceptAnswer(sdp: String) {
            state.value = RealtimeMediaState.Connected(true)
            eventsReady.value = true
        }

        override fun send(event: String) {
            val message = Json.parseToJsonElement(event).jsonObject
            sent += message
            if ("setup" in message) {
                if (rejectSetup != null) {
                    state.value = RealtimeMediaState.Failed(MediaFailure.Rejected(rejectSetup))
                } else {
                    incoming.trySend("""{"setupComplete":{}}""")
                }
            }
        }

        fun server(raw: String) {
            incoming.trySend(raw)
        }

        fun sentOf(kind: String) = sent.filter { kind in it }

        override fun setMicrophoneMuted(muted: Boolean) = Unit

        override fun setPlaybackMuted(muted: Boolean) = Unit

        override fun close() = Unit
    }

    private class Opened(
        val session: ConversationSession,
        val events: MutableList<ProviderEvent>,
    )

    private suspend fun TestScope.open(
        media: FakeMedia,
        history: List<HistoryItem> = emptyList(),
        effort: String = "minimal",
    ): Opened {
        val session =
            GeminiLiveProvider(
                access,
                media,
                "gemini-test-live",
                effort,
            ).open(SessionOpenRequest("You are EVA.", catalog, history = history))
        val events = mutableListOf<ProviderEvent>()
        backgroundScope.launch { session.events.collect { events += it } }
        runCurrent()
        return Opened(session, events)
    }

    @Test
    fun `setup names the model, tools and transcription, then seeds history before audio starts`() =
        runTest {
            val media = FakeMedia()
            val opened = open(media, history = listOf(HistoryItem.User("Earlier"), HistoryItem.Assistant("Reply")), effort = "medium")

            val setup =
                media.sent
                    .first()
                    .getValue("setup")
                    .jsonObject
            assertEquals("models/gemini-test-live", setup["model"]!!.jsonPrimitive.content)
            assertEquals(
                "MEDIUM",
                setup["generationConfig"]!!
                    .jsonObject["thinkingConfig"]!!
                    .jsonObject["thinkingLevel"]!!
                    .jsonPrimitive.content,
            )
            val declaration =
                setup["tools"]!!
                    .jsonArray[0]
                    .jsonObject["functionDeclarations"]!!
                    .jsonArray[0]
                    .jsonObject
            assertEquals("NON_BLOCKING", declaration["behavior"]!!.jsonPrimitive.content)
            assertTrue("inputAudioTranscription" in setup && "sessionResumption" in setup)
            assertTrue(setup["historyConfig"]!!.jsonObject["initialHistoryInClientContent"]!!.jsonPrimitive.boolean)
            val seed = media.sent[1].getValue("clientContent").jsonObject
            assertFalse(seed["turnComplete"]!!.jsonPrimitive.boolean)
            assertEquals(2, seed["turns"]!!.jsonArray.size)
            assertTrue(GeminiLiveWire.START_AUDIO in media.sent[2])
            assertTrue(opened.events.any { it is ProviderEvent.Connected })
        }

    @Test
    fun `a spoken request runs its tool and ends after Gemini continues`() =
        runTest {
            val media = FakeMedia()
            val opened = open(media)
            media.server("""{"serverContent":{"inputTranscription":{"text":"Take me to the"}}}""")
            media.server("""{"serverContent":{"inputTranscription":{"text":" Ferry Building"}}}""")
            media.server("""{"toolCall":{"functionCalls":[{"id":"fc-1","name":"eva_tool_0","args":{"destination":"Ferry Building"}}]}}""")
            runCurrent()

            val call = opened.events.filterIsInstance<ProviderEvent.ToolCallReady>().single()
            assertEquals("eva.android.maps.search", call.capabilityId)
            assertEquals(InitiatorKind.USER_SPEECH, call.call.initiator?.kind)
            val transcript = opened.events.filterIsInstance<ProviderEvent.Transcript>().single()
            assertEquals("Take me to the Ferry Building", transcript.text)
            assertEquals(call.call.inputId, transcript.inputId)
            assertTrue(opened.events.filterIsInstance<ProviderEvent.ResponseEnded>().isEmpty())

            opened.session.submitToolResult(CorrelatedToolResult(call.call, "SUCCEEDED", "Map opened."))
            runCurrent()
            val response =
                media
                    .sentOf(
                        "toolResponse",
                    ).single()
                    .getValue("toolResponse")
                    .jsonObject["functionResponses"]!!
                    .jsonArray[0]
                    .jsonObject
            assertEquals("fc-1", response["id"]!!.jsonPrimitive.content)
            assertEquals("SUCCEEDED", response["response"]!!.jsonObject["status"]!!.jsonPrimitive.content)
            assertTrue(opened.events.filterIsInstance<ProviderEvent.ResponseEnded>().isEmpty())

            media.server("""{"serverContent":{"outputTranscription":{"text":"Opened the map."}}}""")
            media.server("""{"serverContent":{"generationComplete":true}}""")
            media.server("""{"serverContent":{"turnComplete":true}}""")
            runCurrent()
            assertEquals(
                "Opened the map.",
                opened.events
                    .filterIsInstance<ProviderEvent.AssistantText>()
                    .single()
                    .text,
            )
            val ended = opened.events.filterIsInstance<ProviderEvent.ResponseEnded>().single()
            assertEquals(call.call.inputId to "completed", ended.inputId to ended.status)
        }

    @Test
    fun `a barge-in cancels the spoken reply and the stale turnComplete does not end the new request`() =
        runTest {
            val media = FakeMedia()
            val opened = open(media)
            media.server("""{"serverContent":{"inputTranscription":{"text":"Tell me a story"}}}""")
            media.server("""{"serverContent":{"outputTranscription":{"text":"Once upon"}}}""")
            media.server("""{"serverContent":{"inputTranscription":{"text":"Stop, what time is it"}}}""")
            media.server("""{"serverContent":{"interrupted":true}}""")
            media.server("""{"serverContent":{"turnComplete":true}}""")
            runCurrent()

            val first = opened.events.filterIsInstance<ProviderEvent.ResponseEnded>().single()
            assertEquals("cancelled", first.status)
            assertTrue(
                opened.events
                    .filterIsInstance<ProviderEvent.AssistantText>()
                    .single()
                    .truncated,
            )
            val started = opened.events.filterIsInstance<ProviderEvent.ResponseStarted>()
            assertEquals(2, started.size)

            media.server("""{"serverContent":{"outputTranscription":{"text":"It is noon."}}}""")
            media.server("""{"serverContent":{"turnComplete":true}}""")
            runCurrent()
            val ended = opened.events.filterIsInstance<ProviderEvent.ResponseEnded>()
            assertEquals(listOf(started[0].inputId, started[1].inputId), ended.map { it.inputId })
            assertEquals(
                "Stop, what time is it",
                opened.events
                    .filterIsInstance<ProviderEvent.Transcript>()
                    .last()
                    .text,
            )
        }

    @Test
    fun `typed input waits for the spoken turn and then asks for a reply`() =
        runTest {
            val media = FakeMedia()
            val opened = open(media)
            media.server("""{"serverContent":{"inputTranscription":{"text":"Hi"}}}""")
            runCurrent()
            opened.session.submit(ConversationInput("typed-1", "Also check the weather"))
            opened.session.requestResponse(ResponseRequest("typed-1"))
            runCurrent()
            assertTrue(media.sentOf("clientContent").isEmpty())

            media.server("""{"serverContent":{"outputTranscription":{"text":"Hello."}}}""")
            media.server("""{"serverContent":{"turnComplete":true}}""")
            runCurrent()
            val sent =
                media
                    .sentOf("clientContent")
                    .single()
                    .getValue("clientContent")
                    .jsonObject
            assertTrue(sent["turnComplete"]!!.jsonPrimitive.boolean)
            assertEquals(
                "typed-1",
                opened.events
                    .filterIsInstance<ProviderEvent.ResponseStarted>()
                    .last()
                    .inputId,
            )
        }

    @Test
    fun `a call answered after the socket was renewed reaches Gemini as context instead of an unknown id`() =
        runTest {
            val media = FakeMedia()
            val opened = open(media)
            media.server("""{"toolCall":{"functionCalls":[{"id":"fc-9","name":"eva_tool_0","args":{"destination":"Home"}}]}}""")
            media.server(GeminiLiveWire.reconnected)
            runCurrent()
            val call = opened.events.filterIsInstance<ProviderEvent.ToolCallReady>().single()
            opened.session.submitToolResult(CorrelatedToolResult(call.call, "SUCCEEDED", "Map opened."))
            media.server("""{"serverContent":{"turnComplete":true}}""")
            runCurrent()

            assertTrue(media.sentOf("toolResponse").isEmpty())
            val note = media.sentOf("clientContent").single().toString()
            assertTrue(note.contains("Map opened."))
            assertTrue(opened.events.any { it is ProviderEvent.Notice })
        }

    @Test
    fun `a refused setup fails the open with Gemini's reason`() =
        runTest {
            val media = FakeMedia(rejectSetup = "Gemini closed the voice connection (1007: thinking level not supported)")
            val error =
                runCatching {
                    GeminiLiveProvider(access, media, "gemini-test-live", "high").open(SessionOpenRequest("You are EVA.", catalog))
                }.exceptionOrNull()
            assertTrue(error.toString(), error!!.message!!.contains("1007: thinking level not supported"))
            assertTrue(error.message!!.contains("minimal"))
        }
}
