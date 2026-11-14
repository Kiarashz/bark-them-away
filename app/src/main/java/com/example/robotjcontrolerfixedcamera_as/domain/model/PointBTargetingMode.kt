package com.example.robotjcontrolerfixedcamera_as.domain.model

/**
 * Defines how the destination waypoint (Point B) is selected during an active session (FR-001, FR-002).
 *
 * - [MANUAL]: Default on app launch and whenever "Connect BLE" is tapped. User taps directly inside
 *   the calibrated floor quad on the camera screen to set Point B and drive the robot there.
 * - [AUTO_CAT_DETECTION]: Overhead vision pipeline detects cats in the camera view; when a cat is
 *   detected inside the calibrated floor quad, Point B is automatically set/updated to the cat's floor position.
 */
enum class PointBTargetingMode {
    MANUAL,
    AUTO_CAT_DETECTION
}
