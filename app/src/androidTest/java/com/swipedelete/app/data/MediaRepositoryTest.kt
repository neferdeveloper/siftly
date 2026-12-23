package com.swipedelete.app.data

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.provider.MediaStore
import android.widget.ImageView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.pressBack
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.isEnabled
import androidx.test.espresso.matcher.ViewMatchers.isSelected
import androidx.test.espresso.matcher.ViewMatchers.withContentDescription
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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
        var name = "Siftly test"
        var size = 1L
        if (uri.authority == MediaStore.AUTHORITY) {
            resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE), null, null, null)!!.use {
                check(it.moveToFirst()); name = it.getString(0); size = it.getLong(1)
            }
        }
        return TrashItem(id, uri.toString(), name, "image/jpeg", size, "SiftlyTests", 16, 16, 0,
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
        val item = trash(image(), old = true)
        db.trashDao().insert(item)
        assertTrue(repo.expiredTrash().any { it.mediaId == item.mediaId })
        assertNotNull(db.trashDao().getById(item.mediaId))
    }

    @Test fun reusedIdNeverTargetsAnotherPhoto() = runBlocking {
        val uri = image()
        val row = trash(uri, old = true).copy(displayName = "photo_from_old_phone.jpg", size = 123_456)
        db.trashDao().insert(row)
        // The direct delete path must refuse even before the trash was refreshed.
        assertEquals(MediaRepository.DeleteResult.Error, repo.permanentlyDelete(row))
        assertFalse(repo.expiredTrash().any { it.mediaId == row.mediaId })
        assertFalse(repo.getTrashFlow().first().any { it.mediaId == row.mediaId })
        assertTrue("Unrelated photo is back in the feed", repo.loadMedia().any { it.id == row.mediaId })
        resolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null)!!.use { assertTrue(it.moveToFirst()) }
    }

    @Test fun fileRemovedElsewhereLeavesCountsAndTrash() = runBlocking {
        val uri = image()
        val row = trash(uri)
        db.trashDao().insert(row)
        repo.reconcileTrash()
        val before = repo.getTrashCountFlow().first()
        assertTrue(repo.getTrashFlow().first().any { it.mediaId == row.mediaId })
        resolver.delete(uri, null, null)
        created -= uri
        repo.reconcileTrash()
        assertEquals(before - 1, repo.getTrashCountFlow().first())
        assertFalse(repo.getTrashFlow().first().any { it.mediaId == row.mediaId })
        assertTrue(requireNotNull(db.trashDao().getById(row.mediaId)).missing)
    }

    @Test fun trashFollowsFileToItsNewId() = runBlocking {
        val uri = image()
        val id = android.content.ContentUris.parseId(uri)
        testIds += id
        repo.recordSwipe(repo.loadMedia().first { it.id == id }, true)
        val saved = requireNotNull(db.trashDao().getById(id))
        assertNotNull(saved.fileKey)
        val oldId = 9_000_000_000L + id
        testIds += oldId
        db.trashDao().deleteById(id)
        db.trashDao().insert(saved.copy(mediaId = oldId, uri = "content://media/external/images/media/$oldId", missing = true))
        repo.reconcileTrash()
        assertNull(db.trashDao().getById(oldId))
        val moved = requireNotNull(db.trashDao().getById(id))
        assertEquals(id, android.content.ContentUris.parseId(Uri.parse(moved.uri)))
        assertFalse(moved.missing)
        assertEquals(saved.trashedAt, moved.trashedAt)
        assertFalse(repo.loadMedia().any { it.id == id })
    }

    @Test fun olderTrashRowGetsAKey() = runBlocking {
        val row = trash(image())
        db.trashDao().insert(row)
        repo.reconcileTrash()
        val saved = requireNotNull(db.trashDao().getById(row.mediaId))
        assertNotNull(saved.fileKey)
        assertFalse(saved.missing)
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

    @Test fun favoriteFilterKeepsItsIndicatorAfterRecreation() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            onView(withId(R.id.nav_swipe)).perform(click())
            val filter = onView(withId(R.id.btn_hide_favorites))
            filter.check(matches(allOf(not(isSelected()), withContentDescription(R.string.hide_favorites))))
            filter.perform(click())
            filter.check(matches(allOf(isSelected(), withContentDescription(R.string.show_favorites))))
            scenario.recreate()
            onView(withId(R.id.btn_hide_favorites))
                .check(matches(allOf(isSelected(), withContentDescription(R.string.show_favorites))))
                .perform(click())
                .check(matches(allOf(not(isSelected()), withContentDescription(R.string.hide_favorites))))
        }
    }

    @Test fun trashCheckboxAndSelectionButtonAgree() {
        val row = trash(image())
        runBlocking { db.trashDao().insert(row) }
        ActivityScenario.launch(MainActivity::class.java).use {
            onView(withId(R.id.nav_trash)).perform(click())
            val select = onView(withId(R.id.btn_select_mode))
            awaitCondition { select.check(matches(isEnabled())); true }
            select.perform(click()).check(matches(withContentDescription(R.string.cancel)))
            onView(withId(R.id.btn_cancel_select)).check(matches(withText(R.string.cancel)))
            onView(withId(R.id.checkbox)).perform(click())
            select.check(matches(allOf(not(isSelected()), withContentDescription(R.string.trash_select_items))))
            onView(withId(R.id.selection_bar)).check(matches(not(isDisplayed())))
        }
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
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            onView(withId(R.id.nav_swipe)).perform(click())
            awaitCondition { onView(withId(R.id.swipe_card)).check(matches(isDisplayed())); true }
            fun awaitPreview() = awaitCondition {
                var loaded = false
                scenario.onActivity { activity ->
                    val backdrop = activity.findViewById<ImageView>(R.id.swipe_backdrop)
                    val preview = (backdrop.drawable as? BitmapDrawable)?.bitmap
                    loaded = backdrop.isShown && preview != null && maxOf(preview.width, preview.height) <= 208
                }
                loaded
            }
            awaitPreview()
            onView(withId(R.id.btn_delete)).perform(click())
            awaitCondition { runBlocking { db.trashDao().getById(id) != null } }
            // Persistence starts immediately. Undo becomes available once the card has left the screen.
            awaitCondition {
                onView(withId(R.id.btn_nav_undo)).check(matches(isDisplayed()))
                true
            }
            onView(withId(R.id.btn_nav_undo)).perform(click())
            awaitCondition { runBlocking { db.trashDao().getById(id) == null } }
            onView(withId(R.id.swipe_card)).check(matches(isDisplayed()))
            awaitPreview()
        }
    }

    @Test fun oldSkipGetsAStableKeyAndSurvivesReindex() = runBlocking {
        val uri = image()
        val id = android.content.ContentUris.parseId(uri)
        val other = -System.nanoTime()
        testIds.addAll(listOf(id, other))
        db.skippedDao().insert(SkippedItem(id))
        val before = repo.gallerySummary()
        val saved = requireNotNull(db.skippedDao().getById(id))
        assertNotNull(saved.fileKey)
        db.skippedDao().deleteById(id)
        db.skippedDao().insert(saved.copy(mediaId = other))
        assertTrue(repo.loadMedia(includeSkipped = true).any { it.id == id })
        assertFalse(repo.loadMedia().any { it.id == id })
        assertFalse(repo.loadMediaForAlbum("SiftlyTests").any { it.id == id })
        assertEquals(before.photos, repo.gallerySummary().photos)
    }

    @Test fun acceptedSwipePersistsWhenCallerIsCancelled() = runBlocking {
        val uri = image()
        val id = android.content.ContentUris.parseId(uri)
        testIds += id
        val item = repo.loadMedia().first { it.id == id }
        val operation = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            repo.recordSwipe(item, false)
        }
        operation.cancel()
        operation.join()
        assertFalse(repo.loadMedia().any { it.id == id })
        repo.unskipItem(id)
        assertTrue(repo.loadMedia().any { it.id == id })
    }

    @Test fun duplicateScanIsManualAndSurvivesSwitchingToSwipe() {
        val ids = List(3) { android.content.ContentUris.parseId(image()) }
        testIds.addAll(ids)
        repeat(2) {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val manager = activity.supportFragmentManager
                    manager.beginTransaction().replace(R.id.fragment_container,
                        com.swipedelete.app.ui.duplicates.DuplicateFinderFragment()).addToBackStack("duplicates").commit()
                    manager.executePendingTransactions()
                    val model = androidx.lifecycle.ViewModelProvider(activity)[com.swipedelete.app.ui.duplicates.DuplicateScanViewModel::class.java]
                    assertEquals(com.swipedelete.app.ui.duplicates.ScanPhase.IDLE, model.progress.value!!.phase)
                    activity.findViewById<android.view.View>(R.id.btn_analyze).performClick()
                    assertTrue(model.progress.value!!.running)
                    activity.navigateToTab(1)
                    manager.executePendingTransactions()
                    val bar = activity.findViewById<android.view.View>(R.id.duplicate_scan_bar)
                    assertEquals(android.view.View.VISIBLE, bar.visibility)
                    bar.performClick()
                    manager.executePendingTransactions()
                    assertEquals(android.view.View.GONE, bar.visibility)
                    assertTrue(model.progress.value!!.running)
                }
                awaitCondition {
                    var finished = false
                    scenario.onActivity { activity ->
                        val model = androidx.lifecycle.ViewModelProvider(activity)[com.swipedelete.app.ui.duplicates.DuplicateScanViewModel::class.java]
                        finished = model.progress.value!!.phase == com.swipedelete.app.ui.duplicates.ScanPhase.FINISHED &&
                            model.groups.value!!.any { group -> group.items.map { it.id }.containsAll(ids) }
                    }
                    finished
                }
                onView(withId(R.id.btn_rescan)).check(matches(isDisplayed()))
            }
        }
    }

    @Test fun duplicateScanPublishesEarlyAndInvalidatesChangedEntries() = runBlocking {
        val ids = List(4) { android.content.ContentUris.parseId(image()) }
        testIds.addAll(ids)
        val images = repo.loadMedia().filter { it.id in ids }
        assertEquals(4, images.size)
        val scanner = com.swipedelete.app.ui.duplicates.DuplicateScanner(application, setOf(ids.first()))
        val updates = arrayListOf<com.swipedelete.app.ui.duplicates.ScanUpdate>()
        scanner.scan(images) { updates.add(it) }
        assertEquals(4, updates.last().scanned)
        assertTrue(updates.any { it.scanned < 4 && it.changes.isNotEmpty() })
        assertTrue(updates.zipWithNext().all { (a,b) -> b.scanned >= a.scanned })
        val group = updates.flatMap { it.changes.values }.last()
        assertTrue(group.items.map { it.id }.containsAll(ids))
        assertTrue(group.exact)
        val secondRun = arrayListOf<com.swipedelete.app.ui.duplicates.ScanUpdate>()
        scanner.scan(images) { secondRun.add(it) }
        assertEquals(ids.toSet(), secondRun.flatMap { it.changes.values }.last().items.map { it.id }.toSet())
        assertEquals(4, secondRun.last().reused)
        val newId = android.content.ContentUris.parseId(image())
        testIds += newId
        val added = repo.loadMedia().first { it.id == newId }
        val merged = mutableMapOf<Long, com.swipedelete.app.ui.duplicates.DuplicateGroup>()
        scanner.scan(listOf(added) + images) {
            if (it.scanned == 5) assertEquals(4, it.reused)
            merged.putAll(it.changes)
        }
        assertEquals((ids + newId).toSet(), merged.values.single().items.map { it.id }.toSet())
        assertFalse(group.extras.contains(ids.first()))
        com.swipedelete.app.ui.duplicates.DuplicateCache(application).use { cache ->
            val cached = cache.load(images)
            assertEquals(4, cached.size)
            assertEquals(1, cached.values.first().frames.size)
            assertEquals(3, cache.load(images.drop(1)+images.first().copy(generation = images.first().generation+1)).size)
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
