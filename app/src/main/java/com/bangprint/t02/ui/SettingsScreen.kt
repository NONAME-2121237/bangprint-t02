package com.bangprint.t02.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bangprint.t02.printer.T02Protocol

/** 开源组件清单(名称 / 许可证,与 gradle 依赖一致) */
private data class OssComponent(val name: String, val license: String)

private val ossComponents = listOf(
    OssComponent("Kotlin", "Apache License 2.0"),
    OssComponent("Kotlin Coroutines (kotlinx-coroutines)", "Apache License 2.0"),
    OssComponent("Jetpack Compose (UI / Material 3 / Icons)", "Apache License 2.0"),
    OssComponent("AndroidX Core / Activity / Lifecycle / DocumentFile", "Apache License 2.0"),
    OssComponent("JUnit 4(测试依赖)", "Eclipse Public License 1.0")
)

@Composable
fun SettingsScreen(vm: PrintViewModel, modifier: Modifier = Modifier) {
    val state by vm.state.collectAsStateSafe()
    val fontOptions by vm.fontOptions.collectAsStateSafe()
    val fontsDirUri by vm.fontsDirUri.collectAsStateSafe()

    // 系统文件选择器:选择字体目录(如 /sdcard/Fonts),授权后持久化
    val treeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            vm.grantFontsDir(uri)
        }
    }

    val customFontCount = fontOptions.count { it.path != null }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // ---- 开发者选项 ----
        Card {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Settings, null, tint = MaterialTheme.colorScheme.tertiary)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("开发者选项", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "开启后显示:测试图案按钮、仿真打印机、调试日志、非打印机候选设备",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Switch(checked = state.devMode, onCheckedChange = { vm.setDevMode(it) })
                }
            }
        }

        // ---- 打印与连接(T02 专属) ----
        Card {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Print, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("打印与连接", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "T02 专用:打印完成后以空白光栅自动走纸 ${T02Protocol.FEED_ROWS} 行(约 18mm);" +
                                "手动走纸 ${T02Protocol.MANUAL_FEED_ROWS} 行(约 4.5mm);" +
                                "长内容按 384×${T02Protocol.SLICE_ROWS} 点分片发送",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("稳定发送", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "512 字节/包、包间 8ms,长图防丢数据(默认开启)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = state.stableSend, onCheckedChange = { vm.setStableSend(it) })
                }
                Button(
                    onClick = { vm.feed() },
                    enabled = state.connected && !state.printing,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("手动走纸(约 4.5mm)")
                }
            }
        }

        // ---- 字体文件夹权限(S /sdcard/Fonts)----
        Card {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.FolderOpen, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("字体文件夹", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Android 11+ 无法直接读取 /sdcard/Fonts,需授权目录读取权限后自动扫描字体(ttf/otf/ttc)",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                if (fontsDirUri != null) {
                    Text(
                        "已授权 · 扫描到 $customFontCount 款自定义字体",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = { treeLauncher.launch(null) }) {
                            Text("重新选择文件夹")
                        }
                        OutlinedButton(onClick = { vm.clearFontsDir() }) {
                            Text("取消授权")
                        }
                    }
                } else {
                    Button(onClick = { treeLauncher.launch(null) }) {
                        Icon(Icons.Default.FolderOpen, null)
                        Spacer(Modifier.width(8.dp))
                        Text("选择字体文件夹(如 /sdcard/Fonts)")
                    }
                }
            }
        }

        // ---- 关于与开源许可 ----
        Card {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Info, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(10.dp))
                    Text("关于", style = MaterialTheme.typography.titleSmall)
                }
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                AboutRow("应用", "BangPrint T02(帮帮打印 T02 版)")
                AboutRow("版本", "2.1.0")
                AboutRow("机型", "Phomemo T02 · 384 点 / 203dpi")
                AboutRow("协议", "蓝牙 SPP · ESC/POS GS v 0")
                AboutRow("走纸", "自动 ${T02Protocol.FEED_ROWS} 行 ≈ 18mm；手动 ${T02Protocol.MANUAL_FEED_ROWS} 行 ≈ 4.5mm")
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                Text("开源许可", style = MaterialTheme.typography.titleSmall)
                ossComponents.forEach { c ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            c.name, style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            c.license, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
                Text(
                    "本项目采用「BangPrint 非商用开源许可证」(基于 MIT 增加非商用条款)," +
                        "完整条款见仓库 LICENSE。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun AboutRow(label: String, value: String) {
    Row {
        Text(
            label, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(88.dp)
        )
        Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
    }
}
