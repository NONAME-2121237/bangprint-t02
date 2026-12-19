package com.bangprint.t02.printer

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * T02 打印机会话：一次连接的读写通道。
 *
 * - 读取线程持续收包：解析 1A xx 异步帧、检测 1A 0F 0C 打印完成帧；
 * - 发送按 512 字节/包（稳定模式）分片，包间 8ms，避免 T02 串口缓冲溢出丢数据；
 * - 没有握手/鉴权，连接后直接下发打印任务。
 */
class T02Session(
    private val input: InputStream,
    private val output: OutputStream,
    private val closer: Closeable? = null,
    private val log: (String) -> Unit = {},
    private val onPacket: (ByteArray) -> Unit = {},
    private val onPrintDone: () -> Unit = {},
    private val onDisconnected: (String) -> Unit = {}
) {

    @Volatile
    private var running = true

    @Volatile
    private var chunkSize = T02Protocol.CHUNK_STABLE

    @Volatile
    private var chunkDelayMs = T02Protocol.CHUNK_DELAY_STABLE_MS

    @Volatile
    private var doneLatch = CountDownLatch(0)

    /** 本次打印已收到的完成帧数量（长图分片时可能每片一帧，也可能整单只发一帧） */
    @Volatile
    private var printDoneCount = 0

    private val reader = Thread({ readLoop() }, "t02-reader").apply { isDaemon = true }

    fun start() {
        reader.start()
    }

    fun isAlive(): Boolean = running

    /** 稳定模式：512B/8ms（长图防丢）；否则 1024B/4ms */
    fun setStableMode(stable: Boolean) {
        chunkSize = if (stable) T02Protocol.CHUNK_STABLE else T02Protocol.CHUNK_FAST
        chunkDelayMs = if (stable) T02Protocol.CHUNK_DELAY_STABLE_MS else T02Protocol.CHUNK_DELAY_FAST_MS
    }

    /** 开始一次打印前调用：重置「打印完成」等待 */
    fun expectPrintDone() {
        printDoneCount = 0
        doneLatch = CountDownLatch(1)
    }

    /** 本次打印已收到的完成帧数量（实机整单通常只有 1 帧，仅用于诊断） */
    val printDoneFrames: Int get() = printDoneCount

    fun awaitPrintDone(timeoutMs: Long): Boolean = try {
        doneLatch.await(timeoutMs, TimeUnit.MILLISECONDS)
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        false
    }

    /**
     * 等待整单打印结束。
     *
     * 实机 FW 3.2.10 实测：一个打印任务拆成任意多片 GS v 0，固件都只在整单打印
     * 结束时回报一帧 1A 0F 0C，不会逐片回报（128 行 / 384 行 / 3×128 行三组测试
     * 均只有 1 帧）。因此不能按「片数」等帧，否则会一直等到超时才继续走纸。
     *
     * 处理方式：收到第一帧后，只要 [settleMs] 内没有新帧即视为整单结束；
     * 逐片回报的固件（以及仿真打印机）同样会在最后一帧后静默，行为一致。
     *
     * @param onTick 等待期间约每 250ms 回调一次已等待毫秒数，用于界面显示
     */
    fun awaitPrintDoneSettled(
        timeoutMs: Long,
        settleMs: Long = 2_500L,
        onTick: (Long) -> Unit = {}
    ): Boolean {
        val start = System.currentTimeMillis()
        val deadline = start + timeoutMs

        // 先等第一帧（实机在整单打印结束时才回）
        while (printDoneCount == 0 && System.currentTimeMillis() < deadline) {
            Thread.sleep(100)
            onTick(System.currentTimeMillis() - start)
        }
        if (printDoneCount == 0) return false

        // 再等静默：逐片回报的固件会在最后一帧后停止上报
        var lastCount = printDoneCount
        var idleSince = System.currentTimeMillis()
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(150)
            onTick(System.currentTimeMillis() - start)
            if (printDoneCount != lastCount) {
                lastCount = printDoneCount
                idleSince = System.currentTimeMillis()
            } else if (System.currentTimeMillis() - idleSince >= settleMs) {
                return true
            }
        }
        return true
    }

    /** 分片发送；阻塞直到全部写完（调用方应放在工作线程） */
    @Throws(IOException::class)
    fun send(data: ByteArray, onProgress: ((Int, Int) -> Unit)? = null) {
        if (!running) throw IOException("连接已断开")
        synchronized(this) {
            var off = 0
            while (off < data.size) {
                if (!running) throw IOException("连接已断开")
                val len = minOf(chunkSize, data.size - off)
                output.write(data, off, len)
                output.flush()
                off += len
                onProgress?.invoke(off, data.size)
                if (chunkDelayMs > 0) {
                    try {
                        Thread.sleep(chunkDelayMs)
                    } catch (e: InterruptedException) {
                        Thread.currentThread().interrupt()
                        throw IOException("发送被中断")
                    }
                }
            }
        }
    }

    /** 连接后逐条查询打印机信息（SN / 固件 / 电量 / 纸张 / 状态） */
    fun sendInfoQueries() {
        try {
            Thread.sleep(400)
            for (q in T02Protocol.infoQueries()) {
                if (!running) return
                send(q)
                Thread.sleep(120)
            }
        } catch (e: Exception) {
            log("查询打印机信息失败：${e.message}")
        }
    }

    private fun readLoop() {
        val buf = ByteArray(1024)
        var prev2 = -1
        var prev1 = -1
        var reason = "连接已断开"
        while (running) {
            val n: Int = try {
                input.read(buf)
            } catch (e: IOException) {
                reason = "读取中断：${e.message}"
                break
            }
            if (n <= 0) continue
            val got = buf.copyOf(n)

            // 跨包检测打印完成帧 1A 0F 0C
            for (b in got) {
                val v = b.toInt() and 0xFF
                if (prev2 == 0x1A && prev1 == 0x0F && v == 0x0C) {
                    printDoneCount++
                    doneLatch.countDown()
                    onPrintDone()
                }
                prev2 = prev1
                prev1 = v
            }

            onPacket(got)
        }
        if (running) {
            running = false
            onDisconnected(reason)
        }
    }

    fun close() {
        if (!running) {
            try { closer?.close() } catch (_: Exception) {}
            return
        }
        running = false
        doneLatch.countDown()
        try { reader.interrupt() } catch (_: Exception) {}
        try { input.close() } catch (_: Exception) {}
        try { output.close() } catch (_: Exception) {}
        try { closer?.close() } catch (_: Exception) {}
    }
}
