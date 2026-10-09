package com.example.barkingdog

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

enum class RobotFsmState {
    IDLE,
    TRACKING,
    RETURNING,
    ERROR
}

data class RobotFsmUiState(
    val fsmState: RobotFsmState = RobotFsmState.IDLE,
    val connectionStatus: RobotConnectionStatus = RobotConnectionStatus.IDLE,
    val heartbeatSecondsRemaining: Int = 60,
    val trackingSecondsRemaining: Float = 5.0f,
    val returnStepCurrent: Int = 0,
    val returnStepTotal: Int = 0,
    val journalSize: Int = 0,
    val detectedCat: DetectedCat? = null,
    val isRobotEnabled: Boolean = false
)

/**
 * Main ViewModel unifying BLE connection, ML Kit spatial detection, heartbeat timer,
 * active 5s tracking engine, and autonomous return-to-origin engine.
 */
class RobotFsmViewModel(
    val bleManager: ApitorBleManager,
    val journal: CommandJournal = CommandJournal(),
    customScope: CoroutineScope? = null,
    dispatcher: CoroutineDispatcher? = null
) : ViewModel() {

    private val scope: CoroutineScope = customScope ?: viewModelScope

    private val _uiState = MutableStateFlow(RobotFsmUiState())
    val uiState: StateFlow<RobotFsmUiState> = _uiState.asStateFlow()

    val heartbeatManager: HeartbeatManager = HeartbeatManager(
        scope = scope,
        dispatcher = dispatcher,
        bleManager = bleManager,
        isBusyCheck = { _uiState.value.fsmState != RobotFsmState.IDLE }
    )

    val trackingEngine: CatTrackerEngine = CatTrackerEngine(
        scope = scope,
        bleManager = bleManager,
        journal = journal,
        dispatcher = dispatcher,
        onTrackingFinished = { handleTrackingFinished() }
    )

    val returnEngine: ReturnToOriginEngine = ReturnToOriginEngine(
        scope = scope,
        bleManager = bleManager,
        journal = journal,
        dispatcher = dispatcher,
        onReturnFinished = { handleReturnFinished() }
    )

    init {
        // Observe BLE connection status
        bleManager.connectionStatus
            .onEach { status ->
                _uiState.value = _uiState.value.copy(connectionStatus = status)
                if (status == RobotConnectionStatus.CONNECTED && _uiState.value.isRobotEnabled) {
                    heartbeatManager.startHeartbeat()
                }
            }
            .launchIn(scope)

        // Observe Heartbeat timer
        heartbeatManager.remainingSeconds
            .onEach { sec ->
                _uiState.value = _uiState.value.copy(heartbeatSecondsRemaining = sec)
            }
            .launchIn(scope)

        // Observe Tracking remaining time
        trackingEngine.remainingTrackingMs
            .onEach { ms ->
                _uiState.value = _uiState.value.copy(trackingSecondsRemaining = ms / 1000f)
            }
            .launchIn(scope)

        // Observe Return step progress
        returnEngine.currentStepIndex
            .onEach { step ->
                _uiState.value = _uiState.value.copy(
                    returnStepCurrent = step,
                    returnStepTotal = returnEngine.totalSteps.value,
                    journalSize = journal.size
                )
            }
            .launchIn(scope)
    }

    /**
     * Enables or disables Robot J control.
     */
    fun setRobotEnabled(enabled: Boolean) {
        _uiState.value = _uiState.value.copy(isRobotEnabled = enabled)
        if (enabled) {
            if (bleManager.connectionStatus.value == RobotConnectionStatus.CONNECTED) {
                heartbeatManager.startHeartbeat()
            } else {
                bleManager.startScanning()
            }
        } else {
            heartbeatManager.pauseHeartbeat()
        }
    }

    /**
     * Process frame detection results from ML Kit.
     */
    fun onCatDetected(cat: DetectedCat?) {
        _uiState.value = _uiState.value.copy(
            detectedCat = cat,
            journalSize = journal.size
        )

        // If in IDLE state and cat detected with >= 0.70 confidence, trigger TRACKING
        if (cat != null && _uiState.value.fsmState == RobotFsmState.IDLE) {
            startCatTracking(cat)
        } else if (cat != null && _uiState.value.fsmState == RobotFsmState.TRACKING) {
            trackingEngine.updateDetectedCat(cat)
        }
    }

    /**
     * Transitions FSM from IDLE to TRACKING.
     */
    fun startCatTracking(cat: DetectedCat) {
        heartbeatManager.pauseHeartbeat()
        _uiState.value = _uiState.value.copy(
            fsmState = RobotFsmState.TRACKING,
            detectedCat = cat
        )
        trackingEngine.startTracking(cat)
    }

    /**
     * Called automatically when 5.0s tracking window elapses -> Transition to RETURNING.
     */
    private fun handleTrackingFinished() {
        _uiState.value = _uiState.value.copy(
            fsmState = RobotFsmState.RETURNING,
            journalSize = journal.size
        )
        returnEngine.startReturnSequence()
    }

    /**
     * Called automatically when Return-to-Origin playback completes -> Transition back to IDLE.
     */
    private fun handleReturnFinished() {
        _uiState.value = _uiState.value.copy(
            fsmState = RobotFsmState.IDLE,
            journalSize = journal.size
        )
        heartbeatManager.resetTimer()
        heartbeatManager.startHeartbeat()
    }

    /**
     * Immediately triggers emergency stop: halts motors, turns off LEDs, clears journal, resets FSM.
     */
    fun triggerEmergencyStop() {
        trackingEngine.cancelTracking()
        returnEngine.cancelReturn()
        heartbeatManager.stopHeartbeat()
        bleManager.emergencyStop()
        journal.clear()

        _uiState.value = _uiState.value.copy(
            fsmState = RobotFsmState.ERROR,
            journalSize = 0
        )
    }

    /**
     * Resets FSM state from ERROR back to IDLE.
     */
    fun resetErrorState() {
        if (_uiState.value.fsmState == RobotFsmState.ERROR) {
            _uiState.value = _uiState.value.copy(fsmState = RobotFsmState.IDLE)
            heartbeatManager.resetTimer()
            heartbeatManager.startHeartbeat()
        }
    }
}
