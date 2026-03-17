package com.example.blindassistapp.detection

import android.graphics.RectF
import com.example.blindassistapp.fusion.SpatialAnalyzer

data class DetectionResult(
    val boundingBox: RectF,
    val text: String,
    val score: Float,
    var distanceMeters: Float? = null,  // Actually stores cm now
    var spatialPosition: SpatialAnalyzer.Position? = null,
    var verticalRegion: VerticalRegion? = null,
    var trackingId: Int? = null
)

enum class VerticalRegion {
    TOP,       // Head-level obstacles (y: 0-33%)
    MIDDLE,    // Walking path obstacles (y: 33-66%)
    BOTTOM     // Tripping hazards (y: 66-100%)
}
