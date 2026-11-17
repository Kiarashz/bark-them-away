package com.example.robotjcontrolerfixedcamera_as.domain.model

/**
 * Bounding box of a detected cat in upright camera image pixel coordinates.
 */
data class CatBoundingBoxPx(
    val left: Double,
    val top: Double,
    val right: Double,
    val bottom: Double
) {
    init {
        require(right > left) { "CatBoundingBoxPx requires right ($right) > left ($left)" }
        require(bottom > top) { "CatBoundingBoxPx requires bottom ($bottom) > top ($top)" }
    }

    val widthPx: Double get() = right - left
    val heightPx: Double get() = bottom - top

    companion object {
        fun clamped(
            left: Double,
            top: Double,
            right: Double,
            bottom: Double,
            frameWidthPx: Int,
            frameHeightPx: Int
        ): CatBoundingBoxPx? {
            if (frameWidthPx <= 0 || frameHeightPx <= 0) return null
            val maxW = frameWidthPx.toDouble()
            val maxH = frameHeightPx.toDouble()
            val clampedLeft = left.coerceIn(0.0, maxW)
            val clampedTop = top.coerceIn(0.0, maxH)
            val clampedRight = right.coerceIn(0.0, maxW)
            val clampedBottom = bottom.coerceIn(0.0, maxH)
            if (clampedRight <= clampedLeft || clampedBottom <= clampedTop) return null
            return CatBoundingBoxPx(
                left = clampedLeft,
                top = clampedTop,
                right = clampedRight,
                bottom = clampedBottom
            )
        }
    }
}

/**
 * Represents a cat detected in the upright overhead camera frame along with its ground-contact
 * point in image pixel coordinates and optional homography-projected floor coordinates (FR-005, FR-009).
 */
data class DetectedCat(
    val boundingBoxPx: CatBoundingBoxPx,
    val groundContactPx: Point2D = Point2D(
        x = (boundingBoxPx.left + boundingBoxPx.right) / 2.0,
        y = boundingBoxPx.bottom * 0.9 + boundingBoxPx.top * 0.1
    ),
    val confidence: Float,
    val timestampMs: Long,
    val frameWidthPx: Int,
    val frameHeightPx: Int,
    val floorPositionMeters: Point2D? = null
) {
    init {
        require(frameWidthPx > 0 && frameHeightPx > 0) {
            "Frame dimensions must be positive (${frameWidthPx}x$frameHeightPx)"
        }
        require(confidence in 0.0f..1.0f) {
            "Cat detection confidence ($confidence) must be in [0.0, 1.0]"
        }
        require(
            boundingBoxPx.left >= 0.0 &&
                boundingBoxPx.top >= 0.0 &&
                boundingBoxPx.right <= frameWidthPx.toDouble() &&
                boundingBoxPx.bottom <= frameHeightPx.toDouble()
        ) {
            "CatBoundingBoxPx ($boundingBoxPx) must lie within [0..$frameWidthPx, 0..$frameHeightPx]"
        }
    }

    companion object {
        const val MIN_CAT_CONFIDENCE = 0.60f
    }
}
