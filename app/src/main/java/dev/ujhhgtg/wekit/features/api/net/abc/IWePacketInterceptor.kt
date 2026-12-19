package dev.ujhhgtg.wekit.features.api.net.abc

interface IWePacketInterceptor {
    /** Filter before serializing a host request or wrapping its response callback. */
    fun matches(uri: String, cgiId: Int): Boolean = true
    fun onRequest(uri: String, cgiId: Int, reqBytes: ByteArray): ByteArray? = null
    /** Called only after a rewritten body was installed, or installation failed. */
    fun onRequestApplied(uri: String, cgiId: Int, reqBytes: ByteArray, failure: Throwable?) = Unit
    fun onResponse(uri: String, cgiId: Int, respBytes: ByteArray): ByteArray? = null
}
