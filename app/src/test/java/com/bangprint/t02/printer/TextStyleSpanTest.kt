package com.bangprint.t02.printer

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 富文本样式区间算法验证:
 * applyStyleToSpans(选区应用样式)/ adjustSpansForEdit(编辑偏移调整)/ inheritInsertedStyle(继承样式)。
 */
class TextStyleSpanTest {

    private fun span(start: Int, end: Int, size: Float = 20f, font: Int = 0, bold: Boolean = false) =
        TextStyleSpan(start, end, fontIndex = font, fontSizeSp = size, bold = bold)

    // ------------------------------------------------------------------
    // applyStyleToSpans
    // ------------------------------------------------------------------

    @Test
    fun `应用样式到中间选区-切割两侧`() {
        val spans = listOf(span(0, 10, 20f))
        val r = applyStyleToSpans(spans, 3, 7, span(0, 0, 50f, 2, true))
        assertEquals(3, r.size)
        assertEquals(span(0, 3, 20f), r[0])
        assertEquals(span(3, 7, 50f, 2, true), r[1])
        assertEquals(span(7, 10, 20f), r[2])
    }

    @Test
    fun `应用样式到开头选区`() {
        val spans = listOf(span(0, 10))
        val r = applyStyleToSpans(spans, 0, 4, span(0, 0, 30f))
        assertEquals(2, r.size)
        assertEquals(span(0, 4, 30f), r[0])
        assertEquals(span(4, 10), r[1])
    }

    @Test
    fun `应用样式到全文`() {
        val spans = listOf(span(0, 3, 20f), span(3, 10, 30f))
        val r = applyStyleToSpans(spans, 0, 10, span(0, 0, 60f, 1))
        assertEquals(1, r.size)
        assertEquals(span(0, 10, 60f, 1), r[0])
    }

    @Test
    fun `应用样式跨越多个已有区间`() {
        val spans = listOf(span(0, 2), span(2, 5, 30f), span(5, 9))
        val r = applyStyleToSpans(spans, 1, 8, span(0, 0, 44f))
        assertEquals(3, r.size)
        assertEquals(span(0, 1), r[0])
        assertEquals(span(1, 8, 44f), r[1])
        assertEquals(span(8, 9), r[2])
    }

    @Test
    fun `空选区-不产生空区间`() {
        val spans = listOf(span(0, 5), span(5, 9))
        val r = applyStyleToSpans(spans, 5, 5, span(0, 0, 22f))
        assertEquals(2, r.size)
        assertEquals(span(0, 5), r[0])
        assertEquals(span(5, 9), r[1])
    }

    // ------------------------------------------------------------------
    // adjustSpansForEdit
    // ------------------------------------------------------------------

    @Test
    fun `中间插入文本-后续区间后移且同段扩展`() {
        val spans = listOf(span(0, 5, 20f), span(5, 10, 30f))
        val r = adjustSpansForEdit("ABCDEFGHIJ", "ABCXYZDEFGHIJ", spans) // 在 3 处插入 XYZ
        assertEquals(span(0, 8, 20f), r[0]) // 同一样式段跨插入点:扩展
        assertEquals(span(8, 13, 30f), r[1])
    }

    @Test
    fun `中间删除文本-后续区间前移且同段收缩`() {
        val spans = listOf(span(0, 5, 20f), span(5, 10, 30f))
        val r = adjustSpansForEdit("ABCDEFGHIJ", "ABCFGHIJ", spans) // 删除 [3,5)
        assertEquals(span(0, 3, 20f), r[0]) // "ABCDE" 剩 "ABC"
        assertEquals(span(3, 8, 30f), r[1])
    }

    @Test
    fun `删除与区间重叠-区间收缩`() {
        val spans = listOf(span(0, 10, 20f))
        val r = adjustSpansForEdit("ABCDEFGHIJ", "ABFGHIJ", spans) // 删除 [2,5)
        assertEquals(1, r.size)
        assertEquals(span(0, 7, 20f), r[0])
    }

    @Test
    fun `删除覆盖整个区间-区间消失`() {
        val spans = listOf(span(0, 3, 20f), span(3, 6, 30f), span(6, 9, 40f))
        val r = adjustSpansForEdit("ABCDEFGHI", "ADEFGHI", spans) // 删除 [1,3)
        // "ABC"→"A"[0,1) ;"DEF"→[1,4) ;"GHI"→[4,7)
        assertEquals(3, r.size)
        assertEquals(span(0, 1, 20f), r[0])
        assertEquals(span(1, 4, 30f), r[1])
        assertEquals(span(4, 7, 40f), r[2])
    }

    @Test
    fun `开头插入-全部后移`() {
        val spans = listOf(span(0, 4))
        val r = adjustSpansForEdit("ABCD", "XXABCD", spans)
        assertEquals(span(2, 6), r[0])
    }

    @Test
    fun `删除跨度内-样式段合并为一段`() {
        val spans = listOf(span(0, 10, 20f))
        val r = adjustSpansForEdit("ABCDEFGHIJ", "ABHIJ", spans) // 删除 [2,7)
        assertEquals(1, r.size) // 同一样式段连续,收缩为一段
        assertEquals(span(0, 5, 20f), r[0])
    }

    // ------------------------------------------------------------------
    // inheritInsertedStyle
    // ------------------------------------------------------------------

    @Test
    fun `插入文本继承前一个字符样式`() {
        val spans = listOf(span(0, 3, 20f), span(3, 6, 50f, 2))
        // 在位置 4 插入 "XX"(位于 50sp 区间内)
        val after = adjustSpansForEdit("ABCDEF", "ABCXXDEF", spans)
        val r = inheritInsertedStyle(after, 4, 2)
        // 覆盖 [4,6) 的样式应为 50sp 字体2
        val covering = r.first { it.start <= 4 && it.end >= 6 }
        assertEquals(50f, covering.fontSizeSp, 0.001f)
        assertEquals(2, covering.fontIndex)
    }
}
