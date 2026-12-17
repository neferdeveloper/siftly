package com.swipedelete.app.ui.edit

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import kotlin.math.roundToInt

/** Replays preview edits at the original resolution when saving a large image. */
sealed class ImageEditOperation {
    abstract fun applyTo(bitmap: Bitmap): Bitmap

    data class Crop(val bounds: RectF) : ImageEditOperation() {
        override fun applyTo(bitmap: Bitmap): Bitmap {
            val left = (bounds.left * bitmap.width).roundToInt().coerceIn(0, bitmap.width - 1)
            val top = (bounds.top * bitmap.height).roundToInt().coerceIn(0, bitmap.height - 1)
            val right = (bounds.right * bitmap.width).roundToInt().coerceIn(left + 1, bitmap.width)
            val bottom = (bounds.bottom * bitmap.height).roundToInt().coerceIn(top + 1, bitmap.height)
            if (left == 0 && top == 0 && right == bitmap.width && bottom == bitmap.height) return bitmap
            return Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top)
        }
    }

    object RotateClockwise : ImageEditOperation() {
        override fun applyTo(bitmap: Bitmap): Bitmap = Bitmap.createBitmap(
            bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(90f) }, true
        )
    }
}
