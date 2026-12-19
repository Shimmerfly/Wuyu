package dev.ujhhgtg.wekit.features.items.ai_reply

import org.json.JSONObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.lang.reflect.InvocationTargetException

/** Provider completion envelopes: partial output must never advance a persisted profile cursor. */
class AiProtocolCompletionTest {
    private fun parse(protocol: String, payload: String): String {
        val method = AiReplyClient::class.java.getDeclaredMethod("parse", JSONObject::class.java, String::class.java)
        method.isAccessible = true
        return method.invoke(AiReplyClient, JSONObject(payload), protocol) as String
    }
    @Test fun completedProviderEnvelopesReturnVisibleText() {
        val cases = mapOf(
            "openai" to """{"choices":[{"finish_reason":"stop","message":{"content":"answer"}}]}""",
            "responses" to """{"status":"completed","output":[{"type":"reasoning","summary":[]},{"type":"message","content":[{"type":"output_text","text":"answer"}]}]}""",
            "anthropic" to """{"stop_reason":"end_turn","content":[{"type":"thinking","thinking":"hidden"},{"type":"text","text":"answer"}]}""",
            "gemini" to """{"candidates":[{"finishReason":"STOP","content":{"parts":[{"thought":true,"text":"hidden"},{"text":"answer"}]}}]}""",
        )
        cases.forEach { (provider, payload) -> assertEquals("answer", parse(provider, payload), provider) }
    }
    @Test fun openAiRejectsTruncationFilteringAndToolCalls() {
        listOf("length", "content_filter", "tool_calls", "unknown").forEach {
            assertThrows(InvocationTargetException::class.java) { parse("openai", """{"choices":[{"finish_reason":"$it","message":{"content":"partial"}}]}""") }
        }
    }
    @Test fun responsesRejectsIncompleteAndFailedResults() {
        listOf("incomplete", "failed", "in_progress").forEach {
            assertThrows(InvocationTargetException::class.java) { parse("responses", """{"status":"$it","output":[{"content":[{"type":"output_text","text":"partial"}]}]}""") }
        }
    }
    @Test fun anthropicRejectsMaxTokensAndPendingTools() {
        listOf("max_tokens", "tool_use", "pause_turn").forEach {
            assertThrows(InvocationTargetException::class.java) { parse("anthropic", """{"stop_reason":"$it","content":[{"type":"text","text":"partial"}]}""") }
        }
    }
    @Test fun geminiRejectsBlockedOrTruncatedOutput() {
        listOf("MAX_TOKENS", "SAFETY", "RECITATION").forEach {
            assertThrows(InvocationTargetException::class.java) { parse("gemini", """{"candidates":[{"finishReason":"$it","content":{"parts":[{"text":"partial"}]}}]}""") }
        }
    }
}
