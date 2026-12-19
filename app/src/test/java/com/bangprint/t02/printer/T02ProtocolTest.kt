package com.bangprint.t02.printer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** T02 打印指令组装验证：任务头 / 光栅帧 / 走纸任务 / 查询指令。 */
class T02ProtocolTest {

    @Test
    fun `任务头包含复位与浓度指令`() {
        val h = T02Protocol.taskHeader(T02Protocol.DENSITY_DARK)
        assertEquals(18, h.size)
        assertBytes(byteArrayOf(0x1B, 0x40), h, 0)                       // ESC @
        assertBytes(byteArrayOf(0x1F, 0x11, 0x02, 0x04), h, 2)           // 浓: mode=0x04
        assertBytes(byteArrayOf(0x1F, 0x11, 0x37, 150.toByte()), h, 6)   // 浓: value=150
        assertBytes(byteArrayOf(0x1F, 0x11, 0x00, 0x0B), h, 10)          // 连续纸
        assertBytes(byteArrayOf(0x1F, 0x11, 0x35, 0x00), h, 14)          // 关闭压缩
    }

    @Test
    fun `浓度档位映射`() {
        val light = T02Protocol.taskHeader(0)
        val medium = T02Protocol.taskHeader(1)
        assertEquals(0x01, light[5].toInt() and 0xFF)
        assertEquals(100, light[9].toInt() and 0xFF)
        assertEquals(0x02, medium[5].toInt() and 0xFF)
        assertEquals(100, medium[9].toInt() and 0xFF)
    }

    @Test
    fun `浓度越界钳制`() {
        assertBytes(T02Protocol.taskHeader(0), T02Protocol.taskHeader(-3), 0)
        assertBytes(T02Protocol.taskHeader(2), T02Protocol.taskHeader(9), 0)
    }

    @Test
    fun `光栅帧头与长度`() {
        val rows = 3
        val packed = ByteArray(T02Protocol.ROW_BYTES * rows)
        val frame = T02Protocol.rasterFrame(rows, packed)
        assertEquals(8 + packed.size, frame.size)
        assertBytes(byteArrayOf(0x1D, 0x76, 0x30, 0x00, 0x30, 0x00, 0x03, 0x00), frame, 0)
    }

    @Test
    fun `走纸任务为 144 行空白光栅`() {
        val job = T02Protocol.feedTask()
        val rasterSize = 8 + T02Protocol.ROW_BYTES * T02Protocol.FEED_ROWS
        assertTrue(job.size > rasterSize)
        // 光栅帧位于任务末尾：头 8 字节 + 全零像素
        val start = job.size - rasterSize
        assertBytes(
            byteArrayOf(
                0x1D, 0x76, 0x30, 0x00, 0x30, 0x00,
                (T02Protocol.FEED_ROWS and 0xFF).toByte(),
                ((T02Protocol.FEED_ROWS shr 8) and 0xFF).toByte()
            ),
            job, start
        )
        for (i in start + 8 until job.size) {
            assertEquals("像素 ${i - start - 8} 应为空白", 0, job[i].toInt())
        }
    }

    @Test
    fun `状态与信息查询指令`() {
        assertBytes(byteArrayOf(0x1F, 0x11, 0x12, 0x1F, 0x11, 0x11), T02Protocol.statusQuery(), 0)
        val queries = T02Protocol.infoQueries()
        assertEquals(6, queries.size)
        assertEquals(0x38, queries[0][2].toInt() and 0xFF)
        assertEquals(0x07, queries[1][2].toInt() and 0xFF)
        assertEquals(0x08, queries[2][2].toInt() and 0xFF)
        assertEquals(0x06, queries[3][2].toInt() and 0xFF)
    }

    private fun assertBytes(expected: ByteArray, actual: ByteArray, offset: Int) {
        assertTrue("实际长度不足: ${actual.size} < ${offset + expected.size}", actual.size >= offset + expected.size)
        for (i in expected.indices) {
            assertEquals("offset ${offset + i}", expected[i].toInt() and 0xFF, actual[offset + i].toInt() and 0xFF)
        }
    }
}
