package com.bangprint.t02.printer

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import java.io.IOException
import java.util.UUID

/** 经典蓝牙 SPP（RFCOMM）通道打开：insecure → secure → 反射 channel 1 逐级回退 */
object T02Bluetooth {

    @Throws(IOException::class)
    fun openSocket(device: BluetoothDevice): BluetoothSocket {
        var first: IOException? = null
        try {
            val s = device.createInsecureRfcommSocketToServiceRecord(UUID.fromString(T02Protocol.SPP_UUID))
            s.connect()
            return s
        } catch (e: IOException) {
            first = e
        }
        try {
            val s = device.createRfcommSocketToServiceRecord(UUID.fromString(T02Protocol.SPP_UUID))
            s.connect()
            return s
        } catch (e: IOException) {
            first = e
        }
        // 个别固件的 SDP 记录不完整，退回 channel 1
        try {
            val m = device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
            val s = m.invoke(device, 1) as BluetoothSocket
            s.connect()
            return s
        } catch (e: Exception) {
            throw IOException("SPP 连接失败：${first?.message ?: e.message}", first ?: e)
        }
    }
}
