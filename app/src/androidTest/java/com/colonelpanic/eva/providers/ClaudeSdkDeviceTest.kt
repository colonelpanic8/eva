package com.colonelpanic.eva.providers

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.colonelpanic.eva.providers.anthropic.ClaudeAccess
import com.colonelpanic.eva.providers.anthropic.ClaudeTextProvider
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs the Anthropic SDK on ART against the real API with a key Anthropic rejects: request
 * building, OkHttp transport, and error parsing must all work on the device, at no cost.
 */
@RunWith(AndroidJUnit4::class)
class ClaudeSdkDeviceTest {
    @Test
    fun rejectedKeyReportsAnthropicsReasonOnDevice() {
        val schema = Json.parseToJsonElement("""{"type":"object","properties":{},"required":[],"additionalProperties":false}""").jsonObject
        val catalog = ProviderToolCatalog("rev", listOf(ProviderToolDefinition("eva.test", "Test", "Test tool", schema)))
        val failure =
            runCatching {
                runBlocking { ClaudeTextProvider(ClaudeAccess("sk-ant-api03-invalid-device-probe")).open(SessionOpenRequest("", catalog)) }
            }.exceptionOrNull()
        val message = failure?.message.orEmpty()
        assertTrue(message, message.startsWith("Claude rejected the model list (401)") && message.contains("Check the Claude API key"))
    }
}
