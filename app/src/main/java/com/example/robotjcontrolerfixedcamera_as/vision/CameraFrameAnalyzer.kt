package com.example.robotjcontrolerfixedcamera_as.vision

import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedCat
import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedMarker
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * CameraX ImageAnalysis.Analyzer extracting plane-0 YUV_420_888 luminance bytes without
 * intermediate Bitmap allocation, dispatching ArUco detection onto Dispatchers.Default,
 * smoothing pose via [PoseSmoother], tracking rolling FPS, running asynchronous conflated ~5 Hz
 * full-color cat detection when [isCatDetectionEnabled] is true, and guaranteeing deterministic
 * imageProxy.close() inside try-finally blocks per Constitution Principle I.
 */
class CameraFrameAnalyzer(
    private val markerDetector: MarkerDetector = OpenCvArUcoDetector(),
    private val catDetector: CatDetector = OpenCvCatDetector(),
    private val poseSmoother: PoseSmoother = PoseSmoother(),
    private val visionScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val onFrameProcessed: (marker: DetectedMarker?, fps: Double, frameWidthPx: Int, frameHeightPx: Int) -> Unit = { _, _, _, _ -> },
    private val onCatDetected: (DetectedCat?) -> Unit = {},
    private val onCameraGeometryChanged: (rawWidthPx: Int, rawHeightPx: Int, rotationDegrees: Int) -> Unit = { _, _, _ -> }
) : ImageAnalysis.Analyzer {

    private val _detectedMarker = MutableStateFlow<DetectedMarker?>(null)
    val detectedMarker: StateFlow<DetectedMarker?> = _detectedMarker.asStateFlow()

    private val _visionFps = MutableStateFlow(0.0)
    val visionFps: StateFlow<Double> = _visionFps.asStateFlow()

    private val isProcessing = AtomicBoolean(false)
    private val isCatProcessing = AtomicBoolean(false)
    private var reusableLumaBuffer = ByteArray(0)
    private var reusableRawArgbBuffer = IntArray(0)

    private var frameCountWindow = 0
    private var windowStartMs = 0L
    private var currentFps = 0.0

    @Volatile
    var activeRoiPx: Rect? = null

    @Volatile
    var minFrameIntervalMs: Long = 0L

    @Volatile
    var isCatDetectionEnabled: Boolean = true

    @Volatile
    var minCatDetectionIntervalMs: Long = DEFAULT_CAT_DETECTION_INTERVAL_MS

    private var lastAnalyzedTimestampMs: Long = 0L
    private var lastCatAnalyzedTimestampMs: Long = 0L
    private var lastEmittedGeometry: Triple<Int, Int, Int>? = null

    override fun analyze(imageProxy: ImageProxy) {
        val nowMs = SystemClock.elapsedRealtime()
        val rawWidth: Int
        val rawHeight: Int
        val rotationDegrees: Int
        val frameBytes: ByteArray?
        val shouldRunCatThisFrame: Boolean
        val rawArgbCopy: IntArray?

        try {
            if (minFrameIntervalMs > 0L && (nowMs - lastAnalyzedTimestampMs) < minFrameIntervalMs) {
                return
            }
            if (!isProcessing.compareAndSet(false, true)) {
                return
            }

            rawWidth = imageProxy.width
            rawHeight = imageProxy.height
            rotationDegrees = imageProxy.imageInfo.rotationDegrees
            frameBytes = extractYPlaneLuminance(imageProxy, rawWidth, rawHeight)
            if (frameBytes == null) {
                isProcessing.set(false)
                return
            }
            lastAnalyzedTimestampMs = nowMs

            // Check if a ~5 Hz cat detection tick is due on this frame so we can extract
            // full-color YUV_420_888 -> ARGB pixels before imageProxy.close() is called (010 FR-006)
            shouldRunCatThisFrame = isCatDetectionEnabled &&
                (nowMs - lastCatAnalyzedTimestampMs) >= minCatDetectionIntervalMs &&
                isCatProcessing.compareAndSet(false, true)

            rawArgbCopy = if (shouldRunCatThisFrame) {
                lastCatAnalyzedTimestampMs = nowMs
                extractYuv420ToArgb(imageProxy, frameBytes, rawWidth, rawHeight)?.copyOf(rawWidth * rawHeight)
            } else {
                null
            }
        } finally {
            // Unconditional deterministic release of ImageProxy per Constitution Principle I
            imageProxy.close()
        }

        val bufferCopy = frameBytes.copyOf(rawWidth * rawHeight)
        val roiSnapshot = activeRoiPx

        visionScope.launch {
            try {
                val normalizedRot = ((rotationDegrees % 360) + 360) % 360
                val currentGeom = Triple(rawWidth, rawHeight, normalizedRot)
                if (lastEmittedGeometry != currentGeom) {
                    lastEmittedGeometry = currentGeom
                    onCameraGeometryChanged(rawWidth, rawHeight, normalizedRot)
                }
                val uprightWidth = if (normalizedRot == 90 || normalizedRot == 270) rawHeight else rawWidth
                val uprightHeight = if (normalizedRot == 90 || normalizedRot == 270) rawWidth else rawHeight

                val rawRoi = roiSnapshot?.let {
                    mapUprightRoiToRaw(
                        uprightRoi = it,
                        rawWidth = rawWidth,
                        rawHeight = rawHeight,
                        rotationDegrees = normalizedRot
                    )
                }

                val rawMarker = markerDetector.detectMarker(
                    lumaBytes = bufferCopy,
                    width = rawWidth,
                    height = rawHeight,
                    timestampMs = nowMs,
                    roiPx = rawRoi
                ) ?: if (rawRoi != null) {
                    // Fallback to full-frame detection if marker left the predicted thermal ROI crop
                    markerDetector.detectMarker(
                        lumaBytes = bufferCopy,
                        width = rawWidth,
                        height = rawHeight,
                        timestampMs = nowMs,
                        roiPx = null
                    )
                } else {
                    null
                }

                val smoothedMarker = if (rawMarker != null) {
                    val uprightMarker = if (normalizedRot != 0) {
                        val uprightCorners = rawMarker.cornersPx.map { corner ->
                            ArUcoPoseExtractor.rotatePointToUpright(
                                pointPx = corner,
                                rawWidth = rawWidth,
                                rawHeight = rawHeight,
                                rotationDegrees = normalizedRot
                            )
                        }
                        ArUcoPoseExtractor.extractDetectedMarker(
                            id = rawMarker.id,
                            cornersPx = uprightCorners,
                            timestampMs = rawMarker.timestampMs,
                            detectionLatencyMs = rawMarker.detectionLatencyMs,
                            frameWidthPx = uprightWidth,
                            frameHeightPx = uprightHeight
                        )
                    } else {
                        rawMarker.copy(
                            frameWidthPx = uprightWidth,
                            frameHeightPx = uprightHeight
                        )
                    }
                    poseSmoother.smoothMarker(uprightMarker)
                } else {
                    null
                }

                val fps = updateRollingFps(SystemClock.elapsedRealtime())
                _detectedMarker.value = smoothedMarker
                _visionFps.value = fps
                onFrameProcessed(smoothedMarker, fps, uprightWidth, uprightHeight)

                // Asynchronous conflated ~5 Hz cat detection path (runs in both Manual and Auto modes)
                if (shouldRunCatThisFrame) {
                    val excludedCorners = smoothedMarker?.cornersPx
                    visionScope.launch {
                        try {
                            val uprightLuma = rotateLumaToUpright(
                                rawBytes = bufferCopy,
                                rawWidth = rawWidth,
                                rawHeight = rawHeight,
                                rotationDegrees = normalizedRot
                            )
                            val uprightArgb = rawArgbCopy?.let {
                                rotateArgbToUpright(
                                    rawArgb = it,
                                    rawWidth = rawWidth,
                                    rawHeight = rawHeight,
                                    rotationDegrees = normalizedRot
                                )
                            }
                            val cat = catDetector.detectCat(
                                lumaBytes = uprightLuma,
                                width = uprightWidth,
                                height = uprightHeight,
                                timestampMs = nowMs,
                                excludedMarkerCornersPx = excludedCorners,
                                argbPixels = uprightArgb
                            )
                            if (isCatDetectionEnabled) {
                                onCatDetected(cat)
                            }
                        } finally {
                            isCatProcessing.set(false)
                        }
                    }
                }
            } finally {
                isProcessing.set(false)
            }
        }
    }

    /**
     * Extracts 8-bit grayscale Y-plane bytes directly from YUV_420_888 plane[0] without
     * intermediate Bitmap allocation (FR-CAM-03).
     */
    private fun extractYPlaneLuminance(
        imageProxy: ImageProxy,
        width: Int,
        height: Int
    ): ByteArray? {
        val planes = imageProxy.planes
        if (planes.isEmpty()) return null
        val yPlane = planes[0]
        val yBuffer = yPlane.buffer
        val rowStride = yPlane.rowStride
        val pixelStride = yPlane.pixelStride
        val requiredSize = width * height

        if (reusableLumaBuffer.size < requiredSize) {
            reusableLumaBuffer = ByteArray(requiredSize)
        }

        yBuffer.rewind()
        if (rowStride == width && pixelStride == 1) {
            yBuffer.get(reusableLumaBuffer, 0, requiredSize)
        } else {
            var destOffset = 0
            for (row in 0 until height) {
                val rowStart = row * rowStride
                if (pixelStride == 1) {
                    yBuffer.position(rowStart)
                    yBuffer.get(reusableLumaBuffer, destOffset, width)
                    destOffset += width
                } else {
                    for (col in 0 until width) {
                        reusableLumaBuffer[destOffset++] = yBuffer.get(rowStart + col * pixelStride)
                    }
                }
            }
        }
        return reusableLumaBuffer
    }

    /**
     * Converts CameraX YUV_420_888 planes (Y, U, V) into full-color ARGB_8888 pixels so the
     * overhead-fine-tuned YOLO11n FP16 LiteRT cat detector receives real color/texture cues
     * to distinguish cat fur from cabinet glare and floor reflections (010 FR-001, FR-006).
     */
    private fun extractYuv420ToArgb(
        imageProxy: ImageProxy,
        yBytes: ByteArray,
        width: Int,
        height: Int
    ): IntArray? {
        val planes = imageProxy.planes
        if (planes.size < 3) return null
        val requiredSize = width * height
        if (reusableRawArgbBuffer.size < requiredSize) {
            reusableRawArgbBuffer = IntArray(requiredSize)
        }

        val uPlane = planes[1]
        val vPlane = planes[2]
        val uBuffer = uPlane.buffer
        val vBuffer = vPlane.buffer
        val uRowStride = uPlane.rowStride
        val vRowStride = vPlane.rowStride
        val uPixelStride = uPlane.pixelStride
        val vPixelStride = vPlane.pixelStride
        val uLimit = uBuffer.limit()
        val vLimit = vBuffer.limit()

        for (y in 0 until height) {
            val yRowOffset = y * width
            val uvRow = y shr 1
            val uRowStart = uvRow * uRowStride
            val vRowStart = uvRow * vRowStride
            for (x in 0 until width) {
                val uvCol = x shr 1
                val uIndex = uRowStart + uvCol * uPixelStride
                val vIndex = vRowStart + uvCol * vPixelStride
                val yVal = (yBytes[yRowOffset + x].toInt() and 0xFF)
                val uVal = if (uIndex < uLimit) (uBuffer.get(uIndex).toInt() and 0xFF) - 128 else 0
                val vVal = if (vIndex < vLimit) (vBuffer.get(vIndex).toInt() and 0xFF) - 128 else 0

                val r = (yVal + ((1436 * vVal) shr 10)).coerceIn(0, 255)
                val g = (yVal - ((352 * uVal + 731 * vVal) shr 10)).coerceIn(0, 255)
                val b = (yVal + ((1815 * uVal) shr 10)).coerceIn(0, 255)
                reusableRawArgbBuffer[yRowOffset + x] = Color.rgb(r, g, b)
            }
        }
        return reusableRawArgbBuffer
    }

    @Synchronized
    private fun updateRollingFps(nowMs: Long): Double {
        if (windowStartMs == 0L) {
            windowStartMs = nowMs
            frameCountWindow = 1
            return currentFps
        }
        frameCountWindow++
        val elapsedMs = nowMs - windowStartMs
        if (elapsedMs >= 500L) {
            currentFps = (frameCountWindow * 1000.0) / elapsedMs.toDouble()
            frameCountWindow = 0
            windowStartMs = nowMs
        }
        return currentFps
    }

    private fun mapUprightRoiToRaw(
        uprightRoi: Rect,
        rawWidth: Int,
        rawHeight: Int,
        rotationDegrees: Int
    ): Rect {
        return when (rotationDegrees) {
            90 -> Rect(
                uprightRoi.top.coerceIn(0, rawWidth),
                (rawHeight - uprightRoi.right).coerceIn(0, rawHeight),
                uprightRoi.bottom.coerceIn(0, rawWidth),
                (rawHeight - uprightRoi.left).coerceIn(0, rawHeight)
            )
            180 -> Rect(
                (rawWidth - uprightRoi.right).coerceIn(0, rawWidth),
                (rawHeight - uprightRoi.bottom).coerceIn(0, rawHeight),
                (rawWidth - uprightRoi.left).coerceIn(0, rawWidth),
                (rawHeight - uprightRoi.top).coerceIn(0, rawHeight)
            )
            270 -> Rect(
                (rawWidth - uprightRoi.bottom).coerceIn(0, rawWidth),
                uprightRoi.left.coerceIn(0, rawHeight),
                (rawWidth - uprightRoi.top).coerceIn(0, rawWidth),
                uprightRoi.right.coerceIn(0, rawHeight)
            )
            else -> uprightRoi
        }
    }

    private fun rotateLumaToUpright(
        rawBytes: ByteArray,
        rawWidth: Int,
        rawHeight: Int,
        rotationDegrees: Int
    ): ByteArray {
        if (rotationDegrees == 0) return rawBytes
        val out = ByteArray(rawWidth * rawHeight)
        when (rotationDegrees) {
            90 -> {
                val outW = rawHeight
                for (y in 0 until rawHeight) {
                    val rowOffset = y * rawWidth
                    val dstX = rawHeight - 1 - y
                    for (x in 0 until rawWidth) {
                        out[x * outW + dstX] = rawBytes[rowOffset + x]
                    }
                }
            }
            180 -> {
                val total = rawWidth * rawHeight
                for (i in 0 until total) {
                    out[total - 1 - i] = rawBytes[i]
                }
            }
            270 -> {
                val outW = rawHeight
                for (y in 0 until rawHeight) {
                    val rowOffset = y * rawWidth
                    for (x in 0 until rawWidth) {
                        val dstY = rawWidth - 1 - x
                        out[dstY * outW + y] = rawBytes[rowOffset + x]
                    }
                }
            }
            else -> return rawBytes
        }
        return out
    }

    private fun rotateArgbToUpright(
        rawArgb: IntArray,
        rawWidth: Int,
        rawHeight: Int,
        rotationDegrees: Int
    ): IntArray {
        if (rotationDegrees == 0) return rawArgb
        val out = IntArray(rawWidth * rawHeight)
        when (rotationDegrees) {
            90 -> {
                val outW = rawHeight
                for (y in 0 until rawHeight) {
                    val rowOffset = y * rawWidth
                    val dstX = rawHeight - 1 - y
                    for (x in 0 until rawWidth) {
                        out[x * outW + dstX] = rawArgb[rowOffset + x]
                    }
                }
            }
            180 -> {
                val total = rawWidth * rawHeight
                for (i in 0 until total) {
                    out[total - 1 - i] = rawArgb[i]
                }
            }
            270 -> {
                val outW = rawHeight
                for (y in 0 until rawHeight) {
                    val rowOffset = y * rawWidth
                    for (x in 0 until rawWidth) {
                        val dstY = rawWidth - 1 - x
                        out[dstY * outW + y] = rawArgb[rowOffset + x]
                    }
                }
            }
            else -> return rawArgb
        }
        return out
    }

    companion object {
        private const val DEFAULT_CAT_DETECTION_INTERVAL_MS = 200L
    }
}
