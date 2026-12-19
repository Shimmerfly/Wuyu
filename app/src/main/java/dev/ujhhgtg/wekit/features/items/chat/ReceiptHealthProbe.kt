package dev.ujhhgtg.wekit.features.items.chat

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.net.Socket
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/** Exact health identity and bounded reads; a generic HTTP 200 is not deployment success. */
object ReceiptHealthProbe {
    private val client = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS).callTimeout(10, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()

    fun local(endpoint: String): String? = try {
        val uri = URI(endpoint)
        require(uri.scheme == "http" && uri.host == "127.0.0.1")
        Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", uri.port), 3000)
            socket.soTimeout = 3000
            socket.getOutputStream().write(
                "GET ${uri.rawPath}/health HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n".toByteArray())
            val input = socket.getInputStream()
            val bytes = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(1024)
            while (true) {
                val n = input.read(buffer); if (n < 0) break
                check(bytes.size() + n <= 8192) { "本机健康响应过大" }
                bytes.write(buffer, 0, n)
            }
            val response = bytes.toString("UTF-8")
            check(response.startsWith("HTTP/1.1 200 ")) { "本机服务未返回200" }
            check(isHealthy(response.substringAfter("\r\n\r\n", ""))) { "本机服务响应身份不符" }
        }
        null
    } catch (error: Exception) { "${error.javaClass.simpleName}: ${error.message.orEmpty().take(180)}" }

    suspend fun remote(endpoint: String): String? = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(Request.Builder().url("$endpoint/health").header("Cache-Control", "no-cache").build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resume("${e.javaClass.simpleName}: ${ReceiptTunnelOutput.redact(e.message.orEmpty()).take(220)}")
            }
            override fun onResponse(call: Call, response: Response) {
                val result = try {
                    response.use {
                        if (!it.isSuccessful) "HTTP ${it.code}"
                        else if (!isHealthy(it.peekBody(4096).string())) "HTTP ${it.code}，回执服务身份不符"
                        else null
                    }
                } catch (e: Exception) { "${e.javaClass.simpleName}: ${ReceiptTunnelOutput.redact(e.message.orEmpty()).take(220)}" }
                if (continuation.isActive) continuation.resume(result)
            }
        })
    }

    private fun isHealthy(body: String): Boolean = runCatching {
        val json = JSONObject(body)
        json.optString("status") == "ok" && json.optString("service") == "wuyu-local-read-tracker"
    }.getOrDefault(false)
}
