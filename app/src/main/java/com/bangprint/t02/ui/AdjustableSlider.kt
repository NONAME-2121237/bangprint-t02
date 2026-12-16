package com.bangprint.t02.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 带快速/高精度微调的滑条行:
 * - 点击行首文字(label,如"字号""亮度")展开/收起
 * - 展开后下一排显示 `[- 输入框 +]`:`+`/`-` 快速步进,输入框直接输入精确值
 */
@Composable
fun AdjustableSliderRow(
    label: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    step: Float,
    valueText: (Float) -> String,
    modifier: Modifier = Modifier,
    decimals: Int = 0
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var inputText by rememberSaveable { mutableStateOf(formatValue(value, decimals)) }
    var focused by rememberSaveable { mutableStateOf(false) }

    // 外部值变化(滑条/加减/其他)时回写输入框;输入框聚焦编辑期间不回写,避免打断输入
    LaunchedEffect(value) {
        if (!focused) inputText = formatValue(value, decimals)
    }

    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "$label ${if (expanded) "▾" else "▸"}",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier
                    .width(52.dp)
                    .clickable { expanded = !expanded }
            )
            Slider(
                value = value,
                onValueChange = onValueChange,
                valueRange = valueRange,
                modifier = Modifier.weight(1f)
            )
            Text(
                valueText(value),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.width(56.dp),
                textAlign = TextAlign.End
            )
        }
        if (expanded) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
            ) {
                Spacer(Modifier.width(52.dp))
                IconButton(
                    onClick = { onValueChange((value - step).coerceIn(valueRange)) },
                    enabled = value > valueRange.start
                ) {
                    Icon(Icons.Default.Remove, contentDescription = "减小 $label")
                }
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { input ->
                        inputText = input
                        val v = input.toFloatOrNull()
                        if (v != null && v.isFinite()) {
                            onValueChange(v.coerceIn(valueRange))
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .onFocusChanged { focused = it.isFocused },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    textStyle = MaterialTheme.typography.bodyMedium
                )
                IconButton(
                    onClick = { onValueChange((value + step).coerceIn(valueRange)) },
                    enabled = value < valueRange.endInclusive
                ) {
                    Icon(Icons.Default.Add, contentDescription = "增大 $label")
                }
            }
        }
    }
}

private fun formatValue(v: Float, decimals: Int): String =
    if (decimals <= 0) v.roundToInt().toString()
    else String.format(Locale.US, "%.${decimals}f", v)
