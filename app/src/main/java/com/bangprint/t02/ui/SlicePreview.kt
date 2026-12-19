package com.bangprint.t02.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.bangprint.t02.printer.T02Protocol
import com.bangprint.t02.printer.T02Raster
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 长图分片预览：视觉上是一张连续的超长图，实际由多片 384×≤128 的预览
 * 在 [LazyColumn] 中无缝拼接而成，只有可见的片才会生成位图。
 * 极端比例（如 1:15）也不会创建整张巨型预览位图。
 */
@Composable
fun SlicePreview(
    result: T02Raster.Result,
    modifier: Modifier = Modifier,
    previewHeight: Dp = 340.dp,
) {
    if (result.slices.isEmpty()) return

    Column(modifier = modifier) {
        Text(
            text = "长图预览：${result.pageCount} 片无缝拼接 · " +
                "${result.totalRows} 行 ≈ ${result.heightMm()}mm（可滚动查看）",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(previewHeight)
                .background(Color.White)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant)
                .clipToBounds()
        ) {
            // 关闭拉伸/回弹效果，滑动预览时不做弹性动画
            CompositionLocalProvider(LocalOverscrollFactory provides null) {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    itemsIndexed(result.slices) { index, _ ->
                        SlicePage(result = result, index = index)
                    }
                }
            }
        }
    }
}

@Composable
private fun SlicePage(
    result: T02Raster.Result,
    index: Int,
) {
    val slice = result.slices[index]
    val bmp by produceState<Bitmap?>(initialValue = null, result, index) {
        value = withContext(Dispatchers.Default) { result.previewAt(index) }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(T02Protocol.PRINT_WIDTH.toFloat() / slice.rows)
            .background(Color.White)
    ) {
        bmp?.let { bitmap ->
            Canvas(Modifier.fillMaxSize()) {
                drawImage(
                    image = bitmap.asImageBitmap(),
                    dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                    // 点阵预览保持硬边，避免双线性把抖动点糊成灰
                    filterQuality = FilterQuality.None
                )
            }
        }
    }
}
