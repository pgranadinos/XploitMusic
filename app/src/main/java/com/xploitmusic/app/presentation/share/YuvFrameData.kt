package com.xploitmusic.app.presentation.share

import java.nio.ByteBuffer

/** Strides reported by one plane of an encoder input image. */
internal data class YuvPlaneLayout(val rowStride: Int, val pixelStride: Int)

/**
 * A YUV420 frame converted from ARGB once and reused for every encoded frame.
 *
 * MediaCodec input images expose device specific strides, and semi-planar layouts (NV12/NV21)
 * share one buffer between U and V: V starts one byte after U. In that case the chroma is
 * written interleaved through the U plane only. Writing the V plane separately would overwrite
 * the Cb bytes with Cr values and tint the whole video green.
 *
 * Kept free of `android.*` types on purpose, so the chroma layout handling can be unit tested.
 */
internal class YuvFrameData private constructor(
    val width: Int,
    val height: Int,
    val yLayout: YuvPlaneLayout,
    val uLayout: YuvPlaneLayout,
    val vLayout: YuvPlaneLayout,
    val interleaved: Boolean,
    private val y: ByteArray,
    private val u: ByteArray,
    private val v: ByteArray,
    private val uv: ByteArray?
) {
    val chromaMode: String get() = if (interleaved) "interleaved" else "planar"

    fun matches(width: Int, height: Int, y: YuvPlaneLayout, u: YuvPlaneLayout, v: YuvPlaneLayout): Boolean =
        this.width == width &&
            this.height == height &&
            yLayout == y &&
            uLayout == u &&
            vLayout == v

    fun blit(yBuffer: ByteBuffer, uBuffer: ByteBuffer, vBuffer: ByteBuffer) {
        putPlane(yBuffer, y)
        val interleavedChroma = uv
        if (interleavedChroma != null) {
            putPlane(uBuffer, interleavedChroma)
        } else {
            putPlane(uBuffer, u)
            putPlane(vBuffer, v)
        }
    }

    private fun putPlane(buffer: ByteBuffer, data: ByteArray) {
        buffer.rewind()
        buffer.put(data, 0, minOf(data.size, buffer.remaining()))
    }

    companion object {
        /** BT.601 limited range conversion, chroma sampled at the top-left pixel of each 2x2 block. */
        fun build(
            argb: IntArray,
            width: Int,
            height: Int,
            yLayout: YuvPlaneLayout,
            uLayout: YuvPlaneLayout,
            vLayout: YuvPlaneLayout
        ): YuvFrameData {
            require(width > 0 && height > 0) { "Invalid frame size ${width}x$height" }
            require(argb.size >= width * height) { "ARGB buffer is smaller than ${width}x$height" }

            val interleaved = uLayout.pixelStride == 2 &&
                vLayout.pixelStride == 2 &&
                uLayout.rowStride == vLayout.rowStride

            val chromaRows = (height + 1) / 2
            val chromaCols = (width + 1) / 2

            val y = ByteArray(yLayout.rowStride * height)
            val u = if (interleaved) EMPTY else ByteArray(uLayout.rowStride * chromaRows)
            val v = if (interleaved) EMPTY else ByteArray(vLayout.rowStride * chromaRows)
            val uv = if (interleaved) ByteArray(uLayout.rowStride * chromaRows) else null

            for (row in 0 until height) {
                val yBase = row * yLayout.rowStride
                val isChromaRow = row % 2 == 0
                val chromaRowBase = (row / 2) * uLayout.rowStride
                for (col in 0 until width) {
                    val pixel = argb[row * width + col]
                    val r = (pixel shr 16) and 0xFF
                    val g = (pixel shr 8) and 0xFF
                    val b = pixel and 0xFF

                    val yValue = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).coerceIn(16, 235)
                    val yIndex = yBase + col * yLayout.pixelStride
                    if (yIndex in y.indices) y[yIndex] = yValue.toByte()

                    if (isChromaRow && col % 2 == 0) {
                        val uValue = (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).coerceIn(16, 240)
                        val vValue = (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).coerceIn(16, 240)
                        val chromaCol = col / 2

                        if (uv != null) {
                            val index = chromaRowBase + chromaCol * uLayout.pixelStride
                            if (index in uv.indices) uv[index] = uValue.toByte()
                            if (index + 1 in uv.indices) uv[index + 1] = vValue.toByte()
                        } else {
                            val uIndex = chromaRowBase + chromaCol * uLayout.pixelStride
                            val vIndex = (row / 2) * vLayout.rowStride + chromaCol * vLayout.pixelStride
                            if (uIndex in u.indices) u[uIndex] = uValue.toByte()
                            if (vIndex in v.indices) v[vIndex] = vValue.toByte()
                        }
                    }
                }
            }

            return YuvFrameData(
                width = width,
                height = height,
                yLayout = yLayout,
                uLayout = uLayout,
                vLayout = vLayout,
                interleaved = interleaved,
                y = y,
                u = u,
                v = v,
                uv = uv
            )
        }

        private val EMPTY = ByteArray(0)
    }
}
