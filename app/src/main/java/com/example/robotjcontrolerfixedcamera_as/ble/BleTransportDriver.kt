package com.example.robotjcontrolerfixedcamera_as.ble

import com.example.robotjcontrolerfixedcamera_as.domain.model.LedColor
import com.example.robotjcontrolerfixedcamera_as.domain.model.MotorCommand
import kotlinx.coroutines.flow.StateFlow

data class BleConnectionStatus(
    val isConnected: Boolean = false,
    val isConnecting: Boolean = false,
    val deviceName: String? = null,
    val deviceAddress: String? = null,
    val errorMessage: String? = null
)

/**
 * Hardware-decoupled BLE GATT transport contract for Apitor Robot J motor actuation.
 */
interface BleTransportDriver {
    val connectionState: StateFlow<BleConnectionStatus>

    /**
     * Scans for compatible Apitor Robot J BLE peripheral and connects GATT within [timeoutMs].
     */
    suspend fun startScanAndConnect(timeoutMs: Long = 10_000L): Boolean

    /**
     * Enqueues a differential motor command into the conflated 20 Hz rate-limited writer.
     */
    fun enqueueMotorCommand(command: MotorCommand)

    /**
     * Enqueues an onboard LED color command without affecting motor outputs or navigation state.
     * Defaults to a no-op for test fakes that only assert motor commands.
     */
    fun enqueueLedCommand(color: LedColor) {}

    /**
     * Immediately purges pending commands and transmits the Full Stop frame [0, 0] 3 consecutive times.
     */
    fun sendEmergencyStopBurst()

    /**
     * Closes GATT connection and forces motor outputs to zero.
     */
    fun disconnect()
}
