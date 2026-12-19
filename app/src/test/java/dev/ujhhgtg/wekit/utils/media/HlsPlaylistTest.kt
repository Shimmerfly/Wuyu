package dev.ujhhgtg.wekit.utils.media

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class HlsPlaylistTest {
    private val base = HlsPlaylist.uri("https://media.example/path/list.m3u8?token=abc")

    @Test fun parsesMasterQuotedCommasAndRelativeUris() {
        val result = HlsPlaylist.parse("""
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360,CODECS="avc1.42001e,mp4a.40.2"
            low/index.m3u8?token=other
            #EXT-X-STREAM-INF:BANDWIDTH=3000000,RESOLUTION=1280x720
            /high.m3u8
        """.trimIndent(), base)
        assertEquals(2, result.variants.size)
        assertEquals("https://media.example/path/low/index.m3u8?token=other", result.variants[0].uri.toString())
        assertEquals(1280L * 720, result.variants[1].pixels)
        assertTrue(result.segments.isEmpty())
    }

    @Test fun preservesRangesSequencesMapsAndEncryptionTransitions() {
        val result = HlsPlaylist.parse("""
            #EXTM3U
            #EXT-X-TARGETDURATION:8
            #EXT-X-MEDIA-SEQUENCE:9223372036854775805
            #EXT-X-KEY:METHOD=AES-128,URI="key.bin",IV=0x1234
            #EXT-X-MAP:URI="all.mp4",BYTERANGE="100@10"
            #EXTINF:2.500001,first
            #EXT-X-BYTERANGE:512@110
            all.mp4
            #EXT-X-KEY:METHOD=NONE
            #EXT-X-DISCONTINUITY
            #EXTINF:3,
            #EXT-X-BYTERANGE:256
            all.mp4
            #EXT-X-ENDLIST
        """.trimIndent(), base)
        assertEquals(9223372036854775805, result.segments[0].sequence)
        assertEquals(9223372036854775806, result.segments[1].sequence)
        assertEquals(2_500_001, result.segments[0].durationUs)
        assertEquals(HlsPlaylist.Range(622, 256), result.segments[1].media.range)
        assertNull(result.segments[1].media.key)
        assertEquals("0x1234", result.segments[1].init!!.key!!.iv)
        assertTrue(result.ended)
    }

    @Test fun rejectsTruncationAmbiguityAndUnsupportedEncryption() {
        val prefix = "#EXTM3U\n#EXT-X-TARGETDURATION:4\n"
        for (body in listOf(
            "#EXTINF:4,", "#EXTINF:4,\n#EXTINF:3,\na.ts", "a.ts",
            "#EXTINF:4,\n#EXT-X-BYTERANGE:10\na.ts",
            "#EXT-X-KEY:METHOD=SAMPLE-AES,URI=key\n#EXTINF:4,\na.ts",
            "#EXT-X-KEY:METHOD=AES-128,URI=key\n#EXT-X-MAP:URI=init\n#EXTINF:4,\na.m4s",
            "#EXT-X-STREAM-INF:BANDWIDTH=1,BANDWIDTH=2\nv.m3u8",
            "#EXT-X-SKIP:SKIPPED-SEGMENTS=2\n#EXTINF:4,\na.ts",
            "#EXTINF:4,\n#EXT-X-GAP\na.ts", "#EXTINF:NaN,\na.ts",
            "#EXTINF:4,\nfile:///local/file", "#EXTINF:4,\nhttps://user:pass@host/video",
            "#EXTINF:4,\na.ts\n#EXT-X-ENDLIST\n#EXTINF:4,\nb.ts",
            "#EXT-X-STREAM-INF:BANDWIDTH=1,RESOLUTION=999999999999x3\nv.m3u8"
        )) assertThrows(Exception::class.java, { HlsPlaylist.parse(prefix + body, base) }, body)
    }

    @Test fun rejectsNumericOverflowAndChangedImplicitRangeResource() {
        for (text in listOf(
            "#EXT-X-MEDIA-SEQUENCE:9223372036854775807\n#EXTINF:1,\na.ts\n#EXTINF:1,\nb.ts",
            "#EXTINF:1,\n#EXT-X-BYTERANGE:100@9223372036854775800\na.ts",
            "#EXTINF:1,\n#EXT-X-BYTERANGE:100@0\na.ts\n#EXTINF:1,\n#EXT-X-BYTERANGE:100\nb.ts"
        )) assertThrows(Exception::class.java) {
            HlsPlaylist.parse("#EXTM3U\n#EXT-X-TARGETDURATION:4\n$text", base)
        }
    }
}
