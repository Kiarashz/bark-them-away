package com.example.robotjcontrolerfixedcamera_as.ui

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.robotjcontrolerfixedcamera_as.ble.BleTransportDriver
import com.example.robotjcontrolerfixedcamera_as.domain.model.MotorCommand
import com.example.robotjcontrolerfixedcamera_as.domain.model.SystemState
import com.example.robotjcontrolerfixedcamera_as.domain.model.TelemetrySnapshot
import com.example.robotjcontrolerfixedcamera_as.domain.state.SystemStateMachine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Coordinates operator UI intents, SystemStateMachine transitions, BLE motor actuation,
 * and real-time TelemetrySnapshot updates.
 */
class ControllerViewModel(
    private val bleDriver: BleTransportDriver,
    private val stateMachine: SystemStateMachine = SystemStateMachine()
) : ViewModel() {

    private val _telemetry = MutableStateFlow(TelemetrySnapshot())
    val telemetry: StateFlow<TelemetrySnapshot> = _telemetry.asStateFlow()

    init {
        viewModelScope.launch {
            stateMachine.state.collect { newState ->
                _telemetry.update { current ->
                    current.copy(systemState = newState)
                }
            }
        }

        viewModelScope.launch {
            bleDriver.connectionState.collect { bleStatus ->
                if (!bleStatus.isConnected &&
                    !bleStatus.isConnecting &&
                    stateMachine.state.value != SystemState.DISCONNECTED &&
                    stateMachine.state.value != SystemState.EMERGENCY_STOP
                ) {
                    stateMachine.onGattDisconnected()
                }
                _telemetry.update { current ->
                    current.copy(
                        bleDeviceName = bleStatus.deviceName,
                        alertMessage = bleStatus.errorMessage ?: current.alertMessage
                    )
                }
            }
        }
    }

    fun onIntent(intent: ControllerIntent) {
        when (intent) {
            ControllerIntent.ConnectBleClicked -> handleConnectBle()
            ControllerIntent.DisconnectBleClicked -> handleDisconnectBle()
            is ControllerIntent.ManualDriveChanged -> handleManualDrive(intent.leftPwm, intent.rightPwm)
            ControllerIntent.EmergencyStopClicked -> handleEmergencyStop()
            ControllerIntent.AcknowledgeEmergencyStopClicked -> handleAcknowledgeEmergencyStop()
            else -> {
                // Subsequent slice intents (Calibration & Waypoint Navigation) wired in Slices 2-5
            }
        }
    }

    private fun handleConnectBle() {
        if (!stateMachine.onConnectRequested(bleEnabled = true)) return
        _telemetry.update { it.copy(alertMessage = null) }
        viewModelScope.launch {
            val connected = bleDriver.startScanAndConnect(timeoutMs = 10_000L)
            if (connected) {
                stateMachine.onGattReady(isCalibratedAndWaypointsValid = false)
            } else {
                stateMachine.onConnectionFailedOrTimeout()
                _telemetry.update { current ->
                    current.copy(
                        lastMotorCommand = MotorCommand.stop(),
                        alertMessage = bleDriver.connectionState.value.errorMessage
                            ?: "Failed to connect to Apitor Robot J"
                    )
                }
            }
        }
    }

    private fun handleDisconnectBle() {
        bleDriver.disconnect()
        stateMachine.onGattDisconnected()
        _telemetry.update { current ->
            current.copy(
                bleDeviceName = null,
                lastMotorCommand = MotorCommand.stop(),
                alertMessage = null
            )
        }
    }

    private fun handleManualDrive(leftPwm: Int, rightPwm: Int) {
        val currentState = stateMachine.state.value
        if (currentState != SystemState.IDLE_UNSET && currentState != SystemState.READY_CALIBRATED) {
            return
        }
        val command = MotorCommand(
            leftPwm = leftPwm,
            rightPwm = rightPwm,
            timestampMs = SystemClock.elapsedRealtime()
        )
        bleDriver.enqueueMotorCommand(command)
        _telemetry.update { current ->
            current.copy(lastMotorCommand = command)
        }
    }

    private fun handleEmergencyStop() {
        stateMachine.onEmergencyStopPressed()
        bleDriver.sendEmergencyStopBurst()
        val stopCmd = MotorCommand.stop(SystemClock.elapsedRealtime())
        _telemetry.update { current ->
            current.copy(
                lastMotorCommand = stopCmd,
                alertMessage = "EMERGENCY STOP ACTIVE — Motors halted ([0, 0] x3 sent)."
            )
        }
    }

    private fun handleAcknowledgeEmergencyStop() {
        val isConnected = bleDriver.connectionState.value.isConnected
        stateMachine.onManualResetConfirmed(
            isConnected = isConnected,
            isCalibratedAndWaypointsValid = false
        )
        _telemetry.update { current ->
            current.copy(
                lastMotorCommand = MotorCommand.stop(),
                alertMessage = null
            )
        }
    }
}
