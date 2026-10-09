package com.example.barkingdog

import android.content.Context
import android.graphics.Rect
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class CatTrackerEngineTest {

    private lateinit var context: Context
    private lateinit var bleManager: ApitorBleManager
    private lateinit var journal: CommandJournal
    private var trackingFinishedCalled = false

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        bleManager = ApitorBleManager(context)
        journal = CommandJournal()
        trackingFinishedCalled = false
    }

    @Test
    fun testInitialState() = runTest {
        val engine = CatTrackerEngine(
            scope = backgroundScope,
            bleManager = bleManager,
            journal = journal
        )

        assertEquals(TrackerState.IDLE, engine.state.value)
        assertEquals(5000L, engine.remainingTrackingMs.value)
        assertEquals(SpatialZone.CENTER, engine.currentZone.value)
    }

    @Test
    fun testZoneToSteeringMapping() = runTest {
        val engine = CatTrackerEngine(
            scope = backgroundScope,
            bleManager = bleManager,
            journal = journal
        )

        // Left -> TURN_LEFT
        val leftMapping = engine.mapZoneToSteering(SpatialZone.LEFT, speed = 12)
        assertEquals(ApitorProtocol.SteeringMode.TURN_LEFT, leftMapping.steeringMode)
        assertEquals(ApitorProtocol.Direction.STOP, leftMapping.leftDir)
        assertEquals(0, leftMapping.leftSpeed)
        assertEquals(ApitorProtocol.Direction.FORWARD, leftMapping.rightDir)
        assertEquals(12, leftMapping.rightSpeed)

        // Center -> MOVE_FORWARD
        val centerMapping = engine.mapZoneToSteering(SpatialZone.CENTER, speed = 12)
        assertEquals(ApitorProtocol.SteeringMode.MOVE_FORWARD, centerMapping.steeringMode)
        assertEquals(ApitorProtocol.Direction.FORWARD, centerMapping.leftDir)
        assertEquals(12, centerMapping.leftSpeed)
        assertEquals(ApitorProtocol.Direction.FORWARD, centerMapping.rightDir)
        assertEquals(12, centerMapping.rightSpeed)

        // Right -> TURN_RIGHT
        val rightMapping = engine.mapZoneToSteering(SpatialZone.RIGHT, speed = 12)
        assertEquals(ApitorProtocol.SteeringMode.TURN_RIGHT, rightMapping.steeringMode)
        assertEquals(ApitorProtocol.Direction.FORWARD, rightMapping.leftDir)
        assertEquals(12, rightMapping.leftSpeed)
        assertEquals(ApitorProtocol.Direction.STOP, rightMapping.rightDir)
        assertEquals(0, rightMapping.rightSpeed)
    }

    @Test
    fun test5SecondTrackingDurationAndJournalLogging() = runTest {
        val engine = CatTrackerEngine(
            scope = backgroundScope,
            bleManager = bleManager,
            journal = journal,
            trackingDurationMs = 5000L,
            controlIntervalMs = 250L,
            onTrackingFinished = { trackingFinishedCalled = true }
        )

        val catCenter = DetectedCat(
            confidence = 0.85f,
            boundingBox = Rect(400, 100, 600, 300),
            frameWidth = 1000,
            frameHeight = 1000,
            xCenterRatio = 0.50f,
            zone = SpatialZone.CENTER
        )

        engine.startTracking(catCenter)
        assertEquals(TrackerState.TRACKING, engine.state.value)

        // Advance full 5.0 seconds
        advanceTimeBy(5001L)

        // 5000ms / 250ms = 20 control ticks logged into journal
        assertEquals(20, journal.size)
        assertEquals(TrackerState.COMPLETED, engine.state.value)
        assertTrue(trackingFinishedCalled)
        assertEquals(0L, engine.remainingTrackingMs.value)

        // Verify initial RED LED frame was sent
        val initialLedRed = ApitorProtocol.buildLedCommand(color = ApitorProtocol.LedColor.RED)
        assertArrayEquals(initialLedRed, bleManager.commandQueue.value[0])
    }

    @Test
    fun testDynamicZoneUpdatesDuringTracking() = runTest {
        val engine = CatTrackerEngine(
            scope = backgroundScope,
            bleManager = bleManager,
            journal = journal,
            trackingDurationMs = 1000L, // 1.0 second tracking (4 x 250ms ticks)
            controlIntervalMs = 250L
        )

        // Start in LEFT zone
        val catLeft = DetectedCat("Cat", 0.8f, Rect(0, 0, 200, 200), 1000, 1000, 0.1f, SpatialZone.LEFT)
        engine.startTracking(catLeft)

        advanceTimeBy(1L) // Tick 0 executed at t=0
        assertEquals(1, journal.size)

        // Update zone to RIGHT
        val catRight = DetectedCat("Cat", 0.8f, Rect(800, 0, 1000, 200), 1000, 1000, 0.9f, SpatialZone.RIGHT)
        engine.updateDetectedCat(catRight)

        advanceTimeBy(1000L) // Ticks 1, 2, 3: RIGHT

        assertEquals(4, journal.size)
        val logs = journal.getJournal()

        // Log 0 was LEFT turn (Left STOP, Right FORWARD)
        assertEquals(ApitorProtocol.Direction.STOP, logs[0].leftMotorDir)
        assertEquals(ApitorProtocol.Direction.FORWARD, logs[0].rightMotorDir)

        // Logs 1..3 were RIGHT turn (Left FORWARD, Right STOP)
        assertEquals(ApitorProtocol.Direction.FORWARD, logs[1].leftMotorDir)
        assertEquals(ApitorProtocol.Direction.STOP, logs[1].rightMotorDir)
    }

    @Test
    fun testCancelTrackingResetsStateAndHaltsMotors() = runTest {
        val engine = CatTrackerEngine(
            scope = backgroundScope,
            bleManager = bleManager,
            journal = journal,
            trackingDurationMs = 5000L,
            controlIntervalMs = 250L
        )

        engine.startTracking()
        advanceTimeBy(751L) // 4 ticks (t=0, 250, 500, 750)

        assertEquals(4, journal.size)
        assertEquals(TrackerState.TRACKING, engine.state.value)

        engine.cancelTracking()

        assertEquals(TrackerState.IDLE, engine.state.value)
        assertEquals(5000L, engine.remainingTrackingMs.value)
    }
}
