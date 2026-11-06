package com.example.robotjcontrolerfixedcamera_as.homography

import android.content.Context
import android.content.SharedPreferences
import com.example.robotjcontrolerfixedcamera_as.domain.model.HomographyCalibration
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D

/**
 * Backing key-value store abstraction for [CalibrationRepository] so persistence can be tested
 * deterministically on the JVM without Android framework mocks.
 */
interface CalibrationStorage {
    fun hasSaved(): Boolean
    fun save(cornersPx: List<Point2D>, floorWidthMeters: Double, floorHeightMeters: Double)
    fun load(): StoredCalibrationData?
    fun clear()
}

data class StoredCalibrationData(
    val cornersPx: List<Point2D>,
    val floorWidthMeters: Double,
    val floorHeightMeters: Double
)

/**
 * In-memory [CalibrationStorage] implementation for unit testing and previews.
 */
class InMemoryCalibrationStorage : CalibrationStorage {
    private var stored: StoredCalibrationData? = null

    override fun hasSaved(): Boolean = stored != null

    override fun save(cornersPx: List<Point2D>, floorWidthMeters: Double, floorHeightMeters: Double) {
        stored = StoredCalibrationData(
            cornersPx = cornersPx.toList(),
            floorWidthMeters = floorWidthMeters,
            floorHeightMeters = floorHeightMeters
        )
    }

    override fun load(): StoredCalibrationData? = stored

    override fun clear() {
        stored = null
    }
}

/**
 * Android [SharedPreferences] implementation of [CalibrationStorage] (FR-HOM-07).
 */
class SharedPreferencesCalibrationStorage(context: Context) : CalibrationStorage {
    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun hasSaved(): Boolean = prefs.getBoolean(KEY_HAS_SAVED, false)

    override fun save(cornersPx: List<Point2D>, floorWidthMeters: Double, floorHeightMeters: Double) {
        require(cornersPx.size == 4) { "Expected 4 corners" }
        prefs.edit().apply {
            putBoolean(KEY_HAS_SAVED, true)
            putFloat(KEY_FLOOR_WIDTH, floorWidthMeters.toFloat())
            putFloat(KEY_FLOOR_HEIGHT, floorHeightMeters.toFloat())
            for (i in 0 until 4) {
                putFloat("corner_${i}_x", cornersPx[i].x.toFloat())
                putFloat("corner_${i}_y", cornersPx[i].y.toFloat())
            }
            apply()
        }
    }

    override fun load(): StoredCalibrationData? {
        if (!hasSaved()) return null
        val corners = (0 until 4).map { i ->
            Point2D(
                x = prefs.getFloat("corner_${i}_x", 0f).toDouble(),
                y = prefs.getFloat("corner_${i}_y", 0f).toDouble()
            )
        }
        val width = prefs.getFloat(
            KEY_FLOOR_WIDTH,
            HomographyCalibration.DEFAULT_FLOOR_WIDTH_METERS.toFloat()
        ).toDouble()
        val height = prefs.getFloat(
            KEY_FLOOR_HEIGHT,
            HomographyCalibration.DEFAULT_FLOOR_HEIGHT_METERS.toFloat()
        ).toDouble()
        return StoredCalibrationData(corners, width, height)
    }

    override fun clear() {
        prefs.edit().clear().apply()
    }

    companion object {
        private const val PREFS_NAME = "robot_j_homography_calibration_prefs"
        private const val KEY_HAS_SAVED = "has_saved_calibration"
        private const val KEY_FLOOR_WIDTH = "floor_width_meters"
        private const val KEY_FLOOR_HEIGHT = "floor_height_meters"
    }
}

/**
 * Repository managing persistence, restoration, and default inset reset ([0.15, 0.15] to [0.85, 0.85])
 * of the 4-point floor homography calibration (FR-HOM-07 / FR-013).
 */
class CalibrationRepository(
    private val storage: CalibrationStorage = InMemoryCalibrationStorage(),
    private val solver: HomographySolver = HomographyMath
) {

    fun hasSavedCalibration(): Boolean = storage.hasSaved()

    fun saveCalibration(
        imageCornersPx: List<Point2D>,
        floorWidthMeters: Double = HomographyCalibration.DEFAULT_FLOOR_WIDTH_METERS,
        floorHeightMeters: Double = HomographyCalibration.DEFAULT_FLOOR_HEIGHT_METERS
    ): HomographyCalibration {
        val calibration = solver.computeHomography(
            imageCornersPx = imageCornersPx,
            floorWidthMeters = floorWidthMeters,
            floorHeightMeters = floorHeightMeters
        )
        storage.save(imageCornersPx, floorWidthMeters, floorHeightMeters)
        return calibration
    }

    fun loadCalibration(): HomographyCalibration? {
        val data = storage.load() ?: return null
        return try {
            solver.computeHomography(
                imageCornersPx = data.cornersPx,
                floorWidthMeters = data.floorWidthMeters,
                floorHeightMeters = data.floorHeightMeters
            )
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun loadOrDefault(frameWidthPx: Int, frameHeightPx: Int): HomographyCalibration {
        return loadCalibration() ?: createDefaultCalibration(frameWidthPx, frameHeightPx)
    }

    fun resetCalibration(frameWidthPx: Int, frameHeightPx: Int): HomographyCalibration {
        storage.clear()
        return createDefaultCalibration(frameWidthPx, frameHeightPx)
    }

    /**
     * Creates default inset corner handles ([0.15, 0.15] to [0.85, 0.85]) for the given frame dimensions.
     */
    fun createDefaultCalibration(
        frameWidthPx: Int,
        frameHeightPx: Int,
        floorWidthMeters: Double = HomographyCalibration.DEFAULT_FLOOR_WIDTH_METERS,
        floorHeightMeters: Double = HomographyCalibration.DEFAULT_FLOOR_HEIGHT_METERS
    ): HomographyCalibration {
        val w = frameWidthPx.coerceAtLeast(100).toDouble()
        val h = frameHeightPx.coerceAtLeast(100).toDouble()
        val corners = defaultInsetCorners(w, h)
        return solver.computeHomography(
            imageCornersPx = corners,
            floorWidthMeters = floorWidthMeters,
            floorHeightMeters = floorHeightMeters
        )
    }

    companion object {
        const val DEFAULT_INSET_MIN = 0.15
        const val DEFAULT_INSET_MAX = 0.85

        fun defaultInsetCorners(widthPx: Double, heightPx: Double): List<Point2D> = listOf(
            Point2D(widthPx * DEFAULT_INSET_MIN, heightPx * DEFAULT_INSET_MIN), // p0: Top-Left
            Point2D(widthPx * DEFAULT_INSET_MAX, heightPx * DEFAULT_INSET_MIN), // p1: Top-Right
            Point2D(widthPx * DEFAULT_INSET_MAX, heightPx * DEFAULT_INSET_MAX), // p2: Bottom-Right
            Point2D(widthPx * DEFAULT_INSET_MIN, heightPx * DEFAULT_INSET_MAX)  // p3: Bottom-Left
        )
    }
}
