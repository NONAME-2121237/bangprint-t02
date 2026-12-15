package com.bangprint.t02;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;

/**
 * 位图 -> 384 点 1bpp 光栅（Phomemo T02 / GS v 0）。
 *
 * 算法与 Phomemo App 的 libQYAI_SDK 保持一致：
 *   1. OpenCV BT.601 定点灰度 Y=(4899R+9617G+1868B+8192)>>14
 *   2. 白点 LUT：min(255, v*255/250)
 *   3. 纯白区域掩膜 -> sigma=3 高斯模糊(19x19, REFLECT_101) -> 与原图按掩膜混合
 *   4. Jarvis-Judice-Ninke 误差扩散（除数 48，阈值 128）
 *   5. 打包：像素 < 129 判黑，逐行 MSB first，1=黑
 */
public final class Raster {

    public static final int WIDTH = 384;
    public static final int ROW_BYTES = (WIDTH + 7) / 8;
    /** 单次任务最大行数，防止一份超长图把打印机缓冲区灌爆 */
    public static final int MAX_ROWS = 4000;

    private static final int[][] JJN = {
            {0, 1, 7}, {0, 2, 5},
            {1, -2, 3}, {1, -1, 5}, {1, 0, 7}, {1, 1, 5}, {1, 2, 3},
            {2, -2, 1}, {2, -1, 3}, {2, 0, 5}, {2, 1, 3}, {2, 2, 1},
    };

    /** 二值化算法 */
    public static final int DITHER_APP = 0;      // Phomemo 官方 JJN(48)
    public static final int DITHER_FS = 1;       // Floyd–Steinberg
    public static final int DITHER_BAYER = 2;    // Bayer 8x8 有序抖动
    public static final int DITHER_NONE = 3;     // 硬阈值

    public static final class Result {
        /** 完整的 GS v 0 指令（含 8 字节头） */
        public final byte[] data;
        /** 二值化后的预览图 */
        public final Bitmap preview;
        public final int rows;

        Result(byte[] data, Bitmap preview, int rows) {
            this.data = data;
            this.preview = preview;
            this.rows = rows;
        }

        public int heightMm() {
            return Math.round(rows * 0.125f);
        }
    }

    private Raster() {
    }

    /**
     * @param src     源图（任意尺寸，内部按 384 点宽等比缩放）
     * @param adjust  「图片调整」-100..100，正数更黑
     * @param dither  true=JJN 误差扩散（照片）；false=硬阈值（文字/线稿更清晰）
     */
    public static Result build(Bitmap src, int adjust, boolean dither) {
        return build(src, adjust, 100, 129, dither ? DITHER_APP : DITHER_NONE);
    }

    /**
     * @param contrast 对比度 50..250（100=原始）
     * @param threshold 阈值 0..255（默认 129）
     * @param mode {@link #DITHER_APP}/{@link #DITHER_FS}/{@link #DITHER_BAYER}/{@link #DITHER_NONE}
     */
    public static Result build(Bitmap src, int adjust, int contrast, int threshold, int mode) {
        Bitmap flat = flatten(src);
        int w = flat.getWidth();
        int h = flat.getHeight();
        if (w != WIDTH) {
            int nh = Math.max(1, Math.round(h * (float) WIDTH / w));
            Bitmap scaled = Bitmap.createScaledBitmap(flat, WIDTH, nh, true);
            if (scaled != flat) flat.recycle();
            flat = scaled;
            w = WIDTH;
            h = nh;
        }
        if (h > MAX_ROWS) {
            Bitmap cropped = Bitmap.createBitmap(flat, 0, 0, w, MAX_ROWS);
            flat.recycle();
            flat = cropped;
            h = MAX_ROWS;
        }

        int n = w * h;
        int[] px = new int[n];
        flat.getPixels(px, 0, w, 0, 0, w, h);
        flat.recycle();

        int[] lut = gammaLut(adjust);
        byte[] gray = new byte[n];
        boolean hasWhite = false;
        for (int i = 0; i < n; i++) {
            int p = px[i];
            int r = lut[(p >> 16) & 0xFF];
            int g = lut[(p >> 8) & 0xFF];
            int b = lut[p & 0xFF];
            int y = (4899 * r + 9617 * g + 1868 * b + 8192) >> 14;
            if (y > 255) y = 255;
            gray[i] = (byte) y;
            if (y >= 255) hasWhite = true;
        }

        // 纯白掩膜 + 高斯模糊（只有存在纯白像素时才需要）
        if (hasWhite) {
            float[] mask = new float[n];
            for (int i = 0; i < n; i++) {
                mask[i] = (gray[i] & 0xFF) >= 255 ? 1f : 0f;
            }
            float[] blur = gaussianBlur(mask, w, h);
            for (int i = 0; i < n; i++) {
                int v = gray[i] & 0xFF;
                int tone = Math.min(255, v * 255 / 250);
                float m = blur[i];
                if (m <= 0f) continue;
                if (m > 1f) m = 1f;
                int out = Math.round(v * (1f - m) + tone * m);
                gray[i] = (byte) Math.max(0, Math.min(255, out));
            }
        }

        // 对比度（在灰度上做，100=原始）
        if (contrast != 100) {
            int c = Math.max(50, Math.min(250, contrast));
            int[] clut = new int[256];
            for (int v = 0; v < 256; v++) {
                int out = Math.round((v - 128) * (c / 100f) + 128);
                clut[v] = Math.max(0, Math.min(255, out));
            }
            for (int i = 0; i < n; i++) gray[i] = (byte) clut[gray[i] & 0xFF];
        }

        int th = Math.max(0, Math.min(255, threshold));
        byte[] mono;
        switch (mode) {
            case DITHER_FS:
                mono = floydSteinberg(gray, w, h, th);
                break;
            case DITHER_BAYER:
                mono = bayer(gray, w, h, th);
                break;
            case DITHER_NONE:
                mono = new byte[n];
                for (int i = 0; i < n; i++) {
                    mono[i] = (gray[i] & 0xFF) < th ? (byte) 1 : 0;
                }
                break;
            case DITHER_APP:
            default:
                mono = jjnDither(gray, w, h);
                break;
        }

        return new Result(pack(mono, w, h), preview(mono, w, h), h);
    }

    private static Bitmap flatten(Bitmap src) {
        if (src.getConfig() == Bitmap.Config.ARGB_8888 && !src.hasAlpha()) {
            return src.copy(Bitmap.Config.ARGB_8888, false);
        }
        Bitmap bmp = Bitmap.createBitmap(src.getWidth(), src.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(Color.WHITE);
        if (src.hasAlpha()) {
            c.drawBitmap(src, 0f, 0f, null);
        } else {
            c.drawBitmap(src, 0f, 0f, null);
        }
        return bmp;
    }

    private static int[] gammaLut(int adjust) {
        int[] lut = new int[256];
        int a = Math.max(-100, Math.min(100, adjust));
        if (a == 0) {
            for (int v = 0; v < 256; v++) lut[v] = v;
            return lut;
        }
        double gamma = 1.0 - a / 100.0;
        gamma = Math.max(0.01, Math.min(10.0, gamma));
        double exp = 1.0 / gamma;
        for (int v = 0; v < 256; v++) {
            lut[v] = (int) Math.round(255.0 * Math.pow(v / 255.0, exp));
            lut[v] = Math.max(0, Math.min(255, lut[v]));
        }
        return lut;
    }

    private static float[] gaussianBlur(float[] src, int w, int h) {
        float[] k = gaussianKernel(3f);
        int r = k.length / 2;
        float[] tmp = new float[w * h];
        float[] out = new float[w * h];

        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                float sum = 0f;
                for (int i = -r; i <= r; i++) {
                    sum += k[i + r] * src[row + reflect(x + i, w)];
                }
                tmp[row + x] = sum;
            }
        }
        for (int x = 0; x < w; x++) {
            for (int y = 0; y < h; y++) {
                float sum = 0f;
                for (int i = -r; i <= r; i++) {
                    sum += k[i + r] * tmp[reflect(y + i, h) * w + x];
                }
                out[y * w + x] = sum;
            }
        }
        return out;
    }

    private static float[] gaussianKernel(float sigma) {
        int ksize = Math.round(sigma * 3f * 2f + 1f) | 1; // OpenCV: cvRound(sigma*3*2+1)|1
        int r = ksize / 2;
        float[] k = new float[ksize];
        float sum = 0f;
        for (int i = 0; i < ksize; i++) {
            float x = i - r;
            k[i] = (float) Math.exp(-(x * x) / (2.0 * sigma * sigma));
            sum += k[i];
        }
        for (int i = 0; i < ksize; i++) k[i] /= sum;
        return k;
    }

    /** OpenCV BORDER_REFLECT_101：fedcba|abcdefgh|hgfedcb */
    private static int reflect(int i, int n) {
        if (n <= 1) return 0;
        while (i < 0 || i >= n) {
            if (i < 0) i = -i;
            else i = 2 * (n - 1) - i;
        }
        return i;
    }

    /** 返回 1=黑 / 0=白 */
    private static byte[] jjnDither(byte[] gray, int w, int h) {
        int[] buf = new int[w * h];
        for (int i = 0; i < buf.length; i++) buf[i] = gray[i] & 0xFF;
        byte[] out = new byte[w * h];
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                int v = buf[row + x];
                int q = v >= 128 ? 255 : 0;
                out[row + x] = q == 0 ? (byte) 1 : 0;
                int err = v - q;
                if (err == 0) continue;
                for (int[] e : JJN) {
                    int yy = y + e[0];
                    int xx = x + e[1];
                    if (yy < 0 || yy >= h || xx < 0 || xx >= w) continue;
                    int d = err * e[2] / 48; // Java 整除向零截断，与 sdiv 一致
                    int idx = yy * w + xx;
                    int nv = buf[idx] + d;
                    buf[idx] = nv > 255 ? 255 : (nv < 0 ? 0 : nv);
                }
            }
        }
        return out;
    }

    /** Floyd–Steinberg 误差扩散（7/16、3/16、5/16、1/16），移植自 BangPrint 旧项目 */
    private static byte[] floydSteinberg(byte[] gray, int w, int h, int threshold) {
        float[] buf = new float[gray.length];
        for (int i = 0; i < gray.length; i++) buf[i] = gray[i] & 0xFF;
        byte[] out = new byte[gray.length];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                float old = buf[i];
                float nv = old < threshold ? 0f : 255f;
                out[i] = nv == 0f ? (byte) 1 : 0;
                float err = old - nv;
                buf[i] = nv;
                if (x + 1 < w) buf[i + 1] += err * 7f / 16f;
                if (y + 1 < h) {
                    if (x > 0) buf[i + w - 1] += err * 3f / 16f;
                    buf[i + w] += err * 5f / 16f;
                    if (x + 1 < w) buf[i + w + 1] += err * 1f / 16f;
                }
            }
        }
        return out;
    }

    /** Bayer 8x8 有序抖动，移植自 BangPrint 旧项目 */
    private static byte[] bayer(byte[] gray, int w, int h, int threshold) {
        int[] matrix = {
                0, 32, 8, 40, 2, 34, 10, 42,
                48, 16, 56, 24, 50, 18, 58, 26,
                12, 44, 4, 36, 14, 46, 6, 38,
                60, 28, 52, 20, 62, 30, 54, 22,
                3, 35, 11, 43, 1, 33, 9, 41,
                51, 19, 59, 27, 49, 17, 57, 25,
                15, 47, 7, 39, 13, 45, 5, 37,
                63, 31, 55, 23, 61, 29, 53, 21
        };
        byte[] out = new byte[gray.length];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                float adj = (gray[i] & 0xFF) + (matrix[(y & 7) * 8 + (x & 7)] - 32) * 4f;
                out[i] = adj < threshold ? (byte) 1 : 0;
            }
        }
        return out;
    }

    private static byte[] pack(byte[] mono, int w, int h) {
        int rowBytes = (w + 7) / 8;
        byte[] body = new byte[rowBytes * h];
        for (int y = 0; y < h; y++) {
            int base = y * rowBytes;
            int src = y * w;
            for (int x = 0; x < w; x++) {
                if (mono[src + x] != 0) {
                    body[base + (x >> 3)] |= (byte) (0x80 >> (x & 7));
                }
            }
        }
        byte[] out = new byte[8 + body.length];
        out[0] = 0x1D;
        out[1] = 0x76;
        out[2] = 0x30;
        out[3] = 0x00;
        out[4] = (byte) (rowBytes & 0xFF);
        out[5] = (byte) ((rowBytes >> 8) & 0xFF);
        out[6] = (byte) (h & 0xFF);
        out[7] = (byte) ((h >> 8) & 0xFF);
        System.arraycopy(body, 0, out, 8, body.length);
        return out;
    }

    private static Bitmap preview(byte[] mono, int w, int h) {
        int[] argb = new int[w * h];
        for (int i = 0; i < argb.length; i++) {
            argb[i] = mono[i] != 0 ? Color.BLACK : Color.WHITE;
        }
        return Bitmap.createBitmap(argb, w, h, Bitmap.Config.ARGB_8888);
    }
}
