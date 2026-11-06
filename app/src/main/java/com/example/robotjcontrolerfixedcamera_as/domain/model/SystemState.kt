package com.example.robotjcontrolerfixedcamera_as.domain.model

/**
 * Operational states of the Vision-Guided Robotics Controller.
 */
enum class SystemState {
    /** No active BLE GATT connection; all motor outputs forced to 0. */
    DISCONNECTED,

    /** BLE GATT connection & service discovery in progress (10 s timeout). */
    CONNECTING,

    /** BLE connected; awaiting floor homography calibration and/or Waypoints A & B. */
    IDLE_UNSET,

    /** BLE connected, homography calibrated, and Waypoints A & B valid inside floor bounds. */
    READY_CALIBRATED,

    /** 20 Hz closed-loop control active; robot driving toward Point B; 300 ms optical watchdog active. */
    NAVIGATING,

    /** Marker unobserved for > 300 ms during NAVIGATING; motors commanded to [0, 0]; 3.0 s timer active. */
    TRACKING_LOST,

    /** Distance d <= R_target maintained for 3 consecutive control ticks; motors commanded to [0, 0]. */
    ARRIVED,

    /** Operator E-Stop pressed, tracking lost > 3.0 s, or out-of-bounds excursion; requires manual reset. */
    EMERGENCY_STOP
}
