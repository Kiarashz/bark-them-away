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
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.util.Log
import com.example.robotjcontrolerfixedcamera_as.domain.model.LedColor
import com.example.robotjcontrolerfixedcamera_as.domain.model.MotorCommand
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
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
 * I/O context per Constitution Principle II. Handles Apitor Robot J authorization handshake,
 * service discovery, and physical dual-port (`M1 = 0x06`, `M2 = 0x07`) motor actuation.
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
    private var descriptorWriteDeferred: CompletableDeferred<Boolean>? = null
    private var charWriteDeferred: CompletableDeferred<Boolean>? = null
    private var activeScanCallback: ScanCallback? = null
    private val scanDeviceMatched = AtomicBoolean(false)
    private var userInitiatedDisconnect = false

    private val rateLimitedQueue = BleRateLimitedQueue(
        scope = bleScope,
        minIntervalMs = BleRateLimitedQueue.DEFAULT_MIN_INTERVAL_MS
    ) { payload ->
        dispatchPayloadToHardware(payload)
    }

    private val keepAliveScheduler = BleKeepAliveScheduler(
        scope = bleScope,
        intervalMs = BleKeepAliveScheduler.DEFAULT_INTERVAL_MS
    ) { color ->
        Log.d(TAG, "Keep-alive LED tick: color=$color")
        enqueueLedCommand(color)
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
        scanDeviceMatched.set(false)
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
                    if (scanDeviceMatched.compareAndSet(false, true)) {
                        Log.d(TAG, "Matched robot BLE advertisement: name=$name address=${device.address}")
                        stopBleScan(this)
                        connectToDevice(device)
                    }
                }
            }

            override fun onScanFailed(errorCode: Int) {
                Log.e(TAG, "BLE scan failed: errorCode=$errorCode")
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

            Log.d(TAG, "Starting BLE scan for Apitor Robot J...")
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

    override fun enqueueLedCommand(color: LedColor) {
        if (!_connectionState.value.isConnected) return
        rateLimitedQueue.enqueueLedColor(color)
    }

    override fun sendEmergencyStopBurst() {
        rateLimitedQueue.triggerEmergencyStopBurst()
    }

    override fun disconnect() {
        userInitiatedDisconnect = true
        keepAliveScheduler.stop()
        rateLimitedQueue.stop()
        activeScanCallback?.let { stopBleScan(it) }
        sendEmergencyStopBurst()
        closeGattInternal()
        _connectionState.value = BleConnectionStatus(isConnected = false, isConnecting = false)
    }

    private fun connectToDevice(device: BluetoothDevice) {
        closeGattInternal()
        try {
            Log.d(TAG, "Connecting GATT to ${device.address}...")
            activeGatt = device.connectGatt(
                context,
                false,
                gattCallback,
                BluetoothDevice.TRANSPORT_LE
            )
        } catch (se: SecurityException) {
            Log.e(TAG, "SecurityException on connectGatt", se)
            connectDeferred?.complete(false)
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            Log.d(TAG, "onConnectionStateChange: status=$status newState=$newState")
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
                    keepAliveScheduler.stop()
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
                    descriptorWriteDeferred?.complete(false)
                    charWriteDeferred?.complete(false)
                    connectDeferred?.complete(false)
                    if (wasConnected && !userInitiatedDisconnect) {
                        onUnexpectedDisconnect()
                    }
                }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            Log.d(TAG, "onServicesDiscovered: status=$status services=${gatt.services?.map { it.uuid }}")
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
                Log.d(TAG, "Selected write characteristic: uuid=${writeChar.uuid} props=0x${writeChar.properties.toString(16)}")

                val notifyChar = apitorService?.getCharacteristic(UUID_NOTIFY)
                bleScope.launch {
                    if (notifyChar != null) {
                        try {
                            gatt.setCharacteristicNotification(notifyChar, true)
                            val descriptor = notifyChar.getDescriptor(UUID_CCCD)
                            if (descriptor != null) {
                                val descDeferred = CompletableDeferred<Boolean>()
                                descriptorWriteDeferred = descDeferred
                                val initiated = writeCccdDescriptor(gatt, descriptor)
                                Log.d(TAG, "CCCD writeDescriptor initiated=$initiated")
                                if (initiated) {
                                    withTimeoutOrNull(1_000L) {
                                        descDeferred.await()
                                    }
                                }
                                delay(100L)
                            }
                        } catch (e: Exception) {
                            Log.w(TAG, "Failed enabling notifications on $UUID_NOTIFY", e)
                        }
                    }

                    var authSent = false
                    for (attempt in 1..5) {
                        val writeDeferred = CompletableDeferred<Boolean>()
                        charWriteDeferred = writeDeferred
                        val dispatched = writeCharacteristicPayload(
                            payload = AUTH_FRAME_ROBOT_J,
                            preferNoResponse = false
                        )
                        Log.d(TAG, "AUTH_FRAME_ROBOT_J attempt $attempt dispatched=$dispatched")
                        if (dispatched) {
                            withTimeoutOrNull(400L) {
                                writeDeferred.await()
                            }
                            authSent = true
                            break
                        }
                        delay(120L)
                    }

                    // Also send with WRITE_TYPE_NO_RESPONSE if supported to satisfy firmware variants
                    if ((writeChar.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0 &&
                        (writeChar.properties and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0
                    ) {
                        delay(80L)
                        writeCharacteristicPayload(
                            payload = AUTH_FRAME_ROBOT_J,
                            preferNoResponse = true
                        )
                    }

                    Log.d(TAG, "Apitor Robot J handshake complete (authSent=$authSent)")
                    delay(150L)

                    if (userInitiatedDisconnect || activeGatt !== gatt || motorCharacteristic == null) {
                        Log.d(TAG, "Skipping post-handshake activation because connection was closed/superseded")
                        return@launch
                    }

                    rateLimitedQueue.start()
                    _connectionState.value = BleConnectionStatus(
                        isConnected = true,
                        isConnecting = false,
                        deviceName = gatt.device?.name ?: "Apitor Robot J",
                        deviceAddress = gatt.device?.address
                    )
                    keepAliveScheduler.start()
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

        override fun onDescriptorWrite(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int
        ) {
            Log.d(TAG, "onDescriptorWrite: uuid=${descriptor.uuid} status=$status")
            descriptorWriteDeferred?.complete(status == BluetoothGatt.GATT_SUCCESS)
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            Log.d(TAG, "onCharacteristicWrite: uuid=${characteristic.uuid} status=$status")
            charWriteDeferred?.complete(status == BluetoothGatt.GATT_SUCCESS)
        }
    }

    /**
     * Dispatches either:
     * 1. A 5-byte internal [BlePacketSerializer] motor frame (`[0xAB, 0xCD, leftPwm, rightPwm, xor]`),
     *    translated into physical Apitor Robot J motor port frames (`[0x55, 0xAA, 0x03, port, dir, speed(0..12)]`), or
     * 2. A verbatim physical Apitor Robot J hardware frame (such as the 7-byte keep-alive LED frame
     *    `[0x55, 0xAA, 0x04, 0x04, color, 0x00, 0x00]`) directly onto GATT characteristic `0000f001-...`.
     */
    private suspend fun dispatchPayloadToHardware(payload: ByteArray): Boolean {
        val hardwareFrames = if (BlePacketSerializer.isValidFrame(payload)) {
            val leftPwm = payload[2].toInt()
            val rightPwm = payload[3].toInt()
            BlePacketSerializer.serializeApitorHardwareFrames(MotorCommand(leftPwm, rightPwm))
        } else {
            listOf(payload)
        }

        var allSucceeded = true
        for ((index, frame) in hardwareFrames.withIndex()) {
            val hex = frame.joinToString(" ") { "%02X".format(it) }
            val writeWait = CompletableDeferred<Boolean>()
            charWriteDeferred = writeWait

            var sent = writeCharacteristicPayload(frame, preferNoResponse = true)
            if (!sent) {
                // Retry once after a short backoff if Android GATT client was still busy
                delay(12L)
                sent = writeCharacteristicPayload(frame, preferNoResponse = true)
            }

            Log.d(TAG, "Dispatched Apitor frame (${index + 1}/${hardwareFrames.size}): [$hex] sent=$sent")
            if (sent) {
                // Wait briefly for Android's internal GATT client lock to release before sending M2
                withTimeoutOrNull(35L) {
                    writeWait.await()
                }
                if (index < hardwareFrames.size - 1) {
                    delay(8L)
                }
            } else {
                allSucceeded = false
            }
        }
        return allSucceeded
    }

    @Suppress("DEPRECATION")
    private fun writeCccdDescriptor(
        gatt: BluetoothGatt,
        descriptor: BluetoothGattDescriptor
    ): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val res = gatt.writeDescriptor(
                    descriptor,
                    BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                )
                res == BluetoothStatusCodes.SUCCESS
            } else {
                descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                gatt.writeDescriptor(descriptor)
            }
        } catch (e: Exception) {
            Log.w(TAG, "writeCccdDescriptor error", e)
            false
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
    private fun writeCharacteristicPayload(
        payload: ByteArray,
        preferNoResponse: Boolean = true
    ): Boolean {
        val gatt = activeGatt ?: return false
        val characteristic = motorCharacteristic ?: return false
        val props = characteristic.properties
        val supportsNoResponse =
            (props and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
        val supportsWrite =
            (props and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0

        val writeType = when {
            preferNoResponse && supportsNoResponse ->
                BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            supportsWrite ->
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            supportsNoResponse ->
                BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            else ->
                BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }

        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val result = gatt.writeCharacteristic(
                    characteristic,
                    payload,
                    writeType
                )
                if (result != BluetoothStatusCodes.SUCCESS) {
                    Log.w(TAG, "writeCharacteristic returned code=$result (writeType=$writeType)")
                }
                result == BluetoothStatusCodes.SUCCESS
            } else {
                characteristic.writeType = writeType
                characteristic.value = payload
                gatt.writeCharacteristic(characteristic)
            }
        } catch (_: SecurityException) {
            false
        }
    }

    private fun stopBleScan(callback: ScanCallback) {
        if (activeScanCallback === callback) {
            activeScanCallback = null
            try {
                bluetoothAdapter?.bluetoothLeScanner?.stopScan(callback)
            } catch (_: Exception) {
            }
        }
    }

    private fun closeGattInternal() {
        keepAliveScheduler.stop()
        try {
            activeGatt?.disconnect()
            activeGatt?.close()
        } catch (_: Exception) {
        } finally {
            activeGatt = null
            motorCharacteristic = null
            descriptorWriteDeferred?.complete(false)
            charWriteDeferred?.complete(false)
        }
    }

    companion object {
        private const val TAG = "AndroidBleGattDriver"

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
