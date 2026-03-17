package com.example.blindassistapp.fusion

import com.example.blindassistapp.detection.DetectionResult

/**
 * Temporal smoothing across frames using exponential moving average (EMA).
 * Tracks obstacles across frames and rejects outlier readings.
 * Only emits stable guidance after consistent detections.
 */
class FrameSmoothing {

    // Track each object by class name + approximate zone
    data class TrackedObject(
        val label: String,
        val zone: SpatialAnalyzer.Position,
        var smoothedDistanceCm: Float,
        var frameCount: Int = 1,
        var lastSeenFrame: Int = 0
    )

    private val trackedObjects = mutableMapOf<String, TrackedObject>()
    private var currentFrame = 0

    // EMA smoothing factor (0.3 = 30% new value, 70% old value — very smooth)
    private val EMA_ALPHA = 0.3f

    // Minimum frames before we trust a reading
    private val MIN_STABLE_FRAMES = 3

    // Max frames before we forget an object
    private val MAX_STALE_FRAMES = 8

    // Outlier threshold: reject if >60% different from smoothed value
    private val OUTLIER_THRESHOLD = 0.6f

    /**
     * Process detections for a single frame.
     * Returns only stable, smoothed detections.
     */
    fun processFrame(detections: List<DetectionResult>): List<DetectionResult> {
        currentFrame++

        // Update tracked objects with new detections
        val seenKeys = mutableSetOf<String>()

        for (det in detections) {
            if (det.distanceMeters == null || det.spatialPosition == null) continue

            val key = "${det.text}_${det.spatialPosition}"
            seenKeys.add(key)

            val rawCm = det.distanceMeters!!
            val existing = trackedObjects[key]

            if (existing != null) {
                // Check for outlier
                val deviation = Math.abs(rawCm - existing.smoothedDistanceCm) / existing.smoothedDistanceCm
                if (deviation < OUTLIER_THRESHOLD || existing.frameCount < MIN_STABLE_FRAMES) {
                    // Apply EMA smoothing
                    existing.smoothedDistanceCm = EMA_ALPHA * rawCm + (1 - EMA_ALPHA) * existing.smoothedDistanceCm
                }
                // else: outlier — keep old smoothed value
                existing.frameCount++
                existing.lastSeenFrame = currentFrame
            } else {
                // New object
                trackedObjects[key] = TrackedObject(
                    label = det.text,
                    zone = det.spatialPosition!!,
                    smoothedDistanceCm = rawCm,
                    frameCount = 1,
                    lastSeenFrame = currentFrame
                )
            }
        }

        // Remove stale objects not seen recently
        trackedObjects.entries.removeAll { (_, obj) ->
            currentFrame - obj.lastSeenFrame > MAX_STALE_FRAMES
        }

        // Return only stable detections (seen for MIN_STABLE_FRAMES)
        val stableResults = mutableListOf<DetectionResult>()
        for (det in detections) {
            if (det.distanceMeters == null || det.spatialPosition == null) continue
            val key = "${det.text}_${det.spatialPosition}"
            val tracked = trackedObjects[key] ?: continue

            if (tracked.frameCount >= MIN_STABLE_FRAMES) {
                // Replace raw distance with smoothed distance
                det.distanceMeters = tracked.smoothedDistanceCm
                stableResults.add(det)
            }
        }

        return stableResults
    }
}
