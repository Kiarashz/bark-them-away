package com.example.barkingdog

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.ParcelUuid
import android.util.Log
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import no.nordicsemi.android.ble.BleManager
import no.nordicsemi.android.ble.observer.ConnectionObserver

enum class RobotConnectionStatus {
    IDLE,
    SCANNING,
    CONNECTING,
    CONNECTED,
    ERROR,
    DISCONNECTED
}

@SuppressLint("MissingPermission")
class ApitorBleManager(private val context: Context) : BleManager(context) {

    private var writeCharacteristic: BluetoothGattCharacteristic? = null
    private var notifyCharacteristic: BluetoothGattCharacteristic? = null

    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? get() = bluetoothManager?.adapter

    private val _connectionStatus = MutableStateFlow(RobotConnectionStatus.IDLE)
    val connectionStatus: StateFlow<RobotConnectionStatus> = _connectionStatus.asStateFlow()

    private val commandLock = Any()
    private val _commandQueue = MutableStateFlow<List<ByteArray>>(emptyList())
    val commandQueue: StateFlow<List<ByteArray>> = _commandQueue.asStateFlow()

    private var scanCallback: ScanCallback? = null

    init {
        setConnectionObserver(object : ConnectionObserver {
            override fun onDeviceConnecting(device: BluetoothDevice) {
                _connectionStatus.value = RobotConnectionStatus.CONNECTING
                Log.d("ApitorBleManager", "Connecting to ${device.name ?: device.address}...")
            }

            override fun onDeviceConnected(device: BluetoothDevice) {
                Log.d("ApitorBleManager", "Device physically connected.")
            }

            override fun onDeviceFailedToConnect(device: BluetoothDevice, reason: Int) {
                _connectionStatus.value = RobotConnectionStatus.ERROR
                Log.e("ApitorBleManager", "Failed to connect: reason $reason")
            }

            override fun onDeviceReady(device: BluetoothDevice) {
                _connectionStatus.value = RobotConnectionStatus.CONNECTED
                Log.d("ApitorBleManager", "Robot J connected and initialized!")
            }

            override fun onDeviceDisconnecting(device: BluetoothDevice) {
                Log.d("ApitorBleManager", "Disconnecting...")
            }

            override fun onDeviceDisconnected(device: BluetoothDevice, reason: Int) {
                _connectionStatus.value = RobotConnectionStatus.DISCONNECTED
                Log.d("ApitorBleManager", "Disconnected from Robot J.")
            }
        })
    }

    override fun getGattCallback(): BleManagerGattCallback {
        return object : BleManagerGattCallback() {
            override fun initialize() {
                Log.d("ApitorBleManager", "GATT connected. Initializing characteristics...")
                if (notifyCharacteristic != null) {
                    setNotificationCallback(notifyCharacteristic)
                        .with { _, data ->
                            data.value?.let { bytes ->
                                val hex = bytes.joinToString(" ") { String.format("%02X", it) }
                                Log.d("ApitorBleManager", "Notification received: $hex")
                            }
                        }
                    enableNotifications(notifyCharacteristic).enqueue()
                }

                Log.d("ApitorBleManager", "Sending Authorization Handshake...")
                writeCharacteristic(
                    writeCharacteristic,
                    ApitorProtocol.AUTH_FRAME_ROBOT_J,
                    BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                ).done {
                    Log.d("ApitorBleManager", "Authorization Handshake sent successfully!")
                }.fail { _, status ->
                    Log.e("ApitorBleManager", "Authorization Handshake failed: status $status")
                }.enqueue()
            }

            override fun isRequiredServiceSupported(gatt: BluetoothGatt): Boolean {
                val service = gatt.getService(ApitorProtocol.UUID_SERVICE)
                if (service != null) {
                    writeCharacteristic = service.getCharacteristic(ApitorProtocol.UUID_WRITE)
                    notifyCharacteristic = service.getCharacteristic(ApitorProtocol.UUID_NOTIFY)
                }
                val supported = writeCharacteristic != null
                Log.d("ApitorBleManager", "Required BLE Service found: $supported")
                return supported
            }

            override fun onServicesInvalidated() {
                writeCharacteristic = null
                notifyCharacteristic = null
                Log.d("ApitorBleManager", "BLE Services invalidated.")
            }
        }
    }

    fun startScanning() {
        if (isConnected) return

        val adapter = bluetoothAdapter
        if (adapter == null || !adapter.isEnabled) {
            Log.e("ApitorBleManager", "Bluetooth is disabled or unavailable.")
            _connectionStatus.value = RobotConnectionStatus.ERROR
            return
        }

        val scanner = adapter.bluetoothLeScanner
        if (scanner == null) {
            Log.e("ApitorBleManager", "BLE Scanner unavailable.")
            _connectionStatus.value = RobotConnectionStatus.ERROR
            return
        }

        stopScan()

        _connectionStatus.value = RobotConnectionStatus.SCANNING
        Log.d("ApitorBleManager", "Scanning for Robot J...")

        val filters = listOf(
            ScanFilter.Builder()
                .setServiceUuid(ParcelUuid(ApitorProtocol.UUID_SERVICE))
                .build()
        )

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        scanCallback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device
                val name = device.name ?: result.scanRecord?.deviceName
                if (ApitorProtocol.isRobotJDevice(name) || name != null) {
                    Log.d("ApitorBleManager", "Found Robot J: $name [${device.address}]")
                    stopScan()
                    connectToDevice(device)
                }
            }

            override fun onScanFailed(errorCode: Int) {
                Log.e("ApitorBleManager", "BLE Scan failed with code: $errorCode")
                _connectionStatus.value = RobotConnectionStatus.ERROR
            }
        }

        scanner.startScan(filters, settings, scanCallback)
    }

    private fun stopScan() {
        scanCallback?.let {
            bluetoothAdapter?.bluetoothLeScanner?.stopScan(it)
            scanCallback = null
        }
    }

    private fun connectToDevice(device: BluetoothDevice) {
        stopScan()
        Log.d("ApitorBleManager", "Connecting to ${device.address}...")
        connect(device)
            .retry(3, 200)
            .useAutoConnect(false)
            .enqueue()
    }

    fun closeConnection() {
        stopScan()
        if (isConnected) {
            emergencyStop()
            disconnect().enqueue()
        }
        _connectionStatus.value = RobotConnectionStatus.IDLE
    }

    fun sendCommand(data: ByteArray) {
        synchronized(commandLock) {
            _commandQueue.value = _commandQueue.value + data
            val char = writeCharacteristic ?: run {
                Log.e("ApitorBleManager", "Error: Write characteristic not available")
                return
            }
            val hex = data.joinToString(" ") { String.format("%02X", it) }
            Log.d("ApitorBleManager", "Sending Command: $hex")
            writeCharacteristic(char, data, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE)
                .enqueue()
        }
    }

    fun driveForward(speed: Int = 12) {
        sendCommand(ApitorProtocol.buildDriveForwardCommand(speed))
    }

    fun driveBackward(speed: Int = 12) {
        sendCommand(ApitorProtocol.buildDriveBackwardCommand(speed))
    }

    fun turnLeft(speed: Int = 12, innerSpeed: Int = 0) {
        sendCommand(ApitorProtocol.buildTurnLeftCommand(speed, innerSpeed))
    }

    fun turnRight(speed: Int = 12, innerSpeed: Int = 0) {
        sendCommand(ApitorProtocol.buildTurnRightCommand(speed, innerSpeed))
    }

    fun rotatePulse(speed: Int = 12, clockwise: Boolean = true, durationMs: Long = 500L) {
        sendCommand(ApitorProtocol.buildRotateInPlaceCommand(speed, clockwise))
    }

    fun driveSteering(steeringMode: String, speed: Int = 12) {
        sendCommand(ApitorProtocol.buildSteeringCommand(steeringMode, speed))
    }

    fun driveSteering(mode: ApitorProtocol.SteeringMode, speed: Int = 12) {
        sendCommand(ApitorProtocol.buildSteeringCommand(mode, speed))
    }

    /**
     * Executes a heartbeat 360-degree rotation pulse with Yellow LED indication on Robot J.
     */
    suspend fun performHeartbeatPulse(
        speed: Int = 12,
        durationMs: Long = 2000L,
        color: ApitorProtocol.LedColor = ApitorProtocol.LedColor.YELLOW
    ) {
        sendCommand(ApitorProtocol.buildLedCommand(color = color))
        rotatePulse(speed = speed, clockwise = true, durationMs = durationMs)
        delay(durationMs)
        sendCommand(ApitorProtocol.buildStopAllCommand())
        sendCommand(ApitorProtocol.buildLedCommand(color = ApitorProtocol.LedColor.OFF))
    }

    fun emergencyStop() {
        synchronized(commandLock) {
            sendCommand(ApitorProtocol.buildStopAllCommand())
            sendCommand(ApitorProtocol.buildLedCommand(color = ApitorProtocol.LedColor.OFF))
        }
    }

    fun clearCommandQueue() {
        synchronized(commandLock) {
            _commandQueue.value = emptyList()
        }
    }

    fun updateConnectionStatusForTesting(status: RobotConnectionStatus) {
        _connectionStatus.value = status
    }

    fun moveForwardAndLightRed() {
        sendCommand(ApitorProtocol.buildLedCommand(color = ApitorProtocol.LedColor.RED))
        driveForward(speed = 12)
    }

    fun moveBackwardAndLightGreen() {
        sendCommand(ApitorProtocol.buildLedCommand(color = ApitorProtocol.LedColor.GREEN))
        driveBackward(speed = 12)
    }

    fun stopMovementAndLights() {
        emergencyStop()
    }
}
