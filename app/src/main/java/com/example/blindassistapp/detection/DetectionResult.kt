package com.example.blindassistapp.detection

import android.graphics.RectF
import com.example.blindassistapp.fusion.SpatialAnalyzer

data class DetectionResult(
    val boundingBox: RectF,
    val text: String,
    val score: Float,
    var distanceMeters: Float? = null,
    var spatialPosition: SpatialAnalyzer.Position? = null
)
