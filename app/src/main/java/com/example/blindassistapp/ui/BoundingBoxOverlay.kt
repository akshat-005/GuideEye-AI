package com.example.blindassistapp.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import com.example.blindassistapp.detection.DetectionResult

class BoundingBoxOverlay(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    private var results: List<DetectionResult> = emptyList()

    private val boxPaint = Paint().apply {
        color = Color.RED
        style = Paint.Style.STROKE
        strokeWidth = 8f
    }

    private val textBackgroundPaint = Paint().apply {
        color = Color.RED
        style = Paint.Style.FILL
    }

    private val textPaint = Paint().apply {
        color = Color.WHITE
        textSize = 50f
    }

    fun setResults(detectionResults: List<DetectionResult>) {
        results = detectionResults
        invalidate() // Request a redraw
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        for (result in results) {
            val box = result.boundingBox
            canvas.drawRect(box, boxPaint)

            var label = "${result.text} ${"%.2f".format(result.score)}"
            if (result.distanceMeters != null) {
                label = "${result.text} - ${"%.1f".format(result.distanceMeters)}m"
            }
            if (result.spatialPosition != null) {
                label += " [${result.spatialPosition}]"
            }

            val textWidth = textPaint.measureText(label)
            val textHeight = textPaint.textSize

            // Draw a background for the text
            canvas.drawRect(
                box.left,
                box.top - textHeight - 10f,
                box.left + textWidth + 10f,
                box.top,
                textBackgroundPaint
            )

            // Draw the text
            canvas.drawText(label, box.left + 5f, box.top - 10f, textPaint)
        }
    }
}
