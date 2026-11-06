package com.example.barkingdog

import android.graphics.Rect
import com.google.mlkit.vision.label.ImageLabeler
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.objects.DetectedObject
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.ObjectDetector
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions

enum class SpatialZone {
    LEFT,
    CENTER,
    RIGHT
}

data class DetectedCat(
    val label: String = "Cat",
    val confidence: Float,
    val boundingBox: Rect,
    val frameWidth: Int,
    val frameHeight: Int,
    val xCenterRatio: Float,
    val zone: SpatialZone
)

object SpatialAnalyzer {
    const val TARGET_LABEL = "Cat"
    const val DEFAULT_CONFIDENCE_THRESHOLD = 0.70f

    /**
     * Determines if a given label text represents a cat entity (e.g. "Cat", "Feline", "Kitten", "Pet", "Small to medium-sized cats").
     */
    fun isCatLabel(text: String): Boolean {
        val lower = text.lowercase().trim()
        if (lower == "cat" || lower == "cats" || lower == "feline" || lower == "felines" ||
            lower == "kitten" || lower == "kittens" || lower == "pet") {
            return true
        }
        val words = lower.split("\\s+|-|_".toRegex())
        return words.any { it == "cat" || it == "cats" || it == "feline" || it == "felines" || it == "kitten" || it == "kittens" }
    }

    fun createObjectDetector(): ObjectDetector {
        val options = ObjectDetectorOptions.Builder()
            .setDetectorMode(ObjectDetectorOptions.STREAM_MODE)
            .enableMultipleObjects()
            .enableClassification()
            .build()
        return ObjectDetection.getClient(options)
    }

    fun createImageLabeler(): ImageLabeler {
        val options = ImageLabelerOptions.Builder()
            .setConfidenceThreshold(DEFAULT_CONFIDENCE_THRESHOLD)
            .build()
        return ImageLabeling.getClient(options)
    }

    /**
     * Calculates horizontal centroid X ratio (0.0 .. 1.0) relative to frame width.
     * X_center = (x_min + x_max) / (2 * frameWidth)
     */
    fun calculateXCenterRatio(boundingBox: Rect, frameWidth: Int): Float {
        if (frameWidth <= 0) return 0.5f
        val xMin = boundingBox.left.toFloat()
        val xMax = boundingBox.right.toFloat()
        val centroidX = (xMin + xMax) / 2f
        return (centroidX / frameWidth.toFloat()).coerceIn(0.0f, 1.0f)
    }

    /**
     * Classifies horizontal centroid ratio into spatial alignment zones:
     * - LEFT: ratio < 0.40
     * - CENTER: 0.40 <= ratio <= 0.60
     * - RIGHT: ratio > 0.60
     */
    fun classifyZone(xCenterRatio: Float): SpatialZone {
        return when {
            xCenterRatio < 0.40f -> SpatialZone.LEFT
            xCenterRatio <= 0.60f -> SpatialZone.CENTER
            else -> SpatialZone.RIGHT
        }
    }

    /**
     * Filters candidate detection objects for cat-related labels with confidence >= threshold,
     * and maps to DetectedCat with centroid calculation and zone classification.
     */
    fun processDetectedObject(
        labels: List<Pair<String, Float>>,
        boundingBox: Rect,
        frameWidth: Int,
        frameHeight: Int,
        confidenceThreshold: Float = DEFAULT_CONFIDENCE_THRESHOLD
    ): DetectedCat? {
        val catLabel = labels.firstOrNull { (text, confidence) ->
            isCatLabel(text) && confidence >= confidenceThreshold
        } ?: return null

        val xRatio = calculateXCenterRatio(boundingBox, frameWidth)
        val zone = classifyZone(xRatio)

        return DetectedCat(
            label = "Cat",
            confidence = catLabel.second,
            boundingBox = boundingBox,
            frameWidth = frameWidth,
            frameHeight = frameHeight,
            xCenterRatio = xRatio,
            zone = zone
        )
    }

    /**
     * Filters a list of ML Kit DetectedObjects for cat detection with confidence >= threshold,
     * returning the highest-confidence cat detection or null if none found.
     */
    fun filterAndAnalyzeCat(
        detectedObjects: List<DetectedObject>,
        frameWidth: Int,
        frameHeight: Int,
        confidenceThreshold: Float = DEFAULT_CONFIDENCE_THRESHOLD
    ): DetectedCat? {
        return detectedObjects.mapNotNull { obj ->
            val labels = obj.labels.map { it.text to it.confidence }
            processDetectedObject(labels, obj.boundingBox, frameWidth, frameHeight, confidenceThreshold)
        }.maxByOrNull { it.confidence }
    }

    /**
     * Processes combined image labels (from ImageLabeler) and detected objects (from ObjectDetector)
     * to identify cat detection (real cat or picture/photo of cat) and calculate spatial orientation.
     */
    fun processImageLabelsAndObjects(
        labels: List<Pair<String, Float>>,
        detectedObjects: List<DetectedObject>,
        frameWidth: Int,
        frameHeight: Int,
        confidenceThreshold: Float = DEFAULT_CONFIDENCE_THRESHOLD
    ): DetectedCat? {
        val catLabel = labels.firstOrNull { (text, confidence) ->
            isCatLabel(text) && confidence >= confidenceThreshold
        }

        if (catLabel != null) {
            val bestObject = detectedObjects.maxByOrNull { obj ->
                obj.boundingBox.width() * obj.boundingBox.height()
            }
            val boundingBox = bestObject?.boundingBox ?: Rect(
                (frameWidth * 0.25f).toInt(),
                (frameHeight * 0.25f).toInt(),
                (frameWidth * 0.75f).toInt(),
                (frameHeight * 0.75f).toInt()
            )

            val xRatio = calculateXCenterRatio(boundingBox, frameWidth)
            val zone = classifyZone(xRatio)

            return DetectedCat(
                label = "Cat",
                confidence = catLabel.second,
                boundingBox = boundingBox,
                frameWidth = frameWidth,
                frameHeight = frameHeight,
                xCenterRatio = xRatio,
                zone = zone
            )
        }

        return filterAndAnalyzeCat(detectedObjects, frameWidth, frameHeight, confidenceThreshold)
    }
}
