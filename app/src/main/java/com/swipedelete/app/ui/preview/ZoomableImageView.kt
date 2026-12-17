package com.swipedelete.app.ui.preview

import android.content.Context
import android.graphics.Matrix
import android.graphics.PointF
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.ViewTreeObserver
import androidx.appcompat.widget.AppCompatImageView

/**
 * ImageView with pinch-to-zoom, drag, and double-tap support.
 * Uses MATRIX scale type. Works correctly with Glide via setImageDrawable().
 */
class ZoomableImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : AppCompatImageView(context, attrs, defStyle) {

    private val matrix = Matrix()
    private val savedMatrix = Matrix()
    private val startPoint = PointF()
    private val midPoint = PointF()

    var onZoomChanged: ((Float) -> Unit)? = null
    private var mode = NONE
    private var oldDist = 1f
    private var isLayoutDone = false

    private val scaleGestureDetector = ScaleGestureDetector(context, ScaleListener())
    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(e: MotionEvent): Boolean {
            val scale = getMatrixScaleX()
            val baseScale = getFitCenterScale()
            if (scale > baseScale * 1.2f) {
                resetZoom()
            } else {
                val targetScale = baseScale * 3f
                val focusX = e.x
                val focusY = e.y
                animateZoom(targetScale, focusX, focusY)
            }
            return true
        }
    })

    init {
        scaleType = ScaleType.MATRIX
        imageMatrix = matrix
    }

    override fun setImageDrawable(drawable: Drawable?) {
        super.setImageDrawable(drawable)
        if (drawable != null && isLayoutDone && width > 0 && height > 0) {
            post { resetZoom() }
        } else if (drawable != null) {
            // Wait for layout to be ready
            viewTreeObserver.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
                override fun onGlobalLayout() {
                    viewTreeObserver.removeOnGlobalLayoutListener(this)
                    isLayoutDone = true
                    if (drawable.intrinsicWidth > 0 && drawable.intrinsicHeight > 0) {
                        post { resetZoom() }
                    }
                }
            })
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (!isLayoutDone && width > 0 && height > 0) {
            isLayoutDone = true
            if (drawable != null) {
                post { resetZoom() }
            }
        }
    }

    fun resetZoom() {
        val d = drawable ?: return
        if (width == 0 || height == 0) return
        val dw = d.intrinsicWidth.toFloat()
        val dh = d.intrinsicHeight.toFloat()
        if (dw <= 0 || dh <= 0) return

        val scale = minOf(width / dw, height / dh)
        val dx = (width - dw * scale) / 2f
        val dy = (height - dh * scale) / 2f

        matrix.reset()
        matrix.setScale(scale, scale)
        matrix.postTranslate(dx, dy)
        imageMatrix = matrix
        notifyZoom()
    }

    private fun getFitCenterScale(): Float {
        val d = drawable ?: return 1f
        if (width == 0 || height == 0) return 1f
        val dw = d.intrinsicWidth.toFloat()
        val dh = d.intrinsicHeight.toFloat()
        if (dw <= 0 || dh <= 0) return 1f
        return minOf(width / dw, height / dh)
    }

    private fun getMatrixScaleX(): Float {
        val values = FloatArray(9)
        matrix.getValues(values)
        return values[Matrix.MSCALE_X]
    }

    fun zoomPercent(): Int {
        val base = getFitCenterScale().takeIf { it > 0f } ?: return 100
        return ((getMatrixScaleX() / base) * 100f).toInt().coerceIn(100, 800)
    }

    private fun notifyZoom() {
        onZoomChanged?.invoke(getMatrixScaleX())
    }

    private fun animateZoom(targetScale: Float, focusX: Float, focusY: Float) {
        val currentScale = getMatrixScaleX()
        val scaleBy = targetScale / currentScale
        matrix.postScale(scaleBy, scaleBy, focusX, focusY)
        constrainMatrix()
        imageMatrix = matrix
        notifyZoom()
    }

    private fun constrainMatrix() {
        val d = drawable ?: return
        val values = FloatArray(9)
        matrix.getValues(values)

        val currentScale = values[Matrix.MSCALE_X]
        val baseScale = getFitCenterScale()
        val minScale = baseScale
        val maxScale = baseScale * 8f

        if (currentScale < minScale) {
            val scaleBy = minScale / currentScale
            matrix.postScale(scaleBy, scaleBy, width / 2f, height / 2f)
            matrix.getValues(values)
        } else if (currentScale > maxScale) {
            val scaleBy = maxScale / currentScale
            matrix.postScale(scaleBy, scaleBy, width / 2f, height / 2f)
            matrix.getValues(values)
        }

        val scaledW = d.intrinsicWidth * values[Matrix.MSCALE_X]
        val scaledH = d.intrinsicHeight * values[Matrix.MSCALE_Y]
        var transX = values[Matrix.MTRANS_X]
        var transY = values[Matrix.MTRANS_Y]

        transX = if (scaledW <= width) (width - scaledW) / 2f
                 else transX.coerceIn(width - scaledW, 0f)
        transY = if (scaledH <= height) (height - scaledH) / 2f
                 else transY.coerceIn(height - scaledH, 0f)

        matrix.setScale(values[Matrix.MSCALE_X], values[Matrix.MSCALE_Y])
        matrix.postTranslate(transX, transY)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleGestureDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                savedMatrix.set(matrix)
                startPoint.set(event.x, event.y)
                mode = DRAG
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                oldDist = spacing(event)
                if (oldDist > 10f) {
                    savedMatrix.set(matrix)
                    midPoint(midPoint, event)
                    mode = ZOOM
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (mode == DRAG && !scaleGestureDetector.isInProgress) {
                    matrix.set(savedMatrix)
                    matrix.postTranslate(event.x - startPoint.x, event.y - startPoint.y)
                    constrainMatrix()
                    imageMatrix = matrix
                    notifyZoom()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                mode = NONE
                constrainMatrix()
                imageMatrix = matrix
                notifyZoom()
            }
        }
        return true
    }

    private inner class ScaleListener : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            matrix.postScale(detector.scaleFactor, detector.scaleFactor,
                detector.focusX, detector.focusY)
            constrainMatrix()
            imageMatrix = matrix
            notifyZoom()
            return true
        }
    }

    private fun spacing(event: MotionEvent): Float {
        val x = event.getX(0) - event.getX(1)
        val y = event.getY(0) - event.getY(1)
        return kotlin.math.sqrt((x * x + y * y).toDouble()).toFloat()
    }

    private fun midPoint(point: PointF, event: MotionEvent) {
        point.set((event.getX(0) + event.getX(1)) / 2f,
                  (event.getY(0) + event.getY(1)) / 2f)
    }

    companion object {
        private const val NONE = 0
        private const val DRAG = 1
        private const val ZOOM = 2
    }
}
