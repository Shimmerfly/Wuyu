package dev.ujhhgtg.wekit.features.api.net

import dev.ujhhgtg.wekit.constants.Preferences
import dev.ujhhgtg.wekit.features.api.net.abc.IWePacketInterceptor
import dev.ujhhgtg.wekit.utils.WeLogger
import java.util.concurrent.CopyOnWriteArrayList

object WePacketManager {

    private val listeners = CopyOnWriteArrayList<IWePacketInterceptor>()

    fun addInterceptor(interceptor: IWePacketInterceptor) = listeners.addIfAbsent(interceptor)

    fun removeInterceptor(interceptor: IWePacketInterceptor) = listeners.remove(interceptor)

    fun hasInterceptors(): Boolean = listeners.isNotEmpty()

    fun hasInterceptorsFor(uri: String, cgiId: Int): Boolean = listeners.any { it.matches(uri, cgiId) }

    fun notifyRequestApplied(uri: String, cgiId: Int, bytes: ByteArray, failure: Throwable?) {
        listeners.filter { it.matches(uri, cgiId) }.forEach { listener ->
            runCatching { listener.onRequestApplied(uri, cgiId, bytes, failure) }
                .onFailure { WeLogger.e("WePacketInterceptor", "Request result observer failed", it) }
        }
    }

    fun handleRequestTamper(uri: String, cgiId: Int, reqBytes: ByteArray): ByteArray? {
        if (Preferences.verboseLog) {
            WeLogger.logChunkedI(
                "WePacketInterceptor.Request",
                "Request: $uri, CGI=$cgiId, LEN=${reqBytes.size}"
            )
        }

        for (listener in listeners) {
            if (!listener.matches(uri, cgiId)) continue
            val tampered = listener.onRequest(uri, cgiId, reqBytes)
            if (tampered != null) return tampered
        }
        return null
    }

    fun handleResponseTamper(uri: String, cgiId: Int, respBytes: ByteArray): ByteArray? {
        if (Preferences.verboseLog) {
            WeLogger.logChunkedI(
                "WePacketInterceptor.Response",
                "Response: $uri, CGI=$cgiId, LEN=${respBytes.size}"
            )
        }
        for (listener in listeners) {
            if (!listener.matches(uri, cgiId)) continue
            val tampered = listener.onResponse(uri, cgiId, respBytes)
            if (tampered != null) return tampered
        }
        return null
    }
}
