package com.bangprint.t02;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/**
 * 四页结构对齐 BangPrint：连接 / 文字 / 图片 / 设置。
 * 连接页自动扫描并筛选打印机候选设备，支持记住上次设备自动重连。
 */
public class MainActivity extends Activity implements PrinterLink.Listener {

    private static final int REQ_PICK_IMAGE = 1001;
    private static final int REQ_PERM = 1002;
    private static final int REQ_EDIT_IMAGE = 1003;
    private static final String PREFS = "t02";

    private static final int BG = 0xFF0E1116;
    private static final int CARD = 0xFF161A21;
    private static final int CARD2 = 0xFF1E232C;
    private static final int STROKE = 0xFF262D38;
    private static final int TEXT = 0xFFF2F5FA;
    private static final int MUTED = 0xFF98A2B3;
    private static final int ACCENT = 0xFF5B8CFF;
    private static final int ACCENT_DARK = 0xFF1B2B4A;
    private static final int GREEN = 0xFF33D69F;
    private static final int RED = 0xFFFF6B6B;

    /** 常见便携热敏打印机命名（T02/M02/Phomemo/汉印/芯烨等） */
    private static final Pattern PRINTER_NAME = Pattern.compile(
            "(?i)(t02|m02|m03|m04|m08|q02|tp20|tk20|tk32|y02|phomemo|趣印|printer|print|打印|"
                    + "hm-?a300|a300s|hm-?e310|bang|pt-?210|pt-?260|xprinter|佳博|芯烨|汉印|hprt)");

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final List<String> logLines = new ArrayList<>();
    private final Map<String, DeviceEntry> devices = new LinkedHashMap<>();
    private final TextView[] ditherPills = new TextView[4];
    private final TextView[] alignPills = new TextView[3];
    private final TextView[] flowPills = new TextView[2];

    private PrinterLink link;
    private BluetoothAdapter adapter;
    private SharedPreferences prefs;

    private final Screen[] screens = new Screen[4];
    private final TextView[] tabLabels = new TextView[4];
    private final View[] tabIndicators = new View[4];

    // 连接页
    private LinearLayout statusCard;
    private TextView statusTitle;
    private TextView statusSub;
    private TextView btChip;
    private TextView scanBtn;
    private TextView disconnectBtn;
    private TextView scanHint;
    private TextView deviceCount;
    private LinearLayout deviceList;
    private LinearLayout infoCard;
    private LinearLayout infoRows;
    private LinearLayout logCard;
    private TextView logText;
    private ScrollView logScroll;

    // 文字页
    private EditText textInput;
    private TextView textSizeLabel;
    private SeekBar textSizeBar;
    private TextView lineSpacingLabel;
    private ImageView textPreview;
    private TextView textInfo;
    private TextView printTextBtn;

    // 图片页
    private ImageView imagePreview;
    private TextView imageInfo;
    private TextView adjustLabel;
    private SeekBar adjustBar;
    private TextView contrastLabel;
    private TextView thresholdLabel;
    private TextView printImageBtn;

    // 设置页
    private CheckBox stableBox;
    private CheckBox autoBox;
    private CheckBox devBox;
    private TextView feedBtn;

    // 打印参数（文字/图片页各自有控件，共用同一组值）
    private final List<TextView[]> densityGroups = new ArrayList<>();
    private final List<TextView> feedLabels = new ArrayList<>();
    private final List<SeekBar> feedBars = new ArrayList<>();

    // 状态
    private Bitmap sourceImage;
    private Uri editOutputUri;
    private int activeTab = 0;
    private int density = 0;          // 0=淡 1=适中 2=浓
    private int adjust = 0;           // -100..100
    private int contrast = 100;       // 50..250
    private int threshold = 129;      // 0..255
    private float lineSpacing = 1.12f;
    private int feedLines = 4;        // 走纸长度（打印完成自动走 2 倍）
    private int textSizeSp = 26;
    private int textAlign = TextRenderer.ALIGN_LEFT;
    private int textFlow = TextRenderer.FLOW_HORIZONTAL;
    private boolean stable = true;
    private int ditherMode = Raster.DITHER_APP;
    private boolean devMode;
    private boolean autoConnect = true;
    private boolean printing;
    private int previewGen;
    private Runnable pendingPreview;

    private boolean scanning;
    private boolean receiverRegistered;
    private boolean autoTried;
    private boolean destroyed;
    private String connectedName = "";
    private String connectedMac = "";
    private String infoSn = "";
    private String infoFw = "";
    private int infoBattery = -1;
    private String infoPaper = "";
    private Runnable pendingPermissionAction;

    private final BroadcastReceiver discoveryReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (BluetoothDevice.ACTION_FOUND.equals(action)) {
                BluetoothDevice device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                short rssi = intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, (short) -127);
                if (device != null) addDevice(device, rssi);
            } else if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(action)) {
                stopScan(false);
            } else if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(action)) {
                int state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR);
                updateBtChip();
                if (state == BluetoothAdapter.STATE_ON) {
                    refreshBonded();
                    maybeAutoConnect();
                    if (!scanning) startScan();
                }
            }
        }
    };

    // ---------------------------------------------------------------- 生命周期

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window w = getWindow();
        w.setStatusBarColor(BG);
        w.setNavigationBarColor(BG);

        prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        density = prefs.getInt("density", 0);
        feedLines = prefs.getInt("feed", 4);
        int settingsVersion = prefs.getInt("settings_version", 0);
        if (settingsVersion < 5) {
            // v1.5.0：默认走纸 4 行，打印完成自动走双倍
            feedLines = 4;
            prefs.edit()
                    .putInt("feed", feedLines)
                    .putInt("settings_version", 5)
                    .apply();
        }
        stable = prefs.getBoolean("stable", true);
        ditherMode = prefs.getInt("dither_mode", prefs.getBoolean("dither", true)
                ? Raster.DITHER_APP : Raster.DITHER_NONE);
        devMode = prefs.getBoolean("dev", false);
        autoConnect = prefs.getBoolean("auto", true);
        textSizeSp = prefs.getInt("text_size", 26);
        textAlign = prefs.getInt("text_align", TextRenderer.ALIGN_LEFT);
        textFlow = prefs.getInt("text_flow", TextRenderer.FLOW_HORIZONTAL);
        adjust = prefs.getInt("adjust", 0);
        contrast = prefs.getInt("contrast", 100);
        threshold = prefs.getInt("threshold", 129);
        lineSpacing = prefs.getFloat("line_spacing", 1.12f);

        link = new PrinterLink();
        link.setListener(this);
        adapter = BluetoothAdapter.getDefaultAdapter();

        buildUi();
        log("BangPrint T02 1.2.0 · 默认淡浓度 · 走纸 " + feedLines + " 行");
        updateBtChip();

        ensurePermissions(() -> {
            refreshBonded();
            maybeAutoConnect();
            startScan();
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateBtChip();
        if (adapter != null && adapter.isEnabled()) refreshBonded();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        super.onDestroy();
        stopScan(true);
        if (link != null) link.close();
        io.shutdownNow();
    }

    // ---------------------------------------------------------------- UI 骨架

    private static final class Screen {
        ScrollView scroll;
        LinearLayout content;
    }

    private static final class DeviceEntry {
        String name;
        String mac;
        int rssi = -127;
        boolean paired;
        boolean candidate;
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        FrameLayout content = new FrameLayout(this);
        LinearLayout.LayoutParams contentLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        content.setLayoutParams(contentLp);
        root.addView(content);

        screens[0] = buildConnectScreen();
        screens[1] = buildTextScreen();
        screens[2] = buildImageScreen();
        screens[3] = buildSettingsScreen();
        for (Screen s : screens) content.addView(s.scroll);

        View divider = new View(this);
        divider.setBackgroundColor(STROKE);
        root.addView(divider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        root.addView(buildBottomBar());
        setContentView(root);
        refreshDensity();
        refreshDither();
        refreshAlign();
        refreshFlow();
        applyDevMode();
        selectTab(0);
    }

    private LinearLayout buildBottomBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(CARD);
        bar.setPadding(dp(6), dp(6), dp(6), dp(10));

        String[] labels = {"连接", "文字", "图片", "设置"};
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setClickable(true);
            item.setPadding(0, dp(6), 0, dp(2));
            item.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            View indicator = new View(this);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(22), dp(3));
            ilp.bottomMargin = dp(6);
            indicator.setLayoutParams(ilp);
            indicator.setBackground(roundRect(0x00000000, dp(2), 0, 0));

            TextView label = text(labels[i], 12, MUTED, true);
            label.setGravity(Gravity.CENTER);

            item.addView(indicator);
            item.addView(label);
            item.setOnClickListener(v -> selectTab(index));
            bar.addView(item);

            tabIndicators[i] = indicator;
            tabLabels[i] = label;
        }
        return bar;
    }

    private Screen newScreen(String title, String subtitle) {
        Screen s = new Screen();
        s.scroll = new ScrollView(this);
        s.scroll.setBackgroundColor(BG);
        s.scroll.setFillViewport(true);
        s.content = new LinearLayout(this);
        s.content.setOrientation(LinearLayout.VERTICAL);
        s.content.setPadding(dp(16), dp(18), dp(16), dp(24));
        s.scroll.addView(s.content);

        s.content.addView(text(title, 24, TEXT, true));
        TextView sub = text(subtitle, 12, MUTED, false);
        sub.setPadding(0, dp(4), 0, 0);
        s.content.addView(sub);
        return s;
    }

    private void selectTab(int index) {
        activeTab = index;
        for (int i = 0; i < screens.length; i++) {
            screens[i].scroll.setVisibility(i == index ? View.VISIBLE : View.GONE);
        }
        for (int i = 0; i < tabLabels.length; i++) {
            boolean sel = i == index;
            tabLabels[i].setTextColor(sel ? ACCENT : MUTED);
            tabIndicators[i].setBackground(roundRect(sel ? ACCENT : 0x00000000, dp(2), 0, 0));
        }
        if (index == 0) refreshDeviceList();
        if (index == 1 || index == 2) previewLater();
    }

    // ------------------------------------------------------------- 连接页

    private Screen buildConnectScreen() {
        Screen s = newScreen("连接", "自动发现并筛选打印机 · 经典蓝牙 SPP");

        statusCard = new LinearLayout(this);
        statusCard.setOrientation(LinearLayout.VERTICAL);
        statusCard.setPadding(dp(16), dp(16), dp(16), dp(16));
        statusCard.setBackground(roundRect(ACCENT_DARK, dp(18), dp(1), 0xFF2C4472));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(14);
        statusCard.setLayoutParams(slp);

        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView dot = text("●", 16, MUTED, false);
        statusRow.addView(dot);

        LinearLayout statusTexts = new LinearLayout(this);
        statusTexts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams stlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        stlp.leftMargin = dp(12);
        statusTexts.setLayoutParams(stlp);

        statusTitle = text("未连接", 17, TEXT, true);
        statusSub = text("正在查找打印机…", 12, 0xFFB8C6E6, false);
        statusSub.setPadding(0, dp(4), 0, 0);
        statusTexts.addView(statusTitle);
        statusTexts.addView(statusSub);
        statusRow.addView(statusTexts);
        statusCard.addView(statusRow);
        s.content.addView(statusCard);

        // 蓝牙控制
        LinearLayout btCard = card("蓝牙");
        LinearLayout btRow = new LinearLayout(this);
        btRow.setOrientation(LinearLayout.HORIZONTAL);
        btRow.setGravity(Gravity.CENTER_VERTICAL);
        btRow.setPadding(0, dp(10), 0, 0);
        TextView btLabel = text("设备自动发现", 14, TEXT, true);
        btLabel.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        btRow.addView(btLabel);
        btChip = pill("检测中", false);
        btChip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        btChip.setOnClickListener(v -> enableBluetooth());
        btRow.addView(btChip);
        btCard.addView(btRow);

        LinearLayout btButtons = new LinearLayout(this);
        btButtons.setOrientation(LinearLayout.HORIZONTAL);
        btButtons.setPadding(0, dp(10), 0, 0);
        scanBtn = pill("扫描设备", true);
        scanBtn.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        scanBtn.setOnClickListener(v -> ensurePermissions(this::startScan));
        disconnectBtn = pill("断开", false);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        dlp.leftMargin = dp(8);
        disconnectBtn.setLayoutParams(dlp);
        disconnectBtn.setOnClickListener(v -> disconnect());
        btButtons.addView(scanBtn);
        btButtons.addView(disconnectBtn);
        btCard.addView(btButtons);

        scanHint = text("", 11, MUTED, false);
        scanHint.setPadding(0, dp(8), 0, 0);
        scanHint.setVisibility(View.GONE);
        btCard.addView(scanHint);
        s.content.addView(btCard);

        // 设备列表
        LinearLayout deviceCard = card(null);
        deviceCount = text("设备 (0)", 13, MUTED, true);
        deviceCard.addView(deviceCount);
        deviceList = new LinearLayout(this);
        deviceList.setOrientation(LinearLayout.VERTICAL);
        deviceCard.addView(deviceList);
        s.content.addView(deviceCard);

        // 打印机信息
        infoCard = card("打印机信息");
        infoRows = new LinearLayout(this);
        infoRows.setOrientation(LinearLayout.VERTICAL);
        infoRows.setPadding(0, dp(8), 0, 0);
        infoCard.addView(infoRows);
        infoCard.setVisibility(View.GONE);
        s.content.addView(infoCard);

        // 日志（开发者选项）
        logCard = card("日志");
        logScroll = new ScrollView(this);
        LinearLayout.LayoutParams lslp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(150));
        lslp.topMargin = dp(8);
        logScroll.setLayoutParams(lslp);
        logText = text("", 10, MUTED, false);
        logText.setTypeface(Typeface.MONOSPACE);
        logText.setLineSpacing(dp(3), 1f);
        logText.setTextIsSelectable(true);
        logScroll.addView(logText);
        logCard.addView(logScroll);
        TextView clearLog = pill("清空日志", false);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(8);
        clearLog.setLayoutParams(clp);
        clearLog.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        clearLog.setOnClickListener(v -> {
            logLines.clear();
            logText.setText("");
        });
        logCard.addView(clearLog);
        logCard.setVisibility(devMode ? View.VISIBLE : View.GONE);
        s.content.addView(logCard);

        return s;
    }

    private void updateStatusCard() {
        boolean connected = link != null && link.isConnected();
        statusCard.setBackground(roundRect(connected ? 0xFF173A31 : ACCENT_DARK,
                dp(18), dp(1), connected ? 0xFF2A6B59 : 0xFF2C4472));
        if (connected) {
            statusTitle.setText("已连接：" + connectedName);
            StringBuilder sb = new StringBuilder("SPP 通道");
            if (!infoSn.isEmpty()) sb.append(" · SN ").append(infoSn);
            if (infoBattery >= 0) sb.append(" · 电量 ").append(infoBattery).append('%');
            if (printing) sb.append(" · 打印中…");
            statusSub.setText(sb.toString());
        } else {
            statusTitle.setText(scanning ? "正在扫描…" : "未连接");
            statusSub.setText(scanning ? "已自动筛选打印机候选设备" : "点击下方设备连接，或先到系统蓝牙里配对");
        }
        disconnectBtn.setAlpha(connected ? 1f : 0.45f);
    }

    private void updateBtChip() {
        if (btChip == null) return;
        boolean on = adapter != null && adapter.isEnabled();
        boolean available = adapter != null;
        btChip.setText(!available ? "无蓝牙" : on ? "已开启" : "点击开启");
        btChip.setTextColor(!available ? RED : on ? GREEN : 0xFFFFC166);
        btChip.setBackground(roundRect(CARD2, dp(12), dp(1), STROKE));
        updateScanUi();
    }

    private void updateScanUi() {
        if (scanBtn == null) return;
        scanBtn.setText(scanning ? "扫描中…" : "扫描设备");
        scanBtn.setAlpha(scanning ? 0.6f : 1f);
        scanHint.setVisibility(scanning ? View.VISIBLE : View.GONE);
        scanHint.setText(scanning ? "正在扫描附近蓝牙设备，约 12 秒…" : "");
        updateStatusCard();
    }

    private void refreshBonded() {
        if (adapter == null || !hasConnectPermission()) return;
        try {
            Set<BluetoothDevice> bonded = adapter.getBondedDevices();
            for (BluetoothDevice d : bonded) addDevice(d, -127);
        } catch (SecurityException ignored) {
        }
        refreshDeviceList();
    }

    private void addDevice(BluetoothDevice device, int rssi) {
        String mac;
        String name;
        int bond;
        try {
            mac = device.getAddress();
            name = device.getName();
            bond = device.getBondState();
        } catch (SecurityException e) {
            return;
        }
        DeviceEntry e = devices.get(mac);
        if (e == null) {
            e = new DeviceEntry();
            e.mac = mac;
            devices.put(mac, e);
        }
        if (name != null && !name.trim().isEmpty()) e.name = name;
        if (e.name == null || e.name.trim().isEmpty()) e.name = "未知设备";
        e.rssi = Math.max(e.rssi, rssi);
        e.paired = bond == BluetoothDevice.BOND_BONDED;
        e.candidate = PRINTER_NAME.matcher(e.name).find();
        refreshDeviceList();
    }

    private void refreshDeviceList() {
        if (deviceList == null) return;
        List<DeviceEntry> list = new ArrayList<>(devices.values());
        List<DeviceEntry> visible = new ArrayList<>();
        for (DeviceEntry e : list) {
            if (devMode || e.candidate) visible.add(e);
        }
        visible.sort((a, b) -> {
            if (a.candidate != b.candidate) return a.candidate ? -1 : 1;
            if (a.paired != b.paired) return a.paired ? -1 : 1;
            return Integer.compare(b.rssi, a.rssi);
        });

        deviceCount.setText("设备 (" + visible.size() + ")" + (devMode ? " · 显示全部" : " · 仅打印机候选"));
        deviceList.removeAllViews();

        if (visible.isEmpty()) {
            TextView hint = text(scanning
                            ? "正在扫描附近设备…"
                            : "未发现打印机候选。请确认打印机已开机；或在「设置」里开启「显示全部设备」。",
                    12, MUTED, false);
            hint.setPadding(0, dp(12), 0, dp(4));
            hint.setLineSpacing(dp(2), 1f);
            deviceList.addView(hint);
            return;
        }

        for (DeviceEntry e : visible) {
            deviceList.addView(deviceRow(e));
        }
    }

    private View deviceRow(DeviceEntry e) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(10), dp(12), dp(10));
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22FFFFFF),
                roundRect(CARD2, dp(12), dp(1), STROKE), null));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(8);
        row.setLayoutParams(rlp);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout nameRow = new LinearLayout(this);
        nameRow.setOrientation(LinearLayout.HORIZONTAL);
        nameRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = text(e.name, 14, TEXT, e.candidate);
        nameRow.addView(name);
        if (e.candidate) {
            TextView badge = text("打印机候选", 10, ACCENT, true);
            badge.setPadding(dp(8), dp(2), 0, 0);
            nameRow.addView(badge);
        }
        if (e.mac.equals(connectedMac)) {
            TextView badge = text("已连接", 10, GREEN, true);
            badge.setPadding(dp(8), dp(2), 0, 0);
            nameRow.addView(badge);
        }
        texts.addView(nameRow);

        StringBuilder sub = new StringBuilder(e.mac);
        if (e.paired) sub.append(" · 已配对");
        if (e.rssi > -127) sub.append(" · ").append(e.rssi).append(" dBm");
        TextView subText = text(sub.toString(), 11, MUTED, false);
        subText.setPadding(0, dp(3), 0, 0);
        texts.addView(subText);
        row.addView(texts);

        TextView action = text("连接", 12, ACCENT, true);
        row.addView(action);
        row.setOnClickListener(v -> connectTo(e));
        return row;
    }

    private void connectTo(DeviceEntry e) {
        if (printing) {
            toast("打印中，稍后再连接");
            return;
        }
        if (adapter == null) {
            toast("本机不支持蓝牙");
            return;
        }
        BluetoothDevice device;
        try {
            device = adapter.getRemoteDevice(e.mac);
        } catch (Exception ex) {
            toast("无效的设备地址");
            return;
        }
        statusTitle.setText("正在连接…");
        statusSub.setText(e.name + " · " + e.mac);
        log("连接 " + e.name + " (" + e.mac + ")");
        io.execute(() -> {
            try {
                link.connect(device);
                prefs.edit().putString("last_mac", e.mac).apply();
            } catch (Exception ex) {
                ui.post(() -> {
                    updateStatusCard();
                    log("连接失败：" + ex.getMessage());
                    toast("连接失败：" + ex.getMessage());
                });
            }
        });
    }

    private void disconnect() {
        if (link != null) link.close();
        connectedName = "";
        connectedMac = "";
        infoSn = "";
        infoFw = "";
        infoBattery = -1;
        infoPaper = "";
        updateStatusCard();
        refreshInfoRows();
        refreshDeviceList();
        log("已断开");
    }

    private void enableBluetooth() {
        if (adapter == null) {
            toast("本机不支持蓝牙");
            return;
        }
        if (adapter.isEnabled()) return;
        ensurePermissions(() -> {
            try {
                startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE));
            } catch (Exception e) {
                toast("请到系统设置里打开蓝牙");
            }
        });
    }

    private void startScan() {
        if (scanning) return;
        if (adapter == null) {
            toast("本机不支持蓝牙");
            return;
        }
        if (!adapter.isEnabled()) {
            toast("请先打开蓝牙");
            enableBluetooth();
            return;
        }
        if (!hasScanPermission()) {
            ensurePermissions(this::startScan);
            return;
        }
        devices.clear();
        autoTried = false;
        refreshBonded();
        registerDiscoveryReceiver();
        try {
            adapter.cancelDiscovery();
            adapter.startDiscovery();
            scanning = true;
            updateScanUi();
            log("开始扫描附近蓝牙设备");
            ui.postDelayed(this::stopScanFromTimeout, 12000);
        } catch (SecurityException e) {
            toast("缺少蓝牙扫描权限");
        }
    }

    private void stopScanFromTimeout() {
        stopScan(true);
    }

    private void stopScan(boolean cancel) {
        if (cancel && adapter != null) {
            try {
                adapter.cancelDiscovery();
            } catch (SecurityException ignored) {
            }
        }
        if (receiverRegistered) {
            try {
                unregisterReceiver(discoveryReceiver);
            } catch (Exception ignored) {
            }
            receiverRegistered = false;
        }
        if (scanning) {
            scanning = false;
            updateScanUi();
            refreshDeviceList();
            log("扫描结束，共发现 " + devices.size() + " 台设备");
            maybeAutoConnect();
        }
    }

    private void registerDiscoveryReceiver() {
        if (receiverRegistered) return;
        IntentFilter f = new IntentFilter();
        f.addAction(BluetoothDevice.ACTION_FOUND);
        f.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
        f.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(discoveryReceiver, f, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(discoveryReceiver, f);
        }
        receiverRegistered = true;
    }

    private void maybeAutoConnect() {
        if (destroyed || !autoConnect || autoTried || printing) return;
        if (link != null && link.isConnected()) return;
        String mac = prefs.getString("last_mac", null);
        if (mac == null) return;
        DeviceEntry target = devices.get(mac);
        if (target == null) return;
        autoTried = true;
        log("自动连接上次设备 " + target.name);
        connectTo(target);
    }

    // ------------------------------------------------------------- 文字页

    private Screen buildTextScreen() {
        Screen s = newScreen("文字", "按 384 点宽重新排版 · 文字固定浓浓度");

        LinearLayout c = card(null);
        textInput = new EditText(this);
        textInput.setHint("输入要打印的文字…");
        textInput.setHintTextColor(0xFF667085);
        textInput.setTextColor(TEXT);
        textInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        textInput.setGravity(Gravity.TOP | Gravity.START);
        textInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        textInput.setFilters(new android.text.InputFilter[]{
                new android.text.InputFilter.LengthFilter(4000)
        });
        textInput.setMinLines(5);
        textInput.setPadding(dp(12), dp(12), dp(12), dp(12));
        textInput.setBackground(roundRect(CARD2, dp(10), dp(1), STROKE));
        c.addView(textInput);
        textInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                prefs.edit().putString("text", s.toString()).apply();
                if (activeTab == 1) previewLater();
            }
        });
        textInput.setText(prefs.getString("text", ""));

        textSizeLabel = text("字号  " + textSizeSp + " sp", 12, MUTED, false);
        textSizeLabel.setPadding(0, dp(14), 0, dp(4));
        c.addView(textSizeLabel);
        textSizeBar = seekBar(8, 120, textSizeSp);
        textSizeBar.setOnSeekBarChangeListener(new SimpleSeek() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                textSizeSp = Math.max(8, progress);
                textSizeLabel.setText("字号  " + textSizeSp + " sp");
                prefs.edit().putInt("text_size", textSizeSp).apply();
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                previewLater();
            }
        });
        c.addView(textSizeBar);

        lineSpacingLabel = text(lineSpacingText(lineSpacing), 12, MUTED, false);
        lineSpacingLabel.setPadding(0, dp(12), 0, dp(4));
        c.addView(lineSpacingLabel);
        SeekBar lineBar = seekBar(80, 200, Math.round(lineSpacing * 100));
        lineBar.setOnSeekBarChangeListener(new SimpleSeek() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                lineSpacing = progress / 100f;
                lineSpacingLabel.setText(lineSpacingText(lineSpacing));
                prefs.edit().putFloat("line_spacing", lineSpacing).apply();
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                previewLater();
            }
        });
        c.addView(lineBar);

        LinearLayout alignRow = new LinearLayout(this);
        alignRow.setOrientation(LinearLayout.HORIZONTAL);
        alignRow.setPadding(0, dp(10), 0, 0);
        String[] names = {"左对齐", "居中", "右对齐"};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            TextView p = pill(names[i], false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = dp(8);
            p.setLayoutParams(lp);
            p.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            p.setOnClickListener(v -> {
                textAlign = idx;
                prefs.edit().putInt("text_align", idx).apply();
                refreshAlign();
                previewLater();
            });
            alignPills[i] = p;
            alignRow.addView(p);
        }
        c.addView(alignRow);

        TextView flowTitle = text("排版", 12, MUTED, false);
        flowTitle.setPadding(0, dp(12), 0, dp(4));
        c.addView(flowTitle);
        LinearLayout flowRow = new LinearLayout(this);
        flowRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] flowNames = {"横排", "竖排"};
        for (int i = 0; i < 2; i++) {
            final int idx = i;
            TextView p = pill(flowNames[i], false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = dp(8);
            p.setLayoutParams(lp);
            p.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            p.setOnClickListener(v -> {
                textFlow = idx;
                prefs.edit().putInt("text_flow", textFlow).apply();
                refreshFlow();
                previewLater();
            });
            flowPills[i] = p;
            flowRow.addView(p);
        }
        c.addView(flowRow);

        addFeedControl(c);

        textPreview = previewView(300);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.topMargin = dp(14);
        textPreview.setLayoutParams(tp);
        c.addView(textPreview);

        textInfo = text("预览会按 384 点宽重新排版，单次最多 4000 行", 11, MUTED, false);
        textInfo.setPadding(0, dp(8), 0, dp(10));
        c.addView(textInfo);

        printTextBtn = pill("打印文字", true);
        printTextBtn.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        printTextBtn.setOnClickListener(v -> doPrint(true));
        LinearLayout textPrintRow = new LinearLayout(this);
        textPrintRow.setOrientation(LinearLayout.HORIZONTAL);
        textPrintRow.setPadding(0, dp(10), 0, 0);
        TextView textFeedBtn = pill("走纸", false);
        LinearLayout.LayoutParams tfp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tfp.leftMargin = dp(8);
        textFeedBtn.setLayoutParams(tfp);
        textFeedBtn.setOnClickListener(v -> feedOnly());
        textPrintRow.addView(printTextBtn);
        textPrintRow.addView(textFeedBtn);
        c.addView(textPrintRow);
        s.content.addView(c);
        return s;
    }

    // ------------------------------------------------------------- 图片页

    private Screen buildImageScreen() {
        Screen s = newScreen("图片", "JJN 误差扩散 · 384 点 1bpp");

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.topMargin = dp(14);
        actions.setLayoutParams(alp);
        TextView pickBtn = pill("选择图片", true);
        pickBtn.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        pickBtn.setOnClickListener(v -> pickImage());
        TextView editBtn = pill("编辑图片", false);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        elp.leftMargin = dp(8);
        editBtn.setLayoutParams(elp);
        editBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        editBtn.setOnClickListener(v -> editImage());
        TextView testBtn = pill("测试图案", false);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = dp(8);
        testBtn.setLayoutParams(tlp);
        testBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        testBtn.setOnClickListener(v -> loadTestPattern());
        actions.addView(pickBtn);
        actions.addView(editBtn);
        actions.addView(testBtn);
        s.content.addView(actions);

        LinearLayout c = card(null);

        TextView ditherTitle = text("抖动算法", 12, MUTED, false);
        c.addView(ditherTitle);
        String[] ditherNames = {"官方 JJN", "Floyd–Steinberg", "Bayer 8×8", "阈值"};
        for (int rowIdx = 0; rowIdx < 2; rowIdx++) {
            LinearLayout ditherRow = new LinearLayout(this);
            ditherRow.setOrientation(LinearLayout.HORIZONTAL);
            ditherRow.setPadding(0, dp(8), 0, 0);
            for (int col = 0; col < 2; col++) {
                final int idx = rowIdx * 2 + col;
                TextView p = pill(ditherNames[idx], false);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (col > 0) lp.leftMargin = dp(8);
                p.setLayoutParams(lp);
                p.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                p.setOnClickListener(v -> {
                    ditherMode = idx;
                    prefs.edit().putInt("dither_mode", ditherMode).apply();
                    refreshDither();
                    previewLater();
                });
                ditherPills[idx] = p;
                ditherRow.addView(p);
            }
            c.addView(ditherRow);
        }

        addDensityControl(c);

        adjustLabel = text(adjustText(adjust), 12, MUTED, false);
        adjustLabel.setPadding(0, dp(14), 0, dp(4));
        c.addView(adjustLabel);
        adjustBar = seekBar(-100, 100, adjust);
        adjustBar.setOnSeekBarChangeListener(new SimpleSeek() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                adjust = progress - 100;
                adjustLabel.setText(adjustText(adjust));
                prefs.edit().putInt("adjust", adjust).apply();
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                previewLater();
            }
        });
        c.addView(adjustBar);

        contrastLabel = text(contrastText(contrast), 12, MUTED, false);
        contrastLabel.setPadding(0, dp(12), 0, dp(4));
        c.addView(contrastLabel);
        SeekBar contrastBar = seekBar(50, 250, contrast);
        contrastBar.setOnSeekBarChangeListener(new SimpleSeek() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                contrast = progress;
                contrastLabel.setText(contrastText(contrast));
                prefs.edit().putInt("contrast", contrast).apply();
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                previewLater();
            }
        });
        c.addView(contrastBar);

        thresholdLabel = text(thresholdText(threshold), 12, MUTED, false);
        thresholdLabel.setPadding(0, dp(12), 0, dp(4));
        c.addView(thresholdLabel);
        SeekBar thresholdBar = seekBar(0, 255, threshold);
        thresholdBar.setOnSeekBarChangeListener(new SimpleSeek() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                threshold = progress;
                thresholdLabel.setText(thresholdText(threshold));
                prefs.edit().putInt("threshold", threshold).apply();
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                previewLater();
            }
        });
        c.addView(thresholdBar);

        addFeedControl(c);

        imagePreview = previewView(0);
        LinearLayout.LayoutParams iplp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        iplp.topMargin = dp(14);
        imagePreview.setLayoutParams(iplp);
        c.addView(imagePreview);
        imageInfo = text("尚未选择图片", 11, MUTED, false);
        imageInfo.setPadding(0, dp(8), 0, dp(10));
        c.addView(imageInfo);

        printImageBtn = pill("打印图片", true);
        printImageBtn.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        printImageBtn.setOnClickListener(v -> doPrint(false));
        LinearLayout imagePrintRow = new LinearLayout(this);
        imagePrintRow.setOrientation(LinearLayout.HORIZONTAL);
        imagePrintRow.setPadding(0, dp(10), 0, 0);
        TextView imageFeedBtn = pill("走纸", false);
        LinearLayout.LayoutParams ifp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ifp.leftMargin = dp(8);
        imageFeedBtn.setLayoutParams(ifp);
        imageFeedBtn.setOnClickListener(v -> feedOnly());
        imagePrintRow.addView(printImageBtn);
        imagePrintRow.addView(imageFeedBtn);
        c.addView(imagePrintRow);
        s.content.addView(c);
        return s;
    }

    private String adjustText(int v) {
        return "亮度调整  " + (v > 0 ? "+" : "") + v
                + (v == 0 ? "（原始）" : v > 0 ? "（更黑）" : "（更淡）");
    }

    private String contrastText(int v) {
        return "对比度  " + v + "%" + (v == 100 ? "（原始）" : "");
    }

    private String thresholdText(int v) {
        return "阈值  " + v + "（阈值模式生效）";
    }

    private String lineSpacingText(float v) {
        return "行距  " + String.format(Locale.US, "%.2f", v) + " 倍";
    }

    // ------------------------------------------------------------- 设置页

    private Screen buildSettingsScreen() {
        Screen s = newScreen("设置", "连接行为、开发者选项与关于");

        LinearLayout connCard = card("连接");
        autoBox = checkBox("自动连接上次使用的打印机", autoConnect);
        autoBox.setOnCheckedChangeListener((b, checked) -> {
            autoConnect = checked;
            prefs.edit().putBoolean("auto", checked).apply();
        });
        connCard.addView(autoBox);

        stableBox = checkBox("稳定发送（512 字节/包，长图防丢数据）", stable);
        stableBox.setOnCheckedChangeListener((b, checked) -> {
            stable = checked;
            prefs.edit().putBoolean("stable", checked).apply();
        });
        connCard.addView(stableBox);

        devBox = checkBox("开发者选项（显示日志与全部蓝牙设备）", devMode);
        devBox.setOnCheckedChangeListener((b, checked) -> {
            devMode = checked;
            prefs.edit().putBoolean("dev", checked).apply();
            applyDevMode();
        });
        connCard.addView(devBox);
        s.content.addView(connCard);

        LinearLayout toolCard = card("工具");
        TextView testPrint = pill("打印测试图案", false);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(10);
        testPrint.setLayoutParams(tlp);
        testPrint.setOnClickListener(v -> {
            if (!checkConnected()) return;
            loadTestPattern();
            doPrint(false);
        });
        toolCard.addView(testPrint);

        feedBtn = pill("手动走纸", false);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.topMargin = dp(8);
        feedBtn.setLayoutParams(flp);
        feedBtn.setOnClickListener(v -> feedOnly());
        toolCard.addView(feedBtn);
        s.content.addView(toolCard);

        LinearLayout about = card("关于");
        addInfoRow(about, "应用", "BangPrint T02");
        addInfoRow(about, "版本", "1.9.0");
        addInfoRow(about, "机型", "Phomemo T02 · 384 点 / 203dpi");
        addInfoRow(about, "协议", "蓝牙 SPP · ESC/POS GS v 0");
        addInfoRow(about, "走纸", "空白光栅精确走纸（ESC d 在 T02 上被忽略）");
        s.content.addView(about);

        return s;
    }

    private void applyDevMode() {
        if (logCard != null) logCard.setVisibility(devMode ? View.VISIBLE : View.GONE);
        refreshDeviceList();
        refreshInfoRows();
    }

    private CheckBox checkBox(String label, boolean checked) {
        CheckBox box = new CheckBox(this);
        box.setText(label);
        box.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        box.setTextColor(TEXT);
        box.setButtonTintList(ColorStateList.valueOf(ACCENT));
        box.setChecked(checked);
        box.setPadding(0, dp(10), 0, 0);
        return box;
    }

    // ------------------------------------------------------------- 打印流程

    private boolean checkConnected() {
        if (link == null || !link.isConnected()) {
            toast("请先在「连接」页连接打印机");
            return false;
        }
        return true;
    }

    private void doPrint(boolean textMode) {
        if (printing) return;
        if (!checkConnected()) return;
        Bitmap src;
        if (textMode) {
            src = buildTextBitmap();
            if (src == null) {
                toast("请先输入文字");
                return;
            }
        } else {
            src = sourceImage;
            if (src == null) {
                toast("请先选择图片");
                return;
            }
        }

        final Bitmap source = src;
        final int useAdjust = textMode ? 0 : adjust;
        final int useContrast = textMode ? 100 : contrast;
        final int useThreshold = textMode ? 129 : threshold;
        // 文字一律用浓浓度，图片按图片页的浓度选择
        final int useDensity = textMode ? 2 : density;
        final int useFeed = feedLines; // 打印完成自动走纸，默认 4 行 ≈ 9mm
        final int useDither = textMode ? Raster.DITHER_NONE : ditherMode;
        final boolean useStable = stable;

        printing = true;
        setPrintingUi(true);
        log(textMode ? "开始打印文字…" : "开始打印图片…");

        io.execute(() -> {
            try {
                Raster.Result r = Raster.build(source, useAdjust, useContrast, useThreshold, useDither);
                ui.post(() -> showResult(textMode, r));
                log("光栅：" + r.rows + " 行 / " + r.heightMm() + "mm / " + r.data.length + " 字节");

                link.setTransport(useStable ? 512 : 1024, useStable ? 8 : 4);
                link.expectPrintDone();
                link.send(PrintJob.header(useDensity));
                link.send(r.data);
                log("数据已发送，等待打印完成…");
                long timeout = Math.max(20000L, r.rows * 20L);
                boolean done = link.awaitPrintDone(timeout);
                log(done ? "打印完成 1A 0F 0C" : "未收到完成帧（" + (timeout / 1000) + "s）");

                // 关键：T02 在光栅任务后不执行 ESC d / ESC J，走纸改用空白光栅任务
                Thread.sleep(done ? 300 : 800);
                if (useFeed > 0) {
                    link.send(PrintJob.feedJob(useFeed));
                    log("打印机空闲，空白光栅走纸 " + useFeed + " 行（约 "
                            + String.format(Locale.US, "%.1f", useFeed * 2.25f) + "mm）");
                    Thread.sleep(200);
                }
                link.send(PrintJob.statusQuery());
                ui.post(() -> {
                    printing = false;
                    setPrintingUi(false);
                });
            } catch (Exception e) {
                ui.post(() -> {
                    printing = false;
                    setPrintingUi(false);
                    log("打印失败：" + e.getMessage());
                    toast("打印失败：" + e.getMessage());
                });
            }
        });
    }

    private void feedOnly() {
        if (printing) return;
        if (!checkConnected()) return;
        final int lines = feedLines;
        io.execute(() -> {
            try {
                link.send(PrintJob.feedJob(lines));
                log("手动走纸 " + lines + " 行（约 "
                        + String.format(Locale.US, "%.1f", lines * 2.25f) + "mm）");
                Thread.sleep(200);
                link.send(PrintJob.statusQuery());
            } catch (Exception e) {
                log("走纸失败：" + e.getMessage());
            }
        });
    }

    private void setPrintingUi(boolean busy) {
        if (printTextBtn != null) {
            printTextBtn.setText(busy ? "打印中…" : "打印文字");
            printTextBtn.setAlpha(busy ? 0.5f : 1f);
        }
        if (printImageBtn != null) {
            printImageBtn.setText(busy ? "打印中…" : "打印图片");
            printImageBtn.setAlpha(busy ? 0.5f : 1f);
        }
        if (feedBtn != null) feedBtn.setAlpha(busy ? 0.45f : 1f);
        updateStatusCard();
    }

    private Bitmap buildTextBitmap() {
        String s = textInput.getText().toString();
        if (TextUtils.isEmpty(s.trim())) return null;
        float px = textSizeSp * getResources().getDisplayMetrics().scaledDensity;
        return TextRenderer.render(s, px, textAlign, getResources().getDisplayMetrics().density,
                lineSpacing, textFlow);
    }

    // ------------------------------------------------------------- 预览

    private void previewLater() {
        if (pendingPreview != null) ui.removeCallbacks(pendingPreview);
        pendingPreview = this::regeneratePreview;
        ui.postDelayed(pendingPreview, 250);
    }

    private void regeneratePreview() {
        final int gen = ++previewGen;
        final boolean textMode = activeTab == 1;
        final Bitmap src = textMode ? buildTextBitmap() : sourceImage;
        if (src == null) {
            if (textMode) {
                textPreview.setImageDrawable(null);
                textPreview.setBackground(roundRect(CARD2, dp(10), dp(1), STROKE));
                textInfo.setText("输入文字后自动生成预览");
            } else {
                imagePreview.setImageDrawable(null);
                imagePreview.setBackground(roundRect(CARD2, dp(10), dp(1), STROKE));
                imageInfo.setText("尚未选择图片");
            }
            return;
        }
        final int useAdjust = textMode ? 0 : adjust;
        final int useContrast = textMode ? 100 : contrast;
        final int useThreshold = textMode ? 129 : threshold;
        io.execute(() -> {
            Raster.Result r = Raster.build(src, useAdjust, useContrast, useThreshold,
                    textMode ? Raster.DITHER_NONE : ditherMode);
            ui.post(() -> {
                if (gen != previewGen) return;
                showResult(textMode, r);
            });
        });
    }

    private void showResult(boolean textMode, Raster.Result r) {
        if (textMode) {
            textPreview.setBackground(roundRect(0xFFFFFFFF, dp(10), dp(1), STROKE));
            textPreview.setImageBitmap(r.preview);
            textInfo.setText("384 × " + r.rows + " 点 · 约 " + r.heightMm() + " mm · "
                    + r.data.length + " 字节");
        } else {
            imagePreview.setBackground(roundRect(0xFFFFFFFF, dp(10), dp(1), STROKE));
            imagePreview.setImageBitmap(r.preview);
            imageInfo.setText("384 × " + r.rows + " 点 · 约 " + r.heightMm() + " mm · "
                    + r.data.length + " 字节");
        }
    }

    // ------------------------------------------------------------- 图片源

    /** 调系统图片编辑器（ACTION_EDIT），编辑结果写回 cache/shared/edit_out.png */
    private void editImage() {
        if (sourceImage == null) {
            toast("请先选择图片");
            return;
        }
        try {
            java.io.File dir = new java.io.File(getCacheDir(), "shared");
            if (!dir.exists() && !dir.mkdirs()) throw new IOException("无法创建缓存目录");
            java.io.File srcFile = new java.io.File(dir, "edit_src.png");
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(srcFile)) {
                sourceImage.compress(Bitmap.CompressFormat.PNG, 100, out);
            }
            java.io.File outFile = new java.io.File(dir, "edit_out.png");
            if (outFile.exists()) outFile.delete();

            Uri srcUri = SimpleFileProvider.uriFor("edit_src.png");
            Uri outUri = SimpleFileProvider.uriFor("edit_out.png");
            editOutputUri = outUri;

            Intent i = new Intent(Intent.ACTION_EDIT);
            i.setDataAndType(srcUri, "image/*");
            i.putExtra(android.provider.MediaStore.EXTRA_OUTPUT, outUri);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            startActivityForResult(i, REQ_EDIT_IMAGE);
        } catch (Exception e) {
            toast("打开图片编辑器失败：" + e.getMessage());
        }
    }

    private void pickImage() {
        // 优先调用系统图库（Android 13+ 的 Photo Picker）
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                Intent i = new Intent(android.provider.MediaStore.ACTION_PICK_IMAGES);
                i.setType("image/*");
                startActivityForResult(i, REQ_PICK_IMAGE);
                return;
            } catch (Exception ignored) {
            }
        }
        try {
            Intent i = new Intent(Intent.ACTION_PICK,
                    android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
            i.setType("image/*");
            startActivityForResult(i, REQ_PICK_IMAGE);
            return;
        } catch (Exception ignored) {
        }
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("image/*");
            startActivityForResult(i, REQ_PICK_IMAGE);
        } catch (Exception e) {
            toast("没有可用的图片选择器");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == REQ_EDIT_IMAGE) {
            if (resultCode != RESULT_OK) return;
            final Uri out = editOutputUri;
            io.execute(() -> {
                Bitmap bmp = null;
                try {
                    if (out != null) bmp = loadBitmap(out);
                } catch (Exception ignored) {
                }
                if (bmp == null && data != null && data.getData() != null) {
                    try {
                        bmp = loadBitmap(data.getData());
                    } catch (Exception ignored) {
                    }
                }
                final Bitmap edited = bmp;
                ui.post(() -> {
                    if (edited != null) {
                        sourceImage = edited;
                        selectTab(2);
                        log("图片编辑完成：" + edited.getWidth() + "×" + edited.getHeight());
                    } else {
                        toast("没有拿到编辑结果");
                    }
                });
            });
            return;
        }

        if (requestCode != REQ_PICK_IMAGE || resultCode != RESULT_OK) return;
        if (data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        io.execute(() -> {
            try {
                final Bitmap bmp = loadBitmap(uri);
                ui.post(() -> {
                    sourceImage = bmp;
                    selectTab(2);
                    log("图片已载入：" + bmp.getWidth() + "×" + bmp.getHeight());
                });
            } catch (Exception e) {
                ui.post(() -> toast("读取图片失败：" + e.getMessage()));
            }
        });
    }

    private Bitmap loadBitmap(Uri uri) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            BitmapFactory.decodeStream(in, null, bounds);
        }
        int sample = 1;
        int maxSide = Math.max(bounds.outWidth, bounds.outHeight);
        while (maxSide / sample > 1600) sample *= 2;

        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            Bitmap bmp = BitmapFactory.decodeStream(in, null, opts);
            if (bmp == null) throw new IOException("无法解码该图片");
            return bmp;
        }
    }

    private void loadTestPattern() {
        int w = 384;
        int h = 300;
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(Color.WHITE);

        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.BLACK);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(3f);
        c.drawRect(6, 6, w - 6, h - 6, p);

        p.setStyle(Paint.Style.FILL);
        p.setTextSize(34f);
        p.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        c.drawText("BangPrint T02", 20, 56, p);

        p.setTextSize(20f);
        p.setTypeface(Typeface.DEFAULT);
        c.drawText("384 dots · 1bpp · JJN dither", 20, 92, p);
        c.drawText("默认淡浓度 · 打完自动走纸", 20, 124, p);

        for (int x = 20; x < w - 20; x++) {
            int v = 255 - (x - 20) * 255 / (w - 40);
            p.setColor(Color.rgb(v, v, v));
            c.drawRect(x, 146, x + 1, 196, p);
        }
        p.setColor(Color.BLACK);
        p.setStyle(Paint.Style.STROKE);
        c.drawRect(20, 146, w - 20, 196, p);
        p.setStyle(Paint.Style.FILL);

        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 10; x++) {
                if ((x + y) % 2 == 0) {
                    c.drawRect(20 + x * 16, 212 + y * 16,
                            20 + x * 16 + 16, 212 + y * 16 + 16, p);
                }
            }
        }

        p.setTextSize(16f);
        c.drawText("0123456789 ABC abc 中文测试", 200, 268, p);
        c.drawRoundRect(new RectF(200, 220, 360, 250), 8, 8, p);

        sourceImage = bmp;
        log("已载入测试图案 384×300");
        previewLater();
    }

    // ------------------------------------------------------------- 设备信息

    private void sendInfoQueries() {
        try {
            Thread.sleep(400);
            link.send(new byte[]{0x1F, 0x11, 0x38});
            Thread.sleep(120);
            link.send(new byte[]{0x1F, 0x11, 0x07});
            Thread.sleep(120);
            link.send(new byte[]{0x1F, 0x11, 0x46});
            Thread.sleep(120);
            link.send(new byte[]{0x1F, 0x11, 0x06});
            Thread.sleep(120);
            link.send(new byte[]{0x1F, 0x11, 0x12});
            Thread.sleep(120);
            link.send(new byte[]{0x1F, 0x11, 0x11});
        } catch (Exception e) {
            log("查询打印机信息失败：" + e.getMessage());
        }
    }

    private void refreshInfoRows() {
        if (infoRows == null) return;
        infoRows.removeAllViews();
        if (TextUtils.isEmpty(connectedMac)) {
            infoCard.setVisibility(View.GONE);
            return;
        }
        infoCard.setVisibility(View.VISIBLE);
        addInfoRow(infoRows, "名称", connectedName);
        addInfoRow(infoRows, "MAC", connectedMac);
        if (!infoSn.isEmpty()) addInfoRow(infoRows, "SN", infoSn);
        if (!infoFw.isEmpty()) addInfoRow(infoRows, "固件", infoFw);
        if (infoBattery >= 0) addInfoRow(infoRows, "电量", infoBattery + "%");
        if (!infoPaper.isEmpty()) addInfoRow(infoRows, "纸张", infoPaper);
    }

    private void addInfoRow(LinearLayout parent, String label, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(4), 0, dp(4));
        TextView l = text(label, 12, MUTED, false);
        l.setLayoutParams(new LinearLayout.LayoutParams(dp(76),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView v = text(value, 12, TEXT, true);
        row.addView(l);
        row.addView(v);
        parent.addView(row);
    }

    private void handlePacket(byte[] data) {
        if (data.length >= 3) {
            int cmd = data[1] & 0xFF;
            if ((data[0] & 0xFF) == 0x1A) {
                if (cmd == 0x08 && data.length >= 17) {
                    StringBuilder sb = new StringBuilder();
                    for (int i = 2; i < 17; i++) {
                        int c = data[i] & 0xFF;
                        if (c >= 32 && c < 127) sb.append((char) c);
                    }
                    infoSn = sb.toString();
                    refreshInfoRows();
                } else if (cmd == 0x07 && data.length >= 5) {
                    infoFw = (data[2] & 0xFF) + "." + (data[3] & 0xFF) + "." + (data[4] & 0xFF);
                    refreshInfoRows();
                } else if (cmd == 0x04) {
                    infoBattery = data[2] & 0xFF;
                    updateStatusCard();
                    refreshInfoRows();
                } else if (cmd == 0x06) {
                    infoPaper = (data[2] & 0xFF) == 0x88 ? "缺纸" : "有纸";
                    refreshInfoRows();
                } else if (cmd == 0x05) {
                    log("上盖 " + ((data[2] & 0xFF) == 0x98 ? "关闭" : "打开"));
                }
            }
        }
    }

    // ------------------------------------------------------------- 权限

    private String[] neededPermissions() {
        if (Build.VERSION.SDK_INT >= 31) {
            return new String[]{
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.BLUETOOTH_SCAN
            };
        }
        return new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
    }

    private boolean ensurePermissions(Runnable then) {
        List<String> need = new ArrayList<>();
        for (String p : neededPermissions()) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) need.add(p);
        }
        if (need.isEmpty()) {
            if (then != null) then.run();
            return true;
        }
        pendingPermissionAction = then;
        requestPermissions(need.toArray(new String[0]), REQ_PERM);
        return false;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_PERM) return;
        boolean ok = true;
        for (int r : grantResults) if (r != PackageManager.PERMISSION_GRANTED) ok = false;
        if (!ok) {
            toast("需要蓝牙权限才能发现并连接打印机");
            return;
        }
        Runnable action = pendingPermissionAction;
        pendingPermissionAction = null;
        if (action != null) action.run();
    }

    private boolean hasConnectPermission() {
        if (Build.VERSION.SDK_INT < 31) return true;
        return checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                == PackageManager.PERMISSION_GRANTED;
    }

    private boolean hasScanPermission() {
        if (Build.VERSION.SDK_INT >= 31) {
            return checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)
                    == PackageManager.PERMISSION_GRANTED
                    && hasConnectPermission();
        }
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    // ------------------------------------------------------------- PrinterLink

    @Override
    public void onConnected(String name) {
        ui.post(() -> {
            connectedName = name;
            connectedMac = link.deviceAddress();
            updateStatusCard();
            refreshDeviceList();
            refreshInfoRows();
            log("已连接 " + name);
        });
        io.execute(this::sendInfoQueries);
    }

    @Override
    public void onDisconnected(String reason) {
        ui.post(() -> {
            connectedName = "";
            connectedMac = "";
            infoSn = "";
            infoFw = "";
            infoBattery = -1;
            infoPaper = "";
            updateStatusCard();
            refreshDeviceList();
            refreshInfoRows();
            log(reason);
        });
    }

    @Override
    public void onPacket(byte[] data) {
        if (devMode) log("← " + hexPreview(data));
        ui.post(() -> handlePacket(data));
    }

    @Override
    public void onPrintDone() {
        ui.post(() -> log("打印机回报：打印完成 (1A 0F 0C)"));
    }

    private static String hexPreview(byte[] d) {
        int n = Math.min(d.length, 20);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            if (i > 0) sb.append(' ');
            sb.append(String.format(Locale.US, "%02X", d[i] & 0xFF));
        }
        if (d.length > n) sb.append(" … (").append(d.length).append("B)");
        return sb.toString();
    }

    // ------------------------------------------------------------- 通用 UI

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    private LinearLayout card(String title) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(14), dp(16), dp(16));
        c.setBackground(roundRect(CARD, dp(18), dp(1), STROKE));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        c.setLayoutParams(lp);
        if (title != null) {
            TextView t = text(title, 12, MUTED, true);
            t.setLetterSpacing(0.08f);
            c.addView(t);
        }
        return c;
    }

    private TextView pill(String label, boolean primary) {
        TextView b = text(label, 14, primary ? Color.WHITE : TEXT, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(16), dp(11), dp(16), dp(11));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(14));
        bg.setColor(primary ? ACCENT : CARD2);
        if (!primary) bg.setStroke(dp(1), STROKE);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), bg, null));
        b.setClickable(true);
        return b;
    }

    private ImageView previewView(int maxHeightDp) {
        ImageView iv = new ImageView(this);
        iv.setAdjustViewBounds(true);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        if (maxHeightDp > 0) iv.setMaxHeight(dp(maxHeightDp));
        iv.setMinimumHeight(dp(90));
        iv.setPadding(dp(6), dp(6), dp(6), dp(6));
        iv.setBackground(roundRect(CARD2, dp(10), dp(1), STROKE));
        return iv;
    }

    private SeekBar seekBar(int min, int max, int value) {
        SeekBar sb = new SeekBar(this);
        sb.setMin(min);
        sb.setMax(max);
        sb.setProgress(value);
        sb.setProgressTintList(ColorStateList.valueOf(ACCENT));
        sb.setThumbTintList(ColorStateList.valueOf(ACCENT));
        sb.setPadding(0, dp(6), 0, dp(6));
        return sb;
    }

    private GradientDrawable roundRect(int color, int radius, int strokeWidth, int strokeColor) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radius);
        if (strokeWidth > 0) d.setStroke(strokeWidth, strokeColor);
        return d;
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /** 打印页内的浓度选项（文字页不使用，文字固定浓） */
    private void addDensityControl(LinearLayout parent) {
        TextView title = text("浓度", 12, MUTED, false);
        title.setPadding(0, dp(14), 0, dp(4));
        parent.addView(title);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        String[] names = {"淡（默认）", "适中", "浓"};
        TextView[] group = new TextView[3];
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            TextView p = pill(names[i], false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = dp(8);
            p.setLayoutParams(lp);
            p.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            p.setOnClickListener(v -> setDensity(idx));
            group[i] = p;
            row.addView(p);
        }
        parent.addView(row);
        densityGroups.add(group);
        refreshDensity();
    }

    private void setDensity(int idx) {
        density = Math.max(0, Math.min(2, idx));
        prefs.edit().putInt("density", density).apply();
        refreshDensity();
    }

    /** 打印页内的走纸选项（文字/图片页共用同一组值） */
    private void addFeedControl(LinearLayout parent) {
        TextView label = text(feedText(feedLines), 12, MUTED, false);
        label.setPadding(0, dp(14), 0, dp(4));
        parent.addView(label);

        SeekBar bar = seekBar(0, 10, feedLines);
        bar.setOnSeekBarChangeListener(new SimpleSeek() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (!fromUser) return;
                setFeed(progress);
            }
        });
        parent.addView(bar);
        feedLabels.add(label);
        feedBars.add(bar);
    }

    private void setFeed(int v) {
        feedLines = Math.max(0, Math.min(10, v));
        prefs.edit().putInt("feed", feedLines).apply();
        String s = feedText(feedLines);
        for (TextView l : feedLabels) l.setText(s);
        for (SeekBar b : feedBars) {
            if (b.getProgress() != feedLines) b.setProgress(feedLines);
        }
    }

    private void refreshDensity() {
        for (TextView[] group : densityGroups) {
            for (int i = 0; i < group.length; i++) {
                styleChoice(group[i], i == density);
            }
        }
    }

    private void refreshDither() {
        for (int i = 0; i < ditherPills.length; i++) {
            styleChoice(ditherPills[i], i == ditherMode);
        }
    }

    private void refreshAlign() {
        for (int i = 0; i < alignPills.length; i++) {
            styleChoice(alignPills[i], i == textAlign);
        }
    }

    private void refreshFlow() {
        for (int i = 0; i < flowPills.length; i++) {
            styleChoice(flowPills[i], i == textFlow);
        }
    }

    private void styleChoice(TextView v, boolean selected) {
        if (v == null) return;
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(12));
        bg.setColor(selected ? 0xFF22314F : CARD2);
        bg.setStroke(dp(1), selected ? ACCENT : STROKE);
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), bg, null));
        v.setTextColor(selected ? Color.WHITE : TEXT);
    }

    private String feedText(int lines) {
        return "走纸长度  " + lines + " 行（约 "
                + String.format(Locale.US, "%.1f", lines * 2.25f) + " mm）";
    }

    // ------------------------------------------------------------- 日志

    private void log(String msg) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            ui.post(() -> log(msg));
            return;
        }
        String time = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        logLines.add(time + "  " + msg);
        while (logLines.size() > 120) logLines.remove(0);
        if (logText != null) {
            logText.setText(TextUtils.join("\n", logLines));
            logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    /** SeekBar 空实现 */
    private abstract static class SimpleSeek implements SeekBar.OnSeekBarChangeListener {
        @Override
        public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
        }

        @Override
        public void onStartTrackingTouch(SeekBar seekBar) {
        }

        @Override
        public void onStopTrackingTouch(SeekBar seekBar) {
        }
    }
}
