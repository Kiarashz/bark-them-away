package com.zamanifar.meowout_robotj.vision

import android.graphics.Rect
import com.zamanifar.meowout_robotj.domain.model.DetectedMarker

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
