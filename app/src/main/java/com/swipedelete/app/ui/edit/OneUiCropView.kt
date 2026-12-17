package com.swipedelete.app.ui.edit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Samsung Galeri / One UI kırpma:
 * ortada fotoğraf, karartılmış dış alan, serbest çerçeve,
 * köşe tutamaçları, 3x3 ızgara, iki parmak yakınlaştırma.
 */
class OneUiCropView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var source: Bitmap? = null
    private val imageMatrix = Matrix()
    private val drawRect = RectF()
    private val crop = RectF()

    private var minScale = 1f
    private var scale = 1f
    private var tx = 0f
    private var ty = 0f

    private val dimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xB3000000.toInt() }
    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x66FFFFFF
        style = Paint.Style.STROKE
        strokeWidth = dp(0.6f)
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = dp(3.2f)
    }

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val next = (scale * detector.scaleFactor).coerceIn(minScale, minScale * 6f)
                val factor = next / scale
                tx = detector.focusX - (detector.focusX - tx) * factor
                ty = detector.focusY - (detector.focusY - ty) * factor
                scale = next
                clampImage()
                invalidate()
                return true
            }
        }
    )

    private var mode = Mode.NONE
    private var lastX = 0f
    private var lastY = 0f
    private var startCrop = RectF()

    private enum class Mode { NONE, PAN, MOVE, LEFT, RIGHT, TOP, BOTTOM, TL, TR, BL, BR }

    fun setImageBitmap(bitmap: Bitmap?) {
        source = bitmap
        if (width > 0 && height > 0) resetTransform()
        invalidate()
    }

    fun rotateClockwise() {
        val bmp = source ?: return
        val m = Matrix().apply { postRotate(90f) }
        val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        source = rotated
        resetTransform()
        invalidate()
    }

    /** Selection in bitmap coordinates, independent of screen density and preview size. */
    fun normalizedSelection(): RectF {
        if (drawRect.width() <= 0f || drawRect.height() <= 0f) return RectF(0f, 0f, 1f, 1f)
        return RectF(
            ((crop.left - drawRect.left) / drawRect.width()).coerceIn(0f, 1f),
            ((crop.top - drawRect.top) / drawRect.height()).coerceIn(0f, 1f),
            ((crop.right - drawRect.left) / drawRect.width()).coerceIn(0f, 1f),
            ((crop.bottom - drawRect.top) / drawRect.height()).coerceIn(0f, 1f)
        )
    }

    fun exportCropped(): Bitmap? = source?.let { ImageEditOperation.Crop(normalizedSelection()).applyTo(it) }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (source != null) resetTransform()
    }

    private fun resetTransform() {
        val bmp = source ?: return
        val padX = dp(12f)
        val padTop = dp(108f)
        val padBottom = dp(210f)
        val availW = (width - padX * 2).coerceAtLeast(1f)
        val availH = (height - padTop - padBottom).coerceAtLeast(1f)
        minScale = min(availW / bmp.width, availH / bmp.height)
        scale = minScale
        tx = (width - bmp.width * scale) / 2f
        ty = padTop + (availH - bmp.height * scale) / 2f
        updateDrawRect()
        // The first selection includes every pixel; cropping starts only after a gesture.
        crop.set(drawRect)
    }

    private fun updateDrawRect() {
        val bmp = source ?: return
        drawRect.set(tx, ty, tx + bmp.width * scale, ty + bmp.height * scale)
    }

    private fun clampImage() {
        val bmp = source ?: return
        val dw = bmp.width * scale
        val dh = bmp.height * scale
        tx = if (dw <= crop.width()) crop.centerX() - dw / 2f else tx.coerceIn(crop.right - dw, crop.left)
        ty = if (dh <= crop.height()) crop.centerY() - dh / 2f else ty.coerceIn(crop.bottom - dh, crop.top)
        updateDrawRect()
        clampCropToImage()
    }

    private fun clampCropToImage() {
        val bounds = imageBounds()
        val minWidth = min(dp(72f), bounds.width())
        val minHeight = min(dp(72f), bounds.height())
        var left = crop.left.coerceIn(bounds.left, bounds.right - minWidth)
        var top = crop.top.coerceIn(bounds.top, bounds.bottom - minHeight)
        var right = crop.right.coerceIn(bounds.left + minWidth, bounds.right)
        var bottom = crop.bottom.coerceIn(bounds.top + minHeight, bounds.bottom)
        if (right - left < minWidth) {
            left = bounds.left
            right = bounds.right
        }
        if (bottom - top < minHeight) {
            top = bounds.top
            bottom = bounds.bottom
        }
        crop.set(left, top, right, bottom)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = source ?: return
        imageMatrix.reset()
        imageMatrix.postScale(scale, scale)
        imageMatrix.postTranslate(tx, ty)
        canvas.drawBitmap(bmp, imageMatrix, null)

        canvas.drawRect(0f, 0f, width.toFloat(), crop.top, dimPaint)
        canvas.drawRect(0f, crop.bottom, width.toFloat(), height.toFloat(), dimPaint)
        canvas.drawRect(0f, crop.top, crop.left, crop.bottom, dimPaint)
        canvas.drawRect(crop.right, crop.top, width.toFloat(), crop.bottom, dimPaint)

        canvas.drawRect(crop, framePaint)
        val thirdW = crop.width() / 3f
        val thirdH = crop.height() / 3f
        canvas.drawLine(crop.left + thirdW, crop.top, crop.left + thirdW, crop.bottom, gridPaint)
        canvas.drawLine(crop.left + thirdW * 2, crop.top, crop.left + thirdW * 2, crop.bottom, gridPaint)
        canvas.drawLine(crop.left, crop.top + thirdH, crop.right, crop.top + thirdH, gridPaint)
        canvas.drawLine(crop.left, crop.top + thirdH * 2, crop.right, crop.top + thirdH * 2, gridPaint)
        drawHandles(canvas)
    }

    private fun drawHandles(canvas: Canvas) {
        val len = dp(18f)
        drawCorner(canvas, crop.left, crop.top, 1f, 1f, len)
        drawCorner(canvas, crop.right, crop.top, -1f, 1f, len)
        drawCorner(canvas, crop.left, crop.bottom, 1f, -1f, len)
        drawCorner(canvas, crop.right, crop.bottom, -1f, -1f, len)
    }

    private fun drawCorner(canvas: Canvas, x: Float, y: Float, sx: Float, sy: Float, len: Float) {
        canvas.drawLine(x, y, x + len * sx, y, handlePaint)
        canvas.drawLine(x, y, x, y + len * sy, handlePaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (source == null) return false
        scaleDetector.onTouchEvent(event)
        if (event.pointerCount > 1) {
            mode = Mode.NONE
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.x
                lastY = event.y
                startCrop.set(crop)
                mode = hit(event.x, event.y)
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - lastX
                val dy = event.y - lastY
                lastX = event.x
                lastY = event.y
                when (mode) {
                    Mode.PAN -> {
                        tx += dx
                        ty += dy
                        clampImage()
                    }
                    Mode.MOVE -> moveCrop(dx, dy)
                    Mode.NONE -> Unit
                    else -> resize(mode, event.x, event.y)
                }
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> mode = Mode.NONE
        }
        return true
    }

    private fun hit(x: Float, y: Float): Mode {
        val slop = dp(28f)
        val nearL = abs(x - crop.left) < slop
        val nearR = abs(x - crop.right) < slop
        val nearT = abs(y - crop.top) < slop
        val nearB = abs(y - crop.bottom) < slop
        return when {
            nearL && nearT -> Mode.TL
            nearR && nearT -> Mode.TR
            nearL && nearB -> Mode.BL
            nearR && nearB -> Mode.BR
            nearL && y in crop.top..crop.bottom -> Mode.LEFT
            nearR && y in crop.top..crop.bottom -> Mode.RIGHT
            nearT && x in crop.left..crop.right -> Mode.TOP
            nearB && x in crop.left..crop.right -> Mode.BOTTOM
            crop.contains(x, y) -> Mode.MOVE
            else -> Mode.PAN
        }
    }

    private fun moveCrop(dx: Float, dy: Float) {
        val bounds = imageBounds()
        val w = crop.width()
        val h = crop.height()
        val left = (crop.left + dx).coerceIn(bounds.left, bounds.right - w)
        val top = (crop.top + dy).coerceIn(bounds.top, bounds.bottom - h)
        crop.set(left, top, left + w, top + h)
    }

    private fun resize(edge: Mode, x: Float, y: Float) {
        val bounds = imageBounds()
        val minWidth = min(dp(72f), bounds.width())
        val minHeight = min(dp(72f), bounds.height())
        var left = crop.left
        var top = crop.top
        var right = crop.right
        var bottom = crop.bottom
        val cx = x.coerceIn(bounds.left, bounds.right)
        val cy = y.coerceIn(bounds.top, bounds.bottom)
        when (edge) {
            Mode.LEFT, Mode.TL, Mode.BL -> left = min(cx, right - minWidth)
            Mode.RIGHT, Mode.TR, Mode.BR -> right = max(cx, left + minWidth)
            else -> Unit
        }
        when (edge) {
            Mode.TOP, Mode.TL, Mode.TR -> top = min(cy, bottom - minHeight)
            Mode.BOTTOM, Mode.BL, Mode.BR -> bottom = max(cy, top + minHeight)
            else -> Unit
        }
        left = left.coerceIn(bounds.left, bounds.right - minWidth)
        top = top.coerceIn(bounds.top, bounds.bottom - minHeight)
        right = right.coerceIn(bounds.left + minWidth, bounds.right)
        bottom = bottom.coerceIn(bounds.top + minHeight, bounds.bottom)
        if (right - left >= minWidth && bottom - top >= minHeight) {
            crop.set(left, top, right, bottom)
        }
    }

    /** Visible photo, never the empty gutters beside a portrait image. */
    private fun imageBounds(): RectF {
        val view = RectF(0f, 0f, width.toFloat(), height.toFloat())
        if (drawRect.width() < 1f || drawRect.height() < 1f) return view
        val left = drawRect.left.coerceIn(view.left, view.right)
        val top = drawRect.top.coerceIn(view.top, view.bottom)
        val right = drawRect.right.coerceIn(view.left, view.right)
        val bottom = drawRect.bottom.coerceIn(view.top, view.bottom)
        return if (right > left && bottom > top) {
            RectF(left, top, right, bottom)
        } else {
            view
        }
    }

    private fun dp(v: Float) = v * resources.displayMetrics.density
}
