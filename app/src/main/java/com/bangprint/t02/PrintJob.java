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

    /** ESC d n：走纸 n 行（T02 上 1 行约 3.75mm） */
    public static byte[] feed(int lines) {
        int n = Math.max(0, Math.min(255, lines));
        return new byte[]{0x1B, 0x64, (byte) n};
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
