package com.example.robotjcontrolerfixedcamera_as.homography

import com.example.robotjcontrolerfixedcamera_as.domain.model.CalibrationMode
import com.example.robotjcontrolerfixedcamera_as.domain.model.CalibrationQuality
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CalibrationRepositoryTest {

    @Test
    fun `defaultCalibration creates inset 0_15 to 0_85 corners as UNCALIBRATED_DEFAULT`() {
        val storage = InMemoryCalibrationStorage()
        val repository = CalibrationRepository(storage = storage)

        val cal = repository.createDefaultCalibration(frameWidthPx = 1280, frameHeightPx = 960)

        assertEquals(CalibrationMode.UNCALIBRATED_DEFAULT, cal.calibrationMode)
        assertEquals(0, cal.sampleCount)
        assertEquals(4, cal.imageCornersPx.size)
        assertEquals(1280 * 0.15, cal.imageCornersPx[0].x, 1e-6)
        assertEquals(960 * 0.15, cal.imageCornersPx[0].y, 1e-6)
        assertEquals(1280 * 0.85, cal.imageCornersPx[2].x, 1e-6)
        assertEquals(960 * 0.85, cal.imageCornersPx[2].y, 1e-6)
    }

    @Test
    fun `saveAutoCalibration and loadCalibration persist lossless matrixH, safe boundary, and markerSizeCm across instances`() {
        val sharedStorage = InMemoryCalibrationStorage()
        val writerRepo = CalibrationRepository(storage = sharedStorage)

        val customCorners = listOf(
            Point2D(150.0, 180.0),
            Point2D(1100.0, 195.0),
            Point2D(1180.0, 850.0),
            Point2D(110.0, 840.0)
        )
        val matrix = doubleArrayOf(
            0.00213456789123, -0.000112233445, -0.25,
            0.000045678912, 0.002456789012, -0.35,
            0.000012345678, -0.000087654321, 1.0
        )
        val calToSave = HomographyMath.computeHomography(customCorners, 2.4, 1.8).copy(
            matrixH = matrix,
            inverseMatrixH = HomographyMath.invert3x3(matrix),
            calibrationMode = CalibrationMode.ARUCO_AUTO,
            markerSizeCm = 12.5,
            sampleCount = 3,
            reprojectionErrorPx = 0.72,
            quality = CalibrationQuality.HIGH,
            calibratedFrameWidthPx = 1280,
            calibratedFrameHeightPx = 960
        )

        writerRepo.saveAutoCalibration(calToSave)
        assertTrue(writerRepo.hasSavedCalibration())

        val readerRepo = CalibrationRepository(storage = sharedStorage)
        val loadResult = readerRepo.loadCalibrationWithMigrationStatus()
        assertFalse(loadResult.wasLegacyCleared)
        assertEquals(12.5, loadResult.markerSizeCm, 1e-6)
        val restored = loadResult.calibration
        assertNotNull(restored)
        restored!!

        assertEquals(CalibrationMode.ARUCO_AUTO, restored.calibrationMode)
        assertEquals(12.5, restored.markerSizeCm, 1e-6)
        assertEquals(3, restored.sampleCount)
        assertEquals(0.72, restored.reprojectionErrorPx, 1e-6)
        assertEquals(CalibrationQuality.HIGH, restored.quality)
        assertEquals(customCorners, restored.imageCornersPx)
        for (i in 0 until 9) {
            assertEquals(matrix[i], restored.matrixH[i], 1e-12)
        }
    }

    @Test
    fun `resetCalibration clears saved calibration while preserving markerSizeCm`() {
        val storage = InMemoryCalibrationStorage()
        val repository = CalibrationRepository(storage = storage)

        repository.saveMarkerSizeCm(14.5)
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
        assertEquals(CalibrationMode.UNCALIBRATED_DEFAULT, resetCal.calibrationMode)
        assertEquals(14.5, repository.loadMarkerSizeCm(), 1e-6)
        assertEquals(150.0, resetCal.imageCornersPx[0].x, 1e-6)
        assertEquals(120.0, resetCal.imageCornersPx[0].y, 1e-6)
    }

    @Test
    fun `legacy v1 rectangle calibration is cleared gracefully with migration signal`() {
        val storage = InMemoryCalibrationStorage()
        val legacyCorners = listOf(
            Point2D(150.0, 180.0),
            Point2D(1100.0, 195.0),
            Point2D(1180.0, 850.0),
            Point2D(110.0, 840.0)
        )
        storage.save(legacyCorners, 2.0, 1.5) // schemaVersion = 1, LEGACY_RECTANGLE

        val repository = CalibrationRepository(storage = storage)
        val result = repository.loadCalibrationWithMigrationStatus()

        assertTrue(result.wasLegacyCleared)
        assertNull(result.calibration)
        assertFalse(repository.hasSavedCalibration())
    }
}
