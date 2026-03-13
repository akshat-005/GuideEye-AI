package com.example.blindassistapp.fusion

import android.graphics.RectF

object SpatialAnalyzer {

    enum class Position {
        LEFT, CENTER, RIGHT
    }

    /**
     * Determines whether the bounding box is predominantly in the 
     * Left, Center, or Right third of the image.
     * 
     * @param box The bounding box from YOLO.
     * @param imageWidth The total width of the image being analyzed (e.g. 320 for YOLO).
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
}
