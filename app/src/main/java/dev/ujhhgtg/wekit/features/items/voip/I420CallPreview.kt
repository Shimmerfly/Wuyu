package dev.ujhhgtg.wekit.features.items.voip

import java.nio.ByteBuffer
import java.util.concurrent.locks.ReentrantLock
import kotlin.math.roundToInt

/** Owns one small copy of a remote camera frame. It never retains the decoder's pooled buffer. */
class I420CallPreview(private val self: String) : AutoCloseable {
    data class Frame(val peer: String, val width: Int, val height: Int, val data: ByteArray, val at: Long) {
        /** Full-range planar conversion matching the MTR I420 shader, evaluated off the decoder thread. */
        fun argb(): IntArray {
            val count = width * height
            val chroma = count / 4
            return IntArray(count) { index ->
                val y = data[index].toInt() and 255
                val uv = (index / width / 2) * (width / 2) + (index % width / 2)
                val u = (data[count + uv].toInt() and 255) - 127.5
                val v = (data[count + chroma + uv].toInt() and 255) - 127.5
                val red = (y + 1.370705 * v).roundToInt().coerceIn(0, 255)
                val green = (y - 0.337633 * u - 0.698001 * v).roundToInt().coerceIn(0, 255)
                val blue = (y + 1.732446 * u).roundToInt().coerceIn(0, 255)
                (255 shl 24) or (red shl 16) or (green shl 8) or blue
            }
        }
    }

    private val capture = ReentrantLock()
    @Volatile private var latest: Frame? = null
    @Volatile private var closed = false

    fun offer(peer: String, screen: Boolean, input: ByteBuffer, width: Int, height: Int, now: Long) {
        if (closed || self.isEmpty() || peer.isEmpty() || peer == self || screen ||
            width !in 2..8192 || height !in 2..8192 || width % 2 != 0 || height % 2 != 0) return
        val area = width.toLong() * height
        if (area > 16_777_216 || input.remaining().toLong() < area * 3 / 2 || !capture.tryLock()) return
        try {
            if (closed) return
            val previous = latest
            if (previous != null && (now - previous.at < 200 ||
                    (peer != previous.peer && now - previous.at < 3000))) return
            val scale = minOf(1.0, 320.0 / maxOf(width, height))
            val outWidth = ((width * scale).toInt() and -2).coerceAtLeast(2)
            val outHeight = ((height * scale).toInt() and -2).coerceAtLeast(2)
            val copy = ByteArray(outWidth * outHeight * 3 / 2)
            val start = input.position()
            val sourceArea = area.toInt()
            val targetArea = outWidth * outHeight
            for (plane in 0..2) {
                val divisor = if (plane == 0) 1 else 2
                val sw = width / divisor
                val sh = height / divisor
                val tw = outWidth / divisor
                val th = outHeight / divisor
                val sourceOffset = if (plane == 0) 0 else sourceArea + (plane - 1) * sourceArea / 4
                val targetOffset = if (plane == 0) 0 else targetArea + (plane - 1) * targetArea / 4
                for (y in 0 until th) {
                    val row = start + sourceOffset + (y.toLong() * sh / th).toInt() * sw
                    for (x in 0 until tw) {
                        copy[targetOffset + y * tw + x] = input.get(row + (x.toLong() * sw / tw).toInt())
                    }
                }
            }
            if (!closed) latest = Frame(peer, outWidth, outHeight, copy, now)
        } finally {
            capture.unlock()
        }
    }

    fun frame(now: Long): Frame? = if (closed) null else latest?.takeIf { now - it.at in 0..1499 }

    override fun close() {
        closed = true
        latest = null
    }
}
