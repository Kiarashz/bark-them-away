package com.example.robotjcontrolerfixedcamera_as.vision

import android.graphics.Rect
import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedMarker

/**
 * Contract for fiducial marker detection from a single-channel luminance buffer (Y-plane).
 */
interface MarkerDetector {
    fun detectMarker(
        lumaBytes: ByteArray,
        width: Int,
        height: Int,
        timestampMs: Long,
        roiPx: Rect? = null
    ): DetectedMarker?
}
