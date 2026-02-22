package com.example.weapon_ai

import android.graphics.RectF

data class DetectionResult(
    val boundingBox: RectF,
    val className: String,
    val confidence: Float
)
