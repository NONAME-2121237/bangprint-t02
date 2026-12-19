package com.bangprint.t02.printer

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 图像二值化与 1bpp 打包验证（纯计算，不需要 Android 运行时）。 */
class T02RasterTest {

    private val width = T02Protocol.PRINT_WIDTH
    private val rowBytes = T02Protocol.ROW_BYTES

    @Test
    fun `全白输出全零`() {
        val argb = IntArray(width * 16) { 0xFFFFFFFF.toInt() }
        val bits = T02Raster.binarize(argb, width, 16, T02Raster.Settings(dither = T02Raster.DitherMode.NONE))
        assertEquals(rowBytes * 16, bits.size)
        assertTrue(bits.all { it.toInt() == 0 })
    }

    @Test
    fun `全黑输出全FF`() {
        val argb = IntArray(width * 16) { 0xFF000000.toInt() }
        val bits = T02Raster.binarize(argb, width, 16, T02Raster.Settings(dither = T02Raster.DitherMode.NONE))
        assertTrue(bits.all { (it.toInt() and 0xFF) == 0xFF })
    }

    @Test
    fun `阈值分界`() {
        // 第一行灰 100（< 129 黑），第二行灰 200（≥ 129 白）
        val argb = IntArray(width * 2) { i ->
            if (i < width) 0xFF646464.toInt() else 0xFFC8C8C8.toInt()
        }
        val bits = T02Raster.binarize(argb, width, 2, T02Raster.Settings(dither = T02Raster.DitherMode.NONE))
        assertTrue(bits.copyOfRange(0, rowBytes).all { (it.toInt() and 0xFF) == 0xFF })
        assertTrue(bits.copyOfRange(rowBytes, 2 * rowBytes).all { it.toInt() == 0 })
    }

    @Test
    fun `MSB在前黑等于1`() {
        val first = IntArray(8) { if (it == 0) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        val bits = T02Raster.binarize(first, 8, 1, T02Raster.Settings(dither = T02Raster.DitherMode.NONE))
        assertEquals(0x80, bits[0].toInt() and 0xFF)

        val last = IntArray(8) { if (it == 7) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        val bits2 = T02Raster.binarize(last, 8, 1, T02Raster.Settings(dither = T02Raster.DitherMode.NONE))
        assertEquals(0x01, bits2[0].toInt() and 0xFF)
    }

    @Test
    fun `透明像素按白处理`() {
        val argb = IntArray(8) { 0x00000000 }
        val bits = T02Raster.binarize(argb, 8, 1, T02Raster.Settings(dither = T02Raster.DitherMode.NONE))
        assertEquals(0, bits[0].toInt())
    }

    @Test
    fun `亮度调整生效`() {
        val gray = IntArray(8) { 0xFF808080.toInt() }
        val dark = T02Raster.binarize(
            gray, 8, 1,
            T02Raster.Settings(dither = T02Raster.DitherMode.NONE, brightness = -50)
        )
        assertEquals(0xFF, dark[0].toInt() and 0xFF)
        val light = T02Raster.binarize(
            gray, 8, 1,
            T02Raster.Settings(dither = T02Raster.DitherMode.NONE, brightness = 50)
        )
        assertEquals(0x00, light[0].toInt() and 0xFF)
    }

    @Test
    fun `FloydSteinberg 确定性且保留密度`() {
        val w = 384
        val h = 64
        val argb = IntArray(w * h) { i ->
            val g = ((i * 255L) / (w * h)).toInt()
            0xFF000000.toInt() or (g shl 16) or (g shl 8) or g
        }
        val settings = T02Raster.Settings(dither = T02Raster.DitherMode.FLOYD_STEINBERG)
        val a = T02Raster.binarize(argb, w, h, settings)
        val b = T02Raster.binarize(argb, w, h, settings)
        assertArrayEquals("抖动应确定", a, b)

        val black = a.sumOf { Integer.bitCount(it.toInt() and 0xFF) }
        val ratio = black.toDouble() / (w * h)
        assertTrue("黑点比例 $ratio 应接近 0.5", Math.abs(ratio - 0.5) < 0.12)
    }

    @Test
    fun `JJN 与 Bayer 输出非空`() {
        val w = 384
        val h = 32
        val argb = IntArray(w * h) { i ->
            val g = ((i * 255L) / (w * h)).toInt()
            0xFF000000.toInt() or (g shl 16) or (g shl 8) or g
        }
        val jjn = T02Raster.binarize(argb, w, h, T02Raster.Settings(dither = T02Raster.DitherMode.APP_JJN))
        val bayer = T02Raster.binarize(argb, w, h, T02Raster.Settings(dither = T02Raster.DitherMode.BAYER))
        assertEquals(rowBytes * h, jjn.size)
        assertEquals(rowBytes * h, bayer.size)
        assertTrue(jjn.any { it.toInt() != 0 })
        assertTrue(bayer.any { it.toInt() != 0 })
    }

    @Test
    fun `分片按128行切分且数据完整`() {
        val rows = 300
        val packed = ByteArray(rowBytes * rows) { (it % 251).toByte() }
        val slices = T02Raster.slicePacked(packed, rows)

        assertEquals(3, slices.size)
        assertEquals(T02Protocol.SLICE_ROWS, slices[0].rows)
        assertEquals(T02Protocol.SLICE_ROWS, slices[1].rows)
        assertEquals(rows - 2 * T02Protocol.SLICE_ROWS, slices[2].rows)

        val joined = ByteArray(packed.size)
        var offset = 0
        slices.forEach { slice ->
            System.arraycopy(slice.packed, 0, joined, offset, slice.packed.size)
            offset += slice.packed.size
        }
        assertArrayEquals(packed, joined)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `宽度非8对齐拒绝`() {
        T02Raster.binarize(IntArray(100), 100, 1, T02Raster.Settings())
    }
}
