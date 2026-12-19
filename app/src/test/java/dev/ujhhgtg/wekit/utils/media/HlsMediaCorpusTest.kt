package dev.ujhhgtg.wekit.utils.media

import java.io.File
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/** Optional real TS/fMP4 corpus, served locally by the desktop verification runner. */
class HlsMediaCorpusTest {
    @Test fun assemblesRealMediaSegmentsForIndependentDecoderVerification() {
        val manifest = System.getenv("WEKIT_HLS_CORPUS")
        assumeTrue(manifest != null, "No HLS media corpus supplied")
        val file = File(manifest!!)
        for (line in file.readLines().filter { it.isNotBlank() }) {
            val (name, address) = line.split('\t')
            require(name.matches(Regex("[a-z0-9_-]+")))
            val out = File(file.parentFile, "assembled/$name").apply { mkdirs() }
            HlsVideoSource(address).use { reader ->
                assertTrue(reader.open())
                var first: ByteArray? = null
                repeat(3) { index ->
                    val part = reader.next()
                    assertEquals(index.toLong(), part.sequence)
                    assertEquals(1_000_000L, part.durationUs)
                    File(out, "$index.media").writeBytes(part.bytes)
                    if (index == 0) first = part.bytes
                }
                assertArrayEquals(first, reader.next().bytes)
            }
        }
    }
}
