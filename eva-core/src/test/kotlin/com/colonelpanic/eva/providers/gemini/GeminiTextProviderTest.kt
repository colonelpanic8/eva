package com.colonelpanic.eva.providers.gemini

import com.colonelpanic.eva.providers.ConversationInput
import com.colonelpanic.eva.providers.CorrelatedToolResult
import com.colonelpanic.eva.providers.HistoryItem
import com.colonelpanic.eva.providers.ProviderEvent
import com.colonelpanic.eva.providers.ProviderToolCatalog
import com.colonelpanic.eva.providers.ProviderToolDefinition
import com.colonelpanic.eva.providers.ResponseRequest
import com.colonelpanic.eva.providers.SessionOpenRequest
import com.colonelpanic.eva.providers.openai.ModelKind
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiTextProviderTest {
    private val schema =
        Json
            .parseToJsonElement(
                """{"type":"object","properties":{"destination":{"type":"string"}},"required":["destination"],"additionalProperties":false}""",
            ).jsonObject
    private val catalog =
        ProviderToolCatalog("rev-1", listOf(ProviderToolDefinition("eva.android.maps.search", "Search maps", "Open a map search", schema)))
    private val access = GeminiAccess("AIza-test-key-0123456789", "https://gemini.test")
    private val requests = mutableListOf<JsonObject>()
    private val paths = mutableListOf<String>()
    private val keys = mutableListOf<String?>()

    private fun client(vararg replies: Pair<Int, String>): OkHttpClient {
        val queue = ArrayDeque(replies.toList())
        return OkHttpClient
            .Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                keys += request.header("x-goog-api-key")
                val listing = request.method == "GET"
                if (!listing) {
                    paths += request.url.encodedPath
                    requests += Json.parseToJsonElement(Buffer().also { request.body?.writeTo(it) }.readUtf8()).jsonObject
                }
                val (code, body) =
                    if (listing) {
                        200 to
                            """{"models":[{"name":"models/gemini-test","supportedGenerationMethods":["generateContent"]},
                            {"name":"models/gemini-test-live","supportedGenerationMethods":["bidiGenerateContent"]}]}"""
                    } else {
                        queue.removeFirst()
                    }
                Response
                    .Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }.build()
    }

    private val callReply =
        """{"responseId":"r1","candidates":[{"finishReason":"STOP","content":{"role":"model","parts":[
            {"functionCall":{"id":"fc-1","name":"eva_tool_0","args":{"destination":"Ferry Building"}},"thoughtSignature":"sig-1"}]}}]}"""
    private val textReply =
        """{"responseId":"r2","candidates":[{"finishReason":"STOP","content":{"role":"model","parts":[
            {"text":"thinking","thought":true},{"text":"Opened the Ferry Building."}]}}]}"""

    @Test
    fun `a tool call round trip echoes the signed call and answers it by id`() =
        runTest {
            val session =
                GeminiTextProvider(
                    access,
                    "gemini-test",
                    "medium",
                    client(200 to callReply, 200 to textReply),
                    StandardTestDispatcher(testScheduler),
                ).open(
                    SessionOpenRequest(
                        "You are EVA.",
                        catalog,
                        history = listOf(HistoryItem.User("Hi"), HistoryItem.Assistant("Hello")),
                    ),
                )
            val events = mutableListOf<ProviderEvent>()
            val collector = launch { session.events.collect { events += it } }
            advanceUntilIdle()
            session.submit(ConversationInput("input-1", "Take me to the Ferry Building"))
            session.requestResponse(ResponseRequest("input-1"))
            advanceUntilIdle()

            val call = events.filterIsInstance<ProviderEvent.ToolCallReady>().single()
            assertEquals("eva.android.maps.search", call.capabilityId)
            assertEquals(
                "Ferry Building",
                call.arguments
                    .getValue("destination")
                    .jsonPrimitive.content,
            )
            assertEquals("fc-1", call.call.callId)
            session.submitToolResult(CorrelatedToolResult(call.call, "SUCCEEDED", "Map opened."))
            advanceUntilIdle()

            assertEquals("Opened the Ferry Building.", events.filterIsInstance<ProviderEvent.AssistantText>().single().text)
            assertEquals("completed", events.filterIsInstance<ProviderEvent.ResponseEnded>().single().status)
            assertEquals(listOf("/v1beta/models/gemini-test:generateContent"), paths.distinct())
            assertTrue(keys.all { it == "AIza-test-key-0123456789" })

            val first = requests.first()
            assertEquals(
                "MEDIUM",
                first
                    .getValue("generationConfig")
                    .jsonObject["thinkingConfig"]!!
                    .jsonObject["thinkingLevel"]!!
                    .jsonPrimitive.content,
            )
            assertEquals(
                listOf("user", "model", "user"),
                first.getValue("contents").jsonArray.map { it.jsonObject["role"]!!.jsonPrimitive.content },
            )
            val declaration =
                first
                    .getValue("tools")
                    .jsonArray[0]
                    .jsonObject["functionDeclarations"]!!
                    .jsonArray[0]
                    .jsonObject
            assertEquals("eva_tool_0", declaration["name"]!!.jsonPrimitive.content)
            assertEquals(schema, declaration["parametersJsonSchema"])

            val second = requests[1].getValue("contents").jsonArray
            val echoed = second[second.size - 2].jsonObject
            assertEquals("model", echoed["role"]!!.jsonPrimitive.content)
            assertEquals(
                "sig-1",
                echoed["parts"]!!
                    .jsonArray[0]
                    .jsonObject["thoughtSignature"]!!
                    .jsonPrimitive.content,
            )
            val answer =
                second
                    .last()
                    .jsonObject["parts"]!!
                    .jsonArray[0]
                    .jsonObject["functionResponse"]!!
                    .jsonObject
            assertEquals("fc-1", answer["id"]!!.jsonPrimitive.content)
            assertEquals("eva_tool_0", answer["name"]!!.jsonPrimitive.content)
            assertEquals("SUCCEEDED", answer["response"]!!.jsonObject["status"]!!.jsonPrimitive.content)
            collector.cancel()
            session.close()
        }

    @Test
    fun `a refused thinking level falls back to the model default with a notice`() =
        runTest {
            val refusal =
                """{"error":{"code":400,"message":"Thinking level XHIGH is not supported for this model.","status":"INVALID_ARGUMENT"}}"""
            val session =
                GeminiTextProvider(
                    access,
                    "gemini-test",
                    "xhigh",
                    client(400 to refusal, 200 to textReply),
                    StandardTestDispatcher(testScheduler),
                ).open(SessionOpenRequest("You are EVA.", catalog))
            val events = mutableListOf<ProviderEvent>()
            val collector = launch { session.events.collect { events += it } }
            advanceUntilIdle()
            session.submit(ConversationInput("input-1", "Hello"))
            session.requestResponse(ResponseRequest("input-1"))
            advanceUntilIdle()

            assertTrue(requests[1]["generationConfig"] == null)
            assertTrue(
                events
                    .filterIsInstance<ProviderEvent.Notice>()
                    .single()
                    .message
                    .contains("XHIGH"),
            )
            assertEquals("Opened the Ferry Building.", events.filterIsInstance<ProviderEvent.AssistantText>().single().text)
            collector.cancel()
            session.close()
        }

    @Test
    fun `a quota rejection fails loudly and names the credit setup`() =
        runTest {
            val quota = """{"error":{"code":429,"message":"Resource has been exhausted","status":"RESOURCE_EXHAUSTED"}}"""
            val session =
                GeminiTextProvider(access, "gemini-test", "low", client(429 to quota), StandardTestDispatcher(testScheduler))
                    .open(SessionOpenRequest("You are EVA.", catalog))
            val events = mutableListOf<ProviderEvent>()
            val collector = launch { session.events.collect { events += it } }
            advanceUntilIdle()
            session.submit(ConversationInput("input-1", "Hello"))
            session.requestResponse(ResponseRequest("input-1"))
            advanceUntilIdle()

            val failure = events.filterIsInstance<ProviderEvent.Failure>().single().message
            assertTrue(failure.contains("Resource has been exhausted") && failure.contains("AI Studio"))
            collector.cancel()
            session.close()
        }

    @Test
    fun `the catalog sorts models into text and live legs`() {
        val entries =
            Json
                .parseToJsonElement(
                    """[{"name":"models/gemini-4-hydrogen","supportedGenerationMethods":["generateContent","countTokens"]},
                    {"name":"models/gemini-4-live","supportedGenerationMethods":["bidiGenerateContent"]},
                    {"name":"models/gemini-embedding-2","supportedGenerationMethods":["embedContent"]},
                    {"name":"models/gemma-4","supportedGenerationMethods":["generateContent"]}]""",
                ).jsonArray
                .map { it.jsonObject }
        val sorted = GeminiModelCatalog.classify(entries)
        assertEquals(listOf("gemini-4-hydrogen"), sorted[ModelKind.TEXT])
        assertEquals(listOf("gemini-4-live"), sorted[ModelKind.REALTIME])
    }
}
