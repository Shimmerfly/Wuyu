package dev.ujhhgtg.wekit.utils.media

import java.io.Closeable
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean

/** Bounded random access to an HTTP media file; never buffers an entire remote video. */
class HttpRangeReader(address: String, private val blockSize: Int = 256 * 1024,
                      private val timeoutMillis: Int = 8_000) : Closeable {
    private val url = URI(address).also {
        require(it.scheme?.lowercase() in setOf("http", "https") && !it.host.isNullOrBlank()) {
            "外发网络视频需要 HTTP 或 HTTPS 地址"
        }
        require(it.userInfo == null && it.fragment == null) { "视频地址不能包含用户信息或片段" }
    }.toURL()
    private val closed = AtomicBoolean()
    @Volatile private var connection: HttpURLConnection? = null
    @Volatile var length: Long = -1
        private set
    private var cacheStart = 0L
    private var cache = ByteArray(0)
    private var entityTag: String? = null
    private var lastModified: String? = null

    init {
        require(blockSize in 1024..1024 * 1024 && timeoutMillis in 100..30_000)
    }

    @Synchronized
    fun readAt(position: Long, destination: ByteArray, offset: Int, count: Int): Int {
        require(position >= 0 && offset >= 0 && count >= 0 && offset <= destination.size - count)
        ensureOpen()
        if (count == 0) return 0
        if (length >= 0 && position >= length) return -1
        if (position < cacheStart || position - cacheStart >= cache.size) load(position)
        ensureOpen()
        val start = position - cacheStart
        if (start !in 0 until cache.size.toLong()) return -1
        val copied = minOf(count, cache.size - start.toInt())
        cache.copyInto(destination, offset, start.toInt(), start.toInt() + copied)
        return copied
    }

    private fun load(position: Long) {
        val end = position + minOf(blockSize.toLong() - 1, Long.MAX_VALUE - position)
        val request = url.openConnection() as HttpURLConnection
        request.connectTimeout = timeoutMillis
        request.readTimeout = timeoutMillis
        request.useCaches = false
        request.setRequestProperty("Range", "bytes=$position-$end")
        request.setRequestProperty("Accept-Encoding", "identity")
        entityTag?.let { request.setRequestProperty("If-Match", it) }
        if (entityTag == null) lastModified?.let { request.setRequestProperty("If-Unmodified-Since", it) }
        connection = request
        try {
            ensureOpen()
            val status = request.responseCode
            ensureOpen()
            val encoding = request.getHeaderField("Content-Encoding")
            checkIo(encoding.isNullOrBlank() || encoding.equals("identity", true), "服务器压缩了随机读取的媒体数据")
            val reportedSize: Long
            val bytes: Int
            when (status) {
                HttpURLConnection.HTTP_PARTIAL -> {
                    val range = Regex("bytes (\\d+)-(\\d+)/(\\d+|\\*)")
                        .matchEntire(request.getHeaderField("Content-Range").orEmpty())
                        ?: throw IOException("服务器返回的 Content-Range 无效")
                    val first = range.groupValues[1].toLongOrNull() ?: throw IOException("媒体范围起点溢出")
                    val last = range.groupValues[2].toLongOrNull() ?: throw IOException("媒体范围终点溢出")
                    reportedSize = if (range.groupValues[3] == "*") -1 else
                        range.groupValues[3].toLongOrNull() ?: throw IOException("媒体长度溢出")
                    checkIo(first == position && last >= first && last <= end, "服务器返回了错误的媒体范围")
                    checkIo(reportedSize == -1L || reportedSize > last, "媒体范围超过总长度")
                    bytes = (last - first + 1).toInt()
                }
                HttpURLConnection.HTTP_OK -> {
                    // A small complete response can be retained within the same memory bound.
                    // A large 200 response cannot be sought safely without Range support.
                    reportedSize = request.contentLengthLong
                    checkIo(position == 0L && reportedSize in 1..blockSize.toLong(),
                        "网络视频服务器不支持 Range 随机读取")
                    bytes = reportedSize.toInt()
                }
                416 -> {
                    val size = Regex("bytes \\*/(\\d+)").matchEntire(request.getHeaderField("Content-Range").orEmpty())
                        ?.groupValues?.get(1)?.toLongOrNull() ?: throw IOException("服务器返回的媒体末尾范围无效")
                    checkIo(position >= size && (length < 0 || length == size), "媒体长度发生变化")
                    length = size
                    cache = ByteArray(0)
                    cacheStart = position
                    return
                }
                else -> throw IOException("网络视频请求失败：HTTP $status")
            }
            checkIo(length < 0 || reportedSize < 0 || length == reportedSize, "网络视频长度发生变化")
            val tag = request.getHeaderField("ETag")?.takeUnless { it.startsWith("W/") }
            val modified = request.getHeaderField("Last-Modified")
            checkIo(entityTag == null || entityTag == tag, "网络视频内容发生变化")
            checkIo(entityTag != null || lastModified == null || modified == lastModified, "网络视频内容发生变化")
            val data = ByteArray(bytes)
            request.inputStream.use { stream ->
                var consumed = 0
                while (consumed < bytes) {
                    ensureOpen()
                    val read = stream.read(data, consumed, bytes - consumed)
                    if (read < 0) throw IOException("网络视频片段提前结束")
                    if (read == 0) continue
                    consumed += read
                }
            }
            ensureOpen()
            if (reportedSize >= 0) length = reportedSize
            if (entityTag == null) entityTag = tag
            if (lastModified == null) lastModified = modified
            cache = data
            cacheStart = position
        } finally {
            request.disconnect()
            if (connection === request) connection = null
        }
    }

    private fun checkIo(condition: Boolean, message: String) {
        if (!condition) throw IOException(message)
    }

    private fun ensureOpen() {
        if (closed.get()) throw IOException("网络视频读取已取消")
    }

    /** Non-blocking cancellation for UI/camera callers; the bounded read timeout ends current I/O. */
    fun cancel() {
        closed.set(true)
    }

    override fun close() {
        // Owners call this on their I/O worker: some HTTP stacks wait for the read lock.
        cancel()
        connection?.disconnect()
        connection = null
    }
}
