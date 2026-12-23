package com.swipedelete.app.data.search

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import com.swipedelete.app.R
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swipedelete.app.data.model.MediaItem
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class SceneScannerTest {
    @Ignore("Depoda fotoğraf dağıtılmıyor; elle denemek için bir grup fotoğrafı ekleyin.")
    @Test fun detectsGroupSceneWithoutCaption() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val uri = Uri.parse("android.resource://${context.packageName}/${R.drawable.bg_hero_mixed}")
        val item = MediaItem(2, uri, "IMG_002.png", "image/png", 1, 0, 0, "", 640, 360)
        val hints = SceneScanner(context).use { it.scan(item) }
        assertTrue("Expected a group scene, got ${hints.scene}",
            hints.scene.contains("arkadaslar") || hints.scene.contains("kalabalik"))
    }

    @Test fun readsCaptionFromNamelessImageOffline() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File.createTempFile("frame", ".png", context.cacheDir)
        try {
            val bitmap = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.BLACK)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 58f; color = Color.WHITE }
            canvas.drawText("Iron Man", 80f, 110f, paint)
            canvas.drawText("İsmail Kartal", 80f, 220f, paint)
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            val item = MediaItem(1, Uri.fromFile(file), file.name, "image/png", file.length(), 0, 0, "", 640, 360)
            val hints = SceneScanner(context).use { it.scan(item) }
            assertTrue(hints.caption.contains("ironman"))
            assertTrue(hints.caption.contains("kartal"))
        } finally {
            file.delete()
        }
    }
}
