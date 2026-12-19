package dev.ujhhgtg.wekit.utils.media

import java.net.URI
import java.math.BigDecimal

/** Owned, bounded HLS manifest parser. Unsupported encryption/delta formats fail explicitly. */
object HlsPlaylist {
    data class Range(val offset: Long, val length: Int)
    data class Key(val uri: URI, val iv: String?)
    data class Resource(val uri: URI, val range: Range?, val key: Key?)
    data class Segment(val sequence: Long, val durationUs: Long, val media: Resource, val init: Resource?)
    data class Variant(val uri: URI, val bandwidth: Long, val pixels: Long?)
    data class Playlist(val variants: List<Variant>, val segments: List<Segment>, val targetSeconds: Int,
                        val sequence: Long, val ended: Boolean)

    fun uri(address: String): URI = URI(address).also {
        require(it.scheme?.lowercase() in setOf("http", "https") && !it.host.isNullOrBlank() &&
            it.userInfo == null && it.fragment == null) { "HLS requires an HTTP(S) media address" }
    }

    fun parse(text: String, base: URI): Playlist {
        require(text.length <= 512 * 1024) { "HLS manifest exceeds 512 KiB" }
        val lines = text.removePrefix("\uFEFF").lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        require(lines.firstOrNull() == "#EXTM3U") { "Invalid HLS header" }
        fun resolve(value: String) = uri(base.resolve(value).toASCIIString())
        var target = 0
        var sequence = 0L
        var sequenceDeclared = false
        var duration: Long? = null
        var rangeText: String? = null
        var key: Key? = null
        var init: Resource? = null
        var ended = false
        var variant: Map<String, String>? = null
        val variants = ArrayList<Variant>()
        val segments = ArrayList<Segment>()
        fun range(value: String, previous: Resource?, address: URI): Range {
            val parts = value.split('@')
            require(parts.size in 1..2)
            val length = parts[0].toInt()
            require(length in 1..16 * 1024 * 1024) { "HLS byte range exceeds segment limit" }
            val offset = if (parts.size == 2) parts[1].toLong() else {
                require(previous?.uri == address && previous.range != null) { "HLS implicit range has no predecessor" }
                Math.addExact(previous.range.offset, previous.range.length.toLong())
            }
            require(offset >= 0)
            Math.addExact(offset, length.toLong())
            return Range(offset, length)
        }
        for (line in lines.drop(1)) {
            when {
                line.startsWith("#EXT-X-STREAM-INF:") -> {
                    require(variant == null && duration == null && segments.isEmpty())
                    variant = attributes(line.substringAfter(':'))
                }
                line.startsWith("#EXT-X-TARGETDURATION:") -> {
                    target = line.substringAfter(':').toInt()
                    require(target in 1..600)
                }
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> {
                    require(segments.isEmpty() && !sequenceDeclared)
                    sequence = line.substringAfter(':').toLong()
                    require(sequence >= 0)
                    sequenceDeclared = true
                }
                line.startsWith("#EXTINF:") -> {
                    require(duration == null && variant == null && !ended && variants.isEmpty())
                    duration = BigDecimal(line.substringAfter(':').substringBefore(',')).multiply(BigDecimal(1_000_000)).longValueExact()
                    require(duration in 1..600_000_000L) { "Invalid HLS segment duration" }
                }
                line.startsWith("#EXT-X-BYTERANGE:") -> {
                    require(rangeText == null)
                    rangeText = line.substringAfter(':')
                }
                line.startsWith("#EXT-X-KEY:") -> {
                    val attrs = attributes(line.substringAfter(':'))
                    key = when (attrs["METHOD"]) {
                        "NONE" -> null
                        "AES-128" -> {
                            require(attrs["KEYFORMAT"] in setOf(null, "identity")) { "Unsupported HLS key format" }
                            val iv = attrs["IV"]?.also { require(it.matches(Regex("0[xX][0-9a-fA-F]{1,32}"))) }
                            Key(resolve(checkNotNull(attrs["URI"])), iv)
                        }
                        else -> error("Unsupported HLS encryption method")
                    }
                }
                line.startsWith("#EXT-X-MAP:") -> {
                    val attrs = attributes(line.substringAfter(':'))
                    val address = resolve(checkNotNull(attrs["URI"]))
                    require(key == null || key.iv != null) { "Encrypted HLS init requires an explicit IV" }
                    init = Resource(address, attrs["BYTERANGE"]?.let { range(it, init, address) }, key)
                }
                line == "#EXT-X-ENDLIST" -> { require(duration == null); ended = true }
                line.startsWith("#EXT-X-SKIP:") || line == "#EXT-X-I-FRAMES-ONLY" || line == "#EXT-X-GAP" ->
                    error("HLS delta, iframe-only or missing-segment playlists are unsupported")
                line.startsWith('#') -> Unit
                else -> {
                    require(!ended)
                    val address = resolve(line)
                    val attrs = variant
                    if (attrs != null) {
                        val bandwidth = checkNotNull(attrs["BANDWIDTH"]).toLong()
                        require(bandwidth > 0 && variants.size < 128)
                        val pixels = attrs["RESOLUTION"]?.let {
                            val dims = it.split('x'); require(dims.size == 2)
                            val w = dims[0].toLong(); val h = dims[1].toLong()
                            require(w in 1..8192 && h in 1..8192); w * h
                        }
                        variants += Variant(address, bandwidth, pixels)
                        variant = null
                    } else {
                        require(variants.isEmpty() && segments.size < 4096)
                        val media = Resource(address, rangeText?.let { range(it, segments.lastOrNull()?.media, address) }, key)
                        segments += Segment(Math.addExact(sequence, segments.size.toLong()), checkNotNull(duration), media, init)
                        duration = null; rangeText = null
                    }
                }
            }
        }
        require(variant == null && duration == null && rangeText == null) { "Truncated HLS playlist" }
        require(variants.isNotEmpty() || target > 0 && segments.isNotEmpty()) { "Empty HLS playlist" }
        return Playlist(variants, segments, target, sequence, ended)
    }

    private fun attributes(text: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        var offset = 0
        while (offset < text.length) {
            val equal = text.indexOf('=', offset)
            require(equal > offset)
            val name = text.substring(offset, equal).trim()
            require(name.matches(Regex("[A-Z0-9-]+")) && name !in result)
            offset = equal + 1
            val value: String
            if (offset < text.length && text[offset] == '"') {
                val end = text.indexOf('"', offset + 1)
                require(end > offset)
                value = text.substring(offset + 1, end); offset = end + 1
                require(offset == text.length || text[offset] == ',')
            } else {
                val end = text.indexOf(',', offset).takeIf { it >= 0 } ?: text.length
                value = text.substring(offset, end).trim(); offset = end
            }
            require(value.isNotEmpty())
            result[name] = value
            if (offset < text.length) { offset++; require(offset < text.length) }
        }
        return result
    }
}
