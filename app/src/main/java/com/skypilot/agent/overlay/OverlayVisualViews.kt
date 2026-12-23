package com.skypilot.agent.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import com.skypilot.agent.data.GuideAnnotation
import com.skypilot.agent.data.TouchIndicator
import com.skypilot.agent.util.CoordinateScaler
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Non-touchable overlay canvas that flashes electric-sky tap rings and swipe arrows
 * so the user can always see exactly where SkyPilot is acting.
 */
class TouchIndicatorView(context: Context) : View(context) {

    var indicator: TouchIndicator? = null
        set(value) {
            field = value
            invalidate()
        }

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 7f
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#4438BDF8")
        style = Paint.Style.FILL
    }

    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 8f
        strokeCap = Paint.Cap.ROUND
        pathEffect = DashPathEffect(floatArrayOf(18f, 12f), 0f)
    }

    private val headPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#7DD3FC")
        style = Paint.Style.STROKE
        strokeWidth = 8f
        strokeCap = Paint.Cap.ROUND
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val item = indicator ?: return

        if (item.endX != null && item.endY != null) {
            canvas.drawCircle(item.startX, item.startY, 22f, fillPaint)
            canvas.drawCircle(item.startX, item.startY, 22f, ringPaint)
            canvas.drawLine(item.startX, item.startY, item.endX, item.endY, arrowPaint)

            val angle = atan2((item.endY - item.startY).toDouble(), (item.endX - item.startX).toDouble())
            val headLen = 30.0
            val x1 = item.endX - (headLen * cos(angle - 0.5)).toFloat()
            val y1 = item.endY - (headLen * sin(angle - 0.5)).toFloat()
            val x2 = item.endX - (headLen * cos(angle + 0.5)).toFloat()
            val y2 = item.endY - (headLen * sin(angle + 0.5)).toFloat()
            canvas.drawLine(item.endX, item.endY, x1, y1, headPaint)
            canvas.drawLine(item.endX, item.endY, x2, y2, headPaint)
        } else {
            canvas.drawCircle(item.startX, item.startY, 44f, fillPaint)
            canvas.drawCircle(item.startX, item.startY, 44f, ringPaint)
            canvas.drawCircle(item.startX, item.startY, 12f, headPaint)
        }
    }
}

/**
 * Non-touchable overlay canvas for Guide Mode: draws Skydive-style glowing pointers
 * and readable instruction callout pills right above the target UI element.
 */
class GuideOverlayView(context: Context) : View(context) {

    var annotations: List<GuideAnnotation> = emptyList()
        set(value) {
            field = value
            invalidate()
        }

    private val density = resources.displayMetrics.density

    private val outerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 3.5f * density
    }

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3338BDF8")
        style = Paint.Style.FILL
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E0F2FE")
        style = Paint.Style.FILL
    }

    private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#EC0F172A")
        style = Paint.Style.FILL
    }

    private val cardBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = android.util.TypedValue.applyDimension(
            android.util.TypedValue.COMPLEX_UNIT_SP,
            14f,
            resources.displayMetrics
        )
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (annotations.isEmpty()) return

        val padH = 14f * density
        val padV = 10f * density
        val maxCardW = (width * 0.72f).coerceAtLeast(180f * density)

        annotations.forEachIndexed { idx, ann ->
            val px = CoordinateScaler.toPixelX(ann.normX.toDouble(), width)
            val py = CoordinateScaler.toPixelY(ann.normY.toDouble(), height)

            // Draw pointer ring
            val r = 24f * density
            canvas.drawCircle(px, py, r, glowPaint)
            canvas.drawCircle(px, py, r, outerRingPaint)
            canvas.drawCircle(px, py, 5f * density, dotPaint)

            // Wrap callout text into up to 3 lines
            val label = if (annotations.size > 1) "${idx + 1}. ${ann.message}" else ann.message
            val lines = wrapText(label, maxCardW - padH * 2)
            val lineH = textPaint.fontSpacing
            val contentW = lines.maxOfOrNull { textPaint.measureText(it) } ?: 120f
            val cardW = contentW + padH * 2
            val cardH = lines.size * lineH + padV * 2

            val cardLeft = (px - cardW / 2f).coerceIn(12f * density, (width - cardW - 12f * density).coerceAtLeast(12f * density))
            val placeAbove = py > height * 0.55f
            val cardTop = if (placeAbove) {
                (py - r - 12f * density - cardH).coerceAtLeast(36f * density)
            } else {
                (py + r + 12f * density).coerceAtMost(height - cardH - 36f * density)
            }
            val rect = RectF(cardLeft, cardTop, cardLeft + cardW, cardTop + cardH)
            canvas.drawRoundRect(rect, 14f * density, 14f * density, cardPaint)
            canvas.drawRoundRect(rect, 14f * density, 14f * density, cardBorderPaint)

            val connectorStartY = if (placeAbove) rect.bottom else rect.top
            val connectorEndY = if (placeAbove) py - r else py + r
            canvas.drawLine(px, connectorStartY, px, connectorEndY, outerRingPaint)

            var yText = cardTop + padV - textPaint.fontMetrics.ascent
            for (line in lines) {
                canvas.drawText(line, cardLeft + padH, yText, textPaint)
                yText += lineH
            }
        }
    }

    private fun wrapText(text: String, maxWidth: Float): List<String> {
        val words = text.split(" ")
        val lines = mutableListOf<String>()
        var current = StringBuilder()
        for (word in words) {
            val candidate = if (current.isEmpty()) word else "$current $word"
            if (textPaint.measureText(candidate) <= maxWidth) {
                current = StringBuilder(candidate)
            } else {
                if (current.isNotEmpty()) lines.add(current.toString())
                current = StringBuilder(word)
            }
        }
        if (current.isNotEmpty()) lines.add(current.toString())
        return lines.take(4)
    }
}
