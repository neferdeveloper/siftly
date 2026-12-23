package com.swipedelete.app.ui.widget

import android.content.Context
import android.graphics.drawable.InsetDrawable
import android.util.AttributeSet
import android.widget.LinearLayout
import androidx.core.view.children
import com.swipedelete.app.R
import kotlin.math.roundToInt

/** Fit the tools between the two fixed actions, keeping each icon and its rim circular. */
class SwipeToolsRow(context: Context, attrs: AttributeSet) : LinearLayout(context, attrs) {
    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
    private var lastSlot = -1

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val slot = minOf(dp(50), MeasureSpec.getSize(widthMeasureSpec) / children.count { it.visibility != GONE }.coerceAtLeast(1))
        if (slot != lastSlot) {
            lastSlot = slot
            val rim = (slot - dp(5)).coerceAtLeast(0)
            val dx = (slot - rim) / 2
            val dy = (dp(50) - rim) / 2
            val iconPadding = ((slot - dp(22)) / 2).coerceAtLeast(0)
            children.forEach { button ->
                button.layoutParams.width = slot
                button.layoutParams.height = dp(50)
                button.background = InsetDrawable(context.getDrawable(R.drawable.bg_glass_circle), dx, dy, dx, dy)
                button.setPadding(iconPadding, dp(14), iconPadding, dp(14))
            }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}
