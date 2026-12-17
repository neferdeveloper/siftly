package com.swipedelete.app.utils

import android.graphics.Outline
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.OvershootInterpolator
import eightbitlab.com.blurview.BlurTarget
import eightbitlab.com.blurview.BlurView
import kotlin.math.min

/**
 * Native stand-in for Flutter `liquid_glass_renderer`:
 * backdrop blur + ghost rim + press squash (0.96).
 */
object LiquidGlass {

    /** ~80px visual blur (BlurView default scale 4 × radius 20). */
    const val RADIUS_NAV = 20f

    fun attach(
        blurView: BlurView,
        target: BlurTarget,
        radius: Float = RADIUS_NAV,
        windowBackground: Drawable? = null
    ) {
        val controller = blurView.setupWith(target).setBlurRadius(radius)
        if (windowBackground != null) {
            controller.setFrameClearDrawable(windowBackground)
        }
        blurView.outlineProvider = ViewOutlineProvider.BACKGROUND
        blurView.clipToOutline = true
    }

    fun clipCircle(view: View) {
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val size = min(view.width, view.height).coerceAtLeast(0)
                val left = (view.width - size) / 2
                val top = (view.height - size) / 2
                outline.setOval(left, top, left + size, top + size)
            }
        }
        view.clipToOutline = true
        view.invalidateOutline()
    }

    fun clipCircleButtons(root: View) {
        if (root is com.swipedelete.app.ui.widget.CircleImageButton) {
            clipCircle(root)
        }
        if (root is android.view.ViewGroup) {
            for (i in 0 until root.childCount) clipCircleButtons(root.getChildAt(i))
        }
    }

    fun press(view: View, onClick: () -> Unit) {
        view.setOnClickListener {
            view.animate()
                .scaleX(0.96f).scaleY(0.96f)
                .setDuration(80)
                .withEndAction {
                    view.animate()
                        .scaleX(1f).scaleY(1f)
                        .setDuration(180)
                        .setInterpolator(OvershootInterpolator(1.6f))
                        .start()
                    onClick()
                }
                .start()
        }
    }
}
