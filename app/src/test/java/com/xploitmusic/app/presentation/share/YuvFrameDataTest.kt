package com.xploitmusic.app.presentation.share

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.nio.ByteBuffer

/**
 * The encoder input image is a semi-planar YUV420 buffer where U and V share memory, so the
 * chroma has to be written interleaved. These tests reproduce that layout and check the colors
 * survive the round trip (a wrong chroma write turns the video green).
 */
class YuvFrameDataTest {

    private val yLayout = YuvPlaneLayout(rowStride = 4, pixelStride = 1)
    private val uLayout = YuvPlaneLayout(rowStride = 4, pixelStride = 2)
    private val vLayout = YuvPlaneLayout(rowStride = 4, pixelStride = 2)

    private fun solidArgb(width: Int, height: Int, color: Int): IntArray =
        IntArray(width * height) { color }

    /** Same memory for both planes, as MediaCodec reports for NV12 input images. */
    private class Nv12Target(width: Int, height: Int) {
        val chroma = ByteArray(2 * ((width + 1) / 2) * ((height + 1) / 2))
        val y = ByteArray(width * height)
        val yBuffer: ByteBuffer = ByteBuffer.wrap(y)
        val uBuffer: ByteBuffer = ByteBuffer.wrap(chroma)
        val vBuffer: ByteBuffer = ByteBuffer.wrap(chroma)
    }

    private fun decode(y: ByteArray, chroma: ByteArray, width: Int, x: Int, yPos: Int): Triple<Int, Int, Int> {
        val yValue = (y[yPos * width + x].toInt() and 0xFF) - 16
        val chromaRowStride = (width + 1) / 2 * 2
        val index = (yPos / 2) * chromaRowStride + (x / 2) * 2
        val cb = (chroma[index].toInt() and 0xFF) - 128
        val cr = (chroma[index + 1].toInt() and 0xFF) - 128
        val r = (1.164 * yValue + 1.596 * cr).toInt().coerceIn(0, 255)
        val g = (1.164 * yValue - 0.392 * cb - 0.813 * cr).toInt().coerceIn(0, 255)
        val b = (1.164 * yValue + 2.017 * cb).toInt().coerceIn(0, 255)
        return Triple(r, g, b)
    }

    @Test
    fun `nv12 red frame keeps chroma blue difference low and red difference high`() {
        val frame = YuvFrameData.build(solidArgb(4, 4, 0xFFFF0000.toInt()), 4, 4, yLayout, uLayout, vLayout)
        val target = Nv12Target(4, 4)

        frame.blit(target.yBuffer, target.uBuffer, target.vBuffer)

        assertThat(frame.chromaMode).isEqualTo("interleaved")
        val cb = target.chroma[0].toInt() and 0xFF
        val cr = target.chroma[1].toInt() and 0xFF
        assertThat(cb).isIn(88..92)
        assertThat(cr).isIn(236..240)
        // Every chroma sample must carry both components: an unwritten Cr byte reads as 0.
        target.chroma.toList().forEach { assertThat(it.toInt() and 0xFF).isNotEqualTo(0) }
    }

    @Test
    fun `nv12 round trip keeps the original colors`() {
        val width = 4
        val height = 4
        // 2x2 uniform blocks so chroma subsampling does not mix colors.
        val colors = intArrayOf(
            0xFF2E7D32.toInt(), 0xFF2E7D32.toInt(), 0xFFC62828.toInt(), 0xFFC62828.toInt(),
            0xFF2E7D32.toInt(), 0xFF2E7D32.toInt(), 0xFFC62828.toInt(), 0xFFC62828.toInt(),
            0xFF1565C0.toInt(), 0xFF1565C0.toInt(), 0xFFF9A825.toInt(), 0xFFF9A825.toInt(),
            0xFF1565C0.toInt(), 0xFF1565C0.toInt(), 0xFFF9A825.toInt(), 0xFFF9A825.toInt()
        )
        val frame = YuvFrameData.build(colors, width, height, yLayout, uLayout, vLayout)
        val target = Nv12Target(width, height)

        frame.blit(target.yBuffer, target.uBuffer, target.vBuffer)

        for (row in 0 until height) {
            for (col in 0 until width) {
                val expected = colors[row * width + col]
                val (r, g, b) = decode(target.y, target.chroma, width, col, row)
                assertThat(kotlin.math.abs(r - ((expected shr 16) and 0xFF))).isAtMost(8)
                assertThat(kotlin.math.abs(g - ((expected shr 8) and 0xFF))).isAtMost(8)
                assertThat(kotlin.math.abs(b - (expected and 0xFF))).isAtMost(8)
            }
        }
    }

    @Test
    fun `planar layout writes both chroma planes`() {
        val planarU = YuvPlaneLayout(rowStride = 2, pixelStride = 1)
        val planarV = YuvPlaneLayout(rowStride = 2, pixelStride = 1)
        val frame = YuvFrameData.build(solidArgb(4, 4, 0xFF0000FF.toInt()), 4, 4, yLayout, planarU, planarV)
        val y = ByteArray(16)
        val u = ByteArray(4)
        val v = ByteArray(4)

        frame.blit(ByteBuffer.wrap(y), ByteBuffer.wrap(u), ByteBuffer.wrap(v))

        assertThat(frame.chromaMode).isEqualTo("planar")
        u.forEach { assertThat(it.toInt() and 0xFF).isIn(236..240) }
        v.forEach { assertThat(it.toInt() and 0xFF).isIn(106..114) }
    }

    @Test
    fun `row stride padding stays untouched`() {
        val paddedY = YuvPlaneLayout(rowStride = 8, pixelStride = 1)
        val frame = YuvFrameData.build(solidArgb(3, 3, 0xFF00FF00.toInt()), 3, 3, paddedY, uLayout, vLayout)
        val y = ByteArray(8 * 3)
        val chroma = ByteArray(2 * 4)

        frame.blit(ByteBuffer.wrap(y), ByteBuffer.wrap(chroma), ByteBuffer.wrap(chroma))

        for (row in 0 until 3) {
            for (col in 0 until 3) {
                assertThat(y[row * 8 + col].toInt() and 0xFF).isEqualTo(144)
            }
            for (padding in 3 until 8) {
                assertThat(y[row * 8 + padding].toInt()).isEqualTo(0)
            }
        }
    }

    @Test
    fun `matches detects a layout change`() {
        val frame = YuvFrameData.build(solidArgb(4, 4, 0xFF000000.toInt()), 4, 4, yLayout, uLayout, vLayout)

        assertThat(frame.matches(4, 4, yLayout, uLayout, vLayout)).isTrue()
        assertThat(frame.matches(4, 4, YuvPlaneLayout(8, 1), uLayout, vLayout)).isFalse()
        assertThat(frame.matches(4, 4, yLayout, YuvPlaneLayout(4, 1), vLayout)).isFalse()
        assertThat(frame.matches(8, 4, yLayout, uLayout, vLayout)).isFalse()
    }
}
