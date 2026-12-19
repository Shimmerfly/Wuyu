package dev.ujhhgtg.wekit.features.items.voip

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLExt
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import dev.ujhhgtg.wekit.utils.WeLogger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Owns a drained camera sink and a separate EGL producer for the host's original call texture.
 * Real camera pixels are never drawn into the call output. All GL work stays on one bounded
 * worker per active device; the existing decoder publishes NV21 frames without blocking it.
 * The caller, not this class, owns [output].
 */
class VirtualCamera2Frames private constructor(
    private val output: Surface, val width: Int, val height: Int,
    private val report: (String) -> Unit,
) : AutoCloseable {
    companion object {
        private val slots = Semaphore(2)

        fun create(output: Surface, width: Int, height: Int, report: (String) -> Unit): VirtualCamera2Frames {
            require(width in 2..1920 && height in 2..1920 && width % 2 == 0 && height % 2 == 0)
            check(output.isValid) { "Camera2 output is invalid" }
            check(slots.tryAcquire()) { "Camera2 renderer limit reached" }
            val route = VirtualCamera2Frames(output, width, height, report)
            try {
                route.worker.start()
                route.handler = Handler(route.worker.looper)
                check(route.handler.post {
                    try {
                        if (!route.closed.get()) route.initialize()
                    } catch (error: Exception) {
                        route.failure = error
                        route.close()
                    } finally { route.ready.countDown() }
                })
                check(route.ready.await(1500, TimeUnit.MILLISECONDS)) { "Camera2 EGL initialization timed out" }
                route.failure?.let { throw it }
                check(!route.closed.get() && route.cameraSurface.isValid) { "Camera2 renderer closed during initialization" }
                return route
            } catch (error: Exception) {
                route.close()
                if (error is InterruptedException) Thread.currentThread().interrupt()
                throw error
            }
        }
    }

    private val worker = HandlerThread("Wuyu-Camera2Frames")
    private lateinit var handler: Handler
    private val closed = AtomicBoolean()
    private val cleaned = AtomicBoolean()
    private val ready = CountDownLatch(1)
    private val released = CountDownLatch(1)
    @Volatile private var failure: Exception? = null
    lateinit var cameraSurface: Surface
        private set
    private var cameraTexture: SurfaceTexture? = null
    private var display = EGL14.EGL_NO_DISPLAY
    private var context = EGL14.EGL_NO_CONTEXT
    private var window = EGL14.EGL_NO_SURFACE
    private var program = 0
    private val textures = IntArray(3)
    private var positionAttribute = -1
    private var uvAttribute = -1
    private var decoder: VirtualVideoFrames? = null
    private var running = false
    private var source = ""
    private var network = false
    private var lastReport = ""
    private val pixels = ByteArray(width * height * 3 / 2)
    private val yBuffer = ByteBuffer.allocateDirect(width * height)
    private val vuBuffer = ByteBuffer.allocateDirect(width * height / 2)
    private val vertices = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(floatArrayOf(-1f, -1f, 0f, 1f, 1f, -1f, 1f, 1f, -1f, 1f, 0f, 0f, 1f, 1f, 1f, 0f))
        position(0)
    }
    private val draw = object : Runnable {
        override fun run() {
            if (closed.get() || !running) return
            try {
                render()
                handler.postDelayed(this, 33)
            } catch (error: Exception) {
                publish("Camera2 输出失败：${error.javaClass.simpleName}；摄像头仍隔离，需重新开启视频")
                WeLogger.w("VirtualCamera2Frames", "Camera2 EGL output failed: ${error.javaClass.simpleName}")
                // Keep the sink alive until the host stops the session. Do not restore a real
                // camera target automatically when a decoder or the outgoing texture fails.
                running = false
                decoder?.close()
                decoder = null
            }
        }
    }

    fun start(source: String, network: Boolean) = post {
        running = true
        replaceSource(source, network)
        handler.removeCallbacks(draw)
        draw.run()
    }

    fun changeSource(source: String, network: Boolean) = post {
        // Import replaces a fixed filename atomically, so identical paths can contain new data.
        decoder?.close()
        decoder = null
        replaceSource(source, network)
    }

    fun stop() = post {
        running = false
        handler.removeCallbacks(draw)
        decoder?.close()
        decoder = null
    }

    private fun post(action: () -> Unit) {
        if (!closed.get()) handler.post {
            if (!closed.get()) {
                try { action() } catch (error: Exception) {
                    running = false
                    handler.removeCallbacks(draw)
                    runCatching { decoder?.close() }; decoder = null
                    publish("Camera2 视频任务失败：${error.javaClass.simpleName}；请重新开启视频")
                    WeLogger.w("VirtualCamera2Frames", "Camera2 command failed: ${error.javaClass.simpleName}")
                }
            }
        }
    }

    private fun replaceSource(newSource: String, newNetwork: Boolean) {
        if (source == newSource && network == newNetwork && decoder != null) return
        source = newSource
        network = newNetwork
        decoder?.close()
        decoder = null
        if (!running || source.isBlank()) return
        try {
            decoder = VirtualVideoFrames(source, width, height, network)
        } catch (error: Exception) {
            publish("Camera2 解码任务启动失败：${error.javaClass.simpleName}；输出黑帧")
        }
    }

    private fun initialize() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(display != EGL14.EGL_NO_DISPLAY)
        val versions = IntArray(2)
        check(EGL14.eglInitialize(display, versions, 0, versions, 1))
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        check(EGL14.eglChooseConfig(display, intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_NONE,
        ), 0, configs, 0, 1, count, 0) && count[0] > 0)
        context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        check(context != EGL14.EGL_NO_CONTEXT)
        window = EGL14.eglCreateWindowSurface(display, configs[0], output, intArrayOf(EGL14.EGL_NONE), 0)
        check(window != EGL14.EGL_NO_SURFACE)
        makeCurrent()
        GLES20.glGenTextures(3, textures, 0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textures[0])
        textureParameters(GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
        val sink = SurfaceTexture(textures[0])
        cameraTexture = sink
        sink.setDefaultBufferSize(width, height)
        cameraSurface = Surface(sink)
        sink.setOnFrameAvailableListener({
            if (!closed.get()) {
                try { makeCurrent(); sink.updateTexImage() }
                catch (error: Exception) {
                    // Sink failure must not switch the camera back to the call Surface.
                    publish("Camera2 采集队列异常：${error.javaClass.simpleName}；请重新开启视频")
                    sink.setOnFrameAvailableListener(null)
                }
            }
        }, handler)
        program = linkProgram()
        GLES20.glUseProgram(program)
        positionAttribute = GLES20.glGetAttribLocation(program, "position")
        uvAttribute = GLES20.glGetAttribLocation(program, "uv")
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "luma"), 0)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "chroma"), 1)
        for (index in 1..2) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + index - 1)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[index])
            textureParameters(GLES20.GL_TEXTURE_2D)
            val scale = if (index == 1) 1 else 2
            val format = if (index == 1) GLES20.GL_LUMINANCE else GLES20.GL_LUMINANCE_ALPHA
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, format, width / scale, height / scale,
                0, format, GLES20.GL_UNSIGNED_BYTE, null)
        }
        check(GLES20.glGetError() == GLES20.GL_NO_ERROR) { "Camera2 texture allocation failed" }
        // Do not swap buffers yet: the native consumer may not run until start() returns.
        // Only the isolated sink is attached to the camera, including during startup.
    }

    private fun makeCurrent() {
        check(EGL14.eglMakeCurrent(display, window, window, context)) { "Camera2 EGL context unavailable" }
    }

    private fun render() {
        makeCurrent()
        val current = decoder
        if (current != null) current.fill(pixels) else {
            pixels.fill(16, 0, width * height)
            pixels.fill(128.toByte(), width * height)
        }
        yBuffer.clear(); yBuffer.put(pixels, 0, width * height); yBuffer.flip()
        vuBuffer.clear(); vuBuffer.put(pixels, width * height, width * height / 2); vuBuffer.flip()
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        GLES20.glUseProgram(program)
        GLES20.glViewport(0, 0, width, height)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[1])
        GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, width, height,
            GLES20.GL_LUMINANCE, GLES20.GL_UNSIGNED_BYTE, yBuffer)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[2])
        GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, width / 2, height / 2,
            GLES20.GL_LUMINANCE_ALPHA, GLES20.GL_UNSIGNED_BYTE, vuBuffer)
        vertices.position(0)
        GLES20.glEnableVertexAttribArray(positionAttribute)
        GLES20.glVertexAttribPointer(positionAttribute, 2, GLES20.GL_FLOAT, false, 16, vertices)
        vertices.position(2)
        GLES20.glEnableVertexAttribArray(uvAttribute)
        GLES20.glVertexAttribPointer(uvAttribute, 2, GLES20.GL_FLOAT, false, 16, vertices)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        check(GLES20.glGetError() == GLES20.GL_NO_ERROR) { "Camera2 frame upload failed" }
        EGLExt.eglPresentationTimeANDROID(display, window, System.nanoTime())
        check(EGL14.eglSwapBuffers(display, window)) { "Camera2 frame submission failed" }
        publish("Camera2：" + (current?.status ?: "等待视频源；输出黑帧"))
    }

    private fun publish(message: String) {
        if (!closed.get() && lastReport != message) { lastReport = message; report(message) }
    }

    private fun textureParameters(target: Int) {
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    private fun linkProgram(): Int {
        val vertex = compileShader(GLES20.GL_VERTEX_SHADER,
            "attribute vec2 position; attribute vec2 uv; varying vec2 tex; void main(){ gl_Position=vec4(position,0.0,1.0); tex=uv; }")
        var fragment = 0
        var linked = 0
        try {
            fragment = compileShader(GLES20.GL_FRAGMENT_SHADER, """
                precision mediump float;
                varying vec2 tex;
                uniform sampler2D luma;
                uniform sampler2D chroma;
                void main() {
                    float y = 1.16438356 * (texture2D(luma, tex).r - 16.0/255.0);
                    vec4 vu = texture2D(chroma, tex);
                    float v = vu.r - 128.0/255.0;
                    float u = vu.a - 128.0/255.0;
                    gl_FragColor = vec4(y + 1.59602678*v, y - 0.39176229*u - 0.81296764*v, y + 2.01723214*u, 1.0);
                }
            """.trimIndent())
            linked = GLES20.glCreateProgram()
            GLES20.glAttachShader(linked, vertex)
            GLES20.glAttachShader(linked, fragment)
            GLES20.glLinkProgram(linked)
            val status = IntArray(1)
            GLES20.glGetProgramiv(linked, GLES20.GL_LINK_STATUS, status, 0)
            check(status[0] != 0) { "Camera2 shader link failed: ${GLES20.glGetProgramInfoLog(linked)}" }
            return linked
        } catch (error: Exception) {
            if (linked != 0) GLES20.glDeleteProgram(linked)
            throw error
        } finally {
            GLES20.glDeleteShader(vertex)
            if (fragment != 0) GLES20.glDeleteShader(fragment)
        }
    }

    private fun compileShader(type: Int, code: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, code)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            error("Camera2 shader compilation failed: $log")
        }
        return shader
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        if (::handler.isInitialized) {
            handler.removeCallbacksAndMessages(null)
            if (Thread.currentThread() === worker) cleanup() else handler.post { cleanup() }
        } else {
            slots.release()
            worker.quitSafely()
            released.countDown()
        }
    }

    /** Only for a background host restart; never wait for GL teardown on the settings thread. */
    fun awaitReleased(): Boolean = released.await(1500, TimeUnit.MILLISECONDS)

    private fun cleanup() {
        if (!cleaned.compareAndSet(false, true)) return
        try {
            runCatching { decoder?.close() }; decoder = null
            runCatching { cameraTexture?.setOnFrameAvailableListener(null) }
            runCatching { if (::cameraSurface.isInitialized) cameraSurface.release() }
            runCatching { cameraTexture?.release() }; cameraTexture = null
            if (context != EGL14.EGL_NO_CONTEXT) {
                runCatching {
                    makeCurrent()
                    if (program != 0) GLES20.glDeleteProgram(program)
                    GLES20.glDeleteTextures(3, textures, 0)
                }
            }
            if (display != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (window != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, window)
                if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                EGL14.eglReleaseThread()
                EGL14.eglTerminate(display)
            }
        } catch (error: Exception) {
            WeLogger.w("VirtualCamera2Frames", "Camera2 cleanup failed: ${error.javaClass.simpleName}")
        } finally {
            worker.quitSafely()
            slots.release()
            released.countDown()
        }
    }
}
