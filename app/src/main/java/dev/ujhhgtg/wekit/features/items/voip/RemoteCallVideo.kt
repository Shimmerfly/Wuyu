package dev.ujhhgtg.wekit.features.items.voip

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.HandlerThread
import android.view.PixelCopy
import android.view.Surface
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean

/** Copies a verified remote render surface, never the call window or local camera preview.
 * The received output Surface belongs to this session; host source surfaces remain host-owned.
 */
class RemoteCallVideo private constructor(
    private val output: Surface,
    private val source: () -> Source?,
    private val closeSource: () -> Unit,
    private val pixels: (() -> I420CallPreview.Frame?)?,
) : AutoCloseable {
    data class Source(val surface: Surface, val width: Int, val height: Int, val rotation: Int)

    companion object {
        private val slot = Semaphore(1)

        fun open(output: Surface, source: () -> Source?, closeSource: () -> Unit = {},
                 pixels: (() -> I420CallPreview.Frame?)? = null): RemoteCallVideo? {
            // A rejected attempt keeps caller ownership so a resized Surface can wait for
            // the previous asynchronous PixelCopy callback without spawning more workers.
            require(output.isValid) { "Remote PiP output is invalid" }
            if (!slot.tryAcquire()) return null
            val renderer = RemoteCallVideo(output, source, closeSource, pixels)
            try {
                renderer.worker.start()
                renderer.handler = Handler(renderer.worker.looper)
                renderer.handler.post(renderer.tick)
                return renderer
            } catch (error: Exception) {
                try { closeSource() } finally {
                    output.release()
                    slot.release()
                    renderer.worker.quitSafely()
                }
                throw error
            }
        }
    }

    private val worker = HandlerThread("call-remote-video")
    private lateinit var handler: Handler
    private val closed = AtomicBoolean()
    private val released = AtomicBoolean()
    private var copying = false
    private var bitmap: Bitmap? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    @Volatile var status = "等待对端视频"
        private set

    private val tick = object : Runnable {
        override fun run() {
            if (closed.get()) return
            try {
                if (pixels != null) {
                    val input = pixels.invoke()
                    if (input == null) {
                        draw(null, 0)
                        status = "等待当前群通话对端画面"
                    } else {
                        if (bitmap?.width != input.width || bitmap?.height != input.height) {
                            bitmap?.recycle()
                            bitmap = Bitmap.createBitmap(input.width, input.height, Bitmap.Config.ARGB_8888)
                        }
                        val frame = checkNotNull(bitmap)
                        frame.setPixels(input.argb(), 0, input.width, 0, 0, input.width, input.height)
                        val current = pixels.invoke()
                        if (!closed.get() && current != null && current.peer == input.peer &&
                            current.at - input.at in 0..1499) {
                            // MTR's camera-frame render command uses a 90-degree rotation,
                            // no mirror. Screen-share frames are filtered before capture.
                            draw(frame, 90)
                            status = "群通话对端画面 · 独立渲染"
                        } else draw(null, 0)
                    }
                    again()
                    return
                }
                val input = source()
                if (input == null || !input.surface.isValid) {
                    status = "等待对端视频；未使用本人画面"
                    draw(null, 0)
                    again()
                    return
                }
                require(input.width in 1..8192 && input.height in 1..8192 && input.rotation in setOf(0, 90, 180, 270))
                val scale = 320.0 / maxOf(input.width, input.height)
                val width = (input.width * scale).toInt().coerceAtLeast(1)
                val height = (input.height * scale).toInt().coerceAtLeast(1)
                if (bitmap?.width != width || bitmap?.height != height) {
                    bitmap?.recycle()
                    bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                }
                val frame = checkNotNull(bitmap)
                copying = true
                PixelCopy.request(input.surface, frame, { result ->
                    copying = false
                    if (closed.get()) {
                        release()
                    } else {
                        try {
                            // The peer may stop video or the call may change while readback runs.
                            val current = source()
                            if (result == PixelCopy.SUCCESS && current?.surface === input.surface &&
                                current.width == input.width && current.height == input.height &&
                                current.rotation == input.rotation) {
                                draw(frame, input.rotation)
                                status = "对端画面 · 低功耗预览"
                            } else {
                                draw(null, 0)
                                status = if (result == PixelCopy.SUCCESS) "等待当前通话画面" else "视频读取暂不可用（$result）"
                            }
                        } catch (error: Exception) {
                            status = "画面暂不可用：${error.javaClass.simpleName}"
                            clearFrame()
                        }
                        again()
                    }
                }, handler)
            } catch (error: Exception) {
                copying = false
                status = "画面暂不可用：${error.javaClass.simpleName}"
                clearFrame()
                again()
            }
        }
    }

    private fun again() {
        if (!closed.get()) handler.postDelayed(tick, 200)
    }

    private fun draw(frame: Bitmap?, rotation: Int) {
        if (!output.isValid) return
        val canvas = output.lockHardwareCanvas()
        try {
            canvas.drawColor(Color.BLACK)
            if (frame != null) {
                val portrait = rotation == 90 || rotation == 270
                val width = if (portrait) frame.height else frame.width
                val height = if (portrait) frame.width else frame.height
                val scale = minOf(canvas.width.toFloat() / width, canvas.height.toFloat() / height)
                canvas.translate(canvas.width / 2f, canvas.height / 2f)
                canvas.rotate(rotation.toFloat())
                canvas.drawBitmap(frame, null, RectF(-frame.width * scale / 2, -frame.height * scale / 2,
                    frame.width * scale / 2, frame.height * scale / 2), paint)
            }
        } finally { output.unlockCanvasAndPost(canvas) }
    }

    private fun clearFrame() {
        try { draw(null, 0) } catch (_: Exception) { /* The destination may already be destroyed. */ }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        handler.post {
            handler.removeCallbacks(tick)
            clearFrame()
            // PixelCopy owns its destination bitmap until its callback, even after closing.
            if (!copying) release()
        }
    }

    private fun release() {
        if (!released.compareAndSet(false, true)) return
        bitmap?.recycle()
        bitmap = null
        try { closeSource() } finally {
            output.release()
            worker.quitSafely()
            slot.release()
        }
    }
}
