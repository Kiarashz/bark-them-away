package com.example.robotjcontrolerfixedcamera_as.homography

import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CalibrationRepositoryTest {

    @Test
    fun `defaultCalibration creates inset 0_15 to 0_85 corners for frame dimensions`() {
        val storage = InMemoryCalibrationStorage()
        val repository = CalibrationRepository(storage = storage)

        val cal = repository.createDefaultCalibration(frameWidthPx = 1280, frameHeightPx = 960)

        assertEquals(4, cal.imageCornersPx.size)
        assertEquals(1280 * 0.15, cal.imageCornersPx[0].x, 1e-6)
        assertEquals(960 * 0.15, cal.imageCornersPx[0].y, 1e-6)

        assertEquals(1280 * 0.85, cal.imageCornersPx[1].x, 1e-6)
        assertEquals(960 * 0.15, cal.imageCornersPx[1].y, 1e-6)

        assertEquals(1280 * 0.85, cal.imageCornersPx[2].x, 1e-6)
        assertEquals(960 * 0.85, cal.imageCornersPx[2].y, 1e-6)

        assertEquals(1280 * 0.15, cal.imageCornersPx[3].x, 1e-6)
        assertEquals(960 * 0.85, cal.imageCornersPx[3].y, 1e-6)

        assertEquals(2.0, cal.floorWidthMeters, 1e-6)
        assertEquals(1.5, cal.floorHeightMeters, 1e-6)
    }

    @Test
    fun `saveCalibration and loadCalibration persist corners and floor dimensions across instances`() {
        val sharedStorage = InMemoryCalibrationStorage()
        val writerRepo = CalibrationRepository(storage = sharedStorage)

        val customCorners = listOf(
            Point2D(150.0, 180.0),
            Point2D(1100.0, 195.0),
            Point2D(1180.0, 850.0),
            Point2D(110.0, 840.0)
        )
        val saved = writerRepo.saveCalibration(
            imageCornersPx = customCorners,
            floorWidthMeters = 2.4,
            floorHeightMeters = 1.8
        )
        assertTrue(writerRepo.hasSavedCalibration())

        // Create a second repository instance backed by the same storage (simulating app restart)
        val readerRepo = CalibrationRepository(storage = sharedStorage)
        assertTrue(readerRepo.hasSavedCalibration())
        val restored = readerRepo.loadCalibration()
        assertNotNull(restored)
        restored!!

        assertEquals(2.4, restored.floorWidthMeters, 1e-6)
        assertEquals(1.8, restored.floorHeightMeters, 1e-6)
        for (i in 0 until 4) {
            assertEquals(customCorners[i].x, restored.imageCornersPx[i].x, 1e-6)
            assertEquals(customCorners[i].y, restored.imageCornersPx[i].y, 1e-6)
        }
        for (i in 0 until 9) {
            assertEquals(saved.matrixH[i], restored.matrixH[i], 1e-9)
        }
    }

    @Test
    fun `resetCalibration clears saved state and returns default inset quad`() {
        val storage = InMemoryCalibrationStorage()
        val repository = CalibrationRepository(storage = storage)

        val customCorners = listOf(
            Point2D(150.0, 180.0),
            Point2D(1100.0, 195.0),
            Point2D(1180.0, 850.0),
            Point2D(110.0, 840.0)
        )
        repository.saveCalibration(customCorners, 2.0, 1.5)
        assertTrue(repository.hasSavedCalibration())

        val resetCal = repository.resetCalibration(frameWidthPx = 1000, frameHeightPx = 800)
        assertFalse(repository.hasSavedCalibration())
        assertEquals(150.0, resetCal.imageCornersPx[0].x, 1e-6)
        assertEquals(120.0, resetCal.imageCornersPx[0].y, 1e-6)
        assertEquals(850.0, resetCal.imageCornersPx[2].x, 1e-6)
        assertEquals(680.0, resetCal.imageCornersPx[2].y, 1e-6)
    }
}
