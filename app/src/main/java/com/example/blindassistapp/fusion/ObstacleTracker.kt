package com.example.blindassistapp.fusion

import android.graphics.RectF
import android.util.Log
import com.example.blindassistapp.detection.DetectionResult
import com.example.blindassistapp.detection.VerticalRegion

/**
 * Tracks obstacles across frames with memory retention.
 * Replaces simple FrameSmoothing with full tracking system.
 *
 * Features:
 * - Assigns persistent tracking IDs to obstacles
 * - Matches detections across frames using IoU + class label
 * - Retains memory of obstacles for 3 seconds after last seen
 * - EMA smoothing on distance values
 * - Outputs both visible AND remembered obstacles
 */
class ObstacleTracker {

    data class TrackedObstacle(
        val id: Int,
        val label: String,
        var zone: SpatialAnalyzer.Position,
        var verticalRegion: VerticalRegion,
        var distanceCm: Float,
        var bbox: RectF,
        var lastSeenTimestamp: Long,
        var framesSeen: Int = 1,
        var framesLost: Int = 0,
        var isCurrentlyVisible: Boolean = true
    )

    private val tracked = mutableMapOf<Int, TrackedObstacle>()
    private var nextId = 1

    // EMA smoothing
    private val EMA_ALPHA = 0.3f

    // Memory retention: keep for 3 seconds (approx 90 frames at 30fps, but we use timestamp)
    private val MEMORY_RETENTION_MS = 3000L

    // IoU threshold for matching
    private val IOU_MATCH_THRESHOLD = 0.25f

    // Distance similarity for same-zone matching (cm)
    private val DISTANCE_MATCH_THRESHOLD = 80f

    /**
     * Process a new frame of detections.
     * Returns all tracked obstacles (visible + remembered).
     */
    fun processFrame(detections: List<DetectionResult>): List<TrackedObstacle> {
        val currentTime = System.currentTimeMillis()

        // Mark all existing tracks as potentially lost
        for (track in tracked.values) {
            track.isCurrentlyVisible = false
        }

        // Match new detections to existing tracks
        val unmatchedDetections = mutableListOf<DetectionResult>()

        for (det in detections) {
            if (det.distanceMeters == null || det.spatialPosition == null || det.verticalRegion == null) continue

            val match = findBestMatch(det)
            if (match != null) {
                // Update existing track
                updateTrack(match, det, currentTime)
            } else {
                unmatchedDetections.add(det)
            }
        }

        // Create new tracks for unmatched detections
        for (det in unmatchedDetections) {
            if (det.distanceMeters == null || det.spatialPosition == null || det.verticalRegion == null) continue
            createTrack(det, currentTime)
        }

        // Increment framesLost for tracks not seen this frame
        for (track in tracked.values) {
            if (!track.isCurrentlyVisible) {
                track.framesLost++
            }
        }

        // Remove tracks that have been lost too long
        tracked.entries.removeAll { (_, track) ->
            currentTime - track.lastSeenTimestamp > MEMORY_RETENTION_MS
        }

        // Assign tracking IDs back to detection results
        for (det in detections) {
            val key = "${det.text}_${det.spatialPosition}"
            val matchedTrack = tracked.values.find {
                it.label == det.text && it.zone == det.spatialPosition && it.isCurrentlyVisible
            }
            if (matchedTrack != null) {
                det.trackingId = matchedTrack.id
                det.distanceMeters = matchedTrack.distanceCm // Use smoothed value
            }
        }

        Log.d("ObstacleTracker", "Tracking ${tracked.size} obstacles (${tracked.values.count { it.isCurrentlyVisible }} visible, ${tracked.values.count { !it.isCurrentlyVisible }} remembered)")

        return tracked.values.toList()
    }

    private fun findBestMatch(det: DetectionResult): TrackedObstacle? {
        var bestMatch: TrackedObstacle? = null
        var bestScore = 0f

        for (track in tracked.values) {
            if (track.label != det.text) continue

            // Method 1: IoU overlap
            val iou = calculateIoU(det.boundingBox, track.bbox)
            if (iou > IOU_MATCH_THRESHOLD && iou > bestScore) {
                bestMatch = track
                bestScore = iou
                continue
            }

            // Method 2: Same zone + similar distance (for when bbox shifts)
            if (track.zone == det.spatialPosition && det.distanceMeters != null) {
                val distDiff = Math.abs(det.distanceMeters!! - track.distanceCm)
                if (distDiff < DISTANCE_MATCH_THRESHOLD && 0.2f > bestScore) {
                    bestMatch = track
                    bestScore = 0.2f
                }
            }
        }

        return bestMatch
    }

    private fun updateTrack(track: TrackedObstacle, det: DetectionResult, timestamp: Long) {
        // EMA smooth the distance
        val rawCm = det.distanceMeters!!
        val deviation = if (track.distanceCm > 0) Math.abs(rawCm - track.distanceCm) / track.distanceCm else 0f

        // Only smooth if not a huge outlier (>80% deviation)
        track.distanceCm = if (deviation < 0.8f) {
            EMA_ALPHA * rawCm + (1 - EMA_ALPHA) * track.distanceCm
        } else {
            rawCm // Accept the new value if it's drastically different (object moved quickly)
        }

        track.bbox = det.boundingBox
        track.zone = det.spatialPosition!!
        track.verticalRegion = det.verticalRegion!!
        track.lastSeenTimestamp = timestamp
        track.framesSeen++
        track.framesLost = 0
        track.isCurrentlyVisible = true
    }

    private fun createTrack(det: DetectionResult, timestamp: Long) {
        val newTrack = TrackedObstacle(
            id = nextId++,
            label = det.text,
            zone = det.spatialPosition!!,
            verticalRegion = det.verticalRegion!!,
            distanceCm = det.distanceMeters!!,
            bbox = det.boundingBox,
            lastSeenTimestamp = timestamp
        )
        tracked[newTrack.id] = newTrack
    }

    private fun calculateIoU(a: RectF, b: RectF): Float {
        val x1 = Math.max(a.left, b.left)
        val y1 = Math.max(a.top, b.top)
        val x2 = Math.min(a.right, b.right)
        val y2 = Math.min(a.bottom, b.bottom)

        val intersection = Math.max(0f, x2 - x1) * Math.max(0f, y2 - y1)
        val aArea = a.width() * a.height()
        val bArea = b.width() * b.height()
        val union = aArea + bArea - intersection

        return if (union > 0) intersection / union else 0f
    }
}
