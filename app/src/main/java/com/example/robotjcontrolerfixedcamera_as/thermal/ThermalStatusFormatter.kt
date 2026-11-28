package com.example.robotjcontrolerfixedcamera_as.thermal

/**
 * Presentation model for the single-line thermal indicator badge rendered in the Telemetry HUD.
 */
data class ThermalBadgeState(
    val label: String,
    val isThrottled: Boolean
)

/**
 * Pure-Kotlin formatter mapping [TelemetrySnapshot.thermalStatusLevel] into consistent single-line
 * thermal status labels matching [ThermalAdaptationManager]'s `THERMAL_STATUS_SEVERE` (`3`) cutoff.
 */
object ThermalStatusFormatter {
    const val SEVERE_THERMAL_THRESHOLD = 3
    const val LABEL_OK = "Thermal: OK"
    const val LABEL_THROTTLED = "Thermal: Throttled"

    fun format(thermalStatusLevel: Int): ThermalBadgeState {
        val throttled = thermalStatusLevel >= SEVERE_THERMAL_THRESHOLD
        return ThermalBadgeState(
            label = if (throttled) LABEL_THROTTLED else LABEL_OK,
            isThrottled = throttled
        )
    }
}
