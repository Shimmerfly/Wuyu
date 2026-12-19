package dev.ujhhgtg.wekit.utils

import java.io.File
import kotlin.math.min
import kotlin.math.roundToInt

/** Streaming PCM16 downmix and sample-rate conversion; never interpret stereo as mono. */
object PcmAudio {
    fun normalize24kMono(source: File, target: File, sampleRate: Int, channels: Int) {
        require(sampleRate in 4_000..384_000 && channels in 1..32) { "不支持的 PCM 格式" }
        val frameSize = channels * 2
        require(source.length() > 0 && source.length() % frameSize == 0L) { "PCM 数据为空或不完整" }
        val frames = source.length() / frameSize
        val ratio = sampleRate / 24_000.0
        val outputFrames = (frames * 24_000L + sampleRate - 1) / sampleRate
        source.inputStream().buffered().use { input ->
            target.outputStream().buffered().use { output ->
                fun readFrame(): Double {
                    var sum = 0L
                    repeat(channels) {
                        val low = input.read()
                        val high = input.read()
                        check(low >= 0 && high >= 0) { "PCM 文件提前结束" }
                        sum += ((high shl 8) or low).toShort().toLong()
                    }
                    return sum.toDouble() / channels
                }
                var index = 0L
                var current = readFrame()
                var next = if (frames > 1) readFrame() else current
                fun advance() {
                    current = next
                    index++
                    next = if (index + 1 < frames) readFrame() else current
                }
                for (i in 0 until outputFrames) {
                    check(!Thread.currentThread().isInterrupted) { "音频转换已中止" }
                    val position = i * ratio
                    while (index + 1 <= position && index + 1 < frames) advance()
                    val sample = if (ratio <= 1.0) {
                        current + (next - current) * (position - index).coerceIn(0.0, 1.0)
                    } else {
                        // Integrate the covered source frames to suppress downsampling aliases.
                        val end = min((i + 1) * ratio, frames.toDouble())
                        var cursor = position
                        var weighted = 0.0
                        while (cursor < end) {
                            val stop = min(end, index + 1.0)
                            weighted += current * (stop - cursor)
                            cursor = stop
                            if (cursor < end && index + 1 < frames) advance()
                        }
                        weighted / (end - position)
                    }
                    val value = sample.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    output.write(value and 0xff)
                    output.write((value shr 8) and 0xff)
                }
            }
        }
    }
}
