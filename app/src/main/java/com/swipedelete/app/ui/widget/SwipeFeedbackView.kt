package com.swipedelete.app.ui.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.graphics.ColorUtils
import com.swipedelete.app.R
import kotlin.math.abs
import kotlin.math.roundToInt

/** Stays at the physical screen edge while the media card moves and rotates. */
class SwipeFeedbackView(context: Context, attrs: AttributeSet) : View(context, attrs) {
    private val keep = requireNotNull(AppCompatResources.getDrawable(context, R.drawable.ic_check)).mutate()
    private val delete = requireNotNull(AppCompatResources.getDrawable(context, R.drawable.ic_trash)).mutate()
    private val left = Paint(Paint.DITHER_FLAG)
    private val right = Paint(Paint.DITHER_FLAG)
    private var keeping = false
    private var span = 0f

    init {
        keep.setTint(context.getColor(R.color.action_ink))
        delete.setTint(context.getColor(R.color.background))
        alpha = 0f
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (w == 0 || h == 0) return
        val density = resources.displayMetrics.density
        span = minOf(w * .58f, 300 * density)
        // Fade before reaching the toolbar or the file information. Reuse both shaders during drags.
        val centerY = h / 2f
        val stretch = Matrix().apply { setScale(1f, h * .45f / span, 0f, centerY) }
        fun gradient(edge: Float, color: Int) = RadialGradient(
            edge, centerY, span,
            intArrayOf(ColorUtils.setAlphaComponent(color, 248), ColorUtils.setAlphaComponent(color, 200),
                ColorUtils.setAlphaComponent(color, 54), ColorUtils.setAlphaComponent(color, 0)),
            floatArrayOf(0f, .22f, .62f, 1f), Shader.TileMode.CLAMP
        ).apply { setLocalMatrix(stretch) }
        left.shader = gradient(0f, context.getColor(R.color.secondary))
        right.shader = gradient(w.toFloat(), context.getColor(R.color.primary))
        val size = (46 * density).roundToInt()
        val inset = (22 * density).roundToInt()
        val top = (h - size) / 2
        delete.setBounds(inset, top, inset + size, top + size)
        keep.setBounds(w - inset - size, top, w - inset, top + size)
    }

    fun showDrag(distance: Float, threshold: Float) {
        val toRight = distance > 0f
        if (keeping != toRight) {
            keeping = toRight
            invalidate()
        }
        alpha = (abs(distance) / threshold.coerceAtLeast(1f)).coerceAtMost(1f)
    }

    fun reset() {
        animate().cancel()
        alpha = 0f
    }

    fun fade() {
        if (alpha > 0f) animate().alpha(0f).setDuration(200).start()
    }

    override fun onDraw(canvas: Canvas) {
        if (keeping) {
            canvas.drawRect(width - span, 0f, width.toFloat(), height.toFloat(), right)
            keep.draw(canvas)
        } else {
            canvas.drawRect(0f, 0f, span, height.toFloat(), left)
            delete.draw(canvas)
        }
    }
}
