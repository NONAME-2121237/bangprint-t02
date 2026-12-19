package com.bangprint.t02.ui

import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import com.bangprint.t02.printer.FakeT02Printer
import com.bangprint.t02.printer.FontLibrary
import com.bangprint.t02.printer.FontOption
import com.bangprint.t02.printer.T02Bluetooth
import com.bangprint.t02.printer.T02Protocol
import com.bangprint.t02.printer.T02Raster
import com.bangprint.t02.printer.T02Session
import com.bangprint.t02.printer.TextLayout
import com.bangprint.t02.printer.TextStyleSpan
import java.io.File
import java.net.Socket
import java.util.concurrent.Executors
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class BtDevice(val name: String, val mac: String, val paired: Boolean)

/**
 * 蓝牙设备去重(扫描结果合并):
 * 1. 按 MAC 合并(忽略大小写/首尾空白——部分蓝牙栈 discovery 上报的 MAC 与
 *    bondedDevices 大小写不一致,严格字符串比较会短暂出现两个同 MAC 设备)
 * 2. 同名合并(同一台打印机的已配对 MAC 与扫描上报的首字节可能不同)
 * 优先级:已配对版本优先,其次名字非"(未命名)"优先。
 */
fun List<BtDevice>.dedupeByMac(): List<BtDevice> {
    val out = mutableListOf<BtDevice>()
    for (d in this) {
        val macKey = d.mac.trim().uppercase()
        val nameKey = d.name.trim()
        val idx = out.indexOfFirst { old ->
            old.mac.trim().uppercase() == macKey ||
                (nameKey != "(未命名)" &&
                    old.name.trim() != "(未命名)" &&
                    old.name.trim().equals(nameKey, ignoreCase = true))
        }
        if (idx < 0) {
            out.add(d)
        } else {
            val old = out[idx]
            out[idx] = when {
                old.paired != d.paired -> if (old.paired) old else d
                old.name.trim() == "(未命名)" && nameKey != "(未命名)" -> d
                else -> old
            }
        }
    }
    return out
}

/** T02 查询到的打印机信息（异步帧逐步填充） */
data class T02Info(
    val name: String = "",
    val mac: String = "",
    val sn: String = "",
    val fw: String = "",
    val battery: Int = -1,
    val paper: String = ""
)

data class UiState(
    val btAvailable: Boolean = true,
    val btEnabled: Boolean = false,
    val scanning: Boolean = false,
    val devices: List<BtDevice> = emptyList(),
    val connected: Boolean = false,
    val connectLabel: String = "未连接",
    val sessionMode: String = "",
    val info: T02Info? = null,
    val fakeMode: Boolean = false,
    val fakeRunning: Boolean = false,
    val fakeStats: String = "",
    val printing: Boolean = false,
    val printProgress: Float = 0f,
    /** 数据已发完，正在等打印机物理打印完成（实机整单只回 1 帧） */
    val printWaiting: Boolean = false,
    /** 等待阶段文案：已等待 / 预计总时长 */
    val printStage: String = "",
    val logs: List<String> = emptyList(),
    val lastError: String? = null,
    val devMode: Boolean = false,
    val density: Int = T02Protocol.DENSITY_LIGHT,
    val stableSend: Boolean = true
)

class PrintViewModel(app: Application) : AndroidViewModel(app) {

    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "t02-printer").apply { isDaemon = true }
    }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    // ---- 字体列表(系统族 + /system/fonts + /sdcard/Fonts + SAF 授权目录 + 私有目录)----
    private val _fontOptions = MutableStateFlow<List<FontOption>>(emptyList())
    val fontOptions: StateFlow<List<FontOption>> = _fontOptions.asStateFlow()

    private val _fontsDirUri = MutableStateFlow<String?>(null)
    val fontsDirUri: StateFlow<String?> = _fontsDirUri.asStateFlow()

    private val prefs by lazy {
        getApplication<Application>().getSharedPreferences("bang_print_t02", Context.MODE_PRIVATE)
    }

    init {
        _fontsDirUri.value = prefs.getString("fonts_dir_uri", null)
        _state.update {
            it.copy(
                density = prefs.getInt("density", T02Protocol.DENSITY_LIGHT).coerceIn(0, 2),
                stableSend = prefs.getBoolean("stable", true),
                devMode = prefs.getBoolean("dev", false)
            )
        }
        refreshFonts()
    }

    // ------------------------------------------------------------------
    // 字体
    // ------------------------------------------------------------------

    fun refreshFonts() {
        worker.execute {
            try {
                val ctx = getApplication<Application>()
                val list = buildList {
                    addAll(FontLibrary.systemFamilies().mapIndexed { i, e -> FontOption(e.label, systemIndex = i) })
                    addAll(FontLibrary.scanSystemFontFiles().map { FontOption(it.label, path = it.path) })
                    addAll(FontLibrary.scanExternalFonts(File("/sdcard/Fonts")).map { FontOption(it.label, path = it.path) })
                    addAll(FontLibrary.scanAppFonts(ctx).map { FontOption(it.label, path = it.path) })
                    _fontsDirUri.value?.let { uriStr ->
                        runCatching {
                            FontLibrary.scanDocumentFonts(ctx, Uri.parse(uriStr))
                        }.getOrElse { emptyList() }
                            .map { FontOption(it.label, path = it.path) }
                            .let { addAll(it) }
                    }
                }
                _fontOptions.value = list
            } catch (e: Exception) {
                log("字体扫描失败: ${e.message}")
            }
        }
    }

    fun grantFontsDir(uri: Uri) {
        try {
            val ctx = getApplication<Application>()
            ctx.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            prefs.edit().putString("fonts_dir_uri", uri.toString()).apply()
            _fontsDirUri.value = uri.toString()
            log("字体目录已授权: $uri")
            refreshFonts()
        } catch (e: Exception) {
            log("字体目录授权失败: ${e.message}")
            _state.update { it.copy(lastError = "字体目录授权失败: ${e.message}") }
        }
    }

    fun clearFontsDir() {
        try {
            _fontsDirUri.value?.let { uriStr ->
                runCatching {
                    getApplication<Application>().contentResolver
                        .releasePersistableUriPermission(
                            Uri.parse(uriStr),
                            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        )
                }
            }
        } catch (_: Exception) {}
        prefs.edit().remove("fonts_dir_uri").apply()
        _fontsDirUri.value = null
        log("已取消字体目录授权")
        refreshFonts()
    }

    // ------------------------------------------------------------------
    // 蓝牙 / 仿真打印机
    // ------------------------------------------------------------------

    private val btManager = app.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val btAdapter: BluetoothAdapter? = btManager?.adapter

    @Volatile
    private var session: T02Session? = null

    @Volatile
    private var fakeServer: FakeT02Printer? = null

    /** 图片页待打印位图(提升到 VM,避免 Tab 切换丢失) */
    @Volatile
    var pendingImage: Bitmap? = null
        private set

    fun setPendingImage(bmp: Bitmap?) {
        pendingImage = bmp
    }

    private val logLimit = 200

    fun logError(msg: String) = log(msg)

    fun setDevMode(on: Boolean) {
        prefs.edit().putBoolean("dev", on).apply()
        _state.update { it.copy(devMode = on) }
        log(if (on) "开发者选项已开启" else "开发者选项已关闭")
    }

    /** 图片打印浓度（0=淡 1=适中 2=浓），持久化 */
    fun setDensity(density: Int) {
        val d = density.coerceIn(0, 2)
        prefs.edit().putInt("density", d).apply()
        _state.update { it.copy(density = d) }
    }

    /** 稳定发送（512B/8ms），长图防丢数据 */
    fun setStableSend(on: Boolean) {
        prefs.edit().putBoolean("stable", on).apply()
        _state.update { it.copy(stableSend = on) }
        session?.setStableMode(on)
        log(if (on) "已开启稳定发送（512 字节/包）" else "已关闭稳定发送（1024 字节/包）")
    }

    private fun log(msg: String) {
        _state.update { s ->
            val ts = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())
            s.copy(logs = (s.logs + "[$ts] $msg").takeLast(logLimit))
        }
    }

    private fun fail(e: Exception) {
        log("!! ${e.message}")
        _state.update {
            it.copy(
                lastError = e.message, connected = false, connectLabel = "连接失败",
                printing = false, printWaiting = false, printStage = ""
            )
        }
    }

    fun refreshBtState() {
        _state.update {
            it.copy(btAvailable = btAdapter != null, btEnabled = btAdapter?.isEnabled == true)
        }
    }

    fun enableBluetooth() {
        val a = btAdapter ?: return
        if (!a.isEnabled) {
            try {
                @Suppress("DEPRECATION")
                a.enable()
            } catch (e: Exception) {
                log("开启蓝牙失败: ${e.message}")
            }
        }
    }

    private val scanReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                BluetoothDevice.ACTION_FOUND -> {
                    val dev: BluetoothDevice? =
                        if (Build.VERSION.SDK_INT >= 33) {
                            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                        } else {
                            @Suppress("DEPRECATION")
                            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                        }
                    if (dev != null) {
                        val name = try {
                            dev.name ?: "(未命名)"
                        } catch (_: SecurityException) {
                            "(未命名)"
                        }
                        val d = BtDevice(name, dev.address, dev.bondState == BluetoothDevice.BOND_BONDED)
                        _state.update { s -> s.copy(devices = (s.devices + d).dedupeByMac()) }
                    }
                }
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                    _state.update { it.copy(scanning = false) }
                    log("扫描结束")
                }
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val st = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)
                    _state.update { it.copy(btEnabled = st == BluetoothAdapter.STATE_ON) }
                }
            }
        }
    }

    private var receiverRegistered = false

    fun scanBluetooth() {
        val a = btAdapter ?: run {
            log("本机无蓝牙适配器(模拟器请在设置中开启,或使用仿真模式)")
            return
        }
        if (!a.isEnabled) {
            log("蓝牙未开启")
            refreshBtState()
            return
        }
        if (!receiverRegistered) {
            val f = IntentFilter().apply {
                addAction(BluetoothDevice.ACTION_FOUND)
                addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
                addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            }
            getApplication<Application>().registerReceiver(scanReceiver, f)
            receiverRegistered = true
        }
        val paired = try {
            a.bondedDevices?.map { BtDevice(it.name ?: "(未命名)", it.address, true) } ?: emptyList()
        } catch (_: SecurityException) {
            emptyList()
        }
        _state.update {
            it.copy(devices = paired.dedupeByMac(), scanning = true, lastError = null)
        }
        log("开始扫描蓝牙(名称含 T02/M02/Phomemo 为打印机候选)...")
        try {
            if (a.isDiscovering) a.cancelDiscovery()
            a.startDiscovery()
        } catch (e: Exception) {
            log("扫描失败: ${e.message}")
            _state.update { it.copy(scanning = false) }
        }
    }

    fun toggleFakeMode(on: Boolean) {
        _state.update { it.copy(fakeMode = on) }
        if (on) {
            worker.execute {
                try {
                    val fake = FakeT02Printer(port = 19081) { msg -> log("[仿真打印机] $msg") }
                    fake.start()
                    fakeServer = fake
                    _state.update { it.copy(fakeRunning = true, fakeStats = "仿真打印机监听 127.0.0.1:19081") }
                } catch (e: Exception) {
                    log("仿真打印机启动失败: ${e.message}")
                }
            }
        } else {
            disconnect()
            worker.execute {
                fakeServer?.stop()
                fakeServer = null
                _state.update { it.copy(fakeRunning = false, fakeStats = "") }
            }
        }
    }

    private fun updateFakeStats() {
        val f = fakeServer ?: return
        _state.update { it.copy(fakeStats = f.statsText()) }
    }

    // ------------------------------------------------------------------
    // 连接
    // ------------------------------------------------------------------

    fun connect(mac: String, name: String, fake: Boolean = false) {
        disconnect()
        _state.update {
            it.copy(connected = false, connectLabel = "连接 $name...", lastError = null, info = null)
        }
        worker.execute {
            try {
                if (!fake) {
                    try {
                        if (btAdapter?.isDiscovering == true) btAdapter?.cancelDiscovery()
                    } catch (_: Exception) {}
                }
                val newSession: T02Session
                if (fake) {
                    val socket = Socket("127.0.0.1", 19081)
                    newSession = T02Session(
                        input = socket.getInputStream(),
                        output = socket.getOutputStream(),
                        closer = socket,
                        log = { log(it) },
                        onPacket = { handlePacket(it) },
                        onPrintDone = { log("打印机回报: 打印完成 (1A 0F 0C)") },
                        onDisconnected = { reason ->
                            _state.update {
                                it.copy(connected = false, connectLabel = "连接断开", sessionMode = "")
                            }
                            log(reason)
                        }
                    )
                } else {
                    val dev = btAdapter?.getRemoteDevice(mac) ?: throw Exception("无法解析设备 $mac")
                    val socket = T02Bluetooth.openSocket(dev)
                    newSession = T02Session(
                        input = socket.inputStream,
                        output = socket.outputStream,
                        closer = socket,
                        log = { log(it) },
                        onPacket = { handlePacket(it) },
                        onPrintDone = { log("打印机回报: 打印完成 (1A 0F 0C)") },
                        onDisconnected = { reason ->
                            _state.update {
                                it.copy(connected = false, connectLabel = "连接断开", sessionMode = "")
                            }
                            log(reason)
                        }
                    )
                }
                newSession.setStableMode(_state.value.stableSend)
                newSession.start()
                session = newSession
                _state.update {
                    it.copy(
                        connected = true,
                        connectLabel = name,
                        sessionMode = if (fake) "仿真打印机" else "T02 SPP",
                        info = T02Info(name = name, mac = mac)
                    )
                }
                log("连接成功: $name" + if (fake) " (仿真)" else "")
                updateFakeStats()
                newSession.sendInfoQueries()
            } catch (e: Exception) {
                fail(e)
            }
        }
    }

    fun disconnect() {
        val s = session
        session = null
        worker.execute {
            runCatching { s?.close() }
            _state.update {
                it.copy(connected = false, connectLabel = "未连接", info = null, sessionMode = "")
            }
        }
    }

    // ------------------------------------------------------------------
    // 收包解析（T02 异步帧）
    // ------------------------------------------------------------------

    private fun handlePacket(data: ByteArray) {
        if (_state.value.devMode) log("← " + hexPreview(data))
        if (data.size < 3 || data[0].toInt() and 0xFF != 0x1A) return
        when (data[1].toInt() and 0xFF) {
            0x08 -> {
                if (data.size >= 17) {
                    val sb = StringBuilder()
                    for (i in 2 until 17) {
                        val c = data[i].toInt() and 0xFF
                        if (c in 32..126) sb.append(c.toChar())
                    }
                    updateInfo { it.copy(sn = sb.toString()) }
                }
            }
            0x07 -> {
                if (data.size >= 5) {
                    val fw = "${data[2].toInt() and 0xFF}.${data[3].toInt() and 0xFF}.${data[4].toInt() and 0xFF}"
                    updateInfo { it.copy(fw = fw) }
                }
            }
            0x04 -> {
                if (data.size >= 3) {
                    // 官方定义：0xA1/0xA2 = 低电量 10%，0xA3 = 3%，其余为百分比
                    val raw = data[2].toInt() and 0xFF
                    val pct = when (raw) {
                        0xA1, 0xA2 -> 10
                        0xA3 -> 3
                        else -> raw
                    }
                    updateInfo { it.copy(battery = pct) }
                }
            }
            0x06 -> {
                if (data.size >= 3) {
                    val paper = if (data[2].toInt() and 0xFF == 0x88) "缺纸" else "有纸"
                    updateInfo { it.copy(paper = paper) }
                }
            }
            0x05 -> {
                if (data.size >= 3) {
                    log("上盖 " + if (data[2].toInt() and 0xFF == 0x98) "关闭" else "打开")
                }
            }
        }
    }

    private fun updateInfo(block: (T02Info) -> T02Info) {
        _state.update { s ->
            val base = s.info ?: T02Info(name = s.connectLabel, mac = "")
            s.copy(info = block(base))
        }
    }

    private fun hexPreview(d: ByteArray): String {
        val n = minOf(d.size, 20)
        val sb = StringBuilder()
        for (i in 0 until n) {
            if (i > 0) sb.append(' ')
            sb.append("%02X".format(d[i].toInt() and 0xFF))
        }
        if (d.size > n) sb.append(" … (").append(d.size).append("B)")
        return sb.toString()
    }

    // ------------------------------------------------------------------
    // 打印
    // ------------------------------------------------------------------

    /** 文本打印：富文本渲染 → 按 384 宽补白 → 二值化 → 128 行分片 → 逐片发送（文字固定浓浓度） */
    fun printText(text: String, opts: TextLayout.Options, spans: List<TextStyleSpan> = emptyList()) {
        worker.execute {
            try {
                val bmp = TextLayout.render(text, density(), opts, spans)
                if (bmp == null) {
                    log("文本为空")
                    return@execute
                }
                val result = T02Raster.buildSlicesPadded(
                    bmp,
                    T02Raster.Settings(
                        dither = T02Raster.DitherMode.NONE,
                        brightness = 0,
                        contrast = 100,
                        threshold = 129
                    )
                )
                bmp.recycle()
                if (result.truncated) {
                    log("文字超长，已截断到 ${T02Protocol.MAX_TOTAL_ROWS} 行（约 ${result.heightMm()}mm）")
                }
                printSlices(result, T02Protocol.DENSITY_DARK, "文字 ${text.length} 字符")
            } catch (e: Exception) {
                fail(e)
            }
        }
    }

    /** 图片打印：等比缩放到 384 宽 → 抖动二值化 → 128 行分片；浓度取图片页选择 */
    fun printImage(bitmap: Bitmap, settings: T02Raster.Settings, density: Int = _state.value.density) {
        worker.execute {
            try {
                val result = T02Raster.buildSlices(bitmap, settings)
                if (result.truncated) {
                    log("图片超长，已截断到 ${T02Protocol.MAX_TOTAL_ROWS} 行（约 ${result.heightMm()}mm）")
                }
                printSlices(result, density, "图片 384×${result.totalRows}")
            } catch (e: Exception) {
                fail(e)
            }
        }
    }

    /** 开发者选项：打印测试图案 */
    fun printTestPattern() {
        worker.execute {
            try {
                val bmp = T02Raster.testPatternBitmap()
                val result = T02Raster.buildSlices(
                    bmp,
                    T02Raster.Settings(dither = T02Raster.DitherMode.APP_JJN)
                )
                bmp.recycle()
                printSlices(result, T02Protocol.DENSITY_MEDIUM, "测试图案")
            } catch (e: Exception) {
                fail(e)
            }
        }
    }

    /** 手动走纸：空白光栅任务，固定 36 行 ≈ 4.5mm */
    fun feed() {
        if (_state.value.printing) return
        val s = session ?: run {
            _state.update { it.copy(lastError = "未连接") }
            log("未连接打印机")
            return
        }
        worker.execute {
            try {
                s.setStableMode(_state.value.stableSend)
                s.send(T02Protocol.feedTask(T02Protocol.MANUAL_FEED_ROWS))
                log("手动走纸 ${T02Protocol.MANUAL_FEED_ROWS} 行（约 4.5mm）")
                Thread.sleep(200)
                s.send(T02Protocol.statusQuery())
            } catch (e: Exception) {
                fail(e)
            }
        }
    }

    /**
     * 公共打印流程：一个任务头 + 连续多片「384×≤128 光栅」，
     * 然后等实机整单打印完成（固件只在整单结束时回 1 帧 1A 0F 0C），
     * 最后发送 144 行空白光栅（约 18mm）走纸并查询状态。
     */
    private fun printSlices(result: T02Raster.Result, density: Int, what: String) {
        val s = session
        if (s == null) {
            log("未连接打印机(可开启仿真模式测试)")
            _state.update { it.copy(lastError = "未连接", printing = false) }
            return
        }
        if (result.slices.isEmpty() || result.totalRows <= 0) {
            log("没有可打印内容")
            return
        }

        _state.update { it.copy(printing = true, printProgress = 0f, lastError = null) }
        try {
            s.setStableMode(_state.value.stableSend)
            val totalBytes = result.slices.sumOf { it.packed.size }.coerceAtLeast(1)
            var sentBytes = 0

            // 整个长图作为一个打印任务：任务头只发一次，光栅按 128 行分片连续下发。
            s.expectPrintDone()
            s.send(T02Protocol.taskHeader(density))

            result.slices.forEachIndexed { index, slice ->
                s.send(T02Protocol.rasterFrame(slice.rows, slice.packed)) { sent, _ ->
                    _state.update {
                        it.copy(printProgress = ((sentBytes + sent).toFloat() / totalBytes).coerceIn(0f, 1f))
                    }
                }
                sentBytes += slice.packed.size
                _state.update {
                    it.copy(printProgress = (sentBytes.toFloat() / totalBytes).coerceIn(0f, 1f))
                }
                if ((index + 1) % 8 == 0 || index == result.pageCount - 1) {
                    log("已发送 ${index + 1}/${result.pageCount} 片（384×${slice.rows} 点/片）")
                }
            }

            log("全部 ${result.pageCount} 片数据已发送：${result.totalRows} 行 ≈ ${result.heightMm()}mm")
            // 实测 FW 3.2.10：整单无论多少片，只在打印结束时回 1 帧 1A 0F 0C。
            val estSec = estimatePrintSeconds(result.totalRows)
            log("等待打印完成回报（整单 1 帧，预计约 ${estSec}s）…")
            _state.update {
                it.copy(
                    printWaiting = true,
                    printStage = "打印机打印中… 0s / 约 ${estSec}s"
                )
            }
            val waitStart = System.currentTimeMillis()
            // 超时只作兜底：实机走纸约 21ms/行，按 30ms/行 + 10s 留足余量
            val timeout = maxOf(30_000L, 10_000L + result.totalRows * 30L)
            val done = s.awaitPrintDoneSettled(timeout) { waited ->
                _state.update {
                    it.copy(printStage = "打印机打印中… ${waited / 1000}s / 约 ${estSec}s")
                }
            }
            val waited = System.currentTimeMillis() - waitStart
            _state.update { it.copy(printWaiting = false, printStage = "") }
            log(
                "完成帧 ${s.printDoneFrames} 帧，等待 ${waited / 1000.0}s" +
                    if (done) {
                        "（打印机回报打印完成 1A 0F 0C）"
                    } else {
                        "（等待完成帧超时 ${timeout / 1000}s，继续走纸）"
                    }
            )
            Thread.sleep(if (done) 300 else 800)
            s.send(T02Protocol.feedTask())
            log("空白光栅走纸 ${T02Protocol.FEED_ROWS} 行（约 18mm）")
            Thread.sleep(200)
            s.send(T02Protocol.statusQuery())
            updateFakeStats()
            log("打印完成：$what")
        } catch (e: Exception) {
            fail(e)
        } finally {
            _state.update {
                it.copy(printing = false, printProgress = 0f, printWaiting = false, printStage = "")
            }
        }
    }

    /** 实机走纸速度实测约 21ms/行（≈6mm/s），加约 2s 任务启动开销 */
    private fun estimatePrintSeconds(rows: Int): Int = (2 + rows * 21L / 1000L).toInt()

    private fun density(): Float = getApplication<Application>().resources.displayMetrics.density
}
