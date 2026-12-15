package com.bangprint.t02;

import java.io.ByteArrayOutputStream;

/** Phomemo T02 打印指令组装。 */
public final class PrintJob {

    /** 浓度档位：0=淡 1=适中 2=浓（T02 不支持「专用」多浓度） */
    private static final int[] DENSITY_MODE = {0x01, 0x02, 0x04};
    private static final int[] DENSITY_VALUE = {100, 100, 150};

    /** 连续纸 / 间隙标签 */
    public static final int PAPER_CONTINUOUS = 0x0B;

    private PrintJob() {
    }

    /**
     * 打印任务头：ESC @ + 浓度 + 纸张(开始打印) + 压缩关。
     * 走纸单独在收到完成帧后发送，保证空白段一定从机内走出来。
     */
    public static byte[] header(int density) {
        int idx = Math.max(0, Math.min(2, density));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0x1B);
        out.write(0x40);
        out.write(0x1F);
        out.write(0x11);
        out.write(0x02);
        out.write(DENSITY_MODE[idx]);
        out.write(0x1F);
        out.write(0x11);
        out.write(0x37);
        out.write(DENSITY_VALUE[idx]);
        out.write(0x1F);
        out.write(0x11);
        out.write(0x00);
        out.write(PAPER_CONTINUOUS);
        out.write(0x1F);
        out.write(0x11);
        out.write(0x35);
        out.write(0x00);
        return out.toByteArray();
    }

    /** ESC d n：走纸 n 行（T02 在光栅任务后实测会忽略，保留仅作对照） */
    public static byte[] feed(int lines) {
        int n = Math.max(0, Math.min(255, lines));
        return new byte[]{0x1B, 0x64, (byte) n};
    }

    /** 384 点宽空白光栅：打印这些白行会真实走纸，行数 = 点数（203dpi，8 点/mm） */
    public static byte[] blankRaster(int rows) {
        int r = Math.max(1, Math.min(2000, rows));
        int rowBytes = 48;
        byte[] out = new byte[8 + rowBytes * r];
        out[0] = 0x1D;
        out[1] = 0x76;
        out[2] = 0x30;
        out[3] = 0x00;
        out[4] = (byte) rowBytes;
        out[5] = 0x00;
        out[6] = (byte) (r & 0xFF);
        out[7] = (byte) ((r >> 8) & 0xFF);
        return out;
    }

    /**
     * 走纸任务：任务头 + 空白光栅。
     * T02 固件在打印光栅后不执行 ESC d / ESC J，只有空白光栅能可靠推进纸张。
     * 1 个 ESC d 行 ≈ 2.25mm ≈ 18 个光栅点行。
     */
    public static byte[] feedJob(int lines) {
        int rows = Math.max(0, lines) * 18;
        if (rows == 0) return new byte[0];
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] h = header(0);
        out.write(h, 0, h.length);
        byte[] raster = blankRaster(rows);
        out.write(raster, 0, raster.length);
        return out.toByteArray();
    }

    /** ESC @ 复位 */
    public static byte[] reset() {
        return new byte[]{0x1B, 0x40};
    }

    /** 综合状态查询（1F 11 12 / 1F 11 11） */
    public static byte[] statusQuery() {
        return new byte[]{0x1F, 0x11, 0x12, 0x1F, 0x11, 0x11};
    }
}
