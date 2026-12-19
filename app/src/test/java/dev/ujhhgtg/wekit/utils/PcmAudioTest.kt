package dev.ujhhgtg.wekit.utils

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Path

class PcmAudioTest {
    @TempDir lateinit var directory: Path

    private fun convert(samples: IntArray, rate: Int, channels: Int): IntArray {
        val input = directory.resolve("input.pcm").toFile()
        val output = directory.resolve("output.pcm").toFile()
        val bytes = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        samples.forEach { bytes.putShort(it.toShort()) }
        input.writeBytes(bytes.array())
        PcmAudio.normalize24kMono(input, output, rate, channels)
        val decoded = ByteBuffer.wrap(output.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        return IntArray(decoded.remaining() / 2) { decoded.short.toInt() }
    }

    @Test fun stereoDownmixPreservesSignedSamplesAndFrameCount() {
        assertArrayEquals(intArrayOf(0, -32768, 32767, 1500), convert(
            intArrayOf(1000, -1000, -32768, -32768, 32767, 32767, 1000, 2000), 24_000, 2))
    }

    @Test fun downsamplingAveragesSourceCoverage() {
        assertArrayEquals(intArrayOf(200, 600), convert(intArrayOf(100, 300, 500, 700), 48_000, 1))
    }

    @Test fun upsamplingInterpolatesAndHoldsTheLastFrame() {
        assertArrayEquals(intArrayOf(0, 2000, 4000, 6000, 6000), convert(intArrayOf(0, 3000, 6000), 16_000, 1))
    }

    @Test fun fractionalRateKeepsDurationAndConstantAmplitude() {
        val converted = convert(IntArray(441) { -32000 }, 44_100, 1)
        assertEquals(240, converted.size)
        assertArrayEquals(IntArray(240) { -32000 }, converted)
    }

    @Test fun rejectsTruncatedInterleavedFramesAndEmptyAudio() {
        assertThrows(IllegalArgumentException::class.java) { convert(intArrayOf(1, 2, 3), 24_000, 2) }
        assertThrows(IllegalArgumentException::class.java) { convert(intArrayOf(), 24_000, 1) }
    }
}
