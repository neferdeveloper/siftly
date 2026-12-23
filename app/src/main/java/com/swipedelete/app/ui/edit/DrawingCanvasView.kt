package com.swipedelete.app.ui.edit

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.min

/** Paths live in preview bitmap pixels, independent of the toolbar and display size. */
class DrawingCanvasView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {
    private data class Stroke(val path: Path, val paint: Paint)
    private val strokes = mutableListOf<Stroke>()
    private var current: Stroke? = null
    private val bounds = RectF()
    private val toScreen = Matrix()
    private val toImage = Matrix()
    private val point = FloatArray(2)
    private var scale = 1f
    var strokeColor = Color.RED
    var onDrawingChanged: (() -> Unit)? = null

    fun setImageSize(w: Int, h: Int) {
        bounds.set(0f, 0f, w.toFloat(), h.toFloat())
        updateTransform()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        updateTransform()
    }

    private fun updateTransform() {
        if (bounds.isEmpty || width == 0 || height == 0) return
        scale = min(width / bounds.width(), height / bounds.height())
        toScreen.setRectToRect(bounds, RectF(0f, 0f, width.toFloat(), height.toFloat()), Matrix.ScaleToFit.CENTER)
        toScreen.invert(toImage)
    }

    fun transformStrokes(matrix: Matrix) {
        strokes.forEach { it.path.transform(matrix) }
        current = null
        invalidate()
    }

    fun render(canvas: Canvas, matrix: Matrix) {
        canvas.save()
        canvas.concat(matrix)
        canvas.clipRect(bounds)
        strokes.forEach { canvas.drawPath(it.path, it.paint) }
        current?.let { canvas.drawPath(it.path, it.paint) }
        canvas.restore()
    }

    override fun onDraw(canvas: Canvas) = render(canvas, toScreen)

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (bounds.isEmpty || !isEnabled) return false
        point[0] = event.x
        point[1] = event.y
        toImage.mapPoints(point)
        val x = point[0]
        val y = point[1]
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!bounds.contains(x, y)) return false
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = strokeColor
                    strokeWidth = 3f * resources.displayMetrics.density / scale
                    style = Paint.Style.STROKE
                    strokeJoin = Paint.Join.ROUND
                    strokeCap = Paint.Cap.ROUND
                }
                current = Stroke(Path().apply { moveTo(x, y) }, paint)
            }
            MotionEvent.ACTION_MOVE -> current?.path?.lineTo(x, y)
            MotionEvent.ACTION_UP -> {
                current?.let { it.path.lineTo(x, y); strokes.add(it) }
                current = null
                onDrawingChanged?.invoke()
            }
            MotionEvent.ACTION_CANCEL -> current = null
        }
        invalidate()
        return true
    }

    fun undo() {
        if (strokes.isEmpty()) return
        strokes.removeAt(strokes.lastIndex)
        onDrawingChanged?.invoke()
        invalidate()
    }

    fun hasDrawing(): Boolean = strokes.isNotEmpty()
}
