package com.example.blindassistapp.fusion

import android.graphics.RectF
import com.example.blindassistapp.detection.VerticalRegion

object SpatialAnalyzer {

    enum class Position {
        LEFT, CENTER, RIGHT
    }

    /**
     * Determines horizontal position (Left / Center / Right).
     */
    fun getSpatialPosition(box: RectF, imageWidth: Int): Position {
        val centerX = box.centerX()
        val third = imageWidth / 3.0f

        return when {
            centerX < third -> Position.LEFT
            centerX > (2 * third) -> Position.RIGHT
            else -> Position.CENTER
        }
    }

    /**
     * Determines vertical region (Top / Middle / Bottom).
     * Bottom region detections are tripping hazards.
     */
    fun getVerticalRegion(box: RectF, imageHeight: Int): VerticalRegion {
        val centerY = box.centerY()
        val third = imageHeight / 3.0f

        return when {
            centerY < third -> VerticalRegion.TOP
            centerY > (2 * third) -> VerticalRegion.BOTTOM
            else -> VerticalRegion.MIDDLE
        }
    }
}
