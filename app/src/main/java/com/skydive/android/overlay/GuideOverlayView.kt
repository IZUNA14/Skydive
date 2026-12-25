package com.skydive.android.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.animation.ValueAnimator

class GuideOverlayView(context: Context) : View(context) {
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF32D9F5.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 5f
        setShadowLayer(14f, 0f, 0f, 0xCC32D9F5.toInt())
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF08111C.toInt()
        textSize = 15f * resources.displayMetrics.scaledDensity
        style = Paint.Style.FILL
    }
    private val labelBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xEE32D9F5.toInt()
    }
    private var targetX = 0f
    private var targetY = 0f
    private var label = ""
    private var radius = 42f
    private var alpha = 255

    fun highlight(x: Int, y: Int, text: String) {
        targetX = x.toFloat()
        targetY = y.toFloat()
        label = text.take(48)
        alpha = 255
        ringPaint.alpha = 255
        labelBgPaint.alpha = 235
        val animator = ValueAnimator.ofFloat(30f, 54f).apply {
            duration = 850
            repeatMode = ValueAnimator.REVERSE
            repeatCount = 3
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                radius = it.animatedValue as Float
                invalidate()
            }
        }
        animator.start()
        postDelayed({
            alpha = 0
            invalidate()
        }, 5_000)
        invalidate()
    }

    fun ripple(x: Int, y: Int) {
        targetX = x.toFloat()
        targetY = y.toFloat()
        label = ""
        alpha = 150
        ringPaint.alpha = alpha
        ValueAnimator.ofFloat(12f, 46f).apply {
            duration = 450
            addUpdateListener {
                radius = it.animatedValue as Float
                ringPaint.alpha = (150 * (1f - it.animatedFraction)).toInt()
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (alpha <= 0) return
        val x = targetX.coerceIn(0f, width.toFloat())
        val y = targetY.coerceIn(0f, height.toFloat())
        canvas.drawCircle(x, y, radius, ringPaint)
        if (label.isNotBlank()) {
            val textWidth = labelPaint.measureText(label)
            val left = (x - textWidth / 2 - 12).coerceIn(8f, width - textWidth - 32f)
            val top = (y + radius + 12).coerceAtMost(height - 38f)
            canvas.drawRoundRect(RectF(left, top, left + textWidth + 24, top + 30), 12f, 12f, labelBgPaint)
            canvas.drawText(label, left + 12, top + 21, labelPaint)
        }
    }
}
