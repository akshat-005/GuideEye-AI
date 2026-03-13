package com.example.blindassistapp.fusion

import android.util.Log
import com.example.blindassistapp.detection.DetectionResult

object DistanceEstimator {

    // Indoor range: 0.3m (closest) to 5.0m (farthest)
    private const val MIN_DISTANCE = 0.3f
    private const val MAX_DISTANCE = 5.0f

    /**
     * Normalizes the depth map and maps each detection's depth to a real-world
     * distance estimate in meters.
     * 
     * MiDaS outputs relative inverse depth (disparity). Higher values = closer objects.
     * We normalize the entire depth map to [0, 1] and then map to [MIN_DISTANCE, MAX_DISTANCE].
     */
    fun calculateDistance(result: DetectionResult, depthMap: Array<FloatArray>, globalMin: Float, globalMax: Float) {
        val box = result.boundingBox

        val startX = maxOf(0, box.left.toInt())
        val startY = maxOf(0, box.top.toInt())
        val endX = minOf(depthMap[0].size - 1, box.right.toInt())
        val endY = minOf(depthMap.size - 1, box.bottom.toInt())

        if (startX >= endX || startY >= endY) return

        var sumDepth = 0f
        var count = 0

        // Sample the center 50% of the bounding box to avoid background edges
        val width = endX - startX
        val height = endY - startY
        val innerStartX = startX + (width * 0.25).toInt()
        val innerStartY = startY + (height * 0.25).toInt()
        val innerEndX = startX + (width * 0.75).toInt()
        val innerEndY = startY + (height * 0.75).toInt()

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
            
            // Normalize to [0, 1] where 1 = closest, 0 = farthest
            val normalized = ((avgDisparity - globalMin) / (globalMax - globalMin)).coerceIn(0f, 1f)
            
            // Map: high disparity (close) → small distance, low disparity (far) → large distance
            val distanceMeters = MIN_DISTANCE + (1f - normalized) * (MAX_DISTANCE - MIN_DISTANCE)
            
            result.distanceMeters = distanceMeters
        }
    }

    /**
     * Computes the global min and max of the depth map for normalization.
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
