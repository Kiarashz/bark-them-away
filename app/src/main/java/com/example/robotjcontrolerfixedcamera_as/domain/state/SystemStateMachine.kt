package com.example.robotjcontrolerfixedcamera_as.domain.state

import com.example.robotjcontrolerfixedcamera_as.domain.model.SystemState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Atomic StateFlow-backed state machine enforcing the state transition matrix and safety guards
 * defined in data-model.md and Constitution Principle IV.
 */
class SystemStateMachine(
    initialState: SystemState = SystemState.DISCONNECTED
) {
    private val _state = MutableStateFlow(initialState)
    val state: StateFlow<SystemState> = _state.asStateFlow()

    @Synchronized
    fun onConnectRequested(bleEnabled: Boolean = true): Boolean {
        if (!bleEnabled) return false
        if (_state.value != SystemState.DISCONNECTED) return false
        _state.value = SystemState.CONNECTING
        return true
    }

    @Synchronized
    fun onGattReady(isCalibratedAndWaypointsValid: Boolean = false): Boolean {
        if (_state.value != SystemState.CONNECTING) return false
        _state.value = if (isCalibratedAndWaypointsValid) {
            SystemState.READY_CALIBRATED
        } else {
            SystemState.IDLE_UNSET
        }
        return true
    }

    @Synchronized
    fun onConnectionFailedOrTimeout(): Boolean {
        if (_state.value != SystemState.CONNECTING) return false
        _state.value = SystemState.DISCONNECTED
        return true
    }

    @Synchronized
    fun onCalibrationAndWaypointsConfirmed(
        isHomographyValid: Boolean,
        areWaypointsInBounds: Boolean
    ): Boolean {
        val current = _state.value
        if (current != SystemState.IDLE_UNSET && current != SystemState.READY_CALIBRATED) {
            return false
        }
        if (!isHomographyValid || !areWaypointsInBounds) {
            _state.value = SystemState.IDLE_UNSET
            return false
        }
        _state.value = SystemState.READY_CALIBRATED
        return true
    }

    @Synchronized
    fun onRecalibrateRequested(): Boolean {
        return when (_state.value) {
            SystemState.IDLE_UNSET,
            SystemState.READY_CALIBRATED,
            SystemState.NAVIGATING,
            SystemState.TRACKING_LOST,
            SystemState.ARRIVED -> {
                _state.value = SystemState.IDLE_UNSET
                true
            }
            else -> false
        }
    }

    @Synchronized
    fun onStartNavigationRequested(
        isHomographyValid: Boolean,
        areWaypointsInBounds: Boolean,
        isPoseVisible: Boolean
    ): Boolean {
        val current = _state.value
        if (current != SystemState.READY_CALIBRATED &&
            current != SystemState.ARRIVED &&
            current != SystemState.NAVIGATING
        ) {
            return false
        }
        if (!isHomographyValid || !areWaypointsInBounds || !isPoseVisible) return false
        _state.value = SystemState.NAVIGATING
        return true
    }

    @Synchronized
    fun onPauseNavigationRequested(): Boolean {
        if (_state.value != SystemState.NAVIGATING && _state.value != SystemState.TRACKING_LOST) {
            return false
        }
        _state.value = SystemState.READY_CALIBRATED
        return true
    }

    @Synchronized
    fun onMarkerLostTimeout(): Boolean {
        if (_state.value != SystemState.NAVIGATING) return false
        _state.value = SystemState.TRACKING_LOST
        return true
    }

    @Synchronized
    fun onMarkerReacquired(): Boolean {
        if (_state.value != SystemState.TRACKING_LOST) return false
        _state.value = SystemState.NAVIGATING
        return true
    }

    @Synchronized
    fun onReacquireTimeout(): Boolean {
        if (_state.value != SystemState.TRACKING_LOST) return false
        _state.value = SystemState.EMERGENCY_STOP
        return true
    }

    @Synchronized
    fun onOutOfBoundsDetected(): Boolean {
        if (_state.value != SystemState.NAVIGATING && _state.value != SystemState.TRACKING_LOST) {
            return false
        }
        _state.value = SystemState.EMERGENCY_STOP
        return true
    }

    @Synchronized
    fun onTargetReached(consecutiveTicksAtTarget: Int, requiredTicks: Int = 3): Boolean {
        if (_state.value != SystemState.NAVIGATING) return false
        if (consecutiveTicksAtTarget < requiredTicks) return false
        _state.value = SystemState.ARRIVED
        return true
    }

    @Synchronized
    fun onResetNavigation(isCalibratedAndWaypointsValid: Boolean): Boolean {
        return when (_state.value) {
            SystemState.ARRIVED,
            SystemState.NAVIGATING,
            SystemState.TRACKING_LOST,
            SystemState.READY_CALIBRATED,
            SystemState.IDLE_UNSET -> {
                _state.value = if (isCalibratedAndWaypointsValid) {
                    SystemState.READY_CALIBRATED
                } else {
                    SystemState.IDLE_UNSET
                }
                true
            }
            else -> false
        }
    }

    @Synchronized
    fun onEmergencyStopPressed(): Boolean {
        _state.value = SystemState.EMERGENCY_STOP
        return true
    }

    @Synchronized
    fun onGattDisconnected(): Boolean {
        if (_state.value == SystemState.EMERGENCY_STOP) {
            return false
        }
        _state.value = SystemState.DISCONNECTED
        return true
    }

    @Synchronized
    fun onManualResetConfirmed(
        isConnected: Boolean,
        isCalibratedAndWaypointsValid: Boolean
    ): Boolean {
        if (_state.value != SystemState.EMERGENCY_STOP) return false
        _state.value = when {
            !isConnected -> SystemState.DISCONNECTED
            isCalibratedAndWaypointsValid -> SystemState.READY_CALIBRATED
            else -> SystemState.IDLE_UNSET
        }
        return true
    }
}
