package com.bangprint.t02.printer

import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger

/**
 * 本地仿真打印机（127.0.0.1:19081）：模拟 T02 的命令解析与异步上报。
 *
 * 支持：任务头（浓度/纸张/压缩）、GS v 0 光栅帧（按行字节数与行数消费像素数据）、
 * 信息查询（SN/固件/电量/纸张/上盖）、打印完成帧 1A 0F 0C、空白光栅统计。
 * 无打印机时可在模拟器里完整验证「连接 → 打印 → 走纸」链路。
 */
class FakeT02Printer(
    private val port: Int = 19081,
    private val log: (String) -> Unit = {}
) {

    private var server: ServerSocket? = null
    private var thread: Thread? = null
    @Volatile private var running = false
    @Volatile private var client: Socket? = null

    val framesReceived = AtomicInteger()
    val printedRows = AtomicInteger()
    val feedRows = AtomicInteger()
    val bytesReceived = AtomicInteger()
    @Volatile var lastDensity = -1
        private set

    fun start() {
        if (running) return
        val srv = ServerSocket(port, 1, InetAddress.getByName("127.0.0.1"))
        server = srv
        running = true
        thread = Thread({ acceptLoop(srv) }, "t02-fake-printers").apply { isDaemon = true; start() }
        log("仿真打印机监听 127.0.0.1:$port")
    }

    fun stop() {
        running = false
        try { client?.close() } catch (_: Exception) {}
        try { server?.close() } catch (_: Exception) {}
        try { thread?.interrupt() } catch (_: Exception) {}
        client = null
        server = null
        thread = null
    }

    fun statsText(): String {
        val density = if (lastDensity >= 0) " | 浓度 ${T02Protocol.densityLabel(lastDensity)}" else ""
        return "帧 ${framesReceived.get()} | 打印 ${printedRows.get()} 行 | 走纸 ${feedRows.get()} 行 | " +
            "字节 ${bytesReceived.get()}$density"
    }

    private fun acceptLoop(srv: ServerSocket) {
        while (running) {
            val s = try {
                srv.accept()
            } catch (e: Exception) {
                break
            }
            client = s
            log("仿真打印机已连接")
            try {
                handle(s)
            } catch (e: Exception) {
                log("仿真打印机会话结束：${e.message}")
            } finally {
                try { s.close() } catch (_: Exception) {}
                client = null
            }
        }
    }

    private fun handle(socket: Socket) {
        val input: InputStream = socket.getInputStream()
        val output: OutputStream = socket.getOutputStream()
        val buf = ByteArray(4096)
        var pending = ByteArray(0)
        var densityMode = 0x01
        var densityValue = 100

        while (running && !socket.isClosed) {
            val n = try {
                input.read(buf)
            } catch (e: Exception) {
                break
            }
            if (n <= 0) continue
            bytesReceived.addAndGet(n)
            pending += buf.copyOf(n)

            var consumed = 0
            while (true) {
                if (pending.size - consumed < 2) break
                val b0 = pending[consumed].toInt() and 0xFF
                val b1 = pending[consumed + 1].toInt() and 0xFF

                // GS v 0 光栅帧
                if (b0 == 0x1D && b1 == 0x76) {
                    if (pending.size - consumed < 8) break
                    val rowBytes = (pending[consumed + 4].toInt() and 0xFF) or
                        ((pending[consumed + 5].toInt() and 0xFF) shl 8)
                    val rows = (pending[consumed + 6].toInt() and 0xFF) or
                        ((pending[consumed + 7].toInt() and 0xFF) shl 8)
                    val total = 8 + rowBytes * rows
                    if (pending.size - consumed < total) break
                    val pixels = pending.copyOfRange(consumed + 8, consumed + total)
                    consumed += total
                    onRaster(rows, pixels, densityMode, densityValue, output)
                    continue
                }

                // 1F 11 xx 命令
                if (b0 == 0x1F && b1 == 0x11) {
                    if (pending.size - consumed < 3) break
                    val cmd = pending[consumed + 2].toInt() and 0xFF
                    val hasParam = cmd == 0x02 || cmd == 0x37 || cmd == 0x00 || cmd == 0x35
                    val len = if (hasParam) 4 else 3
                    if (pending.size - consumed < len) break
                    val param = if (hasParam) pending[consumed + 3].toInt() and 0xFF else -1
                    consumed += len
                    when (cmd) {
                        0x02 -> densityMode = param
                        0x37 -> densityValue = param
                        0x38 -> write(output, byteArrayOf(0x1A, 0x08) + "T02FAKE00000001".toByteArray(Charsets.US_ASCII))
                        0x07 -> write(output, byteArrayOf(0x1A, 0x07, 0x01, 0x09, 0x00))
                        0x08, 0x46 -> write(output, byteArrayOf(0x1A, 0x04, 0x64))
                        0x06 -> write(output, byteArrayOf(0x1A, 0x06, 0x00))
                        0x12, 0x11 -> write(output, byteArrayOf(0x1A, 0x05, 0x98.toByte()))
                    }
                    continue
                }

                // ESC @ / ESC d n
                if (b0 == 0x1B && b1 == 0x40) {
                    consumed += 2
                    continue
                }
                if (b0 == 0x1B && b1 == 0x64) {
                    if (pending.size - consumed < 3) break
                    consumed += 3
                    continue
                }

                consumed += 1
            }

            if (consumed > 0) {
                pending = pending.copyOfRange(consumed, pending.size)
            }
            if (pending.size > 1 shl 20) {
                pending = ByteArray(0) // 异常流保护
            }
        }
    }

    private fun onRaster(
        rows: Int,
        pixels: ByteArray,
        densityMode: Int,
        densityValue: Int,
        output: OutputStream
    ) {
        val blank = pixels.all { it == 0.toByte() }
        if (blank) {
            feedRows.addAndGet(rows)
        } else {
            framesReceived.incrementAndGet()
            printedRows.addAndGet(rows)
            lastDensity = when (densityMode) {
                0x01 -> 0
                0x02 -> 1
                else -> 2
            }
            log("仿真收到光栅：${rows} 行（浓度 mode=0x%02X value=%d）".format(densityMode, densityValue))
        }
        // 模拟打印耗时后回报完成帧
        Thread {
            try {
                Thread.sleep(if (blank) 60L else 200L)
                write(output, T02Protocol.PRINT_DONE_FRAME)
            } catch (_: Exception) {
            }
        }.apply { isDaemon = true }.start()
    }

    private fun write(output: OutputStream, data: ByteArray) {
        try {
            synchronized(output) {
                output.write(data)
                output.flush()
            }
        } catch (_: Exception) {
        }
    }
}
