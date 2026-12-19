package dev.ujhhgtg.wekit.features.items.voip

import java.nio.ByteBuffer
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class Yuv420FramesTest {
    @Test fun paddedAndInterleavedPlanesAreCroppedWithoutChangingBufferPositions() {
        val y = ByteBuffer.wrap(byteArrayOf(99, 1, 2, 3, 4, 88, 5, 6, 7, 8, 88, 9, 10, 11, 12, 88, 13, 14, 15, 16, 88))
        y.position(1)
        val u = ByteBuffer.wrap(byteArrayOf(21, 99, 22, 99, 23, 99, 24))
        val v = ByteBuffer.wrap(byteArrayOf(31, 99, 32, 99, 33, 99, 34))
        val planes = listOf(Yuv420Frames.Plane(y, 5, 1), Yuv420Frames.Plane(u, 4, 2), Yuv420Frames.Plane(v, 4, 2))
        assertArrayEquals(byteArrayOf(11, 12, 15, 16, 34, 24), Yuv420Frames.nv21(planes, 2, 2, 2, 2, 2, 2))
        assertEquals(1, y.position()); assertEquals(0, u.position()); assertEquals(0, v.position())
    }
    @Test fun scalingUsesCorrespondingLumaAndChromaSamples() {
        val planes = listOf(Yuv420Frames.Plane(ByteBuffer.wrap(ByteArray(16) { it.toByte() }), 4, 1),
            Yuv420Frames.Plane(ByteBuffer.wrap(byteArrayOf(21, 22, 23, 24)), 2, 1),
            Yuv420Frames.Plane(ByteBuffer.wrap(byteArrayOf(31, 32, 33, 34)), 2, 1))
        assertArrayEquals(byteArrayOf(0, 2, 8, 10, 31, 21), Yuv420Frames.nv21(planes, 0, 0, 4, 4, 2, 2))
    }
    @Test fun truncatedOrOddCropDoesNotReadOutsidePlanes() {
        val plane = Yuv420Frames.Plane(ByteBuffer.wrap(byteArrayOf(1)), 2, 1)
        assertThrows(IllegalArgumentException::class.java) { Yuv420Frames.nv21(List(3) { plane }, 0, 0, 2, 2, 2, 2) }
        assertThrows(IllegalArgumentException::class.java) { Yuv420Frames.nv21(List(3) { plane }, 1, 0, 2, 2, 2, 2) }
    }
    @Test fun quarterTurnsRotateBothLumaAndChromaWithoutSwappingUvOrder() {
        val planes = listOf(Yuv420Frames.Plane(ByteBuffer.wrap(byteArrayOf(1,2,3,4,5,6,7,8)), 4, 1),
            Yuv420Frames.Plane(ByteBuffer.wrap(byteArrayOf(21,22)), 2, 1),
            Yuv420Frames.Plane(ByteBuffer.wrap(byteArrayOf(31,32)), 2, 1))
        assertArrayEquals(byteArrayOf(5,1,6,2,7,3,8,4,31,21,32,22), Yuv420Frames.nv21(planes,0,0,4,2,2,4,90))
        assertArrayEquals(byteArrayOf(8,7,6,5,4,3,2,1,32,22,31,21), Yuv420Frames.nv21(planes,0,0,4,2,4,2,180))
        assertArrayEquals(byteArrayOf(4,8,3,7,2,6,1,5,32,22,31,21), Yuv420Frames.nv21(planes,0,0,4,2,2,4,270))
        assertThrows(IllegalArgumentException::class.java) { Yuv420Frames.nv21(planes,0,0,4,2,4,2,45) }
        assertEquals(0, planes[0].data.position())
    }
}
