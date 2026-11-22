package com.example.robotjcontrolerfixedcamera_as.vision

import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedCat
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Kotlin tensor preprocessing, YOLO11n single-class `"cat"` output decoding, and greedy
 * Non-Maximum Suppression (NMS) utility.
 *
 * Intentionally decoupled from Android and LiteRT runtime APIs so every coordinate layout,
 * normalization path, threshold check, and NMS edge case is deterministically unit-testable on the JVM.
 */
internal object YoloCatOutputDecoder {

    const val DEFAULT_NMS_IOU_THRESHOLD: Float = 0.45f
    const val MAX_DETECTION_RESULTS: Int = 5
    const val PIXEL_COORD_THRESHOLD: Float = 1.5f

    private const val MIN_SINGLE_CLASS_CHANNELS: Int = 5

    /**
     * Precomputed lookup table mapping unsigned RGB byte `[0..255]` to normalized float32 `[0.0f..1.0f]`.
     */
    private val U8_TO_UNIT_FLOAT: FloatArray = FloatArray(256) { it / 255.0f }

    /**
     * Validates dimensions and buffer bounds, then converts packed `modelWidth x modelHeight x 3`
     * RGB uint8 bytes from [rgbInputBuffer] into `[0.0f, 1.0f]` float32 values in [destFloatBuffer].
     *
     * Returns `false` safely without throwing if dimensions mismatch or buffers are undersized.
     */
    fun normalizeRgbToFloat(
        rgbInputBuffer: ByteBuffer,
        inputWidth: Int,
        inputHeight: Int,
        modelWidth: Int,
        modelHeight: Int,
        reusableBytes: ByteArray,
        reusableFloats: FloatArray,
        destFloatBuffer: ByteBuffer
    ): Boolean {
        if (modelWidth <= 0 || modelHeight <= 0) return false
        if (inputWidth != modelWidth || inputHeight != modelHeight) return false
        val expectedBytes = modelWidth * modelHeight * 3
        if (expectedBytes <= 0) return false
        if (rgbInputBuffer.capacity() < expectedBytes || rgbInputBuffer.limit() < expectedBytes) {
            return false
        }
        if (reusableBytes.size < expectedBytes || reusableFloats.size < expectedBytes) {
            return false
        }
        if (destFloatBuffer.capacity() < expectedBytes * Float.SIZE_BYTES) {
            return false
        }

        rgbInputBuffer.rewind()
        rgbInputBuffer.get(reusableBytes, 0, expectedBytes)
        for (i in 0 until expectedBytes) {
            reusableFloats[i] = U8_TO_UNIT_FLOAT[reusableBytes[i].toInt() and 0xFF]
        }

        destFloatBuffer.clear()
        destFloatBuffer.asFloatBuffer().put(reusableFloats, 0, expectedBytes)
        destFloatBuffer.limit(expectedBytes * Float.SIZE_BYTES)
        destFloatBuffer.rewind()
        return true
    }

    /**
     * Resolves whether a 2D YOLO output matrix `[dim1, dim2]` (batch index 0 stripped) is
     * channel-first (`[5, N]`) or channel-last (`[N, 5]`).
     *
     * Returns `null` if neither dimension can hold the 5 single-class channels `[cx, cy, w, h, score]`.
     */
    fun resolveChannelsFirst(
        dim1: Int,
        dim2: Int,
        channelsFirstOverride: Boolean? = null
    ): Boolean? {
        if (dim1 <= 0 || dim2 <= 0) return null
        if (max(dim1, dim2) < MIN_SINGLE_CLASS_CHANNELS) return null
        if (channelsFirstOverride != null) {
            val valid = if (channelsFirstOverride) dim1 >= MIN_SINGLE_CLASS_CHANNELS else dim2 >= MIN_SINGLE_CLASS_CHANNELS
            return if (valid) channelsFirstOverride else null
        }
        return when {
            dim1 == MIN_SINGLE_CLASS_CHANNELS && dim2 != MIN_SINGLE_CLASS_CHANNELS -> true
            dim2 == MIN_SINGLE_CLASS_CHANNELS && dim1 != MIN_SINGLE_CLASS_CHANNELS -> false
            dim1 == MIN_SINGLE_CLASS_CHANNELS && dim2 == MIN_SINGLE_CLASS_CHANNELS -> true
            dim1 < dim2 && dim1 >= MIN_SINGLE_CLASS_CHANNELS -> true
            dim2 >= MIN_SINGLE_CLASS_CHANNELS -> false
            else -> null
        }
    }

    /**
     * Decodes a single-class `"cat"` YOLO output matrix (`[5, N]` channel-first or `[N, 5]`
     * channel-last) into clamped normalized `[0.0f, 1.0f]` [MlObjectCandidate] detections,
     * applying confidence thresholding and greedy NMS.
     */
    fun decode(
        output: Array<FloatArray>,
        modelWidth: Int,
        modelHeight: Int,
        minConfidence: Float = DetectedCat.MIN_CAT_CONFIDENCE,
        nmsIouThreshold: Float = DEFAULT_NMS_IOU_THRESHOLD,
        maxResults: Int = MAX_DETECTION_RESULTS,
        channelsFirstOverride: Boolean? = null
    ): List<MlObjectCandidate> {
        if (modelWidth <= 0 || modelHeight <= 0 || maxResults <= 0) return emptyList()
        val dim1 = output.size
        val dim2 = output.firstOrNull()?.size ?: return emptyList()
        if (output.any { it.size < dim2 }) return emptyList()

        val channelsFirst = resolveChannelsFirst(dim1, dim2, channelsFirstOverride) ?: return emptyList()
        val numAnchors = if (channelsFirst) dim2 else dim1
        val modelWidthF = modelWidth.toFloat()
        val modelHeightF = modelHeight.toFloat()

        val rawCandidates = ArrayList<MlObjectCandidate>()
        for (i in 0 until numAnchors) {
            val score = if (channelsFirst) output[4][i] else output[i][4]
            if (!score.isFinite() || score < minConfidence) continue

            var cx = if (channelsFirst) output[0][i] else output[i][0]
            var cy = if (channelsFirst) output[1][i] else output[i][1]
            var bw = if (channelsFirst) output[2][i] else output[i][2]
            var bh = if (channelsFirst) output[3][i] else output[i][3]
            if (!cx.isFinite() || !cy.isFinite() || !bw.isFinite() || !bh.isFinite()) continue
            if (bw <= 0f || bh <= 0f) continue

            // Handle either [0, 1] normalized or [0, modelWidth/Height] pixel coordinates
            if (max(max(cx, cy), max(bw, bh)) > PIXEL_COORD_THRESHOLD) {
                cx /= modelWidthF
                cy /= modelHeightF
                bw /= modelWidthF
                bh /= modelHeightF
            }

            val left = (cx - bw * 0.5f).coerceIn(0f, 1f)
            val top = (cy - bh * 0.5f).coerceIn(0f, 1f)
            val right = (cx + bw * 0.5f).coerceIn(0f, 1f)
            val bottom = (cy + bh * 0.5f).coerceIn(0f, 1f)
            if (right <= left || bottom <= top) continue

            rawCandidates.add(
                MlObjectCandidate(
                    label = MlCatDetector.CAT_CATEGORY_NAME,
                    confidence = score.coerceIn(0f, 1f),
                    normalizedTop = top,
                    normalizedLeft = left,
                    normalizedBottom = bottom,
                    normalizedRight = right
                )
            )
        }

        return applyNms(
            candidates = rawCandidates,
            iouThreshold = nmsIouThreshold,
            maxResults = maxResults
        )
    }

    /**
     * Greedy Non-Maximum Suppression sorted descending by confidence score.
     * Suppresses any candidate whose IoU with a higher-confidence kept box is `>= iouThreshold`,
     * retaining at most [maxResults] boxes.
     */
    fun applyNms(
        candidates: List<MlObjectCandidate>,
        iouThreshold: Float = DEFAULT_NMS_IOU_THRESHOLD,
        maxResults: Int = MAX_DETECTION_RESULTS
    ): List<MlObjectCandidate> {
        if (candidates.isEmpty() || maxResults <= 0) return emptyList()
        val sorted = candidates.sortedByDescending { it.confidence }
        val kept = ArrayList<MlObjectCandidate>(min(sorted.size, maxResults))
        for (cand in sorted) {
            val suppressed = kept.any { existing -> iou(cand, existing) >= iouThreshold }
            if (!suppressed) {
                kept.add(cand)
                if (kept.size >= maxResults) break
            }
        }
        return kept
    }

    fun iou(a: MlObjectCandidate, b: MlObjectCandidate): Float {
        val interLeft = max(a.normalizedLeft, b.normalizedLeft)
        val interTop = max(a.normalizedTop, b.normalizedTop)
        val interRight = min(a.normalizedRight, b.normalizedRight)
        val interBottom = min(a.normalizedBottom, b.normalizedBottom)
        val interW = max(0f, interRight - interLeft)
        val interH = max(0f, interBottom - interTop)
        val interArea = interW * interH
        if (interArea <= 0f) return 0f
        val areaA = (a.normalizedRight - a.normalizedLeft) * (a.normalizedBottom - a.normalizedTop)
        val areaB = (b.normalizedRight - b.normalizedLeft) * (b.normalizedBottom - b.normalizedTop)
        val denom = areaA + areaB - interArea
        return if (denom > 0f) interArea / denom else 0f
    }
}
