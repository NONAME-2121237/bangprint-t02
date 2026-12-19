package com.bangprint.t02.printer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import java.io.ByteArrayOutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import org.junit.Test

/**
 * 完成帧等待逻辑：
 * 实机 FW 3.2.10 整单只回 1 帧 1A 0F 0C，等待不能按分片数量计数，
 * 否则长图会一直等到超时（图片越大超时越长，表现为最后一片卡很久）。
 */
class T02SessionTest {

    private fun openSession(): Triple<T02Session, PipedOutputStream, ByteArrayOutputStream> {
        val input = PipedInputStream(4096)
        val feeder = PipedOutputStream(input)
        val sink = ByteArrayOutputStream()
        val session = T02Session(input, sink)
        session.start()
        return Triple(session, feeder, sink)
    }

    @Test
    fun `整单只回一帧时静默后立即完成`() {
        val (session, feeder, _) = openSession()
        try {
            session.expectPrintDone()
            feeder.write(T02Protocol.PRINT_DONE_FRAME)
            feeder.flush()

            val start = System.currentTimeMillis()
            val done = session.awaitPrintDoneSettled(timeoutMs = 5_000, settleMs = 300)
            val elapsed = System.currentTimeMillis() - start

            assertTrue("收到整单完成帧后应返回 true", done)
            assertEquals(1, session.printDoneFrames)
            assertTrue("不应等到超时，实际 ${elapsed}ms", elapsed < 2_000)
        } finally {
            session.close()
        }
    }

    @Test
    fun `没有完成帧时等到超时并返回 false`() {
        val (session, _, _) = openSession()
        try {
            session.expectPrintDone()
            val start = System.currentTimeMillis()
            val done = session.awaitPrintDoneSettled(timeoutMs = 600, settleMs = 200)
            val elapsed = System.currentTimeMillis() - start

            assertFalse(done)
            assertTrue("应等待到超时，实际 ${elapsed}ms", elapsed >= 500)
            assertEquals(0, session.printDoneFrames)
        } finally {
            session.close()
        }
    }
}
