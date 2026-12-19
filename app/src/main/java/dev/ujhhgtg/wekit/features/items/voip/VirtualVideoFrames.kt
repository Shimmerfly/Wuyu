package dev.ujhhgtg.wekit.features.items.voip

import android.graphics.ImageFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaDataSource
import android.os.SystemClock
import dev.ujhhgtg.wekit.utils.WeLogger
import dev.ujhhgtg.wekit.utils.media.HttpRangeReader
import dev.ujhhgtg.wekit.utils.media.HlsVideoSource
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** One bounded decoder per active camera, publishing at most one immutable frame. */
class VirtualVideoFrames(val source: String, val width: Int, val height: Int,
                         val network: Boolean = false) : AutoCloseable {
    companion object {
        // Native extractor calls may finish only at the network timeout. Cancelled old sources
        // must not grow an unbounded collection of decoder threads while the user switches files.
        private val decoders = ThreadPoolExecutor(2, 2, 10, TimeUnit.SECONDS, ArrayBlockingQueue(4),
            { task -> Thread(task, "Wuyu-VideoFrames").apply { isDaemon = true } }).apply {
            allowCoreThreadTimeOut(true)
        }
    }
    private val stopped = AtomicBoolean()
    @Volatile private var remote: HttpRangeReader? = null
    @Volatile private var hls: HlsVideoSource? = null
    @Volatile private var latest: ByteArray? = null
    @Volatile private var latestAt = 0L
    @Volatile var status: String = "视频解码准备中"
        private set
    private val worker = decoders.submit(::decode)

    fun fill(target: ByteArray): Boolean {
        val count = width * height
        require(target.size >= count * 3 / 2)
        val frame = latest
        if (frame != null && SystemClock.elapsedRealtime() - latestAt <= 10_000) {
            frame.copyInto(target)
            if (target.size > frame.size) target.fill(0, frame.size)
            return true
        }
        if (frame != null) status = "视频帧超过10秒未更新；输出黑帧"
        // Do not forward a real camera frame while the selected file is loading or has failed.
        target.fill(16, 0, count)
        target.fill(128.toByte(), count)
        return false
    }

    override fun close() {
        stopped.set(true)
        remote?.cancel()
        hls?.cancel()
        worker.cancel(true)
        decoders.purge()
        latest = null
    }

    private fun decode() {
        if (stopped.get()) return
        try {
            if (network) {
                val sourceReader = HlsVideoSource(source)
                hls = sourceReader
                if (stopped.get()) return
                if (sourceReader.open()) {
                    decodeHls(sourceReader)
                    return
                }
                sourceReader.close(); hls = null
            }
            val extractor = MediaExtractor()
            try {
                if (network) {
                    val reader = HttpRangeReader(source)
                    remote = reader
                    if (stopped.get()) { reader.close(); return }
                    // Establish size/range support on this decoder worker, never the camera/UI thread.
                    check(reader.readAt(0, ByteArray(1), 0, 1) == 1) { "网络视频为空" }
                    extractor.setDataSource(object : MediaDataSource() {
                        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int) =
                            reader.readAt(position, buffer, offset, size)
                        override fun getSize() = reader.length
                        override fun close() = reader.close()
                    })
                } else extractor.setDataSource(source)
                decodeExtractor(extractor, loop = true)
            } finally { extractor.release() }
        } catch (error: Exception) {
            if (!stopped.get()) {
                status = "外发解码失败：${error.javaClass.simpleName}；输出黑帧"
                latest = null
                if (network) WeLogger.w("VirtualVideoFrames", "Network video decode failed: ${error.javaClass.simpleName}")
                else WeLogger.e("VirtualVideoFrames", "Video decode failed", error)
            }
        } finally {
            remote?.close(); remote = null
            hls?.close(); hls = null
            latest = null
        }
    }

    private fun decodeHls(reader: HlsVideoSource) {
        var scheduled = SystemClock.elapsedRealtime()
        while (!stopped.get()) {
            status = "正在读取 HLS 视频分片"
            val part = reader.next()
            if (stopped.get()) return
            // A new extractor/codec per segment also handles discontinuities and codec changes.
            // fMP4 initialization bytes are prepended by the source; TS segments stand alone.
            val extractor = MediaExtractor()
            scheduled = maxOf(scheduled, SystemClock.elapsedRealtime())
            try {
                extractor.setDataSource(object : MediaDataSource() {
                    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                        require(position >= 0 && offset >= 0 && size >= 0 && offset <= buffer.size - size)
                        if (stopped.get()) throw java.io.IOException("HLS decoder cancelled")
                        if (size == 0) return 0
                        if (position >= part.bytes.size) return -1
                        val count = minOf(size, part.bytes.size - position.toInt())
                        part.bytes.copyInto(buffer, offset, position.toInt(), position.toInt() + count)
                        return count
                    }
                    override fun getSize() = part.bytes.size.toLong()
                    override fun close() = Unit
                })
                decodeExtractor(extractor, loop = false, startMillis = scheduled)
            } finally { extractor.release() }
            scheduled += part.durationUs / 1000
            while (!stopped.get() && SystemClock.elapsedRealtime() < scheduled) {
                Thread.sleep(minOf(100, scheduled - SystemClock.elapsedRealtime()).coerceAtLeast(1))
            }
        }
    }

    private fun decodeExtractor(extractor: MediaExtractor, loop: Boolean, startMillis: Long? = null) {
        var codec: MediaCodec? = null
        try {
            if (stopped.get()) return
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            } ?: error("视频没有可解码轨道")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val rotation = if (format.containsKey(MediaFormat.KEY_ROTATION))
                ((format.getInteger(MediaFormat.KEY_ROTATION) % 360) + 360) % 360 else 0
            require(rotation in setOf(0, 90, 180, 270)) { "视频旋转元数据不支持" }
            require(format.getInteger(MediaFormat.KEY_WIDTH) in 2..4096 &&
                format.getInteger(MediaFormat.KEY_HEIGHT) in 2..4096) { "视频尺寸超过 4096" }
            val decoder = MediaCodec.createDecoderByType(checkNotNull(format.getString(MediaFormat.KEY_MIME)))
            codec = decoder
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            // Apply rotation once to both luma and chroma; byte-buffer decoders do not
            // consistently apply the Surface-only rotation setting across Android codecs.
            format.setInteger(MediaFormat.KEY_ROTATION, 0)
            decoder.configure(format, null, null, 0)
            decoder.start()
            val info = MediaCodec.BufferInfo()
            var inputEnded = false
            var firstPts = -1L
            var started = 0L
            var published = false
            var lastProgress = SystemClock.elapsedRealtime()
            while (!stopped.get()) {
                if (!inputEnded) {
                    val index = decoder.dequeueInputBuffer(10_000)
                    if (index >= 0) {
                        val input = checkNotNull(decoder.getInputBuffer(index))
                        val size = extractor.readSampleData(input, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEnded = true
                        } else {
                            decoder.queueInputBuffer(index, 0, size, extractor.sampleTime.coerceAtLeast(0), 0)
                            extractor.advance()
                        }
                    }
                }
                val index = decoder.dequeueOutputBuffer(info, 10_000)
                check(SystemClock.elapsedRealtime() - lastProgress < 30_000) { "视频解码器超过30秒无输出" }
                if (index < 0) continue
                try {
                    if (info.size > 0) {
                        val image = decoder.getOutputImage(index) ?: error("解码器不提供 YUV 图像")
                        val frame = try {
                            require(image.format == ImageFormat.YUV_420_888)
                            val crop = image.cropRect
                            Yuv420Frames.nv21(image.planes.map { Yuv420Frames.Plane(it.buffer, it.rowStride, it.pixelStride) },
                                crop.left, crop.top, crop.width(), crop.height(), width, height, rotation)
                        } finally { image.close() }
                        if (firstPts < 0) { firstPts = info.presentationTimeUs; started = startMillis ?: SystemClock.elapsedRealtime() }
                        val delay = started + (info.presentationTimeUs - firstPts) / 1000 - SystemClock.elapsedRealtime()
                        require(delay <= 10_000) { "视频时间戳间隔异常" }
                        if (delay > 0) Thread.sleep(delay)
                        if (stopped.get()) break
                        latestAt = SystemClock.elapsedRealtime()
                        lastProgress = latestAt
                        latest = frame
                        published = true
                        status = "${if (hls != null) "HLS 视频" else if (network) "网络视频" else "本地视频"}外发帧已替换：$width × $height"
                    }
                } finally { decoder.releaseOutputBuffer(index, false) }
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                    check(published) { "视频未解码出任何帧" }
                    if (!loop) break
                    if (network && remote?.length == -1L) {
                        status = "网络视频已结束；输出黑帧"
                        break
                    }
                    extractor.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                    decoder.flush()
                    inputEnded = false; firstPts = -1; published = false
                    lastProgress = SystemClock.elapsedRealtime()
                }
            }
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
        }
    }
}
