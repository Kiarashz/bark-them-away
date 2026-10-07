package com.example.barkingdog

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.content.Context
import android.util.Log
import no.nordicsemi.android.ble.BleManager
import no.nordicsemi.android.support.v18.scanner.BluetoothLeScannerCompat
import no.nordicsemi.android.support.v18.scanner.ScanCallback
import no.nordicsemi.android.support.v18.scanner.ScanResult
import no.nordicsemi.android.support.v18.scanner.ScanSettings
import java.util.UUID

class ApitorBleManager(context: Context) : BleManager(context) {
    private val SERVICE_UUID = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
    private val WRITE_UUID = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e")
    private val RX_UUID = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e")
    
    private var writeCharacteristic: BluetoothGattCharacteristic? = null
    
    private val scanner = BluetoothLeScannerCompat.getScanner()
    
    private val scanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device
            val deviceName = result.scanRecord?.deviceName ?: device.name ?: ""
            if (deviceName.contains("Apitor", true) || deviceName.contains("TUDAO", true) || deviceName.contains("Nordic", true)) {
                scanner.stopScan(this)
                Log.d("ApitorBleManager", "Found Apitor robot: ${device.address}, connecting...")
                connect(device)
                    .retry(3, 100)
                    .useAutoConnect(false)
                    .enqueue()
            }
        }
    }

    override fun getGattCallback(): BleManagerGattCallback = ApitorBleManagerGattCallback()

    private inner class ApitorBleManagerGattCallback : BleManagerGattCallback() {
        override fun isRequiredServiceSupported(gatt: BluetoothGatt): Boolean {
            val service = gatt.getService(SERVICE_UUID)
            if (service != null) {
                writeCharacteristic = service.getCharacteristic(WRITE_UUID)
                val rxCharacteristic = service.getCharacteristic(RX_UUID)
                return writeCharacteristic != null && rxCharacteristic != null
            }
            return false
        }

        override fun initialize() {
            val rxCharacteristic = writeCharacteristic?.service?.getCharacteristic(RX_UUID)
            setNotificationCallback(rxCharacteristic).with { _, _ ->
                // Log.d("Apitor", "RX: ${data.value?.joinToString { String.format("%02X", it) }}")
            }
            enableNotifications(rxCharacteristic).enqueue()
            
            // Step 1: Auth
            val authBytes = byteArrayOf(0x55.toByte(), 0xaa.toByte(), 0x11, 0x20, 0x64, 0x79, 0x6f, 0x7a, 0x57, 0x4f, 0x50, 0x66, 0x30, 0x35, 0x32, 0x67, 0x57, 0x56, 0x50, 0x34)
            writeCharacteristic(writeCharacteristic, authBytes, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT).enqueue()
            
            // Step 2: Handshake
            val handshakeBytes = byteArrayOf(0xff.toByte(), 0xfe.toByte(), 0x01, 0x04, 0xfd.toByte(), 0xfc.toByte())
            writeCharacteristic(writeCharacteristic, handshakeBytes, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT).enqueue()
            
            Log.d("ApitorBleManager", "Initialization commands enqueued.")
        }
        
        override fun onServicesInvalidated() {
            writeCharacteristic = null
        }
    }

    @SuppressLint("MissingPermission")
    fun startScanning() {
        if (isConnected) return
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        Log.d("ApitorBleManager", "Starting scan for Apitor robots...")
        scanner.startScan(null, settings, scanCallback)
    }

    @SuppressLint("MissingPermission")
    fun closeConnection() {
        scanner.stopScan(scanCallback)
        disconnect().enqueue()
    }

    private fun syncState(m1: Int, m2: Int, color: Int) {
        if (!isConnected) return
        
        // M2 is inverted due to mirrored mounting
        val safeM1 = m1.coerceIn(-100, 100).toByte()
        val safeM2 = (-m2).coerceIn(-100, 100).toByte()
        
        // Color for all 4 LED ports
        val l = color.toByte()
        
        val packet = byteArrayOf(
            0xFF.toByte(), 0xFE.toByte(), 0x09, 0x01, 0x02,
            safeM1, safeM2, 0x00, l, l, l, l,
            0xFD.toByte(), 0xFC.toByte()
        )
        
        writeCharacteristic(writeCharacteristic, packet, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
            .enqueue()
    }
    
    fun moveForwardAndLightRed() {
        syncState(100, 100, 1) // 1 for Red
    }
    
    fun moveBackwardAndLightGreen() {
        syncState(-100, -100, 3) // 3 for Green
    }
    
    fun stopMovementAndLights() {
        syncState(0, 0, 0) // 0 for Off
    }
}
