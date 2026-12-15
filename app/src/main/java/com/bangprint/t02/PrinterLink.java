package com.bangprint.t02;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 经典蓝牙 SPP（RFCOMM）连接。
 *
 * 发送策略按原 App 的 Dm/e 线程：按 1024 字节切片写，片间留少量间隔，
 * 避免 T02 的串口缓冲区来不及消费导致丢数据（现象就是「机器不动」）。
 */
public final class PrinterLink {

    public interface Listener {
        void onConnected(String name);

        void onDisconnected(String reason);

        void onPacket(byte[] data);

        void onPrintDone();
    }

    private static final UUID SPP = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");

    private BluetoothSocket socket;
    private InputStream input;
    private OutputStream output;
    private Thread reader;
    private volatile boolean running;
    private volatile int generation;
    private volatile CountDownLatch doneLatch = new CountDownLatch(0);
    private volatile int chunkSize = 1024;
    private volatile int chunkDelayMs = 4;
    private volatile String deviceName = "";
    private volatile String deviceAddress = "";
    private Listener listener;

    public void setListener(Listener l) {
        this.listener = l;
    }

    /** 慢速模式：更小的包 + 更长间隔，用于长图/大图 */
    public void setTransport(int chunk, int delayMs) {
        this.chunkSize = Math.max(128, chunk);
        this.chunkDelayMs = Math.max(0, delayMs);
    }

    public boolean isConnected() {
        return running && socket != null && socket.isConnected();
    }

    public String deviceName() {
        return deviceName;
    }

    public String deviceAddress() {
        return deviceAddress;
    }

    public void connect(BluetoothDevice device) throws IOException {
        close();
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter != null) adapter.cancelDiscovery();

        BluetoothSocket s = openSocket(device);
        this.socket = s;
        this.input = s.getInputStream();
        this.output = s.getOutputStream();
        this.deviceName = device.getName() != null ? device.getName() : device.getAddress();
        this.deviceAddress = device.getAddress();
        this.running = true;
        final int gen = ++generation;
        this.reader = new Thread(() -> readLoop(gen), "t02-reader");
        this.reader.setDaemon(true);
        this.reader.start();
        if (listener != null) listener.onConnected(deviceName);
    }

    private BluetoothSocket openSocket(BluetoothDevice device) throws IOException {
        IOException first = null;
        try {
            BluetoothSocket s = device.createInsecureRfcommSocketToServiceRecord(SPP);
            s.connect();
            return s;
        } catch (IOException e) {
            first = e;
        }
        try {
            BluetoothSocket s = device.createRfcommSocketToServiceRecord(SPP);
            s.connect();
            return s;
        } catch (IOException e) {
            first = e;
        }
        // 个别固件的 SDP 记录不完整，退回 channel 1
        try {
            Method m = device.getClass().getMethod("createRfcommSocket", int.class);
            BluetoothSocket s = (BluetoothSocket) m.invoke(device, 1);
            s.connect();
            return s;
        } catch (Exception e) {
            throw new IOException("连接失败：" + (first != null ? first.getMessage() : e.getMessage()));
        }
    }

    private void readLoop(int gen) {
        byte[] buf = new byte[1024];
        ByteArrayOutputStream acc = new ByteArrayOutputStream();
        String reason = "连接已断开";
        while (running && gen == generation) {
            int n;
            try {
                n = input.read(buf);
            } catch (IOException e) {
                reason = "读取中断：" + e.getMessage();
                break;
            }
            if (n <= 0) continue;
            byte[] got = new byte[n];
            System.arraycopy(buf, 0, got, 0, n);
            acc.write(got, 0, n);

            if (listener != null) listener.onPacket(got);

            byte[] all = acc.toByteArray();
            if (containsPrintDone(all)) {
                doneLatch.countDown();
                if (listener != null) listener.onPrintDone();
            }
            // 只保留尾部，避免长时间连接时缓冲无限增长
            if (acc.size() > 4096) {
                byte[] tail = new byte[64];
                byte[] cur = acc.toByteArray();
                int len = Math.min(64, cur.length);
                System.arraycopy(cur, cur.length - len, tail, 0, len);
                acc.reset();
                acc.write(tail, 0, len);
            }
        }
        if (gen == generation) {
            running = false;
            if (listener != null) listener.onDisconnected(reason);
        }
    }

    private static boolean containsPrintDone(byte[] data) {
        for (int i = 0; i + 2 < data.length; i++) {
            if (data[i] == 0x1A && data[i + 1] == 0x0F && data[i + 2] == 0x0C) return true;
        }
        return false;
    }

    /** 开始一次打印前调用：重置「打印完成」等待 */
    public void expectPrintDone() {
        doneLatch = new CountDownLatch(1);
    }

    public boolean awaitPrintDone(long timeoutMs) {
        try {
            return doneLatch.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** 分片发送；阻塞直到全部写完（调用方应放在工作线程） */
    public void send(byte[] data) throws IOException {
        OutputStream out = output;
        if (!isConnected() || out == null) throw new IOException("未连接打印机");
        synchronized (this) {
            int chunk = chunkSize;
            int delay = chunkDelayMs;
            for (int off = 0; off < data.length; off += chunk) {
                if (!running) throw new IOException("连接已断开");
                int len = Math.min(chunk, data.length - off);
                out.write(data, off, len);
                out.flush();
                if (delay > 0) {
                    try {
                        Thread.sleep(delay);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IOException("发送被中断");
                    }
                }
            }
        }
    }

    public void close() {
        running = false;
        generation++;
        if (reader != null) {
            reader.interrupt();
            reader = null;
        }
        try {
            if (input != null) input.close();
        } catch (IOException ignored) {
        }
        try {
            if (output != null) output.close();
        } catch (IOException ignored) {
        }
        try {
            if (socket != null) socket.close();
        } catch (IOException ignored) {
        }
        input = null;
        output = null;
        socket = null;
        deviceName = "";
        deviceAddress = "";
        doneLatch.countDown();
    }
}
