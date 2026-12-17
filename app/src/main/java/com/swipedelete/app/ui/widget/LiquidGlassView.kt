package com.swipedelete.app.ui.widget

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewParent
import com.swipedelete.app.R
import eightbitlab.com.blurview.BlurTarget
import eightbitlab.com.blurview.BlurView
import kotlin.math.min

class LiquidGlassView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : BlurView(context, attrs, defStyleAttr) {

    var style: LiquidGlassStyle = LiquidGlassStyle.Card
        set(value) {
            field = value
            rebuild()
            if (blurBound) setOverlayColor(value.appearance.color)
            invalidate()
            invalidateOutline()
        }

    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.style = Paint.Style.STROKE }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.STROKE
        strokeWidth = resources.displayMetrics.density
    }
    private val path = Path()
    private val rect = RectF()
    private var blurBound = false

    init {
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                if (view.width <= 0 || view.height <= 0) return
                when (style.shape) {
                    LiquidGlassStyle.Shape.Oval -> outline.setOval(0, 0, view.width, view.height)
                    LiquidGlassStyle.Shape.Capsule ->
                        outline.setRoundRect(0, 0, view.width, view.height, min(view.width, view.height) / 2f)
                    LiquidGlassStyle.Shape.RoundRect ->
                        outline.setRoundRect(0, 0, view.width, view.height, style.cornerRadiusPx)
                }
            }
        }
        if (attrs != null) {
            val a = context.obtainStyledAttributes(attrs, R.styleable.LiquidGlassView)
            val shape = LiquidGlassStyle.Shape.values().getOrElse(
                a.getInt(R.styleable.LiquidGlassView_lgShape, 0)
            ) { LiquidGlassStyle.Shape.RoundRect }
            val radius = a.getDimension(R.styleable.LiquidGlassView_lgCornerRadius, style.cornerRadiusPx)
            val tint = a.getColor(R.styleable.LiquidGlassView_lgTint, style.appearance.color)
            val st = a.getColor(R.styleable.LiquidGlassView_lgStroke, style.appearance.stroke)
            val rimC = a.getColor(R.styleable.LiquidGlassView_lgRimColor, style.appearance.rimColor)
            val rimI = a.getFloat(R.styleable.LiquidGlassView_lgRimIntensity, style.appearance.rimIntensity)
            a.recycle()
            style = style.copy(
                shape = shape,
                cornerRadiusPx = radius,
                appearance = style.appearance.copy(color = tint, stroke = st, rimColor = rimC, rimIntensity = rimI)
            )
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        bindBlur()
    }

    private fun bindBlur() {
        if (blurBound) return
        val target = findBackdrop()
        if (target == null) {
            setBackgroundColor(style.appearance.color)
            return
        }
        setupWith(target).setBlurRadius(18f).setOverlayColor(style.appearance.color)
        blurBound = true
    }

    private fun findBackdrop(): BlurTarget? {
        var node: ViewParent? = parent
        while (node is View) {
            val found = (node as View).findViewById<BlurTarget>(R.id.blur_target)
            if (found != null && !isDescendantOf(found)) return found
            node = (node as View).getParent()
        }
        val root = (context as? Activity)?.findViewById<BlurTarget>(R.id.blur_target)
        if (root != null && !isDescendantOf(root)) return root
        return null
    }

    private fun isDescendantOf(ancestor: ViewGroup): Boolean {
        var p: ViewParent? = parent
        while (p != null) {
            if (p === ancestor) return true
            p = if (p is View) p.getParent() else null
        }
        return false
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuild()
        invalidateOutline()
    }

    private fun rebuild() {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return
        rect.set(1f, 1f, w - 1f, h - 1f)
        path.reset()
        when (style.shape) {
            LiquidGlassStyle.Shape.Oval -> path.addOval(rect, Path.Direction.CW)
            LiquidGlassStyle.Shape.Capsule -> {
                val r = min(w, h) / 2f
                path.addRoundRect(rect, r, r, Path.Direction.CW)
            }
            LiquidGlassStyle.Shape.RoundRect ->
                path.addRoundRect(rect, style.cornerRadiusPx, style.cornerRadiusPx, Path.Direction.CW)
        }
        stroke.color = style.appearance.stroke
        val i = style.appearance.rimIntensity
        val rc = style.appearance.rimColor
        rim.strokeWidth = 1.5f * resources.displayMetrics.density
        rim.color = Color.argb(
            (0x90 * i).toInt().coerceIn(0, 255),
            Color.red(rc), Color.green(rc), Color.blue(rc)
        )
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (width == 0 || height == 0) return
        canvas.drawPath(path, rim)
        canvas.drawPath(path, stroke)
    }
}
