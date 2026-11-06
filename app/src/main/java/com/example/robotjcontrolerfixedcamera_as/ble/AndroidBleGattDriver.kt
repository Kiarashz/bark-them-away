package com.example.robotjcontrolerfixedcamera_as.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import com.example.robotjcontrolerfixedcamera_as.domain.model.MotorCommand
import java.util.concurrent.Executors
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Android BLE GATT implementation of [BleTransportDriver] running on a dedicated single-thread
 * I/O context per Constitution Principle II.
 */
@SuppressLint("MissingPermission")
class AndroidBleGattDriver(
    private val context: Context,
    private val onUnexpectedDisconnect: () -> Unit = {}
) : BleTransportDriver {

    private val bleDispatcher = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "BleTransportThread").apply { isDaemon = true }
    }.asCoroutineDispatcher()

    private val bleScope = CoroutineScope(SupervisorJob() + bleDispatcher)

    private val _connectionState = MutableStateFlow(BleConnectionStatus())
    override val connectionState: StateFlow<BleConnectionStatus> = _connectionState.asStateFlow()

    private val bluetoothManager: BluetoothManager? =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter?
        get() = bluetoothManager?.adapter

    private var activeGatt: BluetoothGatt? = null
    private var motorCharacteristic: BluetoothGattCharacteristic? = null
    private var connectDeferred: CompletableDeferred<Boolean>? = null
    private var activeScanCallback: ScanCallback? = null
    private var userInitiatedDisconnect = false

    private val rateLimitedQueue = BleRateLimitedQueue(
        scope = bleScope,
        minIntervalMs = BleRateLimitedQueue.DEFAULT_MIN_INTERVAL_MS
    ) { payload ->
        writeCharacteristicPayload(payload)
    }

    override suspend fun startScanAndConnect(timeoutMs: Long): Boolean {
        val adapter = bluetoothAdapter
        if (adapter == null || !adapter.isEnabled) {
            _connectionState.value = BleConnectionStatus(
                isConnected = false,
                isConnecting = false,
                errorMessage = "Bluetooth adapter is disabled or unavailable"
            )
            return false
        }

        val scanner = adapter.bluetoothLeScanner
        if (scanner == null) {
            _connectionState.value = BleConnectionStatus(
                isConnected = false,
                isConnecting = false,
                errorMessage = "BLE Scanner unavailable"
            )
            return false
        }

        userInitiatedDisconnect = false
        _connectionState.value = BleConnectionStatus(isConnecting = true)
        val deferred = CompletableDeferred<Boolean>()
        connectDeferred = deferred

        val scanCallback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult?) {
                val device = result?.device ?: return
                val name = result.scanRecord?.deviceName ?: device.name.orEmpty()
                if (matchesTargetRobot(name)) {
                    stopBleScan(this)
                    connectToDevice(device)
                }
            }

            override fun onScanFailed(errorCode: Int) {
                _connectionState.value = BleConnectionStatus(
                    isConnected = false,
                    isConnecting = false,
                    errorMessage = "BLE scan failed (code $errorCode)"
                )
                deferred.complete(false)
            }
        }
        activeScanCallback = scanCallback

        return try {
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build()
            scanner.startScan(null, settings, scanCallback)

            val connected = withTimeoutOrNull(timeoutMs) {
                deferred.await()
            } ?: false

            if (!connected) {
                stopBleScan(scanCallback)
                closeGattInternal()
                _connectionState.value = BleConnectionStatus(
                    isConnected = false,
                    isConnecting = false,
                    errorMessage = "Connection timed out after ${timeoutMs / 1000}s"
                )
            }
            connected
        } catch (se: SecurityException) {
            _connectionState.value = BleConnectionStatus(
                isConnected = false,
                isConnecting = false,
                errorMessage = "Missing Bluetooth permission: ${se.message}"
            )
            false
        }
    }

    override fun enqueueMotorCommand(command: MotorCommand) {
        if (!_connectionState.value.isConnected) return
        rateLimitedQueue.enqueue(command)
    }

    override fun sendEmergencyStopBurst() {
        rateLimitedQueue.triggerEmergencyStopBurst()
    }

    override fun disconnect() {
        userInitiatedDisconnect = true
        rateLimitedQueue.stop()
        activeScanCallback?.let { stopBleScan(it) }
        sendEmergencyStopBurst()
        closeGattInternal()
        _connectionState.value = BleConnectionStatus(isConnected = false, isConnecting = false)
    }

    private fun connectToDevice(device: BluetoothDevice) {
        try {
            activeGatt = device.connectGatt(
                context,
                false,
                gattCallback,
                BluetoothDevice.TRANSPORT_LE
            )
        } catch (se: SecurityException) {
            connectDeferred?.complete(false)
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    gatt.discoverServices()
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    rateLimitedQueue.stop()
                    motorCharacteristic = null
                    val wasConnected = _connectionState.value.isConnected
                    _connectionState.value = BleConnectionStatus(
                        isConnected = false,
                        isConnecting = false,
                        deviceName = gatt.device?.name,
                        deviceAddress = gatt.device?.address,
                        errorMessage = if (userInitiatedDisconnect) null else "BLE link disconnected"
                    )
                    connectDeferred?.complete(false)
                    if (wasConnected && !userInitiatedDisconnect) {
                        onUnexpectedDisconnect()
                        // Attempt background reconnection scan per FR-BLE-06
                        bleScope.launch {
                            startScanAndConnect(timeoutMs = 10_000L)
                        }
                    }
                }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                connectDeferred?.complete(false)
                return
            }
            val writableChar = findWritableMotorCharacteristic(gatt)
            if (writableChar != null) {
                motorCharacteristic = writableChar
                rateLimitedQueue.start()
                _connectionState.value = BleConnectionStatus(
                    isConnected = true,
                    isConnecting = false,
                    deviceName = gatt.device?.name ?: "Apitor Robot J",
                    deviceAddress = gatt.device?.address
                )
                connectDeferred?.complete(true)
            } else {
                _connectionState.value = BleConnectionStatus(
                    isConnected = false,
                    isConnecting = false,
                    errorMessage = "Motor control GATT characteristic not found"
                )
                connectDeferred?.complete(false)
            }
        }
    }

    private fun findWritableMotorCharacteristic(gatt: BluetoothGatt): BluetoothGattCharacteristic? {
        for (service in gatt.services.orEmpty()) {
            for (characteristic in service.characteristics.orEmpty()) {
                val props = characteristic.properties
                val supportsNoResponse =
                    (props and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
                val supportsWrite =
                    (props and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0
                if (supportsNoResponse || supportsWrite) {
                    return characteristic
                }
            }
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun writeCharacteristicPayload(payload: ByteArray): Boolean {
        val gatt = activeGatt ?: return false
        val characteristic = motorCharacteristic ?: return false
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val result = gatt.writeCharacteristic(
                    characteristic,
                    payload,
                    BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                )
                result == BluetoothGatt.GATT_SUCCESS
            } else {
                characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                characteristic.value = payload
                gatt.writeCharacteristic(characteristic)
            }
        } catch (_: SecurityException) {
            false
        }
    }

    private fun stopBleScan(callback: ScanCallback) {
        try {
            bluetoothAdapter?.bluetoothLeScanner?.stopScan(callback)
        } catch (_: Exception) {
        }
        if (activeScanCallback === callback) {
            activeScanCallback = null
        }
    }

    private fun closeGattInternal() {
        try {
            activeGatt?.disconnect()
            activeGatt?.close()
        } catch (_: Exception) {
        } finally {
            activeGatt = null
            motorCharacteristic = null
        }
    }

    companion object {
        private val TARGET_NAME_PREFIXES = listOf("apitor", "robot j", "robotj")

        fun matchesTargetRobot(deviceName: String?): Boolean {
            if (deviceName.isNullOrBlank()) return false
            val normalized = deviceName.trim().lowercase()
            return TARGET_NAME_PREFIXES.any { prefix -> normalized.startsWith(prefix) }
        }
    }
}
