package com.example.blindassistapp.fusion

import android.util.Log
import com.example.blindassistapp.detection.DetectionResult

/**
 * Estimates real-world distance in centimeters using two methods:
 * 1. PRIMARY: Camera FOV + bounding box height for known objects
 * 2. FALLBACK: Normalized MiDaS disparity for unknown objects
 */
object DistanceEstimator {

    // Approximate real-world heights in cm for common indoor objects (COCO classes)
    private val KNOWN_HEIGHTS_CM = mapOf(
        "person" to 170f,
        "chair" to 90f,
        "couch" to 85f,
        "bed" to 60f,
        "dining table" to 75f,
        "toilet" to 40f,
        "tv" to 50f,
        "laptop" to 25f,
        "refrigerator" to 170f,
        "bottle" to 25f,
        "cup" to 12f,
        "dog" to 50f,
        "cat" to 30f,
        "backpack" to 50f,
        "suitcase" to 60f,
        "bench" to 45f,
        "potted plant" to 40f,
        "bicycle" to 100f,
        "motorcycle" to 110f,
        "car" to 150f
    )

    // Camera focal length in pixels (approximate for 320px input)
    // This is derived from: focal_px = (image_width / 2) / tan(FOV/2)
    // For a typical phone camera FOV of ~70°: focal_px ≈ 320 / (2 * tan(35°)) ≈ 228
    private const val FOCAL_LENGTH_PX = 228f

    // Fallback range for MiDaS-only estimates
    private const val MIN_DISTANCE_CM = 30f
    private const val MAX_DISTANCE_CM = 500f

    /**
     * Calculates distance in centimeters for a detection.
     * Uses bounding box height + known object size when possible.
     * Falls back to normalized MiDaS disparity.
     */
    fun calculateDistance(
        result: DetectionResult,
        depthMap: Array<FloatArray>,
        globalMin: Float,
        globalMax: Float,
        imageHeight: Int = 320
    ) {
        val box = result.boundingBox
        val bboxHeight = box.bottom - box.top

        if (bboxHeight < 5f) return // Too small to measure

        // Method 1: FOV-based using known object height
        val knownHeight = KNOWN_HEIGHTS_CM[result.text]
        if (knownHeight != null && bboxHeight > 0) {
            val distanceCm = (knownHeight * FOCAL_LENGTH_PX) / bboxHeight
            result.distanceMeters = distanceCm // We store cm now despite the field name
            return
        }

        // Method 2: MiDaS disparity fallback
        val startX = maxOf(0, box.left.toInt())
        val startY = maxOf(0, box.top.toInt())
        val endX = minOf(depthMap[0].size - 1, box.right.toInt())
        val endY = minOf(depthMap.size - 1, box.bottom.toInt())

        if (startX >= endX || startY >= endY) return

        // Sample center 50% of bbox
        val width = endX - startX
        val height = endY - startY
        val innerStartX = startX + (width * 0.25).toInt()
        val innerStartY = startY + (height * 0.25).toInt()
        val innerEndX = startX + (width * 0.75).toInt()
        val innerEndY = startY + (height * 0.75).toInt()

        var sumDepth = 0f
        var count = 0
        for (y in innerStartY..innerEndY) {
            for (x in innerStartX..innerEndX) {
                if (y < depthMap.size && x < depthMap[0].size) {
                    sumDepth += depthMap[y][x]
                    count++
                }
            }
        }

        if (count > 0 && globalMax > globalMin) {
            val avgDisparity = sumDepth / count
            val normalized = ((avgDisparity - globalMin) / (globalMax - globalMin)).coerceIn(0f, 1f)
            // High disparity = close, low = far
            val distanceCm = MIN_DISTANCE_CM + (1f - normalized) * (MAX_DISTANCE_CM - MIN_DISTANCE_CM)
            result.distanceMeters = distanceCm
        }
    }

    /**
     * Computes global min/max of depth map for normalization.
     */
    fun getDepthRange(depthMap: Array<FloatArray>): Pair<Float, Float> {
        var min = Float.MAX_VALUE
        var max = Float.MIN_VALUE
        for (row in depthMap) {
            for (v in row) {
                if (v < min) min = v
                if (v > max) max = v
            }
        }
        return Pair(min, max)
    }
}
