package com.bangprint.t02.printer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.AbsoluteSizeSpan
import android.text.style.TypefaceSpan

/**
 * 富文本样式区间(半开 [start,end),偏移基于纯文本):
 * fontIndex=TextLayout.FONTS 系统字体索引;customFontPath 非空时优先(文件字体)。
 */
data class TextStyleSpan(
    val start: Int,
    val end: Int,
    val fontIndex: Int = 0,
    val customFontPath: String? = null,
    val fontSizeSp: Float = 20f,
    val bold: Boolean = false
)

/**
 * 将样式应用到 [selStart, selEnd):切割与之重叠的旧 span、插入新 span,
 * 返回按 start 排序、覆盖全文(假设输入全覆盖)的 span 列表。
 */
fun applyStyleToSpans(
    spans: List<TextStyleSpan>,
    selStart: Int,
    selEnd: Int,
    style: TextStyleSpan
): List<TextStyleSpan> {
    val s = selStart.coerceAtLeast(0)
    val e = selEnd.coerceAtLeast(s)
    val out = mutableListOf<TextStyleSpan>()
    for (sp in spans) {
        if (sp.end <= s || sp.start >= e) {
            out.add(sp) // 不重叠,原样保留
            continue
        }
        if (sp.start < s) out.add(sp.copy(end = s)) // 左段
        if (sp.end > e) out.add(sp.copy(start = e)) // 右段
        // 完全被覆盖的中间段丢弃
    }
    if (e > s) out.add(style.copy(start = s, end = e)) // 空选区不产生空 span
    return out.sortedBy { it.start }
}

/**
 * 文本编辑(旧文本 → 新文本)后调整 spans 偏移。
 * 用公共前缀/后缀定位编辑区间:删除 [p, qOld)、插入 [p, qNew)。
 * 语义:同一样式段是连续的——编辑跨越它时收缩/扩展为一段,不拆分。
 */
fun adjustSpansForEdit(
    oldText: String,
    newText: String,
    spans: List<TextStyleSpan>
): List<TextStyleSpan> {
    val p = oldText.commonPrefixWith(newText).length
    val qOld = oldText.length - oldText.commonSuffixWith(newText).length
    val qNew = newText.length - newText.commonSuffixWith(oldText).length
    val delLen = qOld - p
    val insLen = qNew - p

    val out = mutableListOf<TextStyleSpan>()
    for (sp in spans) {
        when {
            // 完全在编辑区之前:不变
            sp.end <= p -> out.add(sp)
            // 完全在编辑区之后:先删后插整体平移
            sp.start >= qOld -> out.add(
                sp.copy(start = sp.start - delLen + insLen, end = sp.end - delLen + insLen)
            )
            // 跨越编辑区(前后都有保留):样式段连续,尾部平移后合并为一段
            sp.start < p && sp.end > qOld -> out.add(sp.copy(end = sp.end - delLen + insLen))
            // 尾部被编辑区覆盖:收缩到 p
            sp.start < p -> out.add(sp.copy(end = minOf(sp.end, p)))
            // 头部被编辑区覆盖:保留 [qOld, end) 前移并后插
            sp.end > qOld -> out.add(
                sp.copy(start = p + insLen, end = sp.end - delLen + insLen)
            )
            // 完全被编辑区覆盖:丢弃(新插入文本样式由 inheritInsertedStyle 填充)
            else -> {}
        }
    }
    return out
}

/** 新插入的文本继承插入点前一个字符的样式(填充 [insertAt, insertAt+insertLen) 空洞) */
fun inheritInsertedStyle(
    spans: List<TextStyleSpan>,
    insertAt: Int,
    insertLen: Int
): List<TextStyleSpan> {
    if (insertLen <= 0 || insertAt < 0) return spans
    val base = spans.firstOrNull { it.start <= insertAt && it.end >= insertAt }
        ?: spans.firstOrNull { it.start > insertAt }
        ?: return spans
    val style = base.copy(start = insertAt, end = insertAt + insertLen)
    return applyStyleToSpans(spans, insertAt, insertAt + insertLen, style)
}

/**
 * 文本 → 打印位图渲染(支持富文本 spans;spans 为空时全文使用 opts 默认样式)。
 *
 * 排版(与 BangPrint 一致:文本整体渲染到白底位图,而非 ESC/POS 文本命令):
 * - 横排/竖排:字符流向(竖排为"高度受限横排排版+整图旋转 90°",含中文随图旋转)
 * - 横版/竖版:版面方向。横版=内容宽 384 点(整卷宽);竖版=版面宽随内容(≤384)
 * - 字号范围 1..180(sp);字体/对齐/行距 可调;富文本逐段字体/字号/加粗
 */
object TextLayout {

    enum class Flow { HORIZONTAL, VERTICAL }
    enum class Orientation { LANDSCAPE, PORTRAIT }
    enum class Align { LEFT, CENTER, RIGHT }

    data class Options(
        val fontFamily: Int = 0,
        val fontSizeSp: Float = 20f,
        val bold: Boolean = false,
        val italic: Boolean = false,
        val align: Align = Align.CENTER,
        val lineSpacing: Float = 1.0f,
        val letterSpacing: Float = 0f,
        val flow: Flow = Flow.HORIZONTAL,
        val orientation: Orientation = Orientation.LANDSCAPE,
        val marginDots: Int = 12
    )

    /** 可用系统字体(内置,含中文回退) */
    val FONTS: List<Pair<String, String?>> = listOf(
        "默认" to null,
        "黑体" to "sans-serif",
        "宋体" to "serif",
        "楷体" to "cursive",
        "等宽" to "monospace",
        "细黑" to "sans-serif-light",
        "中黑" to "sans-serif-medium",
        "粗黑" to "sans-serif-black",
        "圆体" to "sans-serif-rounded"
    )

    fun fontLabel(index: Int): String = FONTS.getOrElse(index) { FONTS[0] }.first

    private fun typeface(index: Int, bold: Boolean, italic: Boolean): Typeface {
        val family = FONTS.getOrElse(index) { FONTS[0] }.second
        val style = when {
            bold && italic -> Typeface.BOLD_ITALIC
            bold -> Typeface.BOLD
            italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        return if (family == null) Typeface.create(Typeface.DEFAULT, style)
        else Typeface.create(family, style)
    }

    /**
     * 渲染文本 → 白底黑字 ARGB 位图(像素即打印点,1:1)。
     * 返回 null 表示文本为空。
     */
    fun render(
        text: String,
        density: Float,
        opts: Options,
        spans: List<TextStyleSpan> = emptyList()
    ): Bitmap? {
        val t = text.trimEnd('\n')
        if (t.isBlank()) return null
        val margin = opts.marginDots.coerceIn(0, 48)
        // 裁剪越界/空区间 spans
        val clean = spans.mapNotNull { sp ->
            val s = sp.start.coerceIn(0, t.length)
            val e = sp.end.coerceIn(s, t.length)
            if (e <= s) null else sp.copy(start = s, end = e)
        }
        return when (opts.flow) {
            Flow.HORIZONTAL -> renderHorizontal(t, margin, opts, clean, density)
            Flow.VERTICAL -> renderVertical(t, margin, opts, clean, density)
        }
    }

    private fun defaultSizePx(opts: Options, density: Float): Int =
        (opts.fontSizeSp.coerceIn(1f, 180f) * density).toInt().coerceAtLeast(1)

    private fun basePaint(opts: Options, density: Float): TextPaint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = defaultSizePx(opts, density).toFloat()
            typeface = typeface(opts.fontFamily, opts.bold, opts.italic)
            letterSpacing = opts.letterSpacing
            color = Color.BLACK
        }

    /** 富文本 → SpannableString(字体 TypefaceSpan + 字号 AbsoluteSizeSpan) */
    private fun buildSpanned(
        text: String,
        spans: List<TextStyleSpan>,
        density: Float,
        opts: Options
    ): SpannableString {
        val ss = SpannableString(text)
        for (sp in spans) {
            val tf = when {
                sp.customFontPath != null -> try {
                    Typeface.createFromFile(sp.customFontPath)
                } catch (e: Exception) {
                    typeface(opts.fontFamily, opts.bold, opts.italic)
                }
                else -> typeface(sp.fontIndex, sp.bold, opts.italic)
            }
            ss.setSpan(TypefaceSpan(tf), sp.start, sp.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            val sizePx = (sp.fontSizeSp.coerceIn(1f, 180f) * density).toInt().coerceAtLeast(1)
            ss.setSpan(AbsoluteSizeSpan(sizePx), sp.start, sp.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return ss
    }

    // ------------------------------------------------------------------
    // 横排(富文本:StaticLayout + Spannable 直接绘制)
    // ------------------------------------------------------------------

    private fun renderHorizontal(
        text: String, margin: Int, opts: Options, spans: List<TextStyleSpan>, density: Float
    ): Bitmap {
        val paint = basePaint(opts, density)

        // 先按"不折行"测量各行宽度(富文本各段字体不同,须用同一 Spannable 测量)
        val measLayout = StaticLayout.Builder
            .obtain(buildSpanned(text, spans, density, opts), 0, text.length, paint, 200000)
            .setIncludePad(false)
            .build()
        val maxLineW = (0 until measLayout.lineCount).maxOfOrNull { measLayout.getLineWidth(it) }?.toInt() ?: 0

        val pageW = when (opts.orientation) {
            Orientation.LANDSCAPE -> T02Protocol.PRINT_WIDTH
            Orientation.PORTRAIT -> minOf(T02Protocol.PRINT_WIDTH, maxLineW + 2 * margin)
        }.coerceAtLeast(8)

        val alignment = when (opts.align) {
            Align.LEFT -> Layout.Alignment.ALIGN_NORMAL
            Align.CENTER -> Layout.Alignment.ALIGN_CENTER
            Align.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
        }
        val layout = StaticLayout.Builder
            .obtain(buildSpanned(text, spans, density, opts), 0, text.length, paint, (pageW - 2 * margin).coerceAtLeast(1))
            .setAlignment(alignment)
            .setLineSpacing(0f, opts.lineSpacing.coerceIn(0.5f, 3f))
            .setIncludePad(false)
            .build()

        val pageH = (layout.height + 2 * margin).coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(pageW, pageH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)
        canvas.save()
        canvas.translate(margin.toFloat(), margin.toFloat())
        layout.draw(canvas)
        canvas.restore()
        return bmp
    }

    // ------------------------------------------------------------------
    // 竖排:先按"高度受限、横向无限长"的横排排版(每行不折行、横向对齐),
    // 再将整图顺时针旋转 90° —— 所有字符(含中文)随图旋转,旋转后从上往下读
    // 富文本:每行独立 StaticLayout(逐段字体/字号),按行测量与绘制
    // ------------------------------------------------------------------

    private fun renderVertical(
        text: String, margin: Int, opts: Options, spans: List<TextStyleSpan>, density: Float
    ): Bitmap {
        val lines = text.split('\n')
        if (lines.isEmpty()) return Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)

        val paint = basePaint(opts, density)
        val defaultSizePx = defaultSizePx(opts, density)
        val spacing = opts.lineSpacing.coerceIn(0.5f, 3f)
        val baseLineH = (defaultSizePx * spacing).toInt().coerceAtLeast(1)

        // 每行:子 spans(偏移裁剪到行内)+ 单行 StaticLayout
        var offset = 0
        val lineLayouts = lines.map { line ->
            val s = offset
            val e = offset + line.length
            offset = e + 1
            if (line.isEmpty()) {
                null
            } else {
                val sub = spans.mapNotNull { sp ->
                    val ss = sp.start.coerceIn(s, e)
                    val se = sp.end.coerceIn(ss, e)
                    if (se <= ss) null else sp.copy(start = ss - s, end = se - s)
                }
                StaticLayout.Builder
                    .obtain(buildSpanned(line, sub, density, opts), 0, line.length, paint, 200000)
                    .setIncludePad(false)
                    .build()
            }
        }
        val lineWs = lineLayouts.map { it?.getLineWidth(0)?.toInt() ?: 0 }
        val contentW = (lineWs.maxOrNull() ?: 0).coerceAtLeast(1)
        // 每行实际高度(富文本混合字号下逐行不同)* 行距
        val lineHs = lineLayouts.map { layout ->
            if (layout == null) baseLineH
            else ((layout.getLineBottom(0) - layout.getLineTop(0)) * spacing).toInt().coerceAtLeast(1)
        }

        // "限制竖排大小":排版高度受限(旋转后即打印宽度);行数超出则分列(列从左往右)
        // 横版:旋转后占满整卷纸宽(384 点)——排版高度固定 384,列内行高按比例拉伸铺满;
        // 竖版:旋转后宽度随内容(≤384,内容窄条)
        val fillPaper = opts.orientation == Orientation.LANDSCAPE
        val availH = (T02Protocol.PRINT_WIDTH - 2 * margin).coerceAtLeast(1)
        val maxRowsPerCol = (availH / baseLineH).coerceAtLeast(1)

        // 切分列(行索引)
        val columns = mutableListOf<MutableList<Int>>()
        for (i in lines.indices) {
            if (columns.isEmpty() || columns.last().size >= maxRowsPerCol) {
                columns.add(mutableListOf())
            }
            columns.last().add(i)
        }
        val colGap = (defaultSizePx * 0.5f).toInt().coerceAtLeast(2)
        val colW = contentW + colGap

        // 旋转前画布:宽 = 列数*列宽 + 边距(纸长方向,随内容);高 = 384(横版)或内容高(竖版)
        val pageW = columns.size * colW + 2 * margin
        val pageH = if (fillPaper) {
            T02Protocol.PRINT_WIDTH
        } else {
            (columns.first().sumOf { lineHs[it] } + 2 * margin).coerceAtLeast(1)
        }

        val bmp = Bitmap.createBitmap(pageW, pageH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)

        // 逐列绘制:列内行高按实际高度等比拉伸(横版铺满 availH),行基线由 StaticLayout 定位
        columns.forEachIndexed { ci, col ->
            val totalH = col.sumOf { lineHs[it] }
            val scale = if (fillPaper) availH.toFloat() / totalH.coerceAtLeast(1) else 1f
            val x0 = (margin + ci * colW).toFloat()
            var y = margin.toFloat()
            col.forEach { li ->
                val h = (lineHs[li] * scale).toInt().coerceAtLeast(1)
                val layout = lineLayouts[li]
                if (layout != null) {
                    val lw = layout.getLineWidth(0)
                    val x = when (opts.align) {
                        Align.LEFT -> x0
                        Align.CENTER -> x0 + (contentW - lw) / 2f
                        Align.RIGHT -> x0 + (contentW - lw)
                    }
                    canvas.save()
                    canvas.translate(x, y - layout.getLineTop(0))
                    layout.draw(canvas)
                    canvas.restore()
                }
                y += h
            }
        }

        // 整图顺时针旋转 90°:原左→上、原上→右;字符(含中文)随之旋转
        val rotated = Bitmap.createBitmap(pageH, pageW, Bitmap.Config.ARGB_8888)
        val rc = Canvas(rotated)
        rc.drawColor(Color.WHITE)
        val m = android.graphics.Matrix().apply {
            postRotate(90f)
            postTranslate(pageH.toFloat(), 0f) // 先旋转后平移:原(0,0)→新(pageH,0)右上角
        }
        rc.drawBitmap(bmp, m, paint)
        bmp.recycle()
        return rotated
    }

    /** 位图 → ARGB 像素数组 */
    fun bitmapToArgb(bmp: Bitmap): IntArray {
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        return px
    }
}
