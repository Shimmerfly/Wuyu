package dev.ujhhgtg.wekit.features.items.voip

import java.nio.ByteBuffer

/** Converts cropped, padded YUV_420_888 decoder planes into an NV21 camera callback frame. */
object Yuv420Frames {
    data class Plane(val data: ByteBuffer, val rowStride: Int, val pixelStride: Int)

    fun nv21(planes: List<Plane>, left: Int, top: Int, width: Int, height: Int,
             outputWidth: Int, outputHeight: Int, rotation: Int = 0): ByteArray {
        require(planes.size == 3 && left >= 0 && top >= 0 && left % 2 == 0 && top % 2 == 0)
        require(width > 0 && height > 0 && width % 2 == 0 && height % 2 == 0)
        require(outputWidth in 2..1920 && outputHeight in 2..1920 && outputWidth % 2 == 0 && outputHeight % 2 == 0)
        require(rotation in setOf(0, 90, 180, 270)) { "Unsupported YUV rotation" }
        val result = ByteArray(outputWidth * outputHeight * 3 / 2)
        fun copy(plane: Plane, subsample: Int, destination: Int, step: Int) {
            require(plane.rowStride > 0 && plane.pixelStride > 0)
            val sourceWidth = width / subsample
            val sourceHeight = height / subsample
            val targetWidth = outputWidth / subsample
            val targetHeight = outputHeight / subsample
            val rotatedWidth = if (rotation == 90 || rotation == 270) sourceHeight else sourceWidth
            val rotatedHeight = if (rotation == 90 || rotation == 270) sourceWidth else sourceHeight
            val origin = plane.data.position().toLong() + (top / subsample).toLong() * plane.rowStride +
                (left / subsample).toLong() * plane.pixelStride
            val last = origin + (sourceHeight - 1L) * plane.rowStride + (sourceWidth - 1L) * plane.pixelStride
            require(origin >= 0 && last < plane.data.limit()) { "YUV plane is truncated" }
            for (y in 0 until targetHeight) {
                val ry = y.toLong() * rotatedHeight / targetHeight
                for (x in 0 until targetWidth) {
                    val rx = x.toLong() * rotatedWidth / targetWidth
                    val sx = when (rotation) { 90 -> ry; 180 -> sourceWidth - 1L - rx; 270 -> sourceWidth - 1L - ry; else -> rx }
                    val sy = when (rotation) { 90 -> sourceHeight - 1L - rx; 180 -> sourceHeight - 1L - ry; 270 -> rx; else -> ry }
                    val index = origin + sy * plane.rowStride + sx * plane.pixelStride
                    result[destination + (y * targetWidth + x) * step] = plane.data.get(index.toInt())
                }
            }
        }
        copy(planes[0], 1, 0, 1)
        copy(planes[2], 2, outputWidth * outputHeight, 2)
        copy(planes[1], 2, outputWidth * outputHeight + 1, 2)
        return result
    }
}
