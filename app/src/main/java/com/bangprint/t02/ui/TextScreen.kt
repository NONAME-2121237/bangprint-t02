package com.bangprint.t02.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Print
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bangprint.t02.printer.FontLibrary
import com.bangprint.t02.printer.FontOption
import com.bangprint.t02.printer.T02Raster
import com.bangprint.t02.printer.TextLayout
import com.bangprint.t02.printer.TextStyleSpan
import com.bangprint.t02.printer.adjustSpansForEdit
import com.bangprint.t02.printer.applyStyleToSpans
import com.bangprint.t02.printer.inheritInsertedStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val DEFAULT_TEXT = "BangPrint T02\nHello 打印机\n2026"

/** TextStyleSpan 列表的 rememberSaveable Saver(富文本样式随配置/进程恢复) */
private val TextStyleSpanListSaver = Saver<List<TextStyleSpan>, Any>(
    save = { list ->
        list.flatMap {
            listOf(it.start, it.end, it.fontIndex, it.customFontPath ?: "", it.fontSizeSp, if (it.bold) 1 else 0)
        }
    },
    restore = { raw ->
        (raw as List<*>).chunked(6).map {
            TextStyleSpan(
                start = it[0] as Int,
                end = it[1] as Int,
                fontIndex = it[2] as Int,
                customFontPath = (it[3] as String).ifEmpty { null },
                fontSizeSp = it[4] as Float,
                bold = (it[5] as Int) == 1
            )
        }
    }
)

@Composable
fun TextScreen(vm: PrintViewModel, modifier: Modifier = Modifier) {
    val state by vm.state.collectAsStateSafe()
    val density = LocalDensity.current.density

    // ---- 富文本内容(文本 + 样式区间 + 选区)----
    var text by rememberSaveable { mutableStateOf(DEFAULT_TEXT) }
    var spans by rememberSaveable(stateSaver = TextStyleSpanListSaver) {
        mutableStateOf(
            listOf(TextStyleSpan(0, DEFAULT_TEXT.length, 0, null, 28f, false))
        )
    }
    var tfv by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(text))
    }
    val selection = tfv.selection

    // ---- 当前样式(无选区→全文,有选区→选中文字)----
    var fontOptionIdx by rememberSaveable { mutableIntStateOf(0) }
    var fontSize by rememberSaveable { mutableFloatStateOf(28f) }
    var bold by rememberSaveable { mutableStateOf(false) }

    // ---- 全局排版 ----
    var align by rememberSaveable { mutableIntStateOf(1) } // 0左 1中 2右
    var lineSpacing by rememberSaveable { mutableFloatStateOf(1.2f) }
    var flow by rememberSaveable { mutableIntStateOf(0) }       // 0横排 1竖排
    var orientation by rememberSaveable { mutableIntStateOf(0) } // 0横版 1竖版
    var previewBlack by rememberSaveable { mutableStateOf(false) }
    var showPreview by rememberSaveable { mutableStateOf(true) }

    // ---- 字体列表(ViewModel 维护:系统族 + /system/fonts + /sdcard/Fonts + SAF 授权目录 + 私有目录)----
    val fontOptions by vm.fontOptions.collectAsStateSafe()
    val currentFont = fontOptions.getOrNull(fontOptionIdx) ?: FontOption("默认", systemIndex = 0)

    // ---- 文本编辑:调整 spans 偏移 + 新插入文本继承样式 ----
    // 输入框显示纯文本(不预览样式,便于编辑);富文本效果只在下方"打印预览"中体现
    fun onTextChange(nv: TextFieldValue) {
        val newText = nv.text
        if (newText == text) {
            tfv = nv // 仅选区/光标变化
            return
        }
        val adjusted = adjustSpansForEdit(text, newText, spans)
        val p = text.commonPrefixWith(newText).length
        val qOld = text.length - text.commonSuffixWith(newText).length
        val qNew = newText.length - newText.commonSuffixWith(text).length
        val insLen = qNew - p
        val newSpans = if (insLen > 0) inheritInsertedStyle(adjusted, p, insLen) else adjusted
        text = newText
        spans = newSpans
        tfv = TextFieldValue(newText, nv.selection, nv.composition)
    }

    // ---- 应用当前样式(无选区→全文;有选区→选中文字) ----
    fun applyCurrentStyle() {
        val style = TextStyleSpan(
            start = 0, end = 0,
            fontIndex = currentFont.systemIndex ?: 0,
            customFontPath = currentFont.path,
            fontSizeSp = fontSize,
            bold = bold
        )
        val hasSelection = !selection.collapsed && selection.end - selection.start > 0
        spans = if (hasSelection) {
            applyStyleToSpans(spans, selection.start, selection.end, style)
        } else {
            applyStyleToSpans(spans, 0, text.length, style)
        }
    }

    val options = TextLayout.Options(
        fontFamily = currentFont.systemIndex ?: 0,
        fontSizeSp = fontSize,
        bold = bold,
        align = TextLayout.Align.entries[align],
        lineSpacing = lineSpacing,
        flow = TextLayout.Flow.entries[flow],
        orientation = TextLayout.Orientation.entries[orientation]
    )

    // 预览(后台渲染,白底黑字,富文本)
    var previewBmp by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(text, spans, fontOptionIdx, fontSize, bold, align, lineSpacing, flow, orientation, density) {
        previewBmp = withContext(Dispatchers.Default) {
            TextLayout.render(text, density, options, spans)
        }
    }

    val selLen = (selection.end - selection.start).coerceAtLeast(0)

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // ---- 富文本编辑框(支持选中)----
            OutlinedTextField(
                value = tfv,
                onValueChange = { onTextChange(it) },
                label = { Text("文本内容") },
                supportingText = {
                    Text(
                        if (selLen > 0) "已选中 $selLen 个字符,下方样式将应用到选中文字"
                        else "未选中文字,下方样式应用到全文"
                    )
                },
                textStyle = TextStyle(fontSize = 16.sp),
                modifier = Modifier.fillMaxWidth(),
                minLines = 3,
                maxLines = 8
            )

            // ---- 字体 / 字号 / 加粗(带字体渲染的下拉菜单)----
            Card {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("字体", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        var fontMenu by remember { mutableStateOf(false) }
                        Button(onClick = { fontMenu = true }) {
                            Text(currentFont.label, maxLines = 1)
                        }
                        DropdownMenu(expanded = fontMenu, onDismissRequest = { fontMenu = false }) {
                            fontOptions.forEachIndexed { i, option ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            // 每条目用自身字体渲染示例文字
                                            "示例 ${option.label}",
                                            fontFamily = FontFamily(FontLibrary.typefaceOf(option)),
                                            maxLines = 1
                                        )
                                    },
                                    leadingIcon = {
                                        if (i == fontOptionIdx) Icon(Icons.Default.Check, null)
                                    },
                                    onClick = {
                                        fontOptionIdx = i
                                        fontMenu = false
                                        applyCurrentStyle()
                                    }
                                )
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("加粗")
                            Switch(checked = bold, onCheckedChange = { bold = it; applyCurrentStyle() })
                        }
                    }
                    AdjustableSliderRow(
                        label = "字号",
                        value = fontSize,
                        onValueChange = { fontSize = it; applyCurrentStyle() },
                        valueRange = 1f..180f,
                        step = 1f,
                        valueText = { "${it.toInt()} sp" },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // ---- 排版 ----
            Card {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("排版", style = MaterialTheme.typography.titleSmall)
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = flow == 0, onClick = { flow = 0 },
                            shape = SegmentedButtonDefaults.itemShape(0, 2)
                        ) { Text("横排") }
                        SegmentedButton(
                            selected = flow == 1, onClick = { flow = 1 },
                            shape = SegmentedButtonDefaults.itemShape(1, 2)
                        ) { Text("竖排") }
                    }
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = orientation == 0, onClick = { orientation = 0 },
                            shape = SegmentedButtonDefaults.itemShape(0, 2)
                        ) { Text("横版(384点宽)") }
                        SegmentedButton(
                            selected = orientation == 1, onClick = { orientation = 1 },
                            shape = SegmentedButtonDefaults.itemShape(1, 2)
                        ) { Text("竖版(内容定宽)") }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("对齐", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        listOf("左", "中", "右").forEachIndexed { i, label ->
                            FilterChip(
                                selected = align == i,
                                onClick = { align = i },
                                label = { Text(label) },
                                modifier = Modifier.padding(end = 6.dp)
                            )
                        }
                    }
                    AdjustableSliderRow(
                        label = "行距",
                        value = lineSpacing,
                        onValueChange = { lineSpacing = it },
                        valueRange = 0.8f..2.0f,
                        step = 0.05f,
                        valueText = { "%.2f".format(it) },
                        modifier = Modifier.fillMaxWidth(),
                        decimals = 2
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("打印预览", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        Switch(checked = showPreview, onCheckedChange = { showPreview = it })
                    }
                }
            }

            // ---- 打印预览(真实比例,不限制高度)----
            if (showPreview) {
                previewBmp?.let { bmp ->
                    Card {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "打印预览 ${bmp.width}×${bmp.height} 点 (203dpi, 宽${"%.0f".format(bmp.width / 203f * 25.4f)}mm)",
                                style = MaterialTheme.typography.bodySmall
                            )
                            val drawBmp = if (previewBlack) {
                                remember(bmp) { to1bppPreview(bmp) }
                            } else bmp
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("抖动仿色预览", style = MaterialTheme.typography.bodySmall)
                                Spacer(Modifier.width(8.dp))
                                Switch(checked = previewBlack, onCheckedChange = { previewBlack = it })
                            }
                            Canvas(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(drawBmp.width.toFloat() / drawBmp.height.toFloat())
                                    .background(Color.White)
                                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                drawImage(
                                    drawBmp.asImageBitmap(),
                                    dstSize = IntSize(size.width.toInt(), size.height.toInt())
                                )
                            }
                        }
                    }
                }
            }

            // 底部留白,避免悬浮按钮遮挡内容
            Spacer(Modifier.height(88.dp))
        }

        // ---- 打印 / 走纸按钮:右下角 ----
        val canPrint = state.connected && !state.printing
        Row(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = { vm.feed() },
                enabled = state.connected && !state.printing
            ) { Text("走纸") }
            ExtendedFloatingActionButton(
                onClick = { if (canPrint) vm.printText(text, options, spans) },
                modifier = Modifier.graphicsLayer { alpha = if (canPrint) 1f else 0.45f }
            ) {
                Icon(Icons.Default.Print, null, Modifier.width(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (state.connected) "打印" else "未连接")
            }
        }
    }
}

/** 1bpp 抖动效果预览:按 T02 打印管线处理并放大显示 */
private fun to1bppPreview(bmp: Bitmap): Bitmap {
    val w = bmp.width
    val h = bmp.height
    val w8 = ((w + 7) / 8) * 8
    val argb = TextLayout.bitmapToArgb(bmp)
    val padded = IntArray(w8 * h) { 0xFFFFFFFF.toInt() }
    for (y in 0 until h) System.arraycopy(argb, y * w, padded, y * w8, w)
    val bits = T02Raster.binarize(
        padded, w8, h,
        T02Raster.Settings(dither = T02Raster.DitherMode.NONE, brightness = 0, contrast = 100, threshold = 129)
    )
    val out = Bitmap.createBitmap(w8, h, Bitmap.Config.ARGB_8888)
    val px = IntArray(w8 * h)
    val row = w8 / 8
    for (i in bits.indices) {
        val b = bits[i].toInt() and 0xFF
        val y = i / row
        val x0 = (i % row) * 8
        for (bit in 0 until 8) {
            px[y * w8 + x0 + bit] =
                if ((b and (0x80 shr bit)) != 0) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
    }
    out.setPixels(px, 0, w8, 0, 0, w8, h)
    return out
}
