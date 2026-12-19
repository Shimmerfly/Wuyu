package dev.ujhhgtg.wekit.utils.media

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Sequential, bounded HLS source. Network I/O and refresh waits belong to the decoder worker. */
class HlsVideoSource(address: String, private val timeoutMillis: Int = 8000) : Closeable {
    data class Part(val bytes: ByteArray, val durationUs: Long, val sequence: Long)
    private data class Response(val uri: URI, val bytes: ByteArray)
    private val initial = HlsPlaylist.uri(address)
    private val closed = AtomicBoolean()
    @Volatile private var connection: HttpURLConnection? = null
    private var playlist: HlsPlaylist.Playlist? = null
    private var playlistUri = initial
    private var nextSequence = 0L
    private var cachedInit: Pair<HlsPlaylist.Resource, ByteArray>? = null
    private var refreshedAt = 0L

    init { require(timeoutMillis in 100..30_000) }

    /** Returns false for an ordinary media file without downloading the whole file. */
    fun open(): Boolean {
        check(playlist == null)
        val response = fetch(initial, 512 * 1024, probe = true) ?: return false
        var current = response
        val visited = HashSet<URI>()
        repeat(8) {
            check(visited.add(current.uri)) { "HLS variant cycle" }
            val parsed = HlsPlaylist.parse(current.bytes.toString(Charsets.UTF_8), current.uri)
            if (parsed.variants.isEmpty()) {
                playlist = parsed; playlistUri = current.uri
                // Start live playback near the edge; VOD starts with its first segment.
                nextSequence = if (parsed.ended) parsed.sequence else parsed.segments.takeLast(3).first().sequence
                refreshedAt = System.nanoTime()
                return true
            }
            val suitable = parsed.variants.filter { it.bandwidth <= 3_000_000 && (it.pixels ?: 0) <= 1280L * 720 }
            val choice = suitable.maxByOrNull { it.bandwidth } ?: parsed.variants.minBy { it.bandwidth }
            current = checkNotNull(fetch(choice.uri, 512 * 1024))
        }
        error("HLS nested variant limit exceeded")
    }

    /** Loops finite playlists and refreshes live playlists; returns no stale segment twice. */
    fun next(): Part {
        ensureOpen()
        while (true) {
            val current = checkNotNull(playlist) { "HLS source has not been opened" }
            check(nextSequence >= current.sequence) { "HLS live window advanced beyond the decoder" }
            val segment = current.segments.firstOrNull { it.sequence == nextSequence }
            if (segment != null) {
                val media = load(segment.media, segment.sequence, 16 * 1024 * 1024)
                val init = segment.init?.let { resource ->
                    cachedInit?.takeIf { it.first == resource }?.second ?: load(resource, segment.sequence, 4 * 1024 * 1024)
                        .also { cachedInit = resource to it }
                }
                val bytes = if (init == null) media else init + media
                nextSequence = Math.addExact(nextSequence, 1)
                return Part(bytes, segment.durationUs, segment.sequence)
            }
            if (current.ended) {
                nextSequence = current.sequence
                continue
            }
            // Bound both repeated requests and a stalled stream. Cancellation interrupts this
            // wait in small increments without blocking the UI or camera thread.
            val waitMillis = (current.targetSeconds * 500L).coerceIn(500, 5000)
            val until = System.nanoTime() + waitMillis * 1_000_000
            while (System.nanoTime() < until) { ensureOpen(); Thread.sleep(100) }
            val response = checkNotNull(fetch(playlistUri, 512 * 1024))
            val updated = HlsPlaylist.parse(response.bytes.toString(Charsets.UTF_8), response.uri)
            check(updated.variants.isEmpty() && updated.sequence >= current.sequence) { "HLS media sequence moved backwards" }
            if (updated.segments.last().sequence > current.segments.last().sequence || updated.ended != current.ended) {
                refreshedAt = System.nanoTime()
            }
            check(System.nanoTime() - refreshedAt < maxOf(30L, current.targetSeconds * 3L) * 1_000_000_000) {
                "HLS stream stopped publishing segments"
            }
            playlistUri = response.uri; playlist = updated
            cachedInit = null // Live publishers can replace initialization data at the same URI.
        }
    }

    private fun load(resource: HlsPlaylist.Resource, sequence: Long, limit: Int): ByteArray {
        val data = checkNotNull(fetch(resource.uri, limit, resource.range)).bytes
        val key = resource.key ?: return data
        val secret = checkNotNull(fetch(key.uri, 16)).bytes.also {
            require(it.size == 16) { "HLS AES-128 key must contain 16 bytes" }
        }
        val ivNumber = key.iv?.let { BigInteger(it.substring(2), 16) } ?: BigInteger.valueOf(sequence)
        val encoded = ivNumber.toByteArray()
        val iv = ByteArray(16)
        val count = minOf(encoded.size, iv.size)
        encoded.copyInto(iv, iv.size - count, encoded.size - count)
        require(data.isNotEmpty() && data.size % 16 == 0) { "Invalid encrypted HLS segment length" }
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(secret, "AES"), IvParameterSpec(iv))
        return cipher.doFinal(data)
    }

    private fun fetch(uri: URI, limit: Int, range: HlsPlaylist.Range? = null, probe: Boolean = false): Response? {
        ensureOpen()
        require(range == null || range.length <= limit)
        var address = uri
        repeat(6) {
            val request = address.toURL().openConnection() as HttpURLConnection
            request.instanceFollowRedirects = false
            request.connectTimeout = timeoutMillis; request.readTimeout = timeoutMillis
            request.useCaches = false
            request.setRequestProperty("Accept-Encoding", "identity")
            range?.let { request.setRequestProperty("Range", "bytes=${it.offset}-${Math.addExact(it.offset, it.length.toLong()) - 1}") }
            connection = request
            try {
                ensureOpen()
                val status = request.responseCode
                if (status in setOf(301, 302, 303, 307, 308)) {
                    address = HlsPlaylist.uri(address.resolve(checkNotNull(request.getHeaderField("Location"))).toASCIIString())
                    return@repeat
                }
                if (range == null) check(status == 200) { "HLS request failed: HTTP $status" }
                else {
                    check(status == 206) { "HLS byte range requires HTTP 206" }
                    val match = Regex("bytes (\\d+)-(\\d+)/(\\d+|\\*)")
                        .matchEntire(request.getHeaderField("Content-Range").orEmpty())
                    check(match != null && match.groupValues[1].toLong() == range.offset &&
                        match.groupValues[2].toLong() == Math.addExact(range.offset, range.length.toLong()) - 1 &&
                        (match.groupValues[3] == "*" || match.groupValues[3].toLong() >= range.offset + range.length)) {
                        "HLS response has an incorrect byte range"
                    }
                }
                val encoding = request.getHeaderField("Content-Encoding")
                check(encoding.isNullOrBlank() || encoding.equals("identity", true)) { "Encoded HLS response unsupported" }
                val declared = request.contentLengthLong
                val bound = range?.length ?: limit
                if (!probe) check(declared == -1L || declared in 1..bound.toLong()) { "HLS resource exceeds its byte limit" }
                request.inputStream.use { input ->
                    val output = ByteArrayOutputStream(minOf(bound, 8192))
                    if (probe) {
                        val prefix = ByteArray(10)
                        var size = 0
                        while (size < prefix.size) {
                            ensureOpen()
                            val count = input.read(prefix, size, prefix.size - size)
                            if (count < 0) break
                            size += count
                        }
                        val head = String(prefix, 0, size, Charsets.UTF_8).removePrefix("\uFEFF")
                        if (!head.startsWith("#EXTM3U")) return null
                        check(declared == -1L || declared <= bound) { "HLS manifest exceeds its byte limit" }
                        output.write(prefix, 0, size)
                    }
                    val block = ByteArray(8192)
                    while (true) {
                        ensureOpen()
                        val count = input.read(block, 0, minOf(block.size, bound - output.size() + 1))
                        if (count < 0) break
                        check(count <= bound - output.size()) { "HLS resource exceeds its byte limit" }
                        output.write(block, 0, count)
                    }
                    check(output.size() > 0 && (declared == -1L || declared == output.size().toLong())) { "Truncated HLS resource" }
                    check(range == null || output.size() == range.length) { "Truncated HLS byte range" }
                    ensureOpen()
                    return Response(address, output.toByteArray())
                }
            } finally {
                request.disconnect()
                if (connection === request) connection = null
            }
        }
        error("HLS redirect limit exceeded")
    }

    private fun ensureOpen() { if (closed.get()) throw IOException("HLS video source was cancelled") }
    fun cancel() { closed.set(true) }
    override fun close() { cancel(); connection?.disconnect(); connection = null; cachedInit = null }
}
