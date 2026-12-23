package com.swipedelete.app.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.swipedelete.app.R
import com.swipedelete.app.SwipeDeleteApplication
import com.swipedelete.app.data.model.MediaItem
import com.swipedelete.app.ui.duplicates.DuplicateGroupAdapter
import com.swipedelete.app.ui.duplicates.duplicateGroup
import com.swipedelete.app.ui.widget.SwipeFeedbackView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class SurfaceTest {
    private val app = ApplicationProvider.getApplicationContext<SwipeDeleteApplication>()
    // Match the activity's AppCompat mode even when the device has a different theme.
    private val context = ContextThemeWrapper(app, R.style.Theme_SwipeDelete).apply {
        applyOverrideConfiguration(Configuration().apply {
            uiMode = if (app.oneUi) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        })
    }

    @Test fun swipeBackdropIsFixedAndDimmedBehindTheCard() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            for (layout in listOf(R.layout.fragment_swipe, R.layout.fragment_meme_swipe)) {
                val root = LayoutInflater.from(context).inflate(layout, null)
                val parent = root.findViewById<ViewGroup>(R.id.card_container)
                val backdrop = root.findViewById<View>(R.id.swipe_backdrop)
                val card = root.findViewById<View>(R.id.swipe_card)
                assertTrue(backdrop.parent === parent && parent.indexOfChild(backdrop) < parent.indexOfChild(card))
                assertTrue(!backdrop.isClickable && !backdrop.isFocusable)
                val tint = (backdrop.foreground as ColorDrawable).color
                assertEquals(Color.BLACK, tint or Color.BLACK)
                assertTrue(Color.alpha(tint) in 64..115)
                card.translationX = 330f
                card.rotation = 12f
                assertEquals(0f, backdrop.translationX)
                assertEquals(0f, backdrop.rotation)
            }
        }
    }

    @Test fun swipeFeedbackFollowsTheActiveEdgeAndResets() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val root = LayoutInflater.from(context).inflate(R.layout.fragment_swipe, null)
            val feedback = root.findViewById<SwipeFeedbackView>(R.id.swipe_feedback)
            assertTrue(!feedback.isClickable && !feedback.isFocusable)
            assertEquals(0f, feedback.alpha)
            feedback.layout(0, 0, 800, 1400)
            val bitmap = Bitmap.createBitmap(800, 1400, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            for (sign in listOf(-1, 1, -1)) {
                feedback.showDrag(sign * 50f, 100f)
                assertEquals(.5f, feedback.alpha)
                feedback.showDrag(sign * 120f, 100f)
                assertEquals(1f, feedback.alpha)
                bitmap.eraseColor(Color.TRANSPARENT)
                feedback.draw(canvas)
                val edge = if (sign < 0) 0 else 799
                val pixel = bitmap.getPixel(edge, 700)
                assertTrue(Color.alpha(pixel) > Color.alpha(bitmap.getPixel(400, 700)))
                assertEquals(0, Color.alpha(bitmap.getPixel(799 - edge, 700)))
                assertEquals(0, Color.alpha(bitmap.getPixel(edge, 40)))
                assertEquals(0, Color.alpha(bitmap.getPixel(edge, 1360)))
                assertEquals(sign > 0, Color.green(pixel) > Color.red(pixel))
            }
            feedback.fade()
            feedback.reset()
            assertEquals(0f, feedback.alpha)
            bitmap.recycle()
        }
    }

    @Test fun favoriteHeartsFollowRecycledThumbnailsAndBulkSelectionSkipsThem() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val items = (1L..3L).map {
                MediaItem(it, Uri.parse("android.resource://${context.packageName}/${R.drawable.ic_favorite}"),
                    "item$it.mp4", "video/mp4", 1000L, 1, 1, "Test", 720, 1280)
            }
            val group = duplicateGroup(items, true, setOf(2L, 3L))
            val adapter = DuplicateGroupAdapter(listOf(group), {}, {})
            val row = adapter.onCreateViewHolder(FrameLayout(context), 0)
            adapter.onBindViewHolder(row, 0)
            row.tvSelectAll.performClick()
            assertEquals(setOf(1L), group.selectedIds)
            val holder = row.thumbs.onCreateViewHolder(row.strip, 0)
            val heart = holder.itemView.findViewById<View>(R.id.duplicate_favorite)
            for (position in listOf(0, 1, 2, 0)) {
                row.thumbs.onBindViewHolder(holder, position)
                val favorite = group.items[position].id != 1L
                assertEquals(favorite, heart.visibility == View.VISIBLE)
                assertEquals(favorite, holder.itemView.contentDescription.contains("Favori"))
                assertEquals(!favorite, holder.itemView.findViewById<View>(R.id.iv_check).visibility == View.VISIBLE)
            }
            holder.itemView.performClick()
            row.thumbs.onBindViewHolder(holder, 0, mutableListOf("decision"))
            assertEquals(View.VISIBLE, heart.visibility)
            assertEquals(View.VISIBLE, holder.itemView.findViewById<View>(R.id.iv_check).visibility)
            row.thumbs.onBindViewHolder(holder, 1)
            holder.itemView.performClick()
            assertTrue(group.fullySelected)
            assertEquals(3000L, group.selectedSavings)
            row.tvSelectAll.performClick()
            assertTrue(group.selectedIds.isEmpty())
            row.selectEveryCopy.performClick()
            assertEquals(setOf(1L, 2L, 3L), group.selectedIds)
            assertEquals(3, com.swipedelete.app.ui.duplicates.DuplicateRules.itemsToDelete(group.items, group.selectedIds).size)
        }
    }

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
                val content = LayoutInflater.from(dialog.context).inflate(layout, null)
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
