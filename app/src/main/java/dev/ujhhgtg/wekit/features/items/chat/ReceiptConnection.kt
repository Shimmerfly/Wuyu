package dev.ujhhgtg.wekit.features.items.chat

import dev.ujhhgtg.wekit.utils.serialization.DefaultJson
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.UnknownHostException
import java.net.UnknownServiceException
import javax.net.ssl.SSLException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** Endpoint entered by a human. Keep stored records strict, including the original path. */
fun receiptServerInput(value: String): String? {
    val endpoint = normalizeThirdPartyReadReceiptEndpoint(value.trim()) ?: return null
    val url = endpoint.toHttpUrl()
    val operation = url.pathSegments.last()
    if (operation !in setOf("health", "register", "count")) return endpoint
    // Correct a pasted request URL (including previously doubled suffixes) but
    // don't remove a different path segment from a reverse proxy's base path.
    val base = url.newBuilder()
    for (i in url.pathSegments.indices.reversed()) {
        if (url.pathSegments[i] != operation) break
        base.removePathSegment(i)
    }
    return base.build().toString().trimEnd('/')
}

class ReceiptHttpError(val code: Int) : IOException()
class ReceiptProtocolError : IOException()

fun readReceiptNetworkFailureCategory(failure: Throwable): String = when (failure) {
    is InterruptedIOException -> "timeout"
    is UnknownHostException -> "dns"
    is SSLException -> "tls"
    is ConnectException -> "connect"
    is UnknownServiceException -> "transport"
    is ReceiptHttpError -> "http"
    is ReceiptProtocolError -> "response"
    is IOException -> "io"
    else -> "response"
}

fun receiptCountRequest(endpoint: String, owner: String, id: String): Request = Request.Builder()
    .url(endpoint.toHttpUrl().newBuilder().addPathSegment("count")
        .addQueryParameter("wxId", owner).addQueryParameter("id", id).build())
    .header("Cache-Control", "no-cache")
    .build()

/** Keep cancellation wired to the socket until the body is consumed, not just the headers. */
suspend fun OkHttpClient.queryReceiptCount(request: Request): Int = suspendCancellableCoroutine { continuation ->
    val call = newCall(request)
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) continuation.resumeWith(Result.failure(e))
        }

        override fun onResponse(call: Call, response: Response) {
            val result = runCatching { response.use { it.receiptCount() } }
            if (continuation.isActive) continuation.resumeWith(result)
        }
    })
}

/** The probe and normal polling accept the same bounded response, never a login/HTML page. */
fun Response.receiptCount(): Int {
    if (!isSuccessful) throw ReceiptHttpError(code)
    val bytes = peekBody(8193).bytes()
    if (bytes.size > 8192) throw ReceiptProtocolError()
    val json = runCatching { DefaultJson.parseToJsonElement(bytes.decodeToString()).jsonObject }
        .getOrNull() ?: throw ReceiptProtocolError()
    if ("success" in json && json["success"] != JsonPrimitive(true)) throw ReceiptProtocolError()
    return (json["count"] as? JsonPrimitive)?.intOrNull?.takeIf { it >= 0 }
        ?: throw ReceiptProtocolError()
}
