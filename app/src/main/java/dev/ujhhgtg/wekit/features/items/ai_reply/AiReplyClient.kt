package dev.ujhhgtg.wekit.features.items.ai_reply

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Shared bounded transport. No key, URL, chat content or provider error enters diagnostics. */
object AiReplyClient {
    private val requests = Semaphore(2)
    private val client = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS).callTimeout(75, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build()

    suspend fun reply(c: AiConfiguration, text: String, suggestions: Boolean): List<String> {
        require(text.isNotBlank() && text.length <= 8000) { "消息为空或超过 8000 字" }
        val instruction = if (suggestions) "\n提供三条不同回复。只返回 JSON 字符串数组，不要 Markdown。" else "\n只返回一条可直接发送的回复。"
        val content = generate(c, text, c.prompt + instruction)
        val result = if (suggestions) {
            val array = JSONArray(content.removePrefix("```json").removePrefix("```").removeSuffix("```").trim())
            require(array.length() in 1..3) { "回复建议格式无效" }
            (0 until array.length()).map { array.getString(it).trim() }.distinct()
        } else listOf(content)
        require(result.all { it.isNotBlank() && it.length <= 2000 }) { "回复内容为空或过长" }
        return result
    }

    suspend fun generate(c: AiConfiguration, text: String, instruction: String = c.prompt,
        imageBase64: String? = null, imageMime: String = "image/jpeg"): String = requests.withPermit {
        require(c.ready) { "请先完成 AI 接口配置" }
        require(text.isNotBlank() && text.length <= 60000 && instruction.length <= 8000) { "输入为空或超过限制" }
        require(imageBase64 == null || (imageBase64.length <= 8_000_000 && imageMime in setOf("image/jpeg", "image/png", "image/webp"))) { "图片过大或格式不支持" }
        fun obj(vararg pairs: Pair<String, Any>) = JSONObject().apply { pairs.forEach { put(it.first, it.second) } }
        fun arr(vararg values: Any) = JSONArray().apply { values.forEach { put(it) } }
        val body = when (c.protocol) {
            "openai" -> {
                val parts = arr(obj("type" to "text", "text" to text))
                if (imageBase64 != null) parts.put(obj("type" to "image_url", "image_url" to obj("url" to "data:$imageMime;base64,$imageBase64")))
                obj("model" to c.model, "max_tokens" to c.maxTokens, "temperature" to c.temperature,
                    "messages" to arr(obj("role" to "system", "content" to instruction), obj("role" to "user", "content" to if (imageBase64 == null) text else parts)))
            }
            "responses" -> {
                val parts = arr(obj("type" to "input_text", "text" to text))
                if (imageBase64 != null) parts.put(obj("type" to "input_image", "image_url" to "data:$imageMime;base64,$imageBase64"))
                obj("model" to c.model, "instructions" to instruction, "max_output_tokens" to c.maxTokens, "temperature" to c.temperature,
                    "input" to arr(obj("role" to "user", "content" to parts)))
            }
            "anthropic" -> {
                val parts = arr(obj("type" to "text", "text" to text))
                if (imageBase64 != null) parts.put(obj("type" to "image", "source" to obj("type" to "base64", "media_type" to imageMime, "data" to imageBase64)))
                obj("model" to c.model, "system" to instruction, "max_tokens" to c.maxTokens, "temperature" to c.temperature.coerceAtMost(1.0),
                    "messages" to arr(obj("role" to "user", "content" to parts)))
            }
            "gemini" -> {
                val parts = arr(obj("text" to text))
                if (imageBase64 != null) parts.put(obj("inlineData" to obj("mimeType" to imageMime, "data" to imageBase64)))
                obj("systemInstruction" to obj("parts" to arr(obj("text" to instruction))),
                    "contents" to arr(obj("role" to "user", "parts" to parts)),
                    "generationConfig" to obj("temperature" to c.temperature, "maxOutputTokens" to c.maxTokens))
            }
            else -> error("未知 AI 协议")
        }
        val endpoint = if (c.protocol == "gemini") {
            require(c.model.matches(Regex("[a-zA-Z0-9._-]+"))) { "Gemini 模型名格式无效" }
            c.endpoint.replace("{model}", c.model)
        } else c.endpoint
        val builder = Request.Builder().url(endpoint)
        when (c.protocol) {
            "anthropic" -> builder.header("x-api-key", c.key).header("anthropic-version", "2023-06-01")
            "gemini" -> builder.header("x-goog-api-key", c.key)
            else -> builder.header("Authorization", "Bearer ${c.key}")
        }
        val request = builder.post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(IOException("AI 请求失败或超时"))
                }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val content = response.use {
                            if (!it.isSuccessful) throw IOException("AI 接口返回 HTTP ${it.code}")
                            val source = it.body.source()
                            if (source.request(262145)) throw IOException("AI 响应超过 256 KiB")
                            parse(JSONObject(source.readUtf8()), c.protocol).trim().also { require(it.isNotBlank() && it.length <= 30000) }
                        }
                        if (continuation.isActive) continuation.resume(content)
                    } catch (_: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(IOException(
                            if (response.isSuccessful) "AI 响应无效、未完整生成或超过限制" else "AI 接口返回 HTTP ${response.code}"))
                    }
                }
            })
        }
    }

    private fun parse(root: JSONObject, protocol: String): String {
        fun textParts(parts: JSONArray, kind: String? = null): String = buildString {
            for (i in 0 until parts.length()) {
                val part = parts.getJSONObject(i)
                if ((kind == null || part.optString("type") == kind) && !part.optBoolean("thought")) append(part.optString("text"))
            }
        }
        return when (protocol) {
            "openai" -> root.getJSONArray("choices").getJSONObject(0).let {
                check(it.getString("finish_reason") == "stop")
                it.getJSONObject("message").getString("content")
            }
            "responses" -> {
                check(root.getString("status") == "completed")
                val output = root.getJSONArray("output")
                buildString { for (i in 0 until output.length()) {
                    val parts = output.getJSONObject(i).optJSONArray("content") ?: continue
                    append(textParts(parts, "output_text"))
                } }
            }
            "anthropic" -> { check(root.getString("stop_reason") in setOf("end_turn", "stop_sequence")); textParts(root.getJSONArray("content"), "text") }
            "gemini" -> root.getJSONArray("candidates").getJSONObject(0).let {
                check(it.getString("finishReason") == "STOP")
                textParts(it.getJSONObject("content").getJSONArray("parts"))
            }
            else -> error("未知 AI 协议")
        }
    }
}
