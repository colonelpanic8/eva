package com.colonelpanic.eva.providers.anthropic

import com.colonelpanic.eva.providers.ConversationInput
import com.colonelpanic.eva.providers.CorrelatedToolResult
import com.colonelpanic.eva.providers.HistoryItem
import com.colonelpanic.eva.providers.ProviderEvent
import com.colonelpanic.eva.providers.ProviderToolCatalog
import com.colonelpanic.eva.providers.ProviderToolDefinition
import com.colonelpanic.eva.providers.ResponseRequest
import com.colonelpanic.eva.providers.SessionOpenRequest
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClaudeTextProviderTest {
    private val schema =
        Json
            .parseToJsonElement(
                """{"type":"object","properties":{"destination":{"type":"string"}},"required":["destination"],"additionalProperties":false}""",
            ).jsonObject
    private val catalog =
        ProviderToolCatalog("rev-1", listOf(ProviderToolDefinition("eva.android.maps.search", "Search maps", "Open a map search", schema)))
    private val server = MockWebServer()
    private val bodies = mutableListOf<JsonObject>()
    private val recorded = mutableListOf<RecordedRequest>()

    @After
    fun stop() = server.shutdown()

    private fun serve(vararg replies: Pair<Int, String>) {
        val queue = ArrayDeque(replies.toList())
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.method == "GET") {
                        return json(200, """{"data":[${model("claude-test")},${model("claude-opus-5-5")}],"has_more":false}""")
                    }
                    recorded += request
                    bodies += Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                    val (code, body) = queue.removeFirst()
                    return json(code, body)
                }
            }
        server.start()
    }

    private fun model(id: String) = """{"id":"$id","type":"model","display_name":"$id","created_at":"2026-01-01T00:00:00Z"}"""

    private fun json(
        code: Int,
        body: String,
    ) = MockResponse()
        .setResponseCode(code)
        .setHeader("content-type", "application/json")
        .setBody(body)

    private fun message(
        id: String,
        model: String,
        stop: String,
        content: String,
    ) = """{"id":"$id","type":"message","role":"assistant","model":"$model","stop_reason":"$stop","stop_sequence":null,
        "content":[$content],"usage":{"input_tokens":10,"output_tokens":5}}"""

    private fun error(
        type: String,
        text: String,
    ) = """{"type":"error","error":{"type":"$type","message":"$text"}}"""

    private fun TestScope.provider(
        model: String,
        effort: String = "medium",
    ) = ClaudeTextProvider(
        ClaudeAccess("sk-ant-test-key", server.url("/").toString().removeSuffix("/")),
        model,
        effort,
        StandardTestDispatcher(testScheduler),
    )

    @Test
    fun `a tool call round trip replays the signed thinking and answers the call by id`() =
        runTest {
            val callReply =
                message(
                    "msg_1",
                    "claude-opus-5-5",
                    "tool_use",
                    """{"type":"thinking","thinking":"","signature":"sig-1"},
                    {"type":"tool_use","id":"toolu_1","name":"eva_tool_0","input":{"destination":"Ferry Building"}}""",
                )
            val textReply = message("msg_2", "claude-opus-5-5", "end_turn", """{"type":"text","text":"Opened the Ferry Building."}""")
            serve(200 to callReply, 200 to textReply)
            val session =
                provider("claude-opus-5-5").open(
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
            assertEquals("toolu_1", call.call.callId)
            session.submitToolResult(CorrelatedToolResult(call.call, "SUCCEEDED", "Map opened."))
            advanceUntilIdle()

            assertEquals("Opened the Ferry Building.", events.filterIsInstance<ProviderEvent.AssistantText>().single().text)
            assertEquals("completed", events.filterIsInstance<ProviderEvent.ResponseEnded>().single().status)
            assertTrue(recorded.all { it.getHeader("Authorization") == "Bearer sk-ant-test-key" })
            assertTrue(recorded.all { it.getHeader("anthropic-beta").orEmpty().contains(ClaudeModels.FALLBACK_BETA) })

            val first = bodies.first()
            assertEquals("default", first.getValue("fallbacks").jsonPrimitive.content)
            assertEquals(
                "adaptive",
                first
                    .getValue("thinking")
                    .jsonObject["type"]!!
                    .jsonPrimitive.content,
            )
            assertEquals(
                "medium",
                first
                    .getValue("output_config")
                    .jsonObject["effort"]!!
                    .jsonPrimitive.content,
            )
            assertEquals(
                listOf("user", "assistant", "user"),
                first.getValue("messages").jsonArray.map { it.jsonObject["role"]!!.jsonPrimitive.content },
            )
            val tool = first.getValue("tools").jsonArray[0].jsonObject
            assertEquals("eva_tool_0", tool["name"]!!.jsonPrimitive.content)
            assertEquals(schema, tool["input_schema"])

            val second = bodies[1].getValue("messages").jsonArray
            val replayed = second[second.size - 2].jsonObject["content"]!!.jsonArray
            assertEquals("sig-1", replayed[0].jsonObject["signature"]!!.jsonPrimitive.content)
            val answer =
                second
                    .last()
                    .jsonObject["content"]!!
                    .jsonArray[0]
                    .jsonObject
            assertEquals("tool_result", answer["type"]!!.jsonPrimitive.content)
            assertEquals("toolu_1", answer["tool_use_id"]!!.jsonPrimitive.content)
            val outcome = Json.parseToJsonElement(answer["content"]!!.jsonPrimitive.content).jsonObject
            assertEquals("SUCCEEDED", outcome["status"]!!.jsonPrimitive.content)
            collector.cancel()
            session.close()
        }

    @Test
    fun `a model that refuses adaptive thinking falls back to its default with a notice`() =
        runTest {
            serve(
                400 to error("invalid_request_error", "adaptive thinking is not supported on this model."),
                200 to message("msg_1", "claude-test", "end_turn", """{"type":"text","text":"Hi."}"""),
            )
            val session = provider("claude-test", "xhigh").open(SessionOpenRequest("You are EVA.", catalog))
            val events = mutableListOf<ProviderEvent>()
            val collector = launch { session.events.collect { events += it } }
            advanceUntilIdle()
            session.submit(ConversationInput("input-1", "Hello"))
            session.requestResponse(ResponseRequest("input-1"))
            advanceUntilIdle()

            assertEquals(
                "xhigh",
                bodies[0]
                    .getValue("output_config")
                    .jsonObject["effort"]!!
                    .jsonPrimitive.content,
            )
            assertTrue(bodies[1]["thinking"] == null && bodies[1]["output_config"] == null)
            assertTrue(bodies.all { it["fallbacks"] == null })
            assertTrue(
                events
                    .filterIsInstance<ProviderEvent.Notice>()
                    .single()
                    .message
                    .contains("xhigh"),
            )
            assertEquals("Hi.", events.filterIsInstance<ProviderEvent.AssistantText>().single().text)
            collector.cancel()
            session.close()
        }

    @Test
    fun `an empty credit balance fails loudly and names the plan credit setup`() =
        runTest {
            serve(
                400 to
                    error(
                        "invalid_request_error",
                        "Your credit balance is too low to access the Anthropic API. Please go to Plans & Billing to upgrade or purchase credits.",
                    ),
            )
            val session = provider("claude-test").open(SessionOpenRequest("You are EVA.", catalog))
            val events = mutableListOf<ProviderEvent>()
            val collector = launch { session.events.collect { events += it } }
            advanceUntilIdle()
            session.submit(ConversationInput("input-1", "Hello"))
            session.requestResponse(ResponseRequest("input-1"))
            advanceUntilIdle()

            val failure = events.filterIsInstance<ProviderEvent.Failure>().single().message
            assertTrue(failure.contains("credit balance is too low") && failure.contains("API credits"))
            collector.cancel()
            session.close()
        }

    @Test
    fun `a key that cannot use the chosen model is refused at open`() =
        runTest {
            serve()
            val failure = runCatching { provider("claude-missing").open(SessionOpenRequest("You are EVA.", catalog)) }.exceptionOrNull()
            assertTrue(failure?.message.orEmpty().contains("cannot use claude-missing"))
        }
}
