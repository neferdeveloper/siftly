package com.swipedelete.app.ui.widget

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.util.AttributeSet
import android.view.View
import android.view.ViewOutlineProvider
import androidx.appcompat.widget.AppCompatImageButton
import kotlin.math.min

class CircleImageButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : AppCompatImageButton(context, attrs, defStyleAttr) {

    private var wrappingRipple = false

    init {
        scaleType = ScaleType.CENTER_INSIDE
        cropToPadding = true
        stateListAnimator = null
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val size = min(view.width, view.height).coerceAtLeast(0)
                val left = (view.width - size) / 2
                val top = (view.height - size) / 2
                outline.setOval(left, top, left + size, top + size)
            }
        }
        clipToOutline = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            outlineSpotShadowColor = Color.TRANSPARENT
            outlineAmbientShadowColor = Color.TRANSPARENT
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        invalidateOutline()
    }

    override fun setBackgroundDrawable(background: Drawable?) {
        if (wrappingRipple || background is RippleDrawable || background == null) {
            super.setBackgroundDrawable(background)
            return
        }
        wrappingRipple = true
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.WHITE)
        }
        super.setBackgroundDrawable(
            RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), background, mask)
        )
        wrappingRipple = false
    }
}
