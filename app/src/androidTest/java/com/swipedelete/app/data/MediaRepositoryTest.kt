package com.swipedelete.app.data

import android.content.ContentValues
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.pressBack
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import com.swipedelete.app.R
import com.swipedelete.app.ui.main.MainActivity
import com.swipedelete.app.data.db.AppDatabase
import com.swipedelete.app.data.model.SkippedItem
import com.swipedelete.app.data.model.TrashItem
import com.swipedelete.app.data.repository.MediaRepository
import com.swipedelete.app.ui.trash.TrashViewModel
import kotlinx.coroutines.runBlocking
import org.hamcrest.Matchers.allOf
import org.hamcrest.Matchers.not
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class MediaRepositoryTest {
    private val application = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val db = AppDatabase.getInstance(application)
    private val repo = MediaRepository(application)
    private val resolver = application.contentResolver
    private val created = mutableListOf<Uri>()
    private val testIds = mutableListOf<Long>()

    @Before fun grantMediaPermissions() {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        listOf("READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO").forEach {
            automation.executeShellCommand("pm grant ${application.packageName} android.permission.$it").close()
        }
    }

    @After fun removeOnlyTestFixtures() = runBlocking {
        testIds.forEach { db.trashDao().deleteById(it); db.skippedDao().deleteById(it) }
        created.forEach { resolver.delete(it, null, null) }
    }

    private fun trash(uri: Uri, old: Boolean = false): TrashItem {
        val id = if (uri.authority == MediaStore.AUTHORITY) android.content.ContentUris.parseId(uri) else -System.nanoTime()
        testIds += id
        return TrashItem(id, uri.toString(), "Siftly test", "image/jpeg", 1, "SiftlyTests", 16, 16, 0,
            if (old) System.currentTimeMillis() - 100L * 86_400_000 else System.currentTimeMillis())
    }

    private fun image(): Uri {
        val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "siftly_test_${System.nanoTime()}.jpg")
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/SiftlyTests/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }))
        created += uri
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        requireNotNull(resolver.openOutputStream(uri)).use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
        bitmap.recycle()
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        return uri
    }

    @Test fun failedDeletePreservesTrashRecord() = runBlocking {
        val item = trash(Uri.parse("content://invalid.siftly.test/images/1"))
        db.trashDao().insert(item)
        assertEquals(MediaRepository.DeleteResult.Error, repo.permanentlyDelete(item))
        assertNotNull(db.trashDao().getById(item.mediaId))
    }

    @Test fun expiredTrashRemainsUntilApproval() = runBlocking {
        val item = trash(Uri.parse("content://invalid.siftly.test/images/2"), old = true)
        db.trashDao().insert(item)
        assertTrue(repo.expiredTrash().any { it.mediaId == item.mediaId })
        assertNotNull(db.trashDao().getById(item.mediaId))
    }

    @Test fun cancellingSystemRequestPreservesFileAndRecord() {
        val uri = image()
        val item = trash(uri)
        runBlocking { db.trashDao().insert(item) }
        val requested = CountDownLatch(1)
        lateinit var model: TrashViewModel
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            model = TrashViewModel(application)
            model.deleteMultiple(listOf(item), onNeedsPermission = { requested.countDown() })
        }
        assertTrue("System delete request was created", requested.await(10, TimeUnit.SECONDS))
        InstrumentationRegistry.getInstrumentation().runOnMainSync { model.completePendingDelete(false) }
        runBlocking { assertNotNull(db.trashDao().getById(item.mediaId)) }
        resolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null)!!.use { assertTrue(it.moveToFirst()) }
    }

    @Test fun dateRangeUsesDateAddedAndRejectsOutsideRange() = runBlocking {
        val uri = image()
        val id = android.content.ContentUris.parseId(uri)
        val date = resolver.query(uri, arrayOf(MediaStore.MediaColumns.DATE_ADDED), null, null, null)!!.use {
            check(it.moveToFirst()); it.getLong(0) * 1000
        }
        assertTrue(repo.loadMedia(fromDate = date, toDate = date + 999).any { it.id == id })
        assertFalse(repo.loadMedia(fromDate = date + 1000, toDate = date + 2000).any { it.id == id })
    }

    @Test fun expiredSkippedItemReturnsToAlbum() = runBlocking {
        val uri = image()
        val id = android.content.ContentUris.parseId(uri)
        testIds += id
        db.skippedDao().insert(SkippedItem(id, System.currentTimeMillis() - 3L * 86_400_000, 1))
        assertTrue(repo.loadMediaForAlbum("SiftlyTests").any { it.id == id })
        assertNull(db.skippedDao().getById(id))
    }

    @Test fun searchIncludesSkippedButExcludesTrash() = runBlocking {
        val uri = image()
        val id = android.content.ContentUris.parseId(uri)
        testIds += id
        val media = repo.loadMedia().first { it.id == id }
        repo.skipItem(media)
        assertFalse(repo.loadMedia().any { it.id == id })
        assertTrue(repo.loadMedia(includeSkipped = true).any { it.id == id })
        db.trashDao().insert(trash(uri))
        assertFalse(repo.loadMedia(includeSkipped = true).any { it.id == id })
    }

    @Test fun settingsTabSurvivesActivityRecreation() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            onView(withId(R.id.nav_settings)).perform(click())
            onView(allOf(withText(R.string.settings_title), not(withId(R.id.nav_label_settings)))).check(matches(isDisplayed()))
            scenario.recreate()
            onView(allOf(withText(R.string.settings_title), not(withId(R.id.nav_label_settings)))).check(matches(isDisplayed()))
        }
    }

    @Test fun systemBackFromAlbumsReturnsToHome() {
        ActivityScenario.launch(MainActivity::class.java).use {
            onView(withId(R.id.card_albums)).perform(click())
            onView(withId(R.id.rv_albums)).check(matches(isDisplayed()))
            pressBack()
            onView(withText(R.string.home_headline)).check(matches(isDisplayed()))
        }
    }

    @Test fun swipeToTrashAndUndoRestoresCard() {
        val uri = image()
        val id = android.content.ContentUris.parseId(uri)
        testIds += id
        ActivityScenario.launch(MainActivity::class.java).use {
            onView(withId(R.id.nav_swipe)).perform(click())
            awaitCondition { onView(withId(R.id.swipe_card)).check(matches(isDisplayed())); true }
            onView(withId(R.id.btn_delete)).perform(click())
            awaitCondition { runBlocking { db.trashDao().getById(id) != null } }
            onView(withId(R.id.btn_nav_undo)).perform(click())
            awaitCondition { runBlocking { db.trashDao().getById(id) == null } }
            onView(withId(R.id.swipe_card)).check(matches(isDisplayed()))
        }
    }

    private fun awaitCondition(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (System.nanoTime() < deadline) {
            try { if (condition()) return } catch (_: AssertionError) { }
            Thread.sleep(50)
        }
        assertTrue("Condition completed before timeout", condition())
    }
}
