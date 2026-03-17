package com.example.blindassistapp.fusion

import android.graphics.RectF
import android.util.Log
import com.example.blindassistapp.detection.DetectionResult
import com.example.blindassistapp.detection.VerticalRegion

/**
 * Analyzes the depth map for hazards that YOLO cannot detect:
 * - Ground hazards (steps, elevation changes, floor obstacles)
 * - Structural hazards (walls blocking path, doorway openings)
 *
 * Returns synthetic DetectionResults for these hazards.
 */
object HazardAnalyzer {

    // Depth gradient threshold for detecting steps/elevation changes
    private const val GRADIENT_THRESHOLD = 0.25f

    // Distance thresholds in cm
    private const val GROUND_HAZARD_MAX_CM = 100f
    private const val WALL_CLOSE_CM = 60f

    /**
     * Analyzes the depth map for ground-level and structural hazards.
     * Returns synthetic detections for any found hazards.
     */
    fun analyzeHazards(
        depthMap: Array<FloatArray>,
        globalMin: Float,
        globalMax: Float,
        imageSize: Int = 320
    ): List<DetectionResult> {
        val hazards = mutableListOf<DetectionResult>()
        val depthRange = globalMax - globalMin
        if (depthRange <= 0) return hazards

        // 1. Ground hazard detection (bottom third of image)
        val groundHazard = detectGroundHazard(depthMap, globalMin, depthRange, imageSize)
        if (groundHazard != null) hazards.add(groundHazard)

        // 2. Structural detection (walls/corridors)
        val wallHazards = detectWalls(depthMap, globalMin, depthRange, imageSize)
        hazards.addAll(wallHazards)

        return hazards
    }

    /**
     * Analyzes bottom 1/3 of the depth map for sudden depth changes
     * that indicate steps, ledges, or floor obstacles.
     */
    private fun detectGroundHazard(
        depthMap: Array<FloatArray>,
        globalMin: Float,
        depthRange: Float,
        imageSize: Int
    ): DetectionResult? {
        val mapHeight = depthMap.size
        val mapWidth = depthMap[0].size
        val bottomStart = (mapHeight * 2) / 3  // Bottom third

        var maxGradient = 0f
        var gradientX = mapWidth / 2
        var gradientY = bottomStart
        var anomalyCount = 0

        // Scan the bottom third for depth gradient anomalies
        // Sample every 4 pixels for performance
        for (y in bottomStart until mapHeight - 4 step 4) {
            for (x in 4 until mapWidth - 4 step 4) {
                val current = (depthMap[y][x] - globalMin) / depthRange
                val below = if (y + 4 < mapHeight) (depthMap[y + 4][x] - globalMin) / depthRange else current
                val gradient = Math.abs(below - current)

                if (gradient > GRADIENT_THRESHOLD) {
                    anomalyCount++
                    if (gradient > maxGradient) {
                        maxGradient = gradient
                        gradientX = x
                        gradientY = y
                    }
                }
            }
        }

        // Only report if enough anomaly pixels found (not just noise)
        if (anomalyCount < 5) return null

        // Calculate distance of the ground hazard
        val hazardDepth = (depthMap[gradientY][gradientX] - globalMin) / depthRange
        val hazardDistanceCm = 30f + (1f - hazardDepth) * 470f  // Map to 30-500cm

        if (hazardDistanceCm > GROUND_HAZARD_MAX_CM) return null

        Log.d("HazardAnalyzer", "Ground hazard detected at ${hazardDistanceCm.toInt()}cm, gradient=${"%.2f".format(maxGradient)}")

        // Create synthetic bounding box in the bottom region
        val scale = imageSize.toFloat() / mapWidth.toFloat()
        val boxSize = 40f
        return DetectionResult(
            boundingBox = RectF(
                (gradientX * scale) - boxSize,
                (gradientY * scale) - boxSize / 2,
                (gradientX * scale) + boxSize,
                (gradientY * scale) + boxSize / 2
            ),
            text = "ground hazard",
            score = 0.9f,
            distanceMeters = hazardDistanceCm,
            verticalRegion = VerticalRegion.BOTTOM
        )
    }

    /**
     * Detects walls by looking for large uniform-depth areas in each zone.
     * A wall appears as consistent close depth spanning most of a zone vertically.
     */
    private fun detectWalls(
        depthMap: Array<FloatArray>,
        globalMin: Float,
        depthRange: Float,
        imageSize: Int
    ): List<DetectionResult> {
        val hazards = mutableListOf<DetectionResult>()
        val mapHeight = depthMap.size
        val mapWidth = depthMap[0].size
        val thirdWidth = mapWidth / 3

        val zones = arrayOf(
            Pair(0, thirdWidth),                    // LEFT
            Pair(thirdWidth, 2 * thirdWidth),       // CENTER
            Pair(2 * thirdWidth, mapWidth)           // RIGHT
        )
        val zoneNames = arrayOf("left wall", "wall ahead", "right wall")
        val zonePositions = arrayOf(
            SpatialAnalyzer.Position.LEFT,
            SpatialAnalyzer.Position.CENTER,
            SpatialAnalyzer.Position.RIGHT
        )

        for (z in zones.indices) {
            val (startX, endX) = zones[z]

            // Sample the middle vertical stripe of this zone
            var closePixels = 0
            var totalPixels = 0
            var sumDepth = 0f

            for (y in mapHeight / 4 until (mapHeight * 3) / 4 step 4) {
                for (x in startX until endX step 4) {
                    val normalized = (depthMap[y][x] - globalMin) / depthRange
                    sumDepth += normalized
                    totalPixels++
                    if (normalized > 0.7f) {  // High disparity = close
                        closePixels++
                    }
                }
            }

            // If >60% of zone is close depth → likely a wall
            val closeRatio = closePixels.toFloat() / totalPixels.toFloat()
            if (closeRatio > 0.6f && totalPixels > 0) {
                val avgNormDepth = sumDepth / totalPixels
                val wallDistanceCm = 30f + (1f - avgNormDepth) * 470f

                if (wallDistanceCm < WALL_CLOSE_CM * 2) {  // Only report near walls
                    val scale = imageSize.toFloat() / mapWidth.toFloat()
                    hazards.add(DetectionResult(
                        boundingBox = RectF(
                            startX * scale, (mapHeight / 4f) * scale,
                            endX * scale, (mapHeight * 3f / 4f) * scale
                        ),
                        text = zoneNames[z],
                        score = closeRatio,
                        distanceMeters = wallDistanceCm,
                        spatialPosition = zonePositions[z],
                        verticalRegion = VerticalRegion.MIDDLE
                    ))
                    Log.d("HazardAnalyzer", "${zoneNames[z]} detected at ${wallDistanceCm.toInt()}cm (${(closeRatio * 100).toInt()}% blocked)")
                }
            }
        }

        return hazards
    }
}
