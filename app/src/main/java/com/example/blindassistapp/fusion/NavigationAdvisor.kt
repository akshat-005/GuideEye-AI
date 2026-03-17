package com.example.blindassistapp.fusion

import android.util.Log
import com.example.blindassistapp.detection.DetectionResult
import com.example.blindassistapp.detection.VerticalRegion

/**
 * Predictive navigation advisor with 4-tier distance-based warnings.
 * Uses tracked obstacles (including remembered ones from memory) for decisions.
 *
 * Tiers:
 *   MONITOR  (>200cm) → Store silently, no voice
 *   ANNOUNCE (100-200cm) → "Chair ahead, 150 centimeters"
 *   GUIDE    (50-100cm) → "Chair ahead at 60cm. Move slightly right"
 *   EMERGENCY (<50cm)  → "Stop. Obstacle very close"
 *
 * Ground hazards within 100cm always get EMERGENCY tier.
 */
object NavigationAdvisor {

    // Distance tier thresholds in cm
    private const val MONITOR_CM = 200f
    private const val ANNOUNCE_CM = 100f
    private const val GUIDE_CM = 50f
    private const val EMERGENCY_CM = 50f

    // Ground hazard emergency distance
    private const val GROUND_HAZARD_EMERGENCY_CM = 100f

    data class NavigationInstruction(
        val message: String,
        val urgency: Urgency,
        val primaryObstacle: DetectionResult? = null,
        val tier: WarningTier = WarningTier.MONITOR
    )

    enum class Urgency { CALM, ALERT, URGENT }

    enum class WarningTier { MONITOR, ANNOUNCE, GUIDE, EMERGENCY }

    fun analyze(
        trackedObstacles: List<ObstacleTracker.TrackedObstacle>,
        currentDetections: List<DetectionResult>,
        imageWidth: Int = 320
    ): NavigationInstruction {

        // Combine all known obstacles (tracked includes remembered ones)
        // Use tracked for distance & zone, but find matching DetectionResult for UI

        // 1. Check for GROUND HAZARDS first (highest priority)
        val groundHazards = currentDetections.filter {
            it.verticalRegion == VerticalRegion.BOTTOM &&
            it.distanceMeters != null &&
            it.distanceMeters!! < GROUND_HAZARD_EMERGENCY_CM
        }
        if (groundHazards.isNotEmpty()) {
            val closest = groundHazards.minByOrNull { it.distanceMeters!! }!!
            val distInt = closest.distanceMeters!!.toInt()
            return NavigationInstruction(
                "Caution. ${closest.text} on the ground, ${distInt} centimeters",
                Urgency.URGENT,
                closest,
                WarningTier.EMERGENCY
            )
        }

        // 2. Group tracked obstacles by zone
        val leftTracks = trackedObstacles.filter { it.zone == SpatialAnalyzer.Position.LEFT }
        val centerTracks = trackedObstacles.filter { it.zone == SpatialAnalyzer.Position.CENTER }
        val rightTracks = trackedObstacles.filter { it.zone == SpatialAnalyzer.Position.RIGHT }

        val closestLeft = leftTracks.minByOrNull { it.distanceCm }
        val closestCenter = centerTracks.minByOrNull { it.distanceCm }
        val closestRight = rightTracks.minByOrNull { it.distanceCm }

        val leftDist = closestLeft?.distanceCm ?: Float.MAX_VALUE
        val centerDist = closestCenter?.distanceCm ?: Float.MAX_VALUE
        val rightDist = closestRight?.distanceCm ?: Float.MAX_VALUE

        // Find absolute closest across all zones
        val absoluteClosest = trackedObstacles.minByOrNull { it.distanceCm }
        val absoluteClosestDist = absoluteClosest?.distanceCm ?: Float.MAX_VALUE

        // Find matching DetectionResult for UI highlighting
        val primaryDet = if (absoluteClosest != null) {
            currentDetections.find { it.trackingId == absoluteClosest.id }
                ?: currentDetections.find { it.text == absoluteClosest.label && it.spatialPosition == absoluteClosest.zone }
        } else null

        Log.d("NavAdvisor", "Zones L=${leftDist.toInt()} C=${centerDist.toInt()} R=${rightDist.toInt()} | Tracked=${trackedObstacles.size}")

        // 3. EMERGENCY tier: any obstacle <50cm
        if (absoluteClosestDist < EMERGENCY_CM) {
            val label = absoluteClosest!!.label
            val distInt = absoluteClosestDist.toInt()
            val zoneStr = when (absoluteClosest.zone) {
                SpatialAnalyzer.Position.LEFT -> "on your left"
                SpatialAnalyzer.Position.RIGHT -> "on your right"
                SpatialAnalyzer.Position.CENTER -> "directly ahead"
            }
            return NavigationInstruction(
                "Stop. ${label} very close, ${distInt} centimeters ${zoneStr}",
                Urgency.URGENT,
                primaryDet,
                WarningTier.EMERGENCY
            )
        }

        // 4. GUIDE tier: center blocked between 50-100cm, give direction
        if (centerDist < ANNOUNCE_CM) {
            val label = closestCenter!!.label
            val distInt = centerDist.toInt()

            val direction = findClearDirection(leftDist, rightDist)

            return if (centerDist < GUIDE_CM + 50) {
                // Close enough to guide around
                NavigationInstruction(
                    "${label} ahead at ${distInt} centimeters. ${direction}",
                    Urgency.ALERT,
                    primaryDet ?: currentDetections.find { it.text == label },
                    WarningTier.GUIDE
                )
            } else {
                // ANNOUNCE tier: 100-200cm, just mention it
                NavigationInstruction(
                    "${label} ahead, ${distInt} centimeters",
                    Urgency.ALERT,
                    primaryDet ?: currentDetections.find { it.text == label },
                    WarningTier.ANNOUNCE
                )
            }
        }

        // 5. Check sides for close obstacles to mention
        if (leftDist < ANNOUNCE_CM) {
            val distInt = leftDist.toInt()
            return NavigationInstruction(
                "Move forward. ${closestLeft!!.label} on your left, ${distInt} centimeters",
                Urgency.CALM,
                primaryDet,
                WarningTier.ANNOUNCE
            )
        }
        if (rightDist < ANNOUNCE_CM) {
            val distInt = rightDist.toInt()
            return NavigationInstruction(
                "Move forward. ${closestRight!!.label} on your right, ${distInt} centimeters",
                Urgency.CALM,
                primaryDet,
                WarningTier.ANNOUNCE
            )
        }

        // 6. PATH CLEAR
        return NavigationInstruction("Path clear. Move forward", Urgency.CALM, tier = WarningTier.MONITOR)
    }

    private fun findClearDirection(leftDist: Float, rightDist: Float): String {
        val leftClear = leftDist > ANNOUNCE_CM
        val rightClear = rightDist > ANNOUNCE_CM

        return when {
            leftClear && rightClear -> {
                if (leftDist > rightDist) "Move slightly left" else "Move slightly right"
            }
            leftClear -> "Move slightly left"
            rightClear -> "Move slightly right"
            leftDist > rightDist -> "Slowly move left"
            rightDist > leftDist -> "Slowly move right"
            else -> "Please stop, obstacles all around"
        }
    }
}
