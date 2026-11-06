package com.example.robotjcontrolerfixedcamera_as.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import com.example.robotjcontrolerfixedcamera_as.domain.model.MotorCommand
import java.util.UUID
import java.util.concurrent.Executors
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Android BLE GATT implementation of [BleTransportDriver] running on a dedicated single-thread
 * I/O context per Constitution Principle II. Handles Apitor Robot J authorization handshake
 * and service discovery.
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
        closeGattInternal()

        _connectionState.value = BleConnectionStatus(isConnecting = true)
        val deferred = CompletableDeferred<Boolean>()
        connectDeferred = deferred

        val scanCallback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult?) {
                val device = result?.device ?: return
                val name = result.scanRecord?.deviceName ?: device.name.orEmpty()
                val uuids = result.scanRecord?.serviceUuids?.map { it.uuid }
                val matchesUuid = uuids?.contains(UUID_SERVICE) == true

                if (matchesTargetRobot(name) || matchesUuid) {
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

            stopBleScan(scanCallback)
            if (!connected) {
                closeGattInternal()
                if (_connectionState.value.errorMessage == null) {
                    _connectionState.value = BleConnectionStatus(
                        isConnected = false,
                        isConnecting = false,
                        errorMessage = "Connection timed out after ${timeoutMs / 1000}s"
                    )
                }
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
        closeGattInternal()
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
            if (status != BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
                closeGattInternal()
                _connectionState.value = BleConnectionStatus(
                    isConnected = false,
                    isConnecting = false,
                    errorMessage = "GATT connection failed (status $status)"
                )
                connectDeferred?.complete(false)
                return
            }

            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    bleScope.launch {
                        delay(150L)
                        try {
                            gatt.discoverServices()
                        } catch (_: Exception) {
                            connectDeferred?.complete(false)
                        }
                    }
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    rateLimitedQueue.stop()
                    motorCharacteristic = null
                    val wasConnected = _connectionState.value.isConnected

                    try {
                        gatt.close()
                    } catch (_: Exception) {}

                    if (activeGatt === gatt) {
                        activeGatt = null
                    }

                    _connectionState.value = BleConnectionStatus(
                        isConnected = false,
                        isConnecting = false,
                        deviceName = gatt.device?.name,
                        deviceAddress = gatt.device?.address,
                        errorMessage = if (userInitiatedDisconnect) null else "BLE link disconnected (status $status)"
                    )
                    connectDeferred?.complete(false)
                    if (wasConnected && !userInitiatedDisconnect) {
                        onUnexpectedDisconnect()
                    }
                }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                closeGattInternal()
                _connectionState.value = BleConnectionStatus(
                    isConnected = false,
                    isConnecting = false,
                    errorMessage = "Service discovery failed (status $status)"
                )
                connectDeferred?.complete(false)
                return
            }

            val apitorService = gatt.getService(UUID_SERVICE)
            val writeChar = apitorService?.getCharacteristic(UUID_WRITE)
                ?: findWritableMotorCharacteristic(gatt)

            if (writeChar != null) {
                motorCharacteristic = writeChar

                val notifyChar = apitorService?.getCharacteristic(UUID_NOTIFY)
                if (notifyChar != null) {
                    try {
                        gatt.setCharacteristicNotification(notifyChar, true)
                        val descriptor = notifyChar.getDescriptor(UUID_CCCD)
                        if (descriptor != null) {
                            @Suppress("DEPRECATION")
                            descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                            @Suppress("DEPRECATION")
                            gatt.writeDescriptor(descriptor)
                        }
                    } catch (_: Exception) {}
                }

                bleScope.launch {
                    writeCharacteristicPayload(AUTH_FRAME_ROBOT_J)
                    delay(200L)

                    rateLimitedQueue.start()
                    _connectionState.value = BleConnectionStatus(
                        isConnected = true,
                        isConnecting = false,
                        deviceName = gatt.device?.name ?: "Apitor Robot J",
                        deviceAddress = gatt.device?.address
                    )
                    connectDeferred?.complete(true)
                }
            } else {
                closeGattInternal()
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
        val customServices = gatt.services.orEmpty().filterNot { service ->
            val uuidStr = service.uuid.toString().lowercase()
            uuidStr.startsWith("000018")
        }

        for (service in customServices) {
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

        for (service in gatt.services.orEmpty()) {
            val uuidStr = service.uuid.toString().lowercase()
            if (uuidStr.startsWith("00001800") || uuidStr.startsWith("00001801")) continue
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
        val UUID_SERVICE: UUID = UUID.fromString("0000f0ff-0000-1000-8000-00805f9b34fb")
        val UUID_WRITE: UUID = UUID.fromString("0000f001-0000-1000-8000-00805f9b34fb")
        val UUID_NOTIFY: UUID = UUID.fromString("0000f002-0000-1000-8000-00805f9b34fb")
        val UUID_CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        val AUTH_FRAME_ROBOT_J: ByteArray = byteArrayOf(
            0x55.toByte(), 0xAA.toByte(), 0x11.toByte(), 0x20.toByte(),
            'C'.code.toByte(), 'n'.code.toByte(), '5'.code.toByte(), 'A'.code.toByte(),
            't'.code.toByte(), 'g'.code.toByte(), 'Z'.code.toByte(), 'L'.code.toByte(),
            'J'.code.toByte(), 'v'.code.toByte(), 'q'.code.toByte(), 'r'.code.toByte(),
            '8'.code.toByte(), 'c'.code.toByte(), 'D'.code.toByte(), 'z'.code.toByte()
        )

        private val TARGET_NAME_PREFIXES = listOf("apitor", "apitortj", "robot j", "robotj")

        fun matchesTargetRobot(deviceName: String?): Boolean {
            if (deviceName.isNullOrBlank()) return false
            val normalized = deviceName.trim().lowercase()
            return TARGET_NAME_PREFIXES.any { prefix -> normalized.startsWith(prefix) }
        }
    }
}
