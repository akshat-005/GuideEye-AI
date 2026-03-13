package com.example.blindassistapp.fusion

import com.example.blindassistapp.detection.DetectionResult

/**
 * Analyzes the full scene (all detections + depth map) and produces
 * a single, calm, actionable navigation instruction for the user.
 */
object NavigationAdvisor {

    // Distance threshold: objects closer than this are "obstacles"
    private const val CLOSE_THRESHOLD = 1.5f   // meters
    private const val DANGER_THRESHOLD = 0.8f  // meters — very close, urgent

    data class NavigationInstruction(
        val message: String,
        val urgency: Urgency
    )

    enum class Urgency {
        CALM,      // Path is clear
        ALERT,     // Obstacle nearby, suggest direction
        URGENT     // Very close obstacle, stop or change direction immediately
    }

    fun analyze(
        detections: List<DetectionResult>,
        depthMap: Array<FloatArray>?,
        imageWidth: Int
    ): NavigationInstruction {

        if (depthMap == null) {
            return NavigationInstruction("Scanning surroundings", Urgency.CALM)
        }

        // 1. Analyze zone clearance using the depth map directly
        //    Divide the frame into LEFT, CENTER, RIGHT vertical thirds.
        //    Sample the bottom half of each zone (floor-level obstacles matter most).
        val thirdWidth = imageWidth / 3
        val halfHeight = depthMap.size / 2

        val leftClearance = averageDepth(depthMap, 0, thirdWidth, halfHeight, depthMap.size)
        val centerClearance = averageDepth(depthMap, thirdWidth, 2 * thirdWidth, halfHeight, depthMap.size)
        val rightClearance = averageDepth(depthMap, 2 * thirdWidth, imageWidth.coerceAtMost(depthMap[0].size), halfHeight, depthMap.size)

        // Higher disparity = closer object. So lower average = more clear.
        // But after normalization in DistanceEstimator, we work with raw disparity here.
        // Let's use the detection results for obstacle awareness instead.

        // 2. Find obstacles (close detections)
        val closeObstacles = detections.filter { 
            it.distanceMeters != null && it.distanceMeters!! < CLOSE_THRESHOLD 
        }.sortedBy { it.distanceMeters }

        val dangerObstacles = closeObstacles.filter {
            it.distanceMeters != null && it.distanceMeters!! < DANGER_THRESHOLD
        }

        // 3. Generate navigation instruction
        if (dangerObstacles.isNotEmpty()) {
            // URGENT: Very close obstacle
            val obstacle = dangerObstacles[0]
            val pos = obstacle.spatialPosition?.name?.lowercase() ?: "ahead"
            val dist = "%.1f".format(obstacle.distanceMeters)
            
            return when (obstacle.spatialPosition) {
                SpatialAnalyzer.Position.LEFT -> NavigationInstruction(
                    "${obstacle.text} very close on your left, move right",
                    Urgency.URGENT
                )
                SpatialAnalyzer.Position.RIGHT -> NavigationInstruction(
                    "${obstacle.text} very close on your right, move left",
                    Urgency.URGENT
                )
                else -> NavigationInstruction(
                    "${obstacle.text} directly ahead at ${dist} meters, please stop",
                    Urgency.URGENT
                )
            }
        }

        if (closeObstacles.isNotEmpty()) {
            // ALERT: Obstacle nearby but not dangerously close
            val obstacle = closeObstacles[0]
            val dist = "%.1f".format(obstacle.distanceMeters)

            // Find the clearest direction to suggest
            val clearDirection = findClearDirection(detections, leftClearance, centerClearance, rightClearance)

            return when (obstacle.spatialPosition) {
                SpatialAnalyzer.Position.LEFT -> NavigationInstruction(
                    "${obstacle.text} on your left at ${dist} meters. $clearDirection",
                    Urgency.ALERT
                )
                SpatialAnalyzer.Position.RIGHT -> NavigationInstruction(
                    "${obstacle.text} on your right at ${dist} meters. $clearDirection",
                    Urgency.ALERT
                )
                else -> NavigationInstruction(
                    "${obstacle.text} ahead at ${dist} meters. $clearDirection",
                    Urgency.ALERT
                )
            }
        }

        // CALM: No close obstacles
        return NavigationInstruction("Path is clear ahead", Urgency.CALM)
    }

    private fun averageDepth(depthMap: Array<FloatArray>, startX: Int, endX: Int, startY: Int, endY: Int): Float {
        var sum = 0f
        var count = 0
        val safeEndX = endX.coerceAtMost(depthMap[0].size)
        val safeEndY = endY.coerceAtMost(depthMap.size)
        
        // Sample every 4th pixel for performance
        var y = startY
        while (y < safeEndY) {
            var x = startX
            while (x < safeEndX) {
                sum += depthMap[y][x]
                count++
                x += 4
            }
            y += 4
        }
        return if (count > 0) sum / count else 0f
    }

    private fun findClearDirection(
        detections: List<DetectionResult>,
        leftClearance: Float,
        centerClearance: Float,
        rightClearance: Float
    ): String {
        // Check which zones have no close obstacles
        val leftBlocked = detections.any { 
            it.spatialPosition == SpatialAnalyzer.Position.LEFT && 
            it.distanceMeters != null && it.distanceMeters!! < CLOSE_THRESHOLD 
        }
        val centerBlocked = detections.any { 
            it.spatialPosition == SpatialAnalyzer.Position.CENTER && 
            it.distanceMeters != null && it.distanceMeters!! < CLOSE_THRESHOLD 
        }
        val rightBlocked = detections.any { 
            it.spatialPosition == SpatialAnalyzer.Position.RIGHT && 
            it.distanceMeters != null && it.distanceMeters!! < CLOSE_THRESHOLD 
        }

        return when {
            !centerBlocked -> "You can continue straight"
            !leftBlocked && !rightBlocked -> {
                // Both sides clear, suggest the one with more clearance
                if (leftClearance < rightClearance) "Move to your right" else "Move to your left"
            }
            !leftBlocked -> "Move to your left"
            !rightBlocked -> "Move to your right"
            else -> "Please stop, obstacles all around"
        }
    }
}
