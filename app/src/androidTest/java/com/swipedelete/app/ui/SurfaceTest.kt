package com.swipedelete.app.ui

import android.content.Context
import android.graphics.Outline
import android.graphics.Rect
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.swipedelete.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class SurfaceTest {
    private val context = ContextThemeWrapper(
        ApplicationProvider.getApplicationContext<Context>(), R.style.Theme_SwipeDelete
    )

    @Test fun swipeButtonsStayInsideTheirSlots() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val root = LayoutInflater.from(context).inflate(R.layout.fragment_swipe, null) as ViewGroup
            val buttons = listOf(R.id.btn_delete, R.id.btn_share, R.id.btn_tag, R.id.btn_favorite,
                R.id.btn_add_to_album, R.id.btn_edit, R.id.btn_keep)
            val density = context.resources.displayMetrics.density
            for (widthDp in listOf(320, 360, 412, 600, 360)) {
                val width = (widthDp * density).roundToInt()
                val height = (800 * density).roundToInt()
                root.measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
                )
                root.layout(0, 0, width, height)
                val rects = buttons.map {
                    val view = root.findViewById<View>(it)
                    val bounds = Rect(0, 0, view.width, view.height)
                    root.offsetDescendantRectToMyCoords(view, bounds)
                    assertTrue("$widthDp dp: $bounds", bounds.left >= 0 && bounds.right <= width && !bounds.isEmpty)
                    bounds
                }
                for ((a, b) in rects.zipWithNext()) assertTrue("$widthDp dp: $a / $b", !Rect.intersects(a, b))
            }
        }
    }

    @Test fun sheetsUseOneRoundedSurfaceInsideInsets() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val inset = context.resources.getDimensionPixelSize(R.dimen.sheet_inset)
            val radius = context.resources.getDimension(R.dimen.radius_sheet)
            for (layout in listOf(R.layout.bottom_sheet_add_to_album, R.layout.bottom_sheet_save_choice,
                R.layout.bottom_sheet_share, R.layout.dialog_tag_input, R.layout.dialog_trash_item_detail,
                R.layout.sheet_scene_scan)) {
                val dialog = BottomSheetDialog(context)
                val content = LayoutInflater.from(context).inflate(layout, null)
                dialog.setContentView(content)
                val host = content.parent as View
                assertEquals(inset, host.paddingLeft)
                assertEquals(inset, host.paddingRight)
                assertEquals(inset, host.paddingBottom)
                val outline = Outline()
                content.background.setBounds(0, 0, 900, 600)
                content.background.getOutline(outline)
                assertEquals(radius, outline.radius, 1f)
                dialog.dismiss()
            }
        }
    }
}
