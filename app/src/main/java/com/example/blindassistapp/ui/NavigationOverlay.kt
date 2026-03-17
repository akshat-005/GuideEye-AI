package com.example.blindassistapp.ui

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View
import com.example.blindassistapp.detection.DetectionResult
import com.example.blindassistapp.detection.VerticalRegion
import com.example.blindassistapp.fusion.NavigationAdvisor

/**
 * Clean navigation HUD overlay.
 * Shows:
 * 1. Single highlighted obstacle (most critical)
 * 2. Direction arrow (↑ ← → ■)
 * 3. Zone indicator bars (green/yellow/red)
 * 4. Guidance text banner
 * 5. Ground hazard triangle indicator
 * 6. Remembered obstacles with dotted outline
 */
class NavigationOverlay(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    private var primaryObstacle: DetectionResult? = null
    private var instruction: NavigationAdvisor.NavigationInstruction? = null
    private var zoneStatus = floatArrayOf(0f, 0f, 0f)
    private var hasGroundHazard = false
    private var rememberedObstacles = listOf<DetectionResult>()

    // Paints
    private val boxPaint = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 6f; isAntiAlias = true }
    private val boxFillPaint = Paint().apply { style = Paint.Style.FILL; isAntiAlias = true }
    private val zonePaint = Paint().apply { style = Paint.Style.FILL }
    private val arrowPaint = Paint().apply {
        color = Color.WHITE; style = Paint.Style.FILL; isAntiAlias = true
        textSize = 120f; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD
    }
    private val guidanceBgPaint = Paint().apply { color = Color.argb(200, 0, 0, 0); style = Paint.Style.FILL }
    private val guidanceTextPaint = Paint().apply {
        color = Color.WHITE; textSize = 38f; isAntiAlias = true
        textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD
    }
    private val labelBgPaint = Paint().apply { style = Paint.Style.FILL }
    private val labelTextPaint = Paint().apply {
        color = Color.WHITE; textSize = 34f; isAntiAlias = true; typeface = Typeface.DEFAULT_BOLD
    }
    private val rememberedBoxPaint = Paint().apply {
        style = Paint.Style.STROKE; strokeWidth = 3f; isAntiAlias = true
        pathEffect = DashPathEffect(floatArrayOf(12f, 8f), 0f)
        color = Color.argb(120, 255, 255, 255)
    }
    private val hazardPaint = Paint().apply {
        color = Color.argb(200, 255, 152, 0); style = Paint.Style.FILL; isAntiAlias = true
    }

    fun update(
        navInstruction: NavigationAdvisor.NavigationInstruction,
        obstacle: DetectionResult?,
        leftClear: Float, centerClear: Float, rightClear: Float,
        groundHazard: Boolean = false,
        remembered: List<DetectionResult> = emptyList()
    ) {
        instruction = navInstruction
        primaryObstacle = obstacle
        zoneStatus[0] = leftClear
        zoneStatus[1] = centerClear
        zoneStatus[2] = rightClear
        hasGroundHazard = groundHazard
        rememberedObstacles = remembered
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val inst = instruction ?: return

        drawZoneIndicators(canvas)
        drawRememberedObstacles(canvas)
        drawPrimaryObstacle(canvas)
        if (hasGroundHazard) drawGroundHazardIndicator(canvas)
        drawDirectionArrow(canvas, inst)
        drawGuidanceBanner(canvas, inst)
    }

    private fun drawZoneIndicators(canvas: Canvas) {
        val barHeight = 10f
        val gap = 6f
        val thirdWidth = width / 3f
        for (i in 0..2) {
            zonePaint.color = when {
                zoneStatus[i] > 0.6f -> Color.argb(180, 76, 175, 80)
                zoneStatus[i] > 0.3f -> Color.argb(180, 255, 193, 7)
                else -> Color.argb(180, 244, 67, 54)
            }
            canvas.drawRoundRect(i * thirdWidth + gap, 16f, (i + 1) * thirdWidth - gap, 16f + barHeight, 6f, 6f, zonePaint)
        }
    }

    private fun drawRememberedObstacles(canvas: Canvas) {
        for (rem in rememberedObstacles) {
            val box = rem.boundingBox
            canvas.drawRoundRect(box.left, box.top, box.right, box.bottom, 8f, 8f, rememberedBoxPaint)
        }
    }

    private fun drawPrimaryObstacle(canvas: Canvas) {
        val obstacle = primaryObstacle ?: return
        val inst = instruction ?: return
        val box = obstacle.boundingBox

        val color = when (inst.urgency) {
            NavigationAdvisor.Urgency.URGENT -> Color.argb(220, 244, 67, 54)
            NavigationAdvisor.Urgency.ALERT -> Color.argb(220, 255, 152, 0)
            NavigationAdvisor.Urgency.CALM -> Color.argb(160, 76, 175, 80)
        }

        boxPaint.color = color
        canvas.drawRoundRect(box.left, box.top, box.right, box.bottom, 8f, 8f, boxPaint)
        boxFillPaint.color = Color.argb(40, Color.red(color), Color.green(color), Color.blue(color))
        canvas.drawRoundRect(box.left, box.top, box.right, box.bottom, 8f, 8f, boxFillPaint)

        // Distance label
        val distCm = obstacle.distanceMeters?.toInt() ?: return
        val label = "${obstacle.text} • ${distCm}cm"
        labelBgPaint.color = color
        val labelWidth = labelTextPaint.measureText(label) + 16f
        canvas.drawRoundRect(box.left, box.top - 42f, box.left + labelWidth, box.top - 4f, 8f, 8f, labelBgPaint)
        canvas.drawText(label, box.left + 8f, box.top - 14f, labelTextPaint)
    }

    private fun drawGroundHazardIndicator(canvas: Canvas) {
        // Amber warning triangle at bottom center
        val cx = width / 2f
        val cy = height - 160f
        val size = 30f
        val path = Path().apply {
            moveTo(cx, cy - size)
            lineTo(cx - size, cy + size)
            lineTo(cx + size, cy + size)
            close()
        }
        canvas.drawPath(path, hazardPaint)

        // Exclamation mark
        val textPaint = Paint().apply {
            color = Color.WHITE; textSize = 28f; textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD; isAntiAlias = true
        }
        canvas.drawText("!", cx, cy + 14f, textPaint)
    }

    private fun drawDirectionArrow(canvas: Canvas, inst: NavigationAdvisor.NavigationInstruction) {
        val centerX = width / 2f
        val arrowY = height * 0.70f

        val arrow = when {
            inst.message.contains("left", true) -> "←"
            inst.message.contains("right", true) -> "→"
            inst.message.contains("forward", true) || inst.message.contains("clear", true) -> "↑"
            inst.message.contains("stop", true) -> "■"
            else -> "↑"
        }

        arrowPaint.color = when (inst.urgency) {
            NavigationAdvisor.Urgency.URGENT -> Color.argb(220, 244, 67, 54)
            NavigationAdvisor.Urgency.ALERT -> Color.argb(220, 255, 152, 0)
            NavigationAdvisor.Urgency.CALM -> Color.argb(220, 76, 175, 80)
        }

        arrowPaint.setShadowLayer(8f, 0f, 4f, Color.argb(128, 0, 0, 0))
        canvas.drawText(arrow, centerX, arrowY, arrowPaint)
        arrowPaint.clearShadowLayer()
    }

    private fun drawGuidanceBanner(canvas: Canvas, inst: NavigationAdvisor.NavigationInstruction) {
        val bannerHeight = 90f
        val bannerTop = height - bannerHeight - 40f

        canvas.drawRoundRect(20f, bannerTop, width - 20f, height - 40f, 20f, 20f, guidanceBgPaint)

        // Accent line
        val accentColor = when (inst.urgency) {
            NavigationAdvisor.Urgency.URGENT -> Color.argb(255, 244, 67, 54)
            NavigationAdvisor.Urgency.ALERT -> Color.argb(255, 255, 152, 0)
            NavigationAdvisor.Urgency.CALM -> Color.argb(255, 76, 175, 80)
        }
        val accentPaint = Paint().apply { style = Paint.Style.FILL; color = accentColor }
        canvas.drawRoundRect(20f, bannerTop, width - 20f, bannerTop + 5f, 20f, 20f, accentPaint)

        // Tier badge
        val tierText = when (inst.tier) {
            NavigationAdvisor.WarningTier.EMERGENCY -> "⚠ EMERGENCY"
            NavigationAdvisor.WarningTier.GUIDE -> "↗ GUIDE"
            NavigationAdvisor.WarningTier.ANNOUNCE -> "ℹ NOTICE"
            NavigationAdvisor.WarningTier.MONITOR -> "✓ CLEAR"
        }
        val tierPaint = Paint().apply {
            color = Color.argb(180, 200, 200, 200); textSize = 22f
            isAntiAlias = true; textAlign = Paint.Align.LEFT; typeface = Typeface.DEFAULT_BOLD
        }
        canvas.drawText(tierText, 40f, bannerTop + 28f, tierPaint)

        // Main guidance text
        val textY = bannerTop + (bannerHeight / 2f) + 20f
        canvas.drawText(inst.message, width / 2f, textY, guidanceTextPaint)
    }
}
