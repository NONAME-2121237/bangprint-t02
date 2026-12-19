package com.bangprint.t02.printer

import java.io.ByteArrayOutputStream

/**
 * Phomemo T02 打印协议（蓝牙 SPP 上的 ESC/POS 子集）。
 *
 * 任务结构（与官方 App 逆向结果一致）：
 * 1. 任务头：ESC @ + 浓度模式(1F 11 02) + 浓度值(1F 11 37) + 纸张(1F 11 00 0B) + 关闭压缩(1F 11 35 00)
 * 2. 光栅帧：GS v 0（1D 76 30 00）+ 每行 48 字节 × 行数，未压缩 1bpp，黑=1 MSB 在前
 * 3. 完成帧：1A 0F 0C（打印机打印完成后主动上报）
 * 4. 走纸：T02 固件在光栅任务结束后会忽略 ESC d / ESC J，只有空白光栅能推进纸张
 */
object T02Protocol {

    /** SPP 标准 UUID */
    const val SPP_UUID = "00001101-0000-1000-8000-00805F9B34FB"

    /** 打印宽度（203dpi / 48mm 纸宽，384 点） */
    const val PRINT_WIDTH = 384

    /** 每行字节数（384 / 8） */
    const val ROW_BYTES = PRINT_WIDTH / 8

    /** 单次光栅帧最大行数：长内容按 384×128 点分片发送，避免灌爆打印机缓冲区 */
    const val SLICE_ROWS = 128

    /** 单次打印允许的最大总行数（约 2m），防止极端长图耗尽内存 */
    const val MAX_TOTAL_ROWS = 16000

    /** 打印完成后的自动走纸长度：144 行空白光栅 ≈ 18mm（1 行 ≈ 0.125mm） */
    const val FEED_ROWS = 144

    /** 手动走纸按钮长度：36 行 ≈ 4.5mm（自动走纸的 1/4） */
    const val MANUAL_FEED_ROWS = 36

    /** 稳定发送：512 字节/包、包间 8ms（长图防丢数据） */
    const val CHUNK_STABLE = 512
    const val CHUNK_DELAY_STABLE_MS = 8L

    /** 快速发送：1024 字节/包、包间 4ms */
    const val CHUNK_FAST = 1024
    const val CHUNK_DELAY_FAST_MS = 4L

    /** 浓度档位：0=淡 1=适中 2=浓（T02 不支持「专用」多浓度） */
    const val DENSITY_LIGHT = 0
    const val DENSITY_MEDIUM = 1
    const val DENSITY_DARK = 2

    private val DENSITY_MODE = intArrayOf(0x01, 0x02, 0x04)
    private val DENSITY_VALUE = intArrayOf(100, 100, 150)

    /** 连续纸（开始打印） */
    const val PAPER_CONTINUOUS = 0x0B

    /** 打印完成帧 */
    val PRINT_DONE_FRAME: ByteArray = byteArrayOf(0x1A, 0x0F, 0x0C)

    /** ESC @ 复位 */
    val RESET: ByteArray = byteArrayOf(0x1B, 0x40)

    /**
     * 打印任务头：ESC @ + 浓度 + 纸张 + 关闭压缩。
     * T02 的任务头必须逐项下发，缺省时打印机按上次参数执行。
     */
    fun taskHeader(density: Int): ByteArray {
        val idx = density.coerceIn(0, 2)
        return ByteArrayOutputStream().apply {
            write(RESET, 0, RESET.size)
            write(byteArrayOf(0x1F, 0x11, 0x02, DENSITY_MODE[idx].toByte()))
            write(byteArrayOf(0x1F, 0x11, 0x37, DENSITY_VALUE[idx].toByte()))
            write(byteArrayOf(0x1F, 0x11, 0x00, PAPER_CONTINUOUS.toByte()))
            write(byteArrayOf(0x1F, 0x11, 0x35, 0x00))
        }.toByteArray()
    }

    /**
     * 光栅帧：GS v 0 0 + 每行字节数(LE16) + 行数(LE16) + 像素数据。
     * @param rows 行数
     * @param packed 1bpp 像素（每行 [ROW_BYTES] 字节）
     */
    fun rasterFrame(rows: Int, packed: ByteArray, rowBytes: Int = ROW_BYTES): ByteArray {
        require(rows in 0..0xFFFF) { "行数超出 GS v 0 范围" }
        require(packed.size == rowBytes * rows) { "像素数据长度不符: ${packed.size} != ${rowBytes * rows}" }
        val out = ByteArray(8 + packed.size)
        out[0] = 0x1D
        out[1] = 0x76
        out[2] = 0x30
        out[3] = 0x00
        out[4] = (rowBytes and 0xFF).toByte()
        out[5] = ((rowBytes shr 8) and 0xFF).toByte()
        out[6] = (rows and 0xFF).toByte()
        out[7] = ((rows shr 8) and 0xFF).toByte()
        System.arraycopy(packed, 0, out, 8, packed.size)
        return out
    }

    /** 空白光栅：打印白行推进纸张（T02 唯一可靠的走纸方式） */
    fun blankRaster(rows: Int): ByteArray {
        val r = rows.coerceIn(1, 2000)
        return rasterFrame(r, ByteArray(ROW_BYTES * r))
    }

    /** 走纸任务：任务头 + 空白光栅（默认打印完成自动走纸 144 行 ≈ 18mm） */
    fun feedTask(rows: Int = FEED_ROWS): ByteArray {
        val r = rows.coerceAtLeast(0)
        if (r == 0) return ByteArray(0)
        return taskHeader(DENSITY_LIGHT) + blankRaster(r)
    }

    /** 综合状态查询（纸张 / 电量 / 上盖等异步帧） */
    fun statusQuery(): ByteArray = byteArrayOf(0x1F, 0x11, 0x12, 0x1F, 0x11, 0x11)

    /**
     * 连接后逐条查询：芯片 / 固件 / 电量 / 纸张 / 状态。
     * 电量查询是 1F 11 08（官方 N0() → v0()），回应 1A 04 <百分比>；
     * 1F 11 46 只有部分机型（Am.l）支持，T02 不回应。
     */
    fun infoQueries(): List<ByteArray> = listOf(0x38, 0x07, 0x08, 0x06, 0x12, 0x11)
        .map { byteArrayOf(0x1F, 0x11, it.toByte()) }

    fun densityLabel(density: Int): String = when (density) {
        0 -> "淡"
        1 -> "适中"
        else -> "浓"
    }
}
