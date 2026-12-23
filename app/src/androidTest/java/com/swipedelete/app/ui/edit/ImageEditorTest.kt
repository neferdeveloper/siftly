package com.swipedelete.app.ui.edit

import android.app.Activity
import android.content.ContentUris
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import android.util.Base64
import android.view.View
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.swipedelete.app.R
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class ImageEditorTest {
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val resolver = context.contentResolver
    private val fixtures = mutableListOf<Uri>()

    @After fun cleanupFixtures() { fixtures.forEach { resolver.delete(it, null, null) } }

    private fun image(width: Int = 317, height: Int = 211, mime: String = "image/png"): Uri {
        val extension = when (mime) { "image/gif" -> "gif"; "image/jpeg" -> "jpg"; else -> "png" }
        val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "siftly_editor_test_${System.nanoTime()}.$extension")
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/SiftlyEditorTests/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }))
        fixtures += uri
        requireNotNull(resolver.openOutputStream(uri)).use { output ->
            if (mime == "image/gif") {
                output.write(Base64.decode("R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7", Base64.DEFAULT))
            } else {
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(Color.rgb(65, 135, 205))
                check(bitmap.compress(if (mime == "image/png") Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 100, output))
                bitmap.recycle()
            }
        }
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        return uri
    }

    private fun dimensions(uri: Uri): Pair<Int, Int> {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, options) }
        return options.outWidth to options.outHeight
    }

    private fun overwriteInEditor(uri: Uri) {
        ActivityScenario.launchActivityForResult<EditMediaActivity>(
            EditMediaActivity.newIntent(context, uri, ContentUris.parseId(uri))
        ).use { scenario ->
            awaitCondition {
                var ready = false
                scenario.onActivity { ready = it.findViewById<OneUiCropView>(R.id.crop_view).exportCropped() != null }
                ready
            }
            onView(withId(R.id.btn_save_bar)).perform(click())
            awaitCondition {
                try { onView(withId(R.id.option_overwrite)).check(matches(isDisplayed())); true }
                catch (_: androidx.test.espresso.NoMatchingViewException) { false }
            }
            onView(withId(R.id.option_overwrite)).perform(click())
            awaitCondition { scenario.state == Lifecycle.State.DESTROYED }
            assertEquals(Activity.RESULT_OK, scenario.result.resultCode)
            assertEquals(uri.toString(), scenario.result.resultData?.getStringExtra(EditMediaActivity.RESULT_UPDATED_URI))
            assertTrue(scenario.result.resultData?.getBooleanExtra("overwrite", false) == true)
        }
    }

    @Test fun annotationsFollowThePhotoThroughResizeRotationAndFullResolutionExport() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val layer = DrawingCanvasView(context)
            layer.layout(0, 0, 400, 600)
            layer.setImageSize(200, 100)
            layer.strokeColor = Color.BLUE
            fun touch(action: Int, x: Float) {
                val event = android.view.MotionEvent.obtain(0, 0, action, x, 250f, 0)
                assertTrue(layer.onTouchEvent(event))
                event.recycle()
            }
            touch(android.view.MotionEvent.ACTION_DOWN, 100f)
            touch(android.view.MotionEvent.ACTION_UP, 300f)
            layer.layout(0, 0, 600, 400)
            layer.transformStrokes(android.graphics.Matrix().apply {
                setRotate(90f)
                postTranslate(100f, 0f)
            })
            layer.setImageSize(100, 200)
            val result = Bitmap.createBitmap(200, 400, Bitmap.Config.ARGB_8888)
            layer.render(android.graphics.Canvas(result), android.graphics.Matrix().apply { setScale(2f, 2f) })
            assertEquals(Color.BLUE, result.getPixel(150, 200))
            assertEquals(Color.TRANSPARENT, result.getPixel(50, 200))
            layer.undo()
            assertFalse(layer.hasDrawing())
            result.recycle()
        }
    }

    @Test fun initialFrameIncludesEveryPixelForAllAspectRatios() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            for ((width, height) in listOf(317 to 211, 211 to 317, 4097 to 301, 600 to 5)) {
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                val crop = OneUiCropView(context)
                crop.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY))
                crop.layout(0, 0, 1080, 2400)
                crop.setImageBitmap(bitmap)
                val exported = requireNotNull(crop.exportCropped())
                assertEquals("Full width for $width x $height", width, exported.width)
                assertEquals("Full height for $width x $height", height, exported.height)
                assertSame(bitmap, exported)
                bitmap.recycle()
            }
        }
    }

    @Test fun rotatingStartsWithFullRotatedFrame() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val source = Bitmap.createBitmap(317, 211, Bitmap.Config.ARGB_8888)
            val crop = OneUiCropView(context)
            crop.layout(0, 0, 1080, 2400)
            crop.setImageBitmap(source)
            crop.rotateClockwise()
            val result = requireNotNull(crop.exportCropped())
            assertEquals(211, result.width)
            assertEquals(317, result.height)
            source.recycle()
            result.recycle()
        }
    }

    @Test fun preparingOverwriteDoesNotTouchOriginal() {
        val uri = image()
        fun digest() = resolver.openInputStream(uri)!!.use { MessageDigest.getInstance("SHA-256").digest(it.readBytes()) }
        val before = digest()
        val replacement = Bitmap.createBitmap(50, 30, Bitmap.Config.ARGB_8888)
        val prepared = EditedImageWriter(context).prepare(uri, replacement)
        try { assertArrayEquals(before, digest()); assertTrue(prepared.file.length() > 0) }
        finally { prepared.file.delete(); replacement.recycle() }
    }

    @Test fun pngOverwritesSameUriWithoutImplicitCropping() {
        val uri = image()
        overwriteInEditor(uri)
        assertEquals(317 to 211, dimensions(uri))
        assertEquals("image/png", resolver.getType(uri))
    }

    @Test fun largeImageCanOverwriteAtOriginalResolution() {
        val uri = image(4201, 401, "image/jpeg")
        overwriteInEditor(uri)
        assertEquals(4201 to 401, dimensions(uri))
        assertEquals("image/jpeg", resolver.getType(uri))
    }

    @Test fun unsupportedEncodingOverwritesSameUriWithMatchingJpegMetadata() {
        val uri = image(mime = "image/gif")
        overwriteInEditor(uri)
        assertEquals(1 to 1, dimensions(uri))
        assertEquals("image/jpeg", resolver.getType(uri))
        resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)!!.use {
            assertTrue(it.moveToFirst()); assertTrue(it.getString(0).endsWith(".jpg"))
        }
    }

    private fun awaitCondition(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        while (System.nanoTime() < deadline) {
            if (condition()) return
            Thread.sleep(50)
        }
        assertTrue("Editor completed before timeout", condition())
    }
}
