package com.bangprint.t02.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.viewmodel.compose.viewModel

private data class Tab(val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab("连接", Icons.Default.Home),
    Tab("文字", Icons.Default.TextFields),
    Tab("图片", Icons.Default.Photo),
    Tab("设置", Icons.Default.Settings)
)

@Composable
fun BangPrintApp(vm: PrintViewModel = viewModel()) {
    var selected by rememberSaveable { mutableIntStateOf(0) }
    // 各 Tab 状态独立保存,切换时不销毁(图片/文本编辑内容保留)
    val stateHolder = rememberSaveableStateHolder()
    Scaffold(
        bottomBar = {
            NavigationBar {
                tabs.forEachIndexed { i, tab ->
                    NavigationBarItem(
                        selected = selected == i,
                        onClick = { selected = i },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) }
                    )
                }
            }
        }
    ) { padding ->
        stateHolder.SaveableStateProvider(selected.toString()) {
            when (selected) {
                0 -> ConnectScreen(vm, Modifier.padding(padding))
                1 -> TextScreen(vm, Modifier.padding(padding))
                2 -> ImageScreen(vm, Modifier.padding(padding))
                3 -> SettingsScreen(vm, Modifier.padding(padding))
            }
        }
    }
}
