package com.example.barkingdog

import org.junit.Assert.assertEquals
import org.junit.Test

class RobotDashboardOverlayTest {

    @Test
    fun testFsmStateLabelMapping() {
        val idleState = RobotFsmUiState(
            fsmState = RobotFsmState.IDLE,
            heartbeatSecondsRemaining = 42
        )
        assertEquals("IDLE (Heartbeat in 42s)", DashboardOverlayMapper.getFsmStateLabel(idleState))

        val trackingState = RobotFsmUiState(
            fsmState = RobotFsmState.TRACKING,
            trackingSecondsRemaining = 3.2f
        )
        assertEquals("TRACKING CAT (3.2s left)", DashboardOverlayMapper.getFsmStateLabel(trackingState))

        val returningState = RobotFsmUiState(
            fsmState = RobotFsmState.RETURNING,
            returnStepCurrent = 2,
            returnStepTotal = 5
        )
        assertEquals("RETURNING TO ORIGIN (2/5)", DashboardOverlayMapper.getFsmStateLabel(returningState))

        val errorState = RobotFsmUiState(
            fsmState = RobotFsmState.ERROR
        )
        assertEquals("EMERGENCY STOP / ERROR", DashboardOverlayMapper.getFsmStateLabel(errorState))
    }

    @Test
    fun testConnectionStatusLabelMapping() {
        assertEquals("CONNECTED", DashboardOverlayMapper.getConnectionStatusLabel(RobotConnectionStatus.CONNECTED))
        assertEquals("CONNECTING...", DashboardOverlayMapper.getConnectionStatusLabel(RobotConnectionStatus.CONNECTING))
        assertEquals("SCANNING...", DashboardOverlayMapper.getConnectionStatusLabel(RobotConnectionStatus.SCANNING))
        assertEquals("ERROR", DashboardOverlayMapper.getConnectionStatusLabel(RobotConnectionStatus.ERROR))
        assertEquals("DISCONNECTED", DashboardOverlayMapper.getConnectionStatusLabel(RobotConnectionStatus.DISCONNECTED))
    }
}
