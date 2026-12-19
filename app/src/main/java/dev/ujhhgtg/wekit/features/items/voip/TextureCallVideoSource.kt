package dev.ujhhgtg.wekit.features.items.voip

import android.graphics.SurfaceTexture
import android.os.SystemClock
import android.view.Surface

/** Runs only on RemoteCallVideo's worker. Does not consume/update or release host textures. */
class TextureCallVideoSource(private val current: () -> Frame?) : () -> RemoteCallVideo.Source?, AutoCloseable {
    data class Frame(val texture: SurfaceTexture, val width: Int, val height: Int)

    private var texture: SurfaceTexture? = null
    private var surface: Surface? = null
    private var timestamp = 0L
    private var observedAt = 0L

    override fun invoke(): RemoteCallVideo.Source? {
        val frame = current() ?: return null
        if (frame.texture.isReleased || frame.width !in 1..8192 || frame.height !in 1..8192) return null
        if (texture !== frame.texture) {
            close()
            texture = frame.texture
            surface = Surface(frame.texture)
        }
        // Reading the consumer timestamp does not steal frames from Flutter's GL context.
        val latest = frame.texture.timestamp
        if (latest <= 0) return null
        val now = SystemClock.elapsedRealtime()
        if (latest != timestamp) {
            timestamp = latest
            observedAt = now
        }
        if (now - observedAt > 1500) return null
        // This is the already-rendered buffer. Applying the capture rotation again would rotate twice.
        return RemoteCallVideo.Source(checkNotNull(surface), frame.width, frame.height, 0)
    }

    override fun close() {
        surface?.release()
        surface = null
        texture = null
        timestamp = 0
        observedAt = 0
    }
}
