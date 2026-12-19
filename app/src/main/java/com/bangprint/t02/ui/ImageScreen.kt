package com.bangprint.t02.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Print
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.bangprint.t02.printer.T02Protocol
import com.bangprint.t02.printer.T02Raster
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext

/** 图片编辑 FileProvider authority(与 AndroidManifest 一致) */
private const val EDIT_AUTHORITY = "com.bangprint.t02.fileprovider"

/**
 * 按打印需要解码图片：
 * - 缩放只限制宽度（最大 1536），不再按最长边采样 —— 长截图/长图不会被压成 120px 宽；
 * - 总像素超过约 1200 万时才继续降采样，且保证采样后宽度不低于 384（或原图更窄时保持原宽）；
 * - 这样 480×7200 这类 1:15 长图会按原分辨率 480×7200 载入，打印时再等比缩放到 384 宽。
 */
private fun decodeSampled(ctx: Context, uri: Uri): Bitmap? {
    return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val minWidth = minOf(bounds.outWidth, T02Protocol.PRINT_WIDTH)
        var sample = 1
        while (true) {
            val w = bounds.outWidth / sample
            val h = bounds.outHeight / sample
            val tooWide = w > 1536
            val tooManyPixels = w.toLong() * h > 12_000_000L
            val canHalve = bounds.outWidth / (sample * 2) >= minWidth
            if ((!tooWide && !tooManyPixels) || !canHalve) break
            sample *= 2
        }

        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    } catch (e: Exception) {
        null
    }
}


@Composable
fun ImageScreen(vm: PrintViewModel, modifier: Modifier = Modifier) {
    val state by vm.state.collectAsStateSafe()
    val ctx = LocalContext.current

    var bitmap by remember { mutableStateOf(vm.pendingImage) }
    var dither by remember { mutableIntStateOf(0) }      // 0 JJN 1 FS 2 Bayer 3 阈值
    var brightness by remember { mutableFloatStateOf(0f) }
    var contrast by remember { mutableFloatStateOf(100f) }
    var threshold by remember { mutableFloatStateOf(129f) }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            val bmp = decodeSampled(ctx, uri)
            if (bmp != null) {
                bitmap = bmp
                vm.setPendingImage(bmp)
            }
        }
    }

    // ---- 系统图片编辑(ACTION_EDIT):编辑后加载编辑结果 ----
    var editOutputUri by remember { mutableStateOf<Uri?>(null) }
    val editLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val out = editOutputUri
            val bmp = when {
                out != null -> decodeSampled(ctx, out)
                else -> null
            } ?: result.data?.data?.let { uri -> decodeSampled(ctx, uri) }
            if (bmp != null) {
                bitmap = bmp
                vm.setPendingImage(bmp)
            }
        }
    }

    /** 把当前位图交给系统图片编辑器,编辑结果写回 cache/shared/edit_out.png */
    fun startEdit() {
        val src = bitmap ?: return
        try {
            val dir = File(ctx.cacheDir, "shared").apply { mkdirs() }
            val srcFile = File(dir, "edit_src.png")
            srcFile.outputStream().use { src.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val outFile = File(dir, "edit_out.png")
            if (outFile.exists()) outFile.delete()
            val srcUri = FileProvider.getUriForFile(ctx, EDIT_AUTHORITY, srcFile)
            val outUri = FileProvider.getUriForFile(ctx, EDIT_AUTHORITY, outFile)
            editOutputUri = outUri
            val intent = Intent(Intent.ACTION_EDIT).apply {
                setDataAndType(srcUri, "image/*")
                putExtra("output", outUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
            editLauncher.launch(intent)
        } catch (e: Exception) {
            vm.logError("图片编辑失败: ${e.message}")
        }
    }

    val settings = T02Raster.Settings(
        dither = T02Raster.DitherMode.entries[dither],
        brightness = brightness.toInt(),
        contrast = contrast.toInt(),
        threshold = threshold.toInt()
    )

    // 预览：与打印完全相同的 384 宽分片二值化管线；拖动手柄时按最新参数持续重算
    var previewResult by remember { mutableStateOf<T02Raster.Result?>(null) }
    LaunchedEffect(bitmap) {
        val src = bitmap
        if (src == null) {
            previewResult = null
            return@LaunchedEffect
        }
        previewResult = null
        snapshotFlow {
            T02Raster.Settings(
                dither = T02Raster.DitherMode.entries[dither],
                brightness = brightness.toInt(),
                contrast = contrast.toInt(),
                threshold = threshold.toInt()
            )
        }
            // 计算期间只保留最新参数，拖动时每次算完立即接着算下一帧
            .conflate()
            .collect { s ->
                previewResult = withContext(Dispatchers.Default) {
                    T02Raster.buildSlices(src, s)
                }
            }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }) {
                    Icon(Icons.Default.Image, null)
                    Spacer(Modifier.width(8.dp))
                    Text("选择图片")
                }
                // 系统图片编辑(选图后可用)
                OutlinedButton(
                    onClick = { startEdit() },
                    enabled = bitmap != null
                ) {
                    Icon(Icons.Default.Edit, null)
                    Spacer(Modifier.width(8.dp))
                    Text("编辑图片")
                }
                // 测试渐变图(开发者选项)
                if (state.devMode) {
                    OutlinedButton(onClick = {
                        val t = T02Raster.testPatternBitmap()
                        bitmap = t
                        vm.setPendingImage(t)
                    }) {
                        Text("测试图案")
                    }
                }
            }

            bitmap?.let { src ->
                Card {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "原图 ${src.width}×${src.height} → 打印 ${T02Protocol.PRINT_WIDTH}px 宽",
                            style = MaterialTheme.typography.bodySmall
                        )

                        // ---- T02 图片打印浓度（打印机硬件浓度） ----
                        Text("浓度", style = MaterialTheme.typography.titleSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("淡（默认）", "适中", "浓").forEachIndexed { i, label ->
                                FilterChip(
                                    selected = state.density == i,
                                    onClick = { vm.setDensity(i) },
                                    label = { Text(label) }
                                )
                            }
                        }

                        Text("抖动算法", style = MaterialTheme.typography.titleSmall)
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            SegmentedButton(
                                selected = dither == 0, onClick = { dither = 0 },
                                shape = SegmentedButtonDefaults.itemShape(0, 2)
                            ) { Text("官方 JJN", maxLines = 1) }
                            SegmentedButton(
                                selected = dither == 1, onClick = { dither = 1 },
                                shape = SegmentedButtonDefaults.itemShape(1, 2)
                            ) { Text("Floyd-Steinberg", maxLines = 1) }
                        }
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            SegmentedButton(
                                selected = dither == 2, onClick = { dither = 2 },
                                shape = SegmentedButtonDefaults.itemShape(0, 2)
                            ) { Text("Bayer 8×8", maxLines = 1) }
                            SegmentedButton(
                                selected = dither == 3, onClick = { dither = 3 },
                                shape = SegmentedButtonDefaults.itemShape(1, 2)
                            ) { Text("阈值", maxLines = 1) }
                        }
                        AdjustableSliderRow(
                            label = "亮度",
                            value = brightness,
                            onValueChange = { brightness = it },
                            valueRange = -100f..100f,
                            step = 5f,
                            valueText = { "${it.toInt()}" },
                            modifier = Modifier.fillMaxWidth()
                        )
                        AdjustableSliderRow(
                            label = "对比",
                            value = contrast,
                            onValueChange = { contrast = it },
                            valueRange = 50f..250f,
                            step = 5f,
                            valueText = { "${it.toInt()}%" },
                            modifier = Modifier.fillMaxWidth()
                        )
                        AdjustableSliderRow(
                            label = "阈值",
                            value = threshold,
                            onValueChange = { threshold = it },
                            valueRange = 0f..255f,
                            step = 5f,
                            valueText = { "${it.toInt()}" },
                            modifier = Modifier.fillMaxWidth()
                        )
                        previewResult?.let { result ->
                            // 图片预览框高度为默认 340dp 的 1.75 倍
                            SlicePreview(result, previewHeight = 340.dp * 1.75f)
                            Text(
                                "打印位图 384×${result.totalRows} 点 · 分 ${result.pageCount} 片" +
                                    "（每片 ≤${T02Raster.SLICE_ROWS} 行，384×${T02Raster.SLICE_ROWS} 点内）",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } ?: run {
                Card {
                    Column(
                        Modifier.fillMaxWidth().padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("未选择图片", style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            if (state.devMode) "模拟器无照片时可点击「测试图案」"
                            else "点击「选择图片」从相册选择",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            // 底部留白,避免悬浮按钮遮挡内容
            Spacer(Modifier.height(88.dp))
        }

        // ---- 打印 / 走纸按钮:右下角 ----
        val canPrint = bitmap != null && state.connected && !state.printing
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
                onClick = {
                    val bmp = bitmap
                    if (bmp != null && canPrint) {
                        vm.printImage(bmp, settings, state.density)
                    }
                },
                modifier = Modifier.graphicsLayer { alpha = if (canPrint) 1f else 0.45f }
            ) {
                Icon(Icons.Default.Print, null)
                Spacer(Modifier.width(8.dp))
                Text(if (state.connected) "打印" else "未连接")
            }
        }
    }
}
