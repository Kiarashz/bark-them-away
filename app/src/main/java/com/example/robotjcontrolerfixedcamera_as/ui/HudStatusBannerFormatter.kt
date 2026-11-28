package com.example.robotjcontrolerfixedcamera_as.ui

import com.example.robotjcontrolerfixedcamera_as.domain.model.SystemState
import com.example.robotjcontrolerfixedcamera_as.domain.model.TelemetrySnapshot
import java.util.Locale

/**
 * Visual severity tier for the fixed-height bottom HUD status slot.
 */
enum class HudStatusSeverity {
    IDLE,
    INFO,
    WARNING,
    FAULT
}

/**
 * Resolved single-slot banner content rendered inside the fixed-height HUD status container.
 */
data class HudStatusBannerState(
    val primaryText: String,
    val trailingBadgeText: String? = null,
    val severity: HudStatusSeverity = HudStatusSeverity.IDLE
)

/**
 * Pure-Kotlin priority resolver mapping [TelemetrySnapshot] fault, warning, and alert states into
 * a deterministic [HudStatusBannerState] so HUD height never fluctuates during live updates.
 */
object HudStatusBannerFormatter {
    const val DEFAULT_IDLE_TEXT = "Ready"
    const val BOUNDARY_FAULT_TEXT = "BOUNDARY FAULT: Robot outside safe drive boundary"
    const val TRACKING_LOST_TEXT = "TRACKING LOST — Motors [0, 0] • Re-acquiring Tag"

    /**
     * Resolves the highest-priority status banner for [telemetry] in strict order:
     * FAULT > WARNING > INFO > IDLE.
     */
    fun resolve(telemetry: TelemetrySnapshot): HudStatusBannerState {
        if (telemetry.isOutOfBoundsFault || telemetry.robotPose?.isWithinBounds == false) {
            return HudStatusBannerState(
                primaryText = BOUNDARY_FAULT_TEXT,
                trailingBadgeText = null,
                severity = HudStatusSeverity.FAULT
            )
        }

        if (telemetry.systemState == SystemState.TRACKING_LOST) {
            val remainingSec = telemetry.trackingLostRemainingMs.coerceAtLeast(0L) / 1000.0
            return HudStatusBannerState(
                primaryText = TRACKING_LOST_TEXT,
                trailingBadgeText = String.format(Locale.US, "E-Stop in %.1fs", remainingSec),
                severity = HudStatusSeverity.WARNING
            )
        }

        val trimmedAlert = telemetry.alertMessage?.trim()
        if (!trimmedAlert.isNullOrEmpty()) {
            return HudStatusBannerState(
                primaryText = trimmedAlert,
                trailingBadgeText = null,
                severity = HudStatusSeverity.INFO
            )
        }

        return HudStatusBannerState(
            primaryText = DEFAULT_IDLE_TEXT,
            trailingBadgeText = null,
            severity = HudStatusSeverity.IDLE
        )
    }
}
