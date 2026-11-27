package com.example.robotjcontrolerfixedcamera_as.homography

import android.content.Context
import android.content.SharedPreferences
import com.example.robotjcontrolerfixedcamera_as.domain.model.CalibrationMode
import com.example.robotjcontrolerfixedcamera_as.domain.model.CalibrationQuality
import com.example.robotjcontrolerfixedcamera_as.domain.model.HomographyCalibration
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D

/**
 * Backing key-value store abstraction for [CalibrationRepository] so persistence and v1->v2
 * legacy migration can be tested deterministically on the JVM without Android framework mocks.
 */
interface CalibrationStorage {
    fun hasSaved(): Boolean
    fun save(cornersPx: List<Point2D>, floorWidthMeters: Double, floorHeightMeters: Double) {
        save(
            StoredCalibrationData(
                schemaVersion = SCHEMA_VERSION_V1,
                calibrationMode = CalibrationMode.LEGACY_RECTANGLE,
                cornersPx = cornersPx,
                matrixH = null,
                floorWidthMeters = floorWidthMeters,
                floorHeightMeters = floorHeightMeters
            )
        )
    }
    fun save(data: StoredCalibrationData)
    fun load(): StoredCalibrationData?
    fun saveMarkerSizeCm(markerSizeCm: Double) {}
    fun loadMarkerSizeCm(): Double = HomographyCalibration.DEFAULT_MARKER_SIZE_CM
    fun clear()

    companion object {
        const val SCHEMA_VERSION_V1 = 1
        const val SCHEMA_VERSION_V2 = 2
    }
}

data class StoredCalibrationData(
    val schemaVersion: Int = CalibrationStorage.SCHEMA_VERSION_V2,
    val calibrationMode: CalibrationMode = CalibrationMode.ARUCO_AUTO,
    val cornersPx: List<Point2D>,
    val matrixH: DoubleArray? = null,
    val floorWidthMeters: Double,
    val floorHeightMeters: Double,
    val markerSizeCm: Double = HomographyCalibration.DEFAULT_MARKER_SIZE_CM,
    val sampleCount: Int = 1,
    val reprojectionErrorPx: Double = 0.0,
    val quality: CalibrationQuality = CalibrationQuality.MEDIUM,
    val calibratedFrameWidthPx: Int = 0,
    val calibratedFrameHeightPx: Int = 0
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is StoredCalibrationData) return false
        val matrixEqual = when {
            matrixH == null && other.matrixH == null -> true
            matrixH != null && other.matrixH != null -> matrixH.contentEquals(other.matrixH)
            else -> false
        }
        return schemaVersion == other.schemaVersion &&
            calibrationMode == other.calibrationMode &&
            cornersPx == other.cornersPx &&
            matrixEqual &&
            floorWidthMeters == other.floorWidthMeters &&
            floorHeightMeters == other.floorHeightMeters &&
            markerSizeCm == other.markerSizeCm &&
            sampleCount == other.sampleCount &&
            reprojectionErrorPx == other.reprojectionErrorPx &&
            quality == other.quality &&
            calibratedFrameWidthPx == other.calibratedFrameWidthPx &&
            calibratedFrameHeightPx == other.calibratedFrameHeightPx
    }

    override fun hashCode(): Int {
        var result = schemaVersion
        result = 31 * result + calibrationMode.hashCode()
        result = 31 * result + cornersPx.hashCode()
        result = 31 * result + (matrixH?.contentHashCode() ?: 0)
        result = 31 * result + floorWidthMeters.hashCode()
        result = 31 * result + floorHeightMeters.hashCode()
        result = 31 * result + markerSizeCm.hashCode()
        result = 31 * result + sampleCount
        result = 31 * result + reprojectionErrorPx.hashCode()
        result = 31 * result + quality.hashCode()
        result = 31 * result + calibratedFrameWidthPx
        result = 31 * result + calibratedFrameHeightPx
        return result
    }
}

data class CalibrationLoadResult(
    val calibration: HomographyCalibration?,
    val wasLegacyCleared: Boolean,
    val markerSizeCm: Double
)

/**
 * In-memory [CalibrationStorage] implementation for unit testing and previews.
 */
class InMemoryCalibrationStorage : CalibrationStorage {
    private var stored: StoredCalibrationData? = null
    private var storedMarkerSizeCm: Double = HomographyCalibration.DEFAULT_MARKER_SIZE_CM

    override fun hasSaved(): Boolean = stored != null

    override fun save(data: StoredCalibrationData) {
        stored = data.copy(
            cornersPx = data.cornersPx.toList(),
            matrixH = data.matrixH?.copyOf()
        )
        storedMarkerSizeCm = data.markerSizeCm
    }

    override fun load(): StoredCalibrationData? = stored

    override fun saveMarkerSizeCm(markerSizeCm: Double) {
        storedMarkerSizeCm = markerSizeCm
    }

    override fun loadMarkerSizeCm(): Double = storedMarkerSizeCm

    override fun clear() {
        stored = null
    }
}

/**
 * Android [SharedPreferences] implementation of [CalibrationStorage] supporting lossless IEEE-754
 * [Double] persistence in Schema v2 while preserving [markerSizeCm] across resets.
 */
class SharedPreferencesCalibrationStorage(context: Context) : CalibrationStorage {
    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun hasSaved(): Boolean = prefs.getBoolean(KEY_HAS_SAVED, false)

    override fun save(data: StoredCalibrationData) {
        require(data.cornersPx.size == 4) { "Expected 4 corners" }
        prefs.edit().apply {
            putInt(KEY_SCHEMA_VERSION, data.schemaVersion)
            putBoolean(KEY_HAS_SAVED, true)
            putString(KEY_CALIBRATION_MODE, data.calibrationMode.name)
            putFloat(KEY_FLOOR_WIDTH, data.floorWidthMeters.toFloat())
            putFloat(KEY_FLOOR_HEIGHT, data.floorHeightMeters.toFloat())
            putFloat(KEY_MARKER_SIZE_CM, data.markerSizeCm.toFloat())
            putInt(KEY_SAMPLE_COUNT, data.sampleCount)
            putFloat(KEY_REPROJ_ERROR_PX, data.reprojectionErrorPx.toFloat())
            putString(KEY_QUALITY, data.quality.name)
            putInt(KEY_FRAME_WIDTH_PX, data.calibratedFrameWidthPx)
            putInt(KEY_FRAME_HEIGHT_PX, data.calibratedFrameHeightPx)
            for (i in 0 until 4) {
                putFloat("corner_${i}_x", data.cornersPx[i].x.toFloat())
                putFloat("corner_${i}_y", data.cornersPx[i].y.toFloat())
            }
            val h = data.matrixH
            if (h != null && h.size == 9) {
                for (i in 0 until 9) {
                    putLong("matrix_h_$i", h[i].toRawBits())
                }
            }
            apply()
        }
    }

    override fun load(): StoredCalibrationData? {
        if (!hasSaved()) return null
        val schemaVersion = prefs.getInt(KEY_SCHEMA_VERSION, CalibrationStorage.SCHEMA_VERSION_V1)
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
        val markerSizeCm = loadMarkerSizeCm()

        val mode = prefs.getString(KEY_CALIBRATION_MODE, CalibrationMode.LEGACY_RECTANGLE.name)
            ?.let { runCatching { CalibrationMode.valueOf(it) }.getOrNull() }
            ?: CalibrationMode.LEGACY_RECTANGLE
        val quality = prefs.getString(KEY_QUALITY, CalibrationQuality.MEDIUM.name)
            ?.let { runCatching { CalibrationQuality.valueOf(it) }.getOrNull() }
            ?: CalibrationQuality.MEDIUM

        val matrixH = if (schemaVersion >= CalibrationStorage.SCHEMA_VERSION_V2 &&
            (0 until 9).all { prefs.contains("matrix_h_$it") }
        ) {
            DoubleArray(9) { i -> Double.fromBits(prefs.getLong("matrix_h_$i", 0L)) }
        } else {
            null
        }

        return StoredCalibrationData(
            schemaVersion = schemaVersion,
            calibrationMode = mode,
            cornersPx = corners,
            matrixH = matrixH,
            floorWidthMeters = width,
            floorHeightMeters = height,
            markerSizeCm = markerSizeCm,
            sampleCount = prefs.getInt(KEY_SAMPLE_COUNT, 1),
            reprojectionErrorPx = prefs.getFloat(KEY_REPROJ_ERROR_PX, 0f).toDouble(),
            quality = quality,
            calibratedFrameWidthPx = prefs.getInt(KEY_FRAME_WIDTH_PX, 0),
            calibratedFrameHeightPx = prefs.getInt(KEY_FRAME_HEIGHT_PX, 0)
        )
    }

    override fun saveMarkerSizeCm(markerSizeCm: Double) {
        prefs.edit().putFloat(KEY_MARKER_SIZE_CM, markerSizeCm.toFloat()).apply()
    }

    override fun loadMarkerSizeCm(): Double {
        val raw = prefs.getFloat(KEY_MARKER_SIZE_CM, HomographyCalibration.DEFAULT_MARKER_SIZE_CM.toFloat()).toDouble()
        return if (raw in HomographyCalibration.MIN_MARKER_SIZE_CM..HomographyCalibration.MAX_MARKER_SIZE_CM) {
            raw
        } else {
            HomographyCalibration.DEFAULT_MARKER_SIZE_CM
        }
    }

    override fun clear() {
        val preservedMarkerSize = loadMarkerSizeCm()
        prefs.edit().clear().putFloat(KEY_MARKER_SIZE_CM, preservedMarkerSize.toFloat()).apply()
    }

    companion object {
        private const val PREFS_NAME = "robot_j_homography_calibration_prefs"
        private const val KEY_SCHEMA_VERSION = "schema_version"
        private const val KEY_HAS_SAVED = "has_saved_calibration"
        private const val KEY_CALIBRATION_MODE = "calibration_mode"
        private const val KEY_FLOOR_WIDTH = "floor_width_meters"
        private const val KEY_FLOOR_HEIGHT = "floor_height_meters"
        private const val KEY_MARKER_SIZE_CM = "marker_size_cm"
        private const val KEY_SAMPLE_COUNT = "sample_count"
        private const val KEY_REPROJ_ERROR_PX = "reprojection_error_px"
        private const val KEY_QUALITY = "quality"
        private const val KEY_FRAME_WIDTH_PX = "calibrated_frame_width_px"
        private const val KEY_FRAME_HEIGHT_PX = "calibrated_frame_height_px"
    }
}

/**
 * Repository managing schema v2 persistence, restoration, graceful v1 legacy upgrade clearing,
 * independent [markerSizeCm] persistence, and default inset safe-boundary creation.
 */
class CalibrationRepository(
    private val storage: CalibrationStorage = InMemoryCalibrationStorage(),
    private val solver: HomographySolver = HomographyMath
) {

    fun hasSavedCalibration(): Boolean = storage.hasSaved()

    fun saveAutoCalibration(calibration: HomographyCalibration): HomographyCalibration {
        val normalized = if (calibration.calibrationMode == CalibrationMode.ARUCO_AUTO) {
            calibration
        } else {
            calibration.copy(calibrationMode = CalibrationMode.ARUCO_AUTO)
        }
        storage.save(
            StoredCalibrationData(
                schemaVersion = CalibrationStorage.SCHEMA_VERSION_V2,
                calibrationMode = CalibrationMode.ARUCO_AUTO,
                cornersPx = normalized.imageCornersPx,
                matrixH = normalized.matrixH,
                floorWidthMeters = normalized.floorWidthMeters,
                floorHeightMeters = normalized.floorHeightMeters,
                markerSizeCm = normalized.markerSizeCm,
                sampleCount = normalized.sampleCount.coerceAtLeast(1),
                reprojectionErrorPx = normalized.reprojectionErrorPx,
                quality = normalized.quality,
                calibratedFrameWidthPx = normalized.calibratedFrameWidthPx,
                calibratedFrameHeightPx = normalized.calibratedFrameHeightPx
            )
        )
        return normalized
    }

    fun saveCalibration(
        imageCornersPx: List<Point2D>,
        floorWidthMeters: Double = HomographyCalibration.DEFAULT_FLOOR_WIDTH_METERS,
        floorHeightMeters: Double = HomographyCalibration.DEFAULT_FLOOR_HEIGHT_METERS
    ): HomographyCalibration {
        val base = solver.computeHomography(
            imageCornersPx = imageCornersPx,
            floorWidthMeters = floorWidthMeters,
            floorHeightMeters = floorHeightMeters
        ).copy(
            calibrationMode = CalibrationMode.ARUCO_AUTO,
            sampleCount = 1,
            markerSizeCm = loadMarkerSizeCm()
        )
        return saveAutoCalibration(base)
    }

    fun saveMarkerSizeCm(markerSizeCm: Double) {
        if (markerSizeCm in HomographyCalibration.MIN_MARKER_SIZE_CM..HomographyCalibration.MAX_MARKER_SIZE_CM) {
            storage.saveMarkerSizeCm(markerSizeCm)
        }
    }

    fun loadMarkerSizeCm(): Double = storage.loadMarkerSizeCm()

    fun loadCalibrationWithMigrationStatus(): CalibrationLoadResult {
        val savedMarkerSize = storage.loadMarkerSizeCm()
        val data = storage.load() ?: return CalibrationLoadResult(
            calibration = null,
            wasLegacyCleared = false,
            markerSizeCm = savedMarkerSize
        )

        if (data.schemaVersion < CalibrationStorage.SCHEMA_VERSION_V2 ||
            data.calibrationMode != CalibrationMode.ARUCO_AUTO ||
            data.matrixH == null ||
            data.matrixH.size != 9
        ) {
            storage.clear()
            return CalibrationLoadResult(
                calibration = null,
                wasLegacyCleared = true,
                markerSizeCm = savedMarkerSize
            )
        }

        val restored = try {
            val inverseH = HomographyMath.invert3x3(data.matrixH)
            HomographyCalibration(
                imageCornersPx = data.cornersPx,
                floorWidthMeters = data.floorWidthMeters,
                floorHeightMeters = data.floorHeightMeters,
                matrixH = data.matrixH,
                inverseMatrixH = inverseH,
                calibrationMode = CalibrationMode.ARUCO_AUTO,
                markerSizeCm = data.markerSizeCm,
                sampleCount = data.sampleCount.coerceIn(1, HomographyCalibration.MAX_SAMPLE_COUNT),
                reprojectionErrorPx = data.reprojectionErrorPx.coerceAtLeast(0.0),
                quality = data.quality,
                calibratedFrameWidthPx = data.calibratedFrameWidthPx,
                calibratedFrameHeightPx = data.calibratedFrameHeightPx
            )
        } catch (_: IllegalArgumentException) {
            storage.clear()
            return CalibrationLoadResult(
                calibration = null,
                wasLegacyCleared = true,
                markerSizeCm = savedMarkerSize
            )
        }

        return CalibrationLoadResult(
            calibration = restored,
            wasLegacyCleared = false,
            markerSizeCm = data.markerSizeCm
        )
    }

    fun loadCalibration(): HomographyCalibration? = loadCalibrationWithMigrationStatus().calibration

    fun loadOrDefault(frameWidthPx: Int, frameHeightPx: Int): HomographyCalibration {
        return loadCalibration() ?: createDefaultCalibration(frameWidthPx, frameHeightPx)
    }

    fun resetCalibration(frameWidthPx: Int, frameHeightPx: Int): HomographyCalibration {
        storage.clear()
        return createDefaultCalibration(frameWidthPx, frameHeightPx)
    }

    /**
     * Creates an uncalibrated default placeholder calibration with inset [0.15, 0.15]..[0.85, 0.85]
     * safe boundary corners for the given frame dimensions.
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
        ).copy(
            calibrationMode = CalibrationMode.UNCALIBRATED_DEFAULT,
            markerSizeCm = loadMarkerSizeCm(),
            sampleCount = 0
        )
    }

    companion object {
        const val DEFAULT_INSET_MIN = 0.15
        const val DEFAULT_INSET_MAX = 0.85

        fun defaultInsetCorners(widthPx: Double, heightPx: Double): List<Point2D> = listOf(
            Point2D(widthPx * DEFAULT_INSET_MIN, heightPx * DEFAULT_INSET_MIN),
            Point2D(widthPx * DEFAULT_INSET_MAX, heightPx * DEFAULT_INSET_MIN),
            Point2D(widthPx * DEFAULT_INSET_MAX, heightPx * DEFAULT_INSET_MAX),
            Point2D(widthPx * DEFAULT_INSET_MIN, heightPx * DEFAULT_INSET_MAX)
        )
    }
}
