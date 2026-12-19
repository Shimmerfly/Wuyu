package dev.ujhhgtg.wekit.features.items.voip

import java.nio.ByteBuffer
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class I420CallPreviewTest {
    private fun sample(y: Int = 80, u: Int = 128, v: Int = 128) =
        ByteBuffer.wrap(byteArrayOf(y.toByte(), y.toByte(), y.toByte(), y.toByte(), u.toByte(), v.toByte()))

    @Test fun ignoresOwnCameraScreenSharesAndUnidentifiedAccount() {
        val preview = I420CallPreview("self")
        preview.offer("self", false, sample(), 2, 2, 1000)
        preview.offer("peer", true, sample(), 2, 2, 1000)
        preview.offer("", false, sample(), 2, 2, 1000)
        assertNull(preview.frame(1000))
        val noAccount = I420CallPreview("")
        noAccount.offer("peer", false, sample(), 2, 2, 1000)
        assertNull(noAccount.frame(1000))
    }

    @Test fun samplesFiveTimesPerSecondAndChangesPeerOnlyAfterSilence() {
        val preview = I420CallPreview("self")
        preview.offer("a", false, sample(10), 2, 2, 1000)
        val first = preview.frame(1000)
        preview.offer("a", false, sample(20), 2, 2, 1199)
        assertSame(first, preview.frame(1199))
        preview.offer("a", false, sample(20), 2, 2, 1200)
        assertEquals(20, preview.frame(1200)!!.data[0].toInt())
        preview.offer("b", false, sample(30), 2, 2, 4199)
        assertNull(preview.frame(4199))
        preview.offer("b", false, sample(30), 2, 2, 4200)
        assertEquals("b", preview.frame(4200)!!.peer)
    }

    @Test fun staleAndBackwardClockSamplesDoNotDisplay() {
        val preview = I420CallPreview("self")
        preview.offer("a", false, sample(), 2, 2, 1000)
        assertNotNull(preview.frame(2499))
        assertNull(preview.frame(2500))
        assertNull(preview.frame(999))
    }

    @Test fun capturesOnlyRemainingRangeAndDoesNotRetainRecycledNativeBuffer() {
        val input = ByteBuffer.allocateDirect(12)
        input.position(3)
        input.put(byteArrayOf(1, 2, 3, 4, 80, 90))
        input.position(3); input.limit(9)
        val preview = I420CallPreview("self")
        preview.offer("a", false, input.asReadOnlyBuffer(), 2, 2, 1000)
        input.put(3, 99)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 80, 90), preview.frame(1000)!!.data)
        assertEquals(3, input.position())
        assertEquals(9, input.limit())
    }

    @Test fun scalesLumaAndChromaTogetherIntoABoundedCopy() {
        val ySize = 640 * 480
        val data = ByteArray(ySize * 3 / 2) { i ->
            when { i < ySize -> (i % 251).toByte(); i < ySize * 5 / 4 -> 90; else -> 170.toByte() }
        }
        val preview = I420CallPreview("self")
        preview.offer("a", false, ByteBuffer.wrap(data), 640, 480, 1000)
        val frame = preview.frame(1000)!!
        assertEquals(320, frame.width); assertEquals(240, frame.height)
        assertEquals(115200, frame.data.size)
        assertEquals(data[1282], frame.data[321])
        assertEquals(90.toByte(), frame.data[76800])
        assertEquals(170.toByte(), frame.data[96000])
    }

    @Test fun invalidDimensionsOrShortPlanesAreRejectedBeforeSampling() {
        val preview = I420CallPreview("self")
        preview.offer("a", false, sample(), 3, 2, 1000)
        preview.offer("a", false, sample(), -2, 2, 1000)
        preview.offer("a", false, sample(), 8192, 8192, 1000)
        preview.offer("a", false, ByteBuffer.allocate(5), 2, 2, 1000)
        assertNull(preview.frame(1000))
    }

    @Test fun fullRangeColorVectorsPreserveUvOrderAndClamp() {
        fun color(y: Int, u: Int, v: Int): Int {
            val preview = I420CallPreview("self")
            preview.offer("a", false, sample(y, u, v), 2, 2, 1000)
            return preview.frame(1000)!!.argb()[0]
        }
        assertEquals(0xff817f81.toInt(), color(128, 128, 128))
        assertEquals(0xffaf0000.toInt(), color(0, 0, 255))
        assertEquals(0xff007eff.toInt(), color(80, 255, 0))
        assertEquals(0xfffffeff.toInt(), color(255, 128, 128))
    }

    @Test fun closeDiscardsLastFrameAndFutureDecoderCallbacks() {
        val preview = I420CallPreview("self")
        preview.offer("a", false, sample(), 2, 2, 1000)
        preview.close()
        preview.offer("b", false, sample(), 2, 2, 5000)
        assertNull(preview.frame(1000)); assertNull(preview.frame(5000))
    }
}
