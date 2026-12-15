package com.bangprint.t02;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.content.Intent;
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
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity implements PrinterLink.Listener {

    private static final int REQ_PICK_IMAGE = 1001;
    private static final int REQ_PERM = 1002;
    private static final String PREFS = "t02";
    private static final String KEY_MAC = "last_mac";

    private static final int BG = 0xFF0E1116;
    private static final int CARD = 0xFF161A21;
    private static final int CARD2 = 0xFF1E232C;
    private static final int STROKE = 0xFF262D38;
    private static final int TEXT = 0xFFF2F5FA;
    private static final int MUTED = 0xFF98A2B3;
    private static final int ACCENT = 0xFF5B8CFF;
    private static final int GREEN = 0xFF33D69F;
    private static final int RED = 0xFFFF6B6B;
    private static final int AMBER = 0xFFFFC166;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final List<String> logLines = new ArrayList<>();

    private PrinterLink link;
    private BluetoothAdapter adapter;

    private TextView statusDot;
    private TextView statusTitle;
    private TextView statusSub;
    private TextView connectBtn;
    private TextView tabImageBtn;
    private TextView tabTextBtn;
    private LinearLayout imagePanel;
    private LinearLayout textPanel;
    private ImageView imagePreview;
    private ImageView textPreview;
    private TextView imageInfo;
    private TextView textInfo;
    private TextView adjustLabel;
    private TextView feedLabel;
    private TextView textSizeLabel;
    private SeekBar adjustBar;
    private SeekBar feedBar;
    private SeekBar textSizeBar;
    private CheckBox stableBox;
    private EditText textInput;
    private TextView logText;
    private ScrollView logScroll;
    private final TextView[] densityPills = new TextView[3];
    private final TextView[] alignPills = new TextView[3];

    private Bitmap sourceImage;
    private int activeTab = 0;
    private int density = 0;          // 0=淡 1=适中 2=浓
    private int adjust = 0;           // -100..100
    private int feedLines = 2;        // 打完走纸行数（实测 ESC d 1 行 ≈ 2.25mm）
    private int textSizeSp = 26;
    private int textAlign = TextRenderer.ALIGN_LEFT;
    private boolean printing;
    private int previewGen;
    private Runnable pendingPreview;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window w = getWindow();
        w.setStatusBarColor(BG);
        w.setNavigationBarColor(BG);

        link = new PrinterLink();
        link.setListener(this);
        adapter = BluetoothAdapter.getDefaultAdapter();

        buildUi();
        log("BangPrint T02 就绪 · 默认淡浓度 · 打完走纸 " + feedLines + " 行");

        if (requestBluetoothPermissions(this::autoConnect)) {
            autoConnect();
        }
    }

    // ---------------------------------------------------------------- UI

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(18), dp(16), dp(28));
        scroll.addView(root);

        // 标题
        TextView title = text("T02 打印", 26, TEXT, true);
        title.setLetterSpacing(-0.02f);
        root.addView(title);
        TextView subtitle = text("Phomemo T02 · 蓝牙 SPP · 384 点 · 1bpp", 12, MUTED, false);
        subtitle.setPadding(0, dp(4), 0, 0);
        root.addView(subtitle);

        // 连接卡片
        LinearLayout conn = card(null);
        LinearLayout connRow = new LinearLayout(this);
        connRow.setOrientation(LinearLayout.HORIZONTAL);
        connRow.setGravity(Gravity.CENTER_VERTICAL);

        statusDot = text("●", 14, MUTED, false);
        connRow.addView(statusDot);

        LinearLayout connTexts = new LinearLayout(this);
        connTexts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams ctp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ctp.leftMargin = dp(10);
        connTexts.setLayoutParams(ctp);

        statusTitle = text("未连接", 15, TEXT, true);
        connTexts.addView(statusTitle);
        statusSub = text("选择已配对的打印机开始", 11, MUTED, false);
        statusSub.setPadding(0, dp(3), 0, 0);
        connTexts.addView(statusSub);
        connRow.addView(connTexts);

        connectBtn = pill("选择打印机", true);
        connectBtn.setOnClickListener(v -> choosePrinter());
        connRow.addView(connectBtn);
        conn.addView(connRow);
        root.addView(conn);

        // 输出设置
        LinearLayout settings = card("输出设置");

        LinearLayout densityRow = new LinearLayout(this);
        densityRow.setOrientation(LinearLayout.HORIZONTAL);
        densityRow.setPadding(0, dp(10), 0, 0);
        String[] densityNames = {"淡（默认）", "适中", "浓"};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            TextView p = pill(densityNames[i], false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = dp(8);
            p.setLayoutParams(lp);
            p.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            p.setOnClickListener(v -> {
                density = idx;
                refreshDensity();
            });
            densityPills[i] = p;
            densityRow.addView(p);
        }
        settings.addView(densityRow);

        adjustLabel = text("图片亮度调整  0", 12, MUTED, false);
        adjustLabel.setPadding(0, dp(16), 0, dp(4));
        settings.addView(adjustLabel);
        adjustBar = seekBar(-100, 100, 0);
        adjustBar.setOnSeekBarChangeListener(new SimpleSeek() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                adjust = progress - 100;
                adjustLabel.setText("图片亮度调整  " + (adjust > 0 ? "+" : "") + adjust
                        + (adjust == 0 ? "（原始）" : adjust > 0 ? "（更黑）" : "（更淡）"));
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                previewLater();
            }
        });
        settings.addView(adjustBar);

        feedLabel = text(feedText(feedLines), 12, MUTED, false);
        feedLabel.setPadding(0, dp(14), 0, dp(4));
        settings.addView(feedLabel);
        feedBar = seekBar(0, 10, feedLines);
        feedBar.setOnSeekBarChangeListener(new SimpleSeek() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                feedLines = progress;
                feedLabel.setText(feedText(feedLines));
            }
        });
        settings.addView(feedBar);

        stableBox = new CheckBox(this);
        stableBox.setText("稳定发送（512 字节/包，长图防丢数据）");
        stableBox.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        stableBox.setTextColor(TEXT);
        stableBox.setButtonTintList(ColorStateList.valueOf(ACCENT));
        stableBox.setChecked(true);
        stableBox.setPadding(0, dp(12), 0, 0);
        settings.addView(stableBox);

        root.addView(settings);

        // 标签页
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams tabsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tabsLp.topMargin = dp(14);
        tabs.setLayoutParams(tabsLp);
        tabs.setBackground(roundRect(CARD2, dp(14), 0, 0));

        tabImageBtn = tabButton("图片");
        tabTextBtn = tabButton("文字");
        LinearLayout.LayoutParams t1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        t1.topMargin = dp(4);
        t1.bottomMargin = dp(4);
        t1.setMarginStart(dp(4));
        tabImageBtn.setLayoutParams(t1);
        LinearLayout.LayoutParams t2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        t2.topMargin = dp(4);
        t2.bottomMargin = dp(4);
        t2.setMarginStart(dp(4));
        t2.setMarginEnd(dp(4));
        tabTextBtn.setLayoutParams(t2);
        tabImageBtn.setOnClickListener(v -> selectTab(0));
        tabTextBtn.setOnClickListener(v -> selectTab(1));
        tabs.addView(tabImageBtn);
        tabs.addView(tabTextBtn);
        root.addView(tabs);

        // 图片面板
        imagePanel = card(null);
        imagePreview = previewView(360);
        imagePanel.addView(imagePreview);
        imageInfo = text("尚未选择图片", 11, MUTED, false);
        imageInfo.setPadding(0, dp(8), 0, dp(10));
        imagePanel.addView(imageInfo);

        LinearLayout pickRow = new LinearLayout(this);
        pickRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView pickBtn = pill("选择图片", false);
        pickBtn.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        pickBtn.setOnClickListener(v -> pickImage());
        TextView testBtn = pill("测试图案", false);
        LinearLayout.LayoutParams testLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        testLp.leftMargin = dp(8);
        testBtn.setLayoutParams(testLp);
        testBtn.setOnClickListener(v -> loadTestPattern());
        pickRow.addView(pickBtn);
        pickRow.addView(testBtn);
        imagePanel.addView(pickRow);

        LinearLayout printRow = new LinearLayout(this);
        printRow.setOrientation(LinearLayout.HORIZONTAL);
        printRow.setPadding(0, dp(10), 0, 0);
        TextView printImageBtn = pill("打印图片", true);
        printImageBtn.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        printImageBtn.setOnClickListener(v -> doPrint(false));
        TextView feedBtn = pill("仅走纸", false);
        LinearLayout.LayoutParams feedLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        feedLp.leftMargin = dp(8);
        feedBtn.setLayoutParams(feedLp);
        feedBtn.setOnClickListener(v -> feedOnly());
        printRow.addView(printImageBtn);
        printRow.addView(feedBtn);
        imagePanel.addView(printRow);
        root.addView(imagePanel);

        // 文字面板
        textPanel = card(null);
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
        textInput.setMinLines(4);
        textInput.setPadding(dp(12), dp(12), dp(12), dp(12));
        textInput.setBackground(roundRect(CARD2, dp(10), dp(1), STROKE));
        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        inputLp.topMargin = dp(10);
        textInput.setLayoutParams(inputLp);
        textInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (activeTab == 1) previewLater();
            }
        });
        textPanel.addView(textInput);

        textSizeLabel = text("字号  " + textSizeSp + " sp", 12, MUTED, false);
        textSizeLabel.setPadding(0, dp(14), 0, dp(4));
        textPanel.addView(textSizeLabel);
        textSizeBar = seekBar(12, 72, textSizeSp);
        textSizeBar.setOnSeekBarChangeListener(new SimpleSeek() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                textSizeSp = Math.max(12, progress);
                textSizeLabel.setText("字号  " + textSizeSp + " sp");
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                previewLater();
            }
        });
        textPanel.addView(textSizeBar);

        LinearLayout alignRow = new LinearLayout(this);
        alignRow.setOrientation(LinearLayout.HORIZONTAL);
        alignRow.setPadding(0, dp(10), 0, 0);
        String[] alignNames = {"左对齐", "居中", "右对齐"};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            TextView p = pill(alignNames[i], false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = dp(8);
            p.setLayoutParams(lp);
            p.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            p.setOnClickListener(v -> {
                textAlign = idx;
                refreshAlign();
                previewLater();
            });
            alignPills[i] = p;
            alignRow.addView(p);
        }
        textPanel.addView(alignRow);

        textPreview = previewView(260);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.topMargin = dp(12);
        textPreview.setLayoutParams(tp);
        textPanel.addView(textPreview);

        textInfo = text("预览会按 384 点宽重新排版，单次最多 4000 行", 11, MUTED, false);
        textInfo.setPadding(0, dp(8), 0, dp(10));
        textPanel.addView(textInfo);

        TextView printTextBtn = pill("打印文字", true);
        printTextBtn.setOnClickListener(v -> doPrint(true));
        textPanel.addView(printTextBtn);
        root.addView(textPanel);

        // 日志
        LinearLayout logCard = card("日志");
        logScroll = new ScrollView(this);
        LinearLayout.LayoutParams logLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(150));
        logLp.topMargin = dp(8);
        logScroll.setLayoutParams(logLp);
        logText = text("", 10, MUTED, false);
        logText.setTypeface(Typeface.MONOSPACE);
        logText.setLineSpacing(dp(3), 1f);
        logText.setTextIsSelectable(true);
        logScroll.addView(logText);
        logCard.addView(logScroll);

        TextView clearLog = pill("清空日志", false);
        LinearLayout.LayoutParams clLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clLp.topMargin = dp(8);
        clearLog.setLayoutParams(clLp);
        clearLog.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        clearLog.setOnClickListener(v -> {
            logLines.clear();
            logText.setText("");
        });
        logCard.addView(clearLog);
        root.addView(logCard);

        setContentView(scroll);

        selectTab(0);
        refreshDensity();
        refreshAlign();
    }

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

    private TextView tabButton(String label) {
        TextView t = text(label, 15, MUTED, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(11), 0, dp(11));
        t.setBackground(roundRect(0x00000000, dp(11), 0, 0));
        t.setClickable(true);
        return t;
    }

    private ImageView previewView(int maxHeightDp) {
        ImageView iv = new ImageView(this);
        iv.setAdjustViewBounds(true);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setMaxHeight(dp(maxHeightDp));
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

    private void selectTab(int index) {
        activeTab = index;
        imagePanel.setVisibility(index == 0 ? View.VISIBLE : View.GONE);
        textPanel.setVisibility(index == 1 ? View.VISIBLE : View.GONE);
        styleTab(tabImageBtn, index == 0);
        styleTab(tabTextBtn, index == 1);
        previewLater();
    }

    private void styleTab(TextView t, boolean selected) {
        t.setTextColor(selected ? Color.WHITE : MUTED);
        t.setBackground(roundRect(selected ? ACCENT : 0x00000000, dp(11), 0, 0));
    }

    private void refreshDensity() {
        for (int i = 0; i < densityPills.length; i++) {
            styleChoice(densityPills[i], i == density);
        }
    }

    private void refreshAlign() {
        for (int i = 0; i < alignPills.length; i++) {
            styleChoice(alignPills[i], i == textAlign);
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
        return "打完走纸  " + lines + " 行（约 "
                + String.format(Locale.US, "%.1f", lines * 2.25f) + " mm）";
    }

    // ------------------------------------------------------- 连接与权限

    private boolean requestBluetoothPermissions(Runnable then) {
        if (Build.VERSION.SDK_INT < 31) return true;
        boolean connect = checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                == PackageManager.PERMISSION_GRANTED;
        boolean scan = checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)
                == PackageManager.PERMISSION_GRANTED;
        if (connect && scan) return true;
        pendingPermissionAction = then;
        requestPermissions(new String[]{
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN
        }, REQ_PERM);
        return false;
    }

    private Runnable pendingPermissionAction;

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_PERM) return;
        boolean ok = true;
        for (int r : grantResults) if (r != PackageManager.PERMISSION_GRANTED) ok = false;
        if (!ok) {
            toast("需要蓝牙权限才能连接打印机");
            return;
        }
        Runnable action = pendingPermissionAction;
        pendingPermissionAction = null;
        if (action != null) action.run();
        else autoConnect();
    }

    private void autoConnect() {
        if (link.isConnected()) return;
        SharedPreferences sp = getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String mac = sp.getString(KEY_MAC, null);
        if (mac == null || adapter == null || !adapter.isEnabled()) return;
        try {
            BluetoothDevice dev = adapter.getRemoteDevice(mac);
            if (dev.getBondState() == BluetoothDevice.BOND_BONDED) {
                log("自动连接上次的打印机…");
                connectTo(dev);
            }
        } catch (Exception ignored) {
        }
    }

    private void choosePrinter() {
        if (!requestBluetoothPermissions(this::choosePrinter)) return;
        if (adapter == null) {
            toast("本机不支持蓝牙");
            return;
        }
        if (!adapter.isEnabled()) {
            toast("请先打开蓝牙");
            try {
                startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE));
            } catch (Exception ignored) {
            }
            return;
        }

        Set<BluetoothDevice> bonded = adapter.getBondedDevices();
        final List<BluetoothDevice> devices = new ArrayList<>(bonded);
        devices.sort((a, b) -> deviceName(a).compareToIgnoreCase(deviceName(b)));

        if (devices.isEmpty()) {
            new AlertDialog.Builder(this)
                    .setTitle("还没有已配对的打印机")
                    .setMessage("请先在系统蓝牙设置里配对 T02（默认 PIN 常见为 0000 或 1234），再回来选择。")
                    .setPositiveButton("打开蓝牙设置", (d, w) ->
                            startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)))
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }

        String[] items = new String[devices.size() + 1];
        for (int i = 0; i < devices.size(); i++) {
            BluetoothDevice d = devices.get(i);
            items[i] = deviceName(d) + "\n" + d.getAddress();
        }
        items[devices.size()] = "＋ 打开系统蓝牙设置（配对新打印机）";

        new AlertDialog.Builder(this)
                .setTitle("选择打印机")
                .setItems(items, (dialog, which) -> {
                    if (which == devices.size()) {
                        startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
                    } else {
                        connectTo(devices.get(which));
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private String deviceName(BluetoothDevice d) {
        String n = null;
        try {
            n = d.getName();
        } catch (SecurityException ignored) {
        }
        if (n == null || n.trim().isEmpty()) n = "未知设备";
        return n;
    }

    private void connectTo(BluetoothDevice dev) {
        status("正在连接…", MUTED, deviceName(dev) + " · " + dev.getAddress());
        log("连接 " + deviceName(dev) + " (" + dev.getAddress() + ")");
        io.execute(() -> {
            try {
                link.connect(dev);
                getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                        .edit().putString(KEY_MAC, dev.getAddress()).apply();
            } catch (Exception e) {
                ui.post(() -> {
                    status("未连接", RED, "点击右侧按钮重新选择");
                    log("连接失败：" + e.getMessage());
                    toast("连接失败：" + e.getMessage());
                });
            }
        });
    }

    // ---------------------------------------------------------- 打印流程

    private void doPrint(boolean textMode) {
        if (printing) return;
        if (!link.isConnected()) {
            toast("请先连接打印机");
            return;
        }
        Bitmap src = textMode ? buildTextBitmap() : sourceImage;
        if (src == null) {
            toast(textMode ? "请先输入文字" : "请先选择图片");
            return;
        }

        final Bitmap source = src;
        final int useAdjust = adjust;
        final int useDensity = density;
        final int useFeed = feedLines;
        final boolean dither = !textMode;
        final boolean stable = stableBox.isChecked();

        printing = true;
        setPrintButtonsEnabled(false);
        log(textMode ? "开始打印文字…" : "开始打印图片…");

        io.execute(() -> {
            try {
                Raster.Result r = Raster.build(source, useAdjust, dither);
                ui.post(() -> showResult(textMode, r));
                log("光栅已生成：" + r.rows + " 行 / 约 " + r.heightMm() + " mm / "
                        + r.data.length + " 字节");

                link.setTransport(stable ? 512 : 1024, stable ? 8 : 4);
                link.expectPrintDone();
                link.send(PrintJob.header(useDensity));
                log("发送中（" + (stable ? "512" : "1024") + " 字节/包）…");
                link.send(r.data);
                // 走纸必须和光栅在同一个打印任务里下发，T02 脱离任务单独发 ESC d 不执行
                if (useFeed > 0) {
                    link.send(PrintJob.feed(useFeed));
                    log("走纸 " + useFeed + " 行（约 "
                            + String.format(Locale.US, "%.1f", useFeed * 2.25f) + " mm）已随任务下发");
                }
                log("数据发送完毕，等待打印机回报完成…");

                // 按行数估算打印耗时（约 20ms/行），长图多等一会
                long timeout = Math.max(20000L, r.rows * 20L);
                boolean done = link.awaitPrintDone(timeout);
                log(done ? "收到完成帧 1A 0F 0C" : "等待 " + (timeout / 1000) + "s 未收到完成帧");

                Thread.sleep(150);
                link.send(PrintJob.statusQuery());

                ui.post(() -> {
                    printing = false;
                    setPrintButtonsEnabled(true);
                });
            } catch (Exception e) {
                ui.post(() -> {
                    printing = false;
                    setPrintButtonsEnabled(true);
                    log("打印失败：" + e.getMessage());
                    toast("打印失败：" + e.getMessage());
                });
            }
        });
    }

    private void feedOnly() {
        if (printing) return;
        if (!link.isConnected()) {
            toast("请先连接打印机");
            return;
        }
        final int lines = feedLines;
        printing = true;
        setPrintButtonsEnabled(false);
        io.execute(() -> {
            try {
                // 单独发 ESC d 不会被 T02 执行，必须先下发打印任务头
                link.send(PrintJob.header(0));
                link.send(PrintJob.feed(lines));
                log("手动走纸 " + lines + " 行（约 "
                        + String.format(Locale.US, "%.1f", lines * 2.25f) + " mm）");
                Thread.sleep(200);
                link.send(PrintJob.statusQuery());
            } catch (Exception e) {
                log("走纸失败：" + e.getMessage());
            }
            ui.post(() -> {
                printing = false;
                setPrintButtonsEnabled(true);
            });
        });
    }

    private void setPrintButtonsEnabled(boolean enabled) {
        // 通过根布局遍历所有可点击按钮统一控制
        View root = findViewById(android.R.id.content);
        setEnabledRecursive(root, enabled);
        connectBtn.setEnabled(enabled);
        connectBtn.setAlpha(enabled ? 1f : 0.5f);
    }

    private void setEnabledRecursive(View v, boolean enabled) {
        if (v instanceof TextView && v.isClickable() && v != connectBtn) {
            v.setEnabled(enabled);
            v.setAlpha(enabled ? 1f : 0.45f);
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) setEnabledRecursive(g.getChildAt(i), enabled);
        }
    }

    private Bitmap buildTextBitmap() {
        String s = textInput.getText().toString();
        if (TextUtils.isEmpty(s.trim())) return null;
        float px = textSizeSp * getResources().getDisplayMetrics().scaledDensity;
        return TextRenderer.render(s, px, textAlign, getResources().getDisplayMetrics().density);
    }

    // ------------------------------------------------------------ 预览

    private void previewLater() {
        if (pendingPreview != null) ui.removeCallbacks(pendingPreview);
        pendingPreview = this::regeneratePreview;
        ui.postDelayed(pendingPreview, 300);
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
        final int useAdjust = adjust;
        io.execute(() -> {
            Raster.Result r = Raster.build(src, useAdjust, !textMode);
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

    // ------------------------------------------------------------ 图片来源

    private void pickImage() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("image/*");
        try {
            startActivityForResult(i, REQ_PICK_IMAGE);
        } catch (Exception e) {
            toast("没有可用的图片选择器");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK_IMAGE || resultCode != RESULT_OK) return;
        if (data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        io.execute(() -> {
            try {
                final Bitmap bmp = loadBitmap(uri);
                ui.post(() -> {
                    sourceImage = bmp;
                    selectTab(0);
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

        // 灰阶渐变
        for (int x = 20; x < w - 20; x++) {
            int v = 255 - (x - 20) * 255 / (w - 40);
            p.setColor(Color.rgb(v, v, v));
            c.drawRect(x, 146, x + 1, 196, p);
        }
        p.setColor(Color.BLACK);
        p.setStyle(Paint.Style.STROKE);
        c.drawRect(20, 146, w - 20, 196, p);
        p.setStyle(Paint.Style.FILL);

        // 棋盘格
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 10; x++) {
                if ((x + y) % 2 == 0) {
                    c.drawRect(20 + x * 16, 212 + y * 16, 20 + x * 16 + 16, 212 + y * 16 + 16, p);
                }
            }
        }

        p.setTextSize(16f);
        c.drawText("0123456789 ABC abc 中文测试", 200, 268, p);
        c.drawRoundRect(new RectF(200, 220, 360, 250), 8, 8, p);

        sourceImage = bmp;
        selectTab(0);
        log("已载入测试图案 384×300");
    }

    // ------------------------------------------------------------- 日志

    private void status(String title, int color, String sub) {
        statusTitle.setText(title);
        statusDot.setTextColor(color);
        statusSub.setText(sub);
    }

    private void log(String msg) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            ui.post(() -> log(msg));
            return;
        }
        String time = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        logLines.add(time + "  " + msg);
        while (logLines.size() > 80) logLines.remove(0);
        logText.setText(TextUtils.join("\n", logLines));
        logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    // ------------------------------------------------------- PrinterLink

    @Override
    public void onConnected(String name) {
        ui.post(() -> {
            status(name, GREEN, "已连接 · SPP");
            statusDot.setTextColor(GREEN);
            connectBtn.setText("切换");
            log("已连接 " + name);
        });
    }

    @Override
    public void onDisconnected(String reason) {
        ui.post(() -> {
            status("未连接", RED, "点击右侧按钮重新选择");
            connectBtn.setText("选择打印机");
            log(reason);
        });
    }

    @Override
    public void onPacket(byte[] data) {
        String hex = hexPreview(data);
        ui.post(() -> {
            log("← " + hex);
            if (data.length >= 3 && (data[0] & 0xFF) == 0x1A) {
                int cmd = data[1] & 0xFF;
                if (cmd == 0x04) {
                    log("电量 " + (data[2] & 0xFF) + "%");
                } else if (cmd == 0x06) {
                    log("纸张状态 0x" + String.format(Locale.US, "%02X", data[2] & 0xFF));
                } else if (cmd == 0x1D && data.length >= 3) {
                    log("工作状态 0x" + String.format(Locale.US, "%02X", data[2] & 0xFF));
                }
            }
        });
    }

    @Override
    public void onPrintDone() {
        ui.post(() -> log("← 打印机回报：打印完成 (1A 0F 0C)"));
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

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (link != null) link.close();
        io.shutdownNow();
    }

    /** SeekBar 的空实现，减少样板代码 */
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
