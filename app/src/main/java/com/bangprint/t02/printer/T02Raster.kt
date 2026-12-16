package com.bangprint.t02.printer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.roundToInt

/**
 * 位图 → 384 点 1bpp 打印数据。
 *
 * 核心算法与 Phomemo 官方 App（libQYAI_SDK）保持一致：
 * 1. OpenCV BT.601 定点灰度 Y=(4899R+9617G+1868B+8192)>>14
 * 2. 纯白区域掩膜 → sigma=3 高斯模糊（19×19，BORDER_REFLECT_101）→ 与原图按掩膜混合
 * 3. 亮度 / 对比度 / 阈值可调
 * 4. 四种二值化：官方 JJN（除数 48）/ Floyd–Steinberg / Bayer 8×8 / 硬阈值
 * 5. 打包：像素 < 阈值判黑，逐行 MSB first，黑=1
 *
 * 纯计算部分（[binarize]）不依赖 Bitmap，可在 JVM 上单元测试。
 */
object T02Raster {

    const val WIDTH = T02Protocol.PRINT_WIDTH
    const val ROW_BYTES = T02Protocol.ROW_BYTES
    const val MAX_ROWS = T02Protocol.MAX_ROWS

    enum class DitherMode { APP_JJN, FLOYD_STEINBERG, BAYER, NONE }

    data class Settings(
        val dither: DitherMode = DitherMode.APP_JJN,
        val brightness: Int = 0,   // -100..100（正数更黑）
        val contrast: Int = 100,   // 50..250（100=原始）
        val threshold: Int = 129   // 0..255（阈值 / FS / Bayer 生效）
    )

    data class Result(
        /** 完整 GS v 0 光栅帧（含 8 字节头） */
        val data: ByteArray,
        /** 二值化后的黑白预览图 */
        val preview: Bitmap,
        val rows: Int
    ) {
        fun heightMm(): Int = (rows * 0.125f).roundToInt()
    }

    private val JJN = arrayOf(
        intArrayOf(0, 1, 7), intArrayOf(0, 2, 5),
        intArrayOf(1, -2, 3), intArrayOf(1, -1, 5), intArrayOf(1, 0, 7),
        intArrayOf(1, 1, 5), intArrayOf(1, 2, 3),
        intArrayOf(2, -2, 1), intArrayOf(2, -1, 3), intArrayOf(2, 0, 5),
        intArrayOf(2, 1, 3), intArrayOf(2, 2, 1)
    )

    /** 源图 → 缩放 384 宽 → 二值化 → 光栅帧 + 预览 */
    fun build(src: Bitmap, s: Settings): Result {
        var bmp = flatten(src)
        if (bmp.width != WIDTH) {
            val nh = maxOf(1, (bmp.height.toLong() * WIDTH / bmp.width).toInt())
            val scaled = Bitmap.createScaledBitmap(bmp, WIDTH, nh, true)
            if (scaled !== bmp) bmp.recycle()
            bmp = scaled
        }
        if (bmp.height > MAX_ROWS) {
            val cropped = Bitmap.createBitmap(bmp, 0, 0, WIDTH, MAX_ROWS)
            bmp.recycle()
            bmp = cropped
        }
        val h = bmp.height
        val px = IntArray(WIDTH * h)
        bmp.getPixels(px, 0, WIDTH, 0, 0, WIDTH, h)
        bmp.recycle()

        val packed = binarize(px, WIDTH, h, s)
        return Result(T02Protocol.rasterFrame(h, packed), preview(packed, h), h)
    }

    /**
     * 纯计算：ARGB 像素 → 1bpp 打包数据（宽必须 8 对齐）。
     * @param argb width*height 个像素，透明按白处理
     */
    fun binarize(argb: IntArray, width: Int, height: Int, s: Settings): ByteArray {
        require(width > 0 && height > 0 && argb.size == width * height)
        require(width % 8 == 0) { "宽度必须 8 对齐" }
        val n = width * height

        // 1. 灰度（BT.601 定点）+ 纯白标记
        val gray = IntArray(n)
        var hasWhite = false
        for (i in 0 until n) {
            val p = argb[i]
            if (((p ushr 24) and 0xFF) < 128) {
                gray[i] = 255
                hasWhite = true
                continue
            }
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            var y = (4899 * r + 9617 * g + 1868 * b + 8192) shr 14
            if (y > 255) y = 255
            gray[i] = y
            if (y >= 255) hasWhite = true
        }

        // 2. 纯白掩膜 + 高斯模糊（只有存在纯白像素时才需要）
        if (hasWhite) {
            val mask = FloatArray(n) { if (gray[it] >= 255) 1f else 0f }
            val blur = gaussianBlur(mask, width, height)
            for (i in 0 until n) {
                val v = gray[i]
                val tone = minOf(255, v * 255 / 250)
                var m = blur[i]
                if (m <= 0f) continue
                if (m > 1f) m = 1f
                gray[i] = (v * (1f - m) + tone * m).roundToInt().coerceIn(0, 255)
            }
        }

        // 3. 亮度（加法）
        val bright = s.brightness.coerceIn(-100, 100) * 255 / 100
        if (bright != 0) {
            for (i in 0 until n) gray[i] = (gray[i] + bright).coerceIn(0, 255)
        }

        // 4. 对比度（100=原始）
        if (s.contrast != 100) {
            val c = s.contrast.coerceIn(50, 250)
            val lut = IntArray(256) { v ->
                ((v - 128) * (c / 100f) + 128f).roundToInt().coerceIn(0, 255)
            }
            for (i in 0 until n) gray[i] = lut[gray[i]]
        }

        val th = s.threshold.coerceIn(0, 255)
        val mono = when (s.dither) {
            DitherMode.FLOYD_STEINBERG -> floydSteinberg(gray, width, height, th)
            DitherMode.BAYER -> bayer(gray, width, height, th)
            DitherMode.NONE -> ByteArray(n) { if (gray[it] < th) 1 else 0 }
            DitherMode.APP_JJN -> jjnDither(gray, width, height)
        }
        return pack(mono, width, height)
    }

    private fun flatten(src: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.WHITE)
        c.drawBitmap(src, 0f, 0f, null)
        return out
    }

    private fun gaussianBlur(src: FloatArray, w: Int, h: Int): FloatArray {
        val k = gaussianKernel(3f)
        val r = k.size / 2
        val tmp = FloatArray(w * h)
        val out = FloatArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var sum = 0f
                for (i in -r..r) sum += k[i + r] * src[row + reflect(x + i, w)]
                tmp[row + x] = sum
            }
        }
        for (x in 0 until w) {
            for (y in 0 until h) {
                var sum = 0f
                for (i in -r..r) sum += k[i + r] * tmp[reflect(y + i, h) * w + x]
                out[y * w + x] = sum
            }
        }
        return out
    }

    private fun gaussianKernel(sigma: Float): FloatArray {
        val ksize = ((sigma * 3f * 2f + 1f).roundToInt()) or 1
        val r = ksize / 2
        val k = FloatArray(ksize)
        var sum = 0f
        for (i in 0 until ksize) {
            val x = (i - r).toFloat()
            k[i] = kotlin.math.exp(-(x * x) / (2.0 * sigma * sigma)).toFloat()
            sum += k[i]
        }
        for (i in 0 until ksize) k[i] /= sum
        return k
    }

    /** OpenCV BORDER_REFLECT_101：fedcba|abcdefgh|hgfedcb */
    private fun reflect(i0: Int, n: Int): Int {
        if (n <= 1) return 0
        var i = i0
        while (i < 0 || i >= n) {
            i = if (i < 0) -i else 2 * (n - 1) - i
        }
        return i
    }

    /** 官方 JJN 误差扩散（除数 48，阈值 128）；返回 1=黑 / 0=白 */
    private fun jjnDither(gray: IntArray, w: Int, h: Int): ByteArray {
        val buf = gray.copyOf()
        val out = ByteArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val v = buf[row + x]
                val q = if (v >= 128) 255 else 0
                out[row + x] = if (q == 0) 1 else 0
                val err = v - q
                if (err == 0) continue
                for (e in JJN) {
                    val yy = y + e[0]
                    val xx = x + e[1]
                    if (yy < 0 || yy >= h || xx < 0 || xx >= w) continue
                    val d = err * e[2] / 48
                    val idx = yy * w + xx
                    buf[idx] = (buf[idx] + d).coerceIn(0, 255)
                }
            }
        }
        return out
    }

    /** Floyd–Steinberg 误差扩散（7/16、3/16、5/16、1/16） */
    private fun floydSteinberg(gray: IntArray, w: Int, h: Int, threshold: Int): ByteArray {
        val buf = FloatArray(gray.size) { gray[it].toFloat() }
        val out = ByteArray(gray.size)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                val old = buf[i]
                val nv = if (old < threshold) 0f else 255f
                out[i] = if (nv == 0f) 1 else 0
                val err = old - nv
                buf[i] = nv
                if (x + 1 < w) buf[i + 1] += err * 7f / 16f
                if (y + 1 < h) {
                    if (x > 0) buf[i + w - 1] += err * 3f / 16f
                    buf[i + w] += err * 5f / 16f
                    if (x + 1 < w) buf[i + w + 1] += err * 1f / 16f
                }
            }
        }
        return out
    }

    /** Bayer 8×8 有序抖动 */
    private fun bayer(gray: IntArray, w: Int, h: Int, threshold: Int): ByteArray {
        val matrix = intArrayOf(
            0, 32, 8, 40, 2, 34, 10, 42,
            48, 16, 56, 24, 50, 18, 58, 26,
            12, 44, 4, 36, 14, 46, 6, 38,
            60, 28, 52, 20, 62, 30, 54, 22,
            3, 35, 11, 43, 1, 33, 9, 41,
            51, 19, 59, 27, 49, 17, 57, 25,
            15, 47, 7, 39, 13, 45, 5, 37,
            63, 31, 55, 23, 61, 29, 53, 21
        )
        val out = ByteArray(gray.size)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                val adj = gray[i] + (matrix[(y and 7) * 8 + (x and 7)] - 32) * 4f
                out[i] = if (adj < threshold) 1 else 0
            }
        }
        return out
    }

    private fun pack(mono: ByteArray, w: Int, h: Int): ByteArray {
        val rowBytes = w / 8
        val out = ByteArray(rowBytes * h)
        for (y in 0 until h) {
            val base = y * rowBytes
            val src = y * w
            for (x in 0 until w) {
                if (mono[src + x] != 0.toByte()) {
                    out[base + (x shr 3)] = (out[base + (x shr 3)].toInt() or (0x80 shr (x and 7))).toByte()
                }
            }
        }
        return out
    }

    private fun preview(mono: ByteArray, h: Int): Bitmap {
        val px = IntArray(WIDTH * h)
        for (y in 0 until h) {
            for (x in 0 until WIDTH) {
                val bit = (mono[y * ROW_BYTES + (x shr 3)].toInt() shr (7 - (x and 7))) and 1
                px[y * WIDTH + x] = if (bit == 1) Color.BLACK else Color.WHITE
            }
        }
        return Bitmap.createBitmap(px, WIDTH, h, Bitmap.Config.ARGB_8888)
    }

    /** 内置测试图案（文字 + 渐变 + 棋盘格），用于开发者选项的打印测试 */
    fun testPatternBitmap(): Bitmap {
        val w = WIDTH
        val h = 300
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)

        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.BLACK
        p.style = Paint.Style.STROKE
        p.strokeWidth = 3f
        c.drawRect(6f, 6f, (w - 6).toFloat(), (h - 6).toFloat(), p)

        p.style = Paint.Style.FILL
        p.textSize = 34f
        p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        c.drawText("BangPrint T02", 20f, 56f, p)

        p.textSize = 20f
        p.typeface = Typeface.DEFAULT
        c.drawText("384 dots · 1bpp · JJN dither", 20f, 92f, p)
        c.drawText("空白光栅走纸 · 9mm", 20f, 124f, p)

        for (x in 20 until w - 20) {
            val v = 255 - (x - 20) * 255 / (w - 40)
            p.color = Color.rgb(v, v, v)
            c.drawRect(x.toFloat(), 146f, (x + 1).toFloat(), 196f, p)
        }
        p.color = Color.BLACK
        p.style = Paint.Style.STROKE
        c.drawRect(20f, 146f, (w - 20).toFloat(), 196f, p)
        p.style = Paint.Style.FILL

        for (y in 0 until 4) {
            for (x in 0 until 10) {
                if ((x + y) % 2 == 0) {
                    c.drawRect(
                        (20 + x * 16).toFloat(), (212 + y * 16).toFloat(),
                        (20 + x * 16 + 16).toFloat(), (212 + y * 16 + 16).toFloat(), p
                    )
                }
            }
        }

        p.textSize = 16f
        c.drawText("0123456789 ABC abc 中文测试", 200f, 268f, p)
        c.drawRoundRect(RectF(200f, 220f, 360f, 250f), 8f, 8f, p)
        return bmp
    }
}
