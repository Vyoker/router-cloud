package com.router.cloud

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.View
import kotlin.math.cos
import kotlin.math.sin

class GridAnimationView(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    private val paint = Paint().apply {
        isAntiAlias = true
    }

    private var angle = 0f
    private val handler = Handler(Looper.getMainLooper())
    private val runnable = object : Runnable {
        override fun run() {
            angle += 2f
            if (angle > 360f) angle -= 360f
            handler.postDelayed(this, 16)
        }
    }

    init {
        handler.postDelayed(runnable, 16)
        setWillNotDraw(false)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val centerX = width / 2f
        val centerY = height / 2f
        val size = minOf(width, height) * 0.8f

        paint.color = Color.argb(255, 0, 210, 255) // neon blue
        paint.strokeWidth = 2f
        paint.style = Paint.Style.STROKE

        val steps = 8
        for (i in 0 until steps) {
            val angleRad = (i.toFloat() / steps) * 360f * (PI / 180f) +
                (angle * PI / 180f)
            val x1 = centerX + cos(angleRad) * (size / 2f)
            val y1 = centerY + sin(angleRad) * (size / 2f)
            val x2 = centerX + cos(angleRad + 0.5f) * (size / 2f)
            val y2 = centerY + sin(angleRad + 0.5f) * (size / 2f)

            canvas.drawLine(x1, y1, x2, y2, paint)
        }

        // Crosshairs
        paint.strokeWidth = 1f
        canvas.drawLine(centerX - size / 2f, centerY, centerX + size / 2f, centerY, paint)
        canvas.drawLine(centerX, centerY - size / 2f, centerX, centerY + size / 2f, paint)

        postInvalidate()
    }

    companion object {
        private const val PI = 3.1415926535f
    }
}
