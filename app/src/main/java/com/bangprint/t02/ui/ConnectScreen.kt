package com.bangprint.t02.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val btPermissions = if (Build.VERSION.SDK_INT >= 31) {
    arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
} else {
    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
}

@Composable
fun ConnectScreen(vm: PrintViewModel, modifier: Modifier = Modifier) {
    val state by vm.state.collectAsStateSafe()

    LaunchedEffect(Unit) {
        vm.refreshBtState()
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        vm.refreshBtState()
        vm.scanBluetooth()
    }
    val hasPerm = hasBtPermission()
    val info = state.info

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // ---- 状态卡 ----
        item {
            ElevatedCard(colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            if (state.connected) Icons.Default.Bluetooth else Icons.Default.BluetoothDisabled,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(
                                if (state.connected) "已连接: ${state.connectLabel}" else state.connectLabel,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Text(
                                buildString {
                                    if (state.sessionMode.isNotEmpty()) append("模式: ${state.sessionMode}  ")
                                    if (info != null && info.battery >= 0) append("电量 ${info.battery}%  ")
                                    if (info != null && info.paper.isNotEmpty()) append("纸张 ${info.paper}  ")
                                    if (info != null && info.sn.isNotEmpty()) append("SN ${info.sn}")
                                }.ifEmpty { if (state.fakeRunning) "仿真打印机运行中" else "尚未连接" },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                            )
                        }
                    }
                    if (state.printing) {
                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (state.printWaiting) {
                                // 数据已发完，实机正在物理打印：用不确定进度表示仍在工作
                                CircularProgressIndicator(
                                    modifier = Modifier.size(22.dp),
                                    strokeWidth = 3.dp
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    state.printStage.ifEmpty { "打印机打印中…" },
                                    style = MaterialTheme.typography.bodySmall
                                )
                            } else {
                                CircularProgressIndicator(
                                    progress = { state.printProgress },
                                    modifier = Modifier.size(22.dp),
                                    strokeWidth = 3.dp
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    "发送数据 ${(state.printProgress * 100).toInt()}%",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                    state.lastError?.let {
                        Spacer(Modifier.height(6.dp))
                        Text("⚠ $it", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        // ---- 蓝牙控制 ----
        item {
            Card {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("蓝牙", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        AssistChip(
                            onClick = { vm.enableBluetooth() },
                            label = { Text(if (state.btEnabled) "已开启" else "点击开启") }
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = {
                                if (hasPerm) vm.scanBluetooth()
                                else permLauncher.launch(btPermissions)
                            },
                            enabled = !state.scanning
                        ) {
                            Icon(Icons.Default.Refresh, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (state.scanning) "扫描中..." else "扫描设备")
                        }
                        FilledTonalButton(onClick = { vm.disconnect() }, enabled = state.connected) {
                            Icon(Icons.Default.PowerSettingsNew, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("断开")
                        }
                    }
                    if (!state.btAvailable) {
                        Text(
                            "未检测到蓝牙适配器。模拟器请在系统设置开启蓝牙,或使用下方仿真模式。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }

        // ---- 设备列表(非打印机候选设备仅开发者选项开启后显示) ----
        val visibleDevices = (if (state.devMode) state.devices
        else state.devices.filter { isT02PrinterName(it.name) }).dedupeByMac()
        item {
            Text("设备(${visibleDevices.size})", style = MaterialTheme.typography.titleSmall)
        }
        items(visibleDevices, key = { it.mac }) { dev ->
            Card(
                onClick = { vm.connect(dev.mac, dev.name) },
                enabled = !state.printing
            ) {
                ListItem(
                    headlineContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(dev.name, fontWeight = if (isT02PrinterName(dev.name)) FontWeight.Bold else FontWeight.Normal)
                            if (isT02PrinterName(dev.name)) {
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "打印机候选", style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    },
                    supportingContent = { Text(dev.mac + if (dev.paired) " · 已配对" else "") },
                    leadingContent = { Icon(Icons.Default.Bluetooth, null, tint = MaterialTheme.colorScheme.primary) }
                )
            }
        }
        if (state.scanning) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("正在扫描附近蓝牙设备...", style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        // ---- 仿真模式(开发者选项) ----
        if (state.devMode) {
            item {
                Card {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Info, null, tint = MaterialTheme.colorScheme.tertiary)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text("仿真打印机(本地 T02)", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "在模拟器内模拟 T02 命令解析（任务头/光栅/完成帧/信息查询），无需真机验证整条打印链路",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            Switch(checked = state.fakeMode, onCheckedChange = { vm.toggleFakeMode(it) })
                        }
                        if (state.fakeRunning) {
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    state.fakeStats, style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace
                                )
                                OutlinedButton(
                                    onClick = { vm.connect("00:00:00:00:00:00", "仿真打印机", fake = true) },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("连接仿真打印机")
                                }
                            }
                        }
                    }
                }
            }
        }

        // ---- 打印机信息 ----
        if (info != null) {
            item {
                Card {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("打印机信息", style = MaterialTheme.typography.titleSmall)
                        HorizontalDivider(Modifier.padding(vertical = 6.dp))
                        InfoRow("名称", info.name)
                        InfoRow("MAC", info.mac)
                        InfoRow("SN", info.sn)
                        InfoRow("固件", info.fw)
                        if (info.battery >= 0) InfoRow("电量", "${info.battery}%")
                        InfoRow("纸张", info.paper)
                    }
                }
            }
        }

        // ---- 测试按钮(开发者选项) ----
        if (state.devMode) {
            item {
                Button(
                    onClick = { vm.printTestPattern() },
                    enabled = state.connected && !state.printing,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("打印测试图案(384点)")
                }
            }
        }

        // ---- 日志(开发者选项) ----
        if (state.devMode) {
            item {
                Text("日志", style = MaterialTheme.typography.titleSmall)
            }
            items(state.logs.takeLast(60).reversed()) { line ->
                Text(
                    line,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    if (value.isBlank()) return
    Row {
        Text(
            "$label", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(80.dp)
        )
        Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
    }
}

/** T02 及常见便携热敏打印机命名（T02/M02/Phomemo/汉印/芯烨等） */
internal fun isT02PrinterName(name: String): Boolean =
    Regex(
        "(?i)(t02|m02|m03|m04|m08|q02|tp20|tk20|tk32|y02|phomemo|趣印|printer|print|打印|" +
            "hm-?a300|a300s|hm-?e310|bang|pt-?210|pt-?260|xprinter|佳博|芯烨|汉印|hprt)"
    ).containsMatchIn(name)
