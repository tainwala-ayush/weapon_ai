package com.example.weapon_ai

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat

class OverlayView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    private var results: List<DetectionResult> = listOf()
    
    private val boxPaint = Paint().apply {
        color = ContextCompat.getColor(context, R.color.status_red)
        style = Paint.Style.STROKE
        strokeWidth = 6f
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        setShadowLayer(10f, 0f, 0f, color)
    }

    private val textPaint = Paint().apply {
        color = Color.WHITE
        textSize = 36f
        isFakeBoldText = true
        style = Paint.Style.FILL
        setShadowLayer(5f, 0f, 0f, Color.BLACK)
    }

    private val textBackgroundPaint = Paint().apply {
        color = ContextCompat.getColor(context, R.color.status_red)
        style = Paint.Style.FILL
    }

    fun setResults(newResults: List<DetectionResult>) {
        results = newResults
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        for (result in results) {
            val boundingBox = result.boundingBox
            
            val top = boundingBox.top * height
            val bottom = boundingBox.bottom * height
            val left = boundingBox.left * width
            val right = boundingBox.right * width

            // Draw Glowy Bounding Box
            canvas.drawRect(left, top, right, bottom, boxPaint)

            // Draw Label Background
            val label = "${result.className.uppercase()} ${(result.confidence * 100).toInt()}%"
            val textWidth = textPaint.measureText(label)
            val textHeight = 40f
            
            canvas.drawRect(
                left, 
                top - textHeight, 
                left + textWidth + 20f, 
                top, 
                textBackgroundPaint
            )

            // Draw Label Text
            canvas.drawText(label, left + 10f, top - 10f, textPaint)
            
            // Draw Reticle Corners inside the box for "Tactical" look
            drawReticleCorners(canvas, left, top, right, bottom)
        }
    }

    private fun drawReticleCorners(canvas: Canvas, l: Float, t: Float, r: Float, b: Float) {
        val len = (r - l) * 0.15f // 15% of width
        val cornerPaint = Paint(boxPaint).apply { strokeWidth = 10f }
        
        // TL
        canvas.drawLine(l, t, l + len, t, cornerPaint)
        canvas.drawLine(l, t, l, t + len, cornerPaint)
        // TR
        canvas.drawLine(r, t, r - len, t, cornerPaint)
        canvas.drawLine(r, t, r, t + len, cornerPaint)
        // BL
        canvas.drawLine(l, b, l + len, b, cornerPaint)
        canvas.drawLine(l, b, l, b - len, cornerPaint)
        // BR
        canvas.drawLine(r, b, r - len, b, cornerPaint)
        canvas.drawLine(r, b, r, b - len, cornerPaint)
    }
}
