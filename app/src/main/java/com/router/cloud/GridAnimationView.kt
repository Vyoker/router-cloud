package com.router.cloud

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import com.router.cloud.R
import kotlin.math.cos
import kotlin.math.sin

class GridAnimationView(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    private val paint = Paint().apply {
        isAntiAlias = true
    }

    private var angle = 0f
    private val handler = Handler(Looper.getMainLooper())
    private val runnable = Runnable {

        angle += 2f
        if (angle > 360) angle -= 360
        postDelayed(runnable, 16)
    }

    init {
        handler.postDelayed(runnable, 16)
        setWillNotDraw(false)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val centerX = width / 2f
        val centerY = height / 2f
        val size = Math.min(width, height) * 0.8f

        paint.color = Color.argb(255, 0, 210, 255) // neon blue
        paint.strokeWidth = 2f

        val steps = 8
        for (i in 0 until steps) {
            val angleRad = (i.toFloat() / steps) * 360f * (3.1415926535f / 180f) + (angle * 3.1415926535f / 180f)
            val x1 = centerX + cos(angleRad) * (size / 2f)
            val y1 = centerY + sin(angleRad) * (size / 2f)
            val x2 = centerX + cos(angleRad + 0.5f) * (size / 2f)
            val y2 = centerY + sin(angleRad + 0.5f) * (size / 2f)

            canvas.drawLine(x1, y1, x2, y2, paint)
        }

        // Also draw crosshairs
        paint.color = Color.argb(255, 0, 210, 255)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1f
        canvas.drawLine(centerX - size / 2f, centerY, centerX + size / 2f, centerY, paint)
        canvas.drawLine(centerX, centerY - size / 2f, centerX, centerY + size / 2f, paint)

        postInvalidate()
    }
}
