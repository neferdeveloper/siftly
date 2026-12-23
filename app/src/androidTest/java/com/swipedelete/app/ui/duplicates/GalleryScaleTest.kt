package com.swipedelete.app.ui.duplicates

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swipedelete.app.data.model.MediaItem
import java.io.File
import java.util.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GalleryScaleTest {
    private fun photo(id: Long) = MediaItem(id, Uri.parse("content://siftly.test/$id"), "$id.jpg",
        "image/jpeg", 1024, 1, 10, "GalleryTest", 900, 1600)

    @Test fun deletedMembersStayRemovedWhenTheScannerPublishesAgain() {
        val results = DuplicateResults()
        fun update(vararg ids: Long) {
            results.merge(mapOf(ids.first() to duplicateGroup(ids.map(::photo), true, emptySet())))
        }
        update(1, 2)
        update(4, 5)
        results.snapshot()[0].selectedIds.add(1)
        results.snapshot()[1].selectedIds.add(5)
        results.delete(listOf(photo(1)))
        assertEquals(setOf(5L), results.snapshot().single().selectedIds)
        update(1, 2)
        assertEquals(1, results.snapshot().size)
        update(1, 2, 3)
        update(4, 5, 6)
        assertEquals(listOf(4L, 5L, 6L), results.snapshot().first().items.map { it.id })
        assertEquals(setOf(5L), results.snapshot().first().selectedIds)
        assertEquals(listOf(2L, 3L), results.snapshot().last().items.map { it.id })
        results.delete(listOf(photo(5)))
        assertTrue(results.snapshot().all { it.selectedIds.isEmpty() })
        assertEquals(setOf(2L, 3L, 4L, 6L), results.snapshot().flatMap { it.items }.map { it.id }.toSet())
    }

    @Test fun photoAndVideoStaySeparateEvenWithIdenticalCachedHashesAndFrames() = runBlocking {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val dir = File(base.cacheDir, "type-test-${System.nanoTime()}").also { check(it.mkdir()) }
        val context = object : ContextWrapper(base) {
            override fun getCacheDir() = dir
            override fun getNoBackupFilesDir() = File(dir, "persistent").apply { mkdirs() }
        }
        try {
            fun video(id: Long) = photo(id).copy(displayName = "$id.mp4", mimeType = "video/mp4", duration = 5000)
            val rows = listOf(photo(1), photo(2), video(3), video(4),
                video(5).copy(displayName = "wrong.jpg"), photo(6).copy(displayName = "wrong.mp4"),
                photo(7).copy(uri = Uri.parse("content://media/external/video/media/7")))
            val frame = DuplicateRules.Sample(0, 0, IntArray(64))
            DuplicateCache(context).use { db ->
                for (item in rows) db.stage(item, Signature("same", List(if (item.isVideo) 4 else 1) { frame }, item.duration))
                db.commit()
            }
            val groups = mutableMapOf<Long, DuplicateGroup>()
            var scanned = 0
            DuplicateScanner(context, emptySet()).scan(rows) {
                groups.putAll(it.changes)
                scanned = it.scanned
            }
            assertEquals(rows.size, scanned)
            assertEquals(setOf(setOf(1L, 2L), setOf(3L, 4L)), groups.values.map { group -> group.items.map { it.id }.toSet() }.toSet())
            assertTrue(groups.values.all { it.exact })
        } finally { dir.deleteRecursively() }
        Unit
    }

    @Test fun shortAndExtendedVideosMatchAtEitherEnd() = runBlocking {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val dir = File(base.cacheDir, "trim-test-${System.nanoTime()}").also { check(it.mkdir()) }
        val context = object : ContextWrapper(base) {
            override fun getCacheDir() = dir
            override fun getNoBackupFilesDir() = File(dir, "persistent").apply { mkdirs() }
        }
        try {
            // Synthetic moving pattern at 10 fps. The same 110 frames start at
            // frame 10 in intro.mp4 and at frame 0 in outro.mp4.
            val assets = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().context.assets
            fun clip(name: String, id: Long, duration: Long): MediaItem {
                val file = File(dir, "$name.mp4")
                assets.open("trim/${file.name}").use { input -> file.outputStream().use { input.copyTo(it) } }
                return photo(id).copy(uri = Uri.fromFile(file), displayName = file.name, mimeType = "video/mp4",
                    size = file.length(), duration = duration, width = 96, height = 96)
            }
            val short = clip("short", 1, 11_000)
            for (long in listOf(clip("intro", 2, 12_000), clip("outro", 3, 12_000))) {
                val groups = mutableMapOf<Long, DuplicateGroup>()
                DuplicateScanner(context, emptySet()).scan(listOf(short, long)) { groups.putAll(it.changes) }
                assertEquals(long.displayName, 1, groups.size)
                val group = groups.values.single()
                assertFalse(group.exact)
                assertEquals(listOf(long, short), group.items)
                assertEquals(listOf(short.id), group.extras)
            }
            val variants = List(8) { i ->
                val file = File(dir, "remux-$i.mp4")
                File(dir, "short.mp4").copyTo(file)
                file.appendBytes(ByteArray(i + 1))
                short.copy(id = 100L + i, uri = Uri.fromFile(file), displayName = file.name, size = file.length())
            }
            val found = mutableMapOf<Long, DuplicateGroup>()
            DuplicateScanner(context, emptySet()).scan(variants) { found.putAll(it.changes) }
            assertEquals(8, found.values.single().items.size)
            assertFalse(found.values.single().exact)
        } finally { dir.deleteRecursively() }
        Unit
    }

    @Test fun interruptedScanRestoresCommittedGroupAndMergesRemainingCopies() = runBlocking {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val dir = File(base.cacheDir, "resume-${System.nanoTime()}").apply { mkdirs() }
        val ctx = object : ContextWrapper(base) {
            override fun getCacheDir() = dir
            override fun getNoBackupFilesDir() = File(dir, "persistent").apply { mkdirs() }
        }
        try {
            val bitmap = android.graphics.Bitmap.createBitmap(24, 24, android.graphics.Bitmap.Config.ARGB_8888)
            val rows = List(6) { n ->
                val f = File(dir, "$n.jpg")
                f.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
                photo(n.toLong()).copy(uri = Uri.fromFile(f), size = f.length())
            }
            bitmap.recycle()
            try {
                DuplicateScanner(ctx, emptySet()).scan(rows) {
                    if (it.changes.isNotEmpty()) throw kotlinx.coroutines.CancellationException("user left")
                }
                fail("Expected cancellation")
            } catch (_: kotlinx.coroutines.CancellationException) { }
            val checkpoint = DuplicateCache(ctx).use { it.snapshot(rows, emptySet()) }
            assertEquals(2, checkpoint.indexed)
            assertEquals(2, checkpoint.groups.values.single().items.size)
            val found = mutableMapOf<Long, DuplicateGroup>()
            DuplicateScanner(ctx, emptySet()).scan(rows) {
                assertEquals(2, it.known)
                found.putAll(it.changes)
            }
            assertEquals(6, found.values.single().items.size)
            assertTrue(found.values.single().exact)
            assertEquals(6, DuplicateCache(ctx).use { it.snapshot(rows, emptySet()).indexed })
        } finally { dir.deleteRecursively() }
        Unit
    }

    @Test fun cachedGalleryHasConsistentTotalsAndNoLostGroups() = runBlocking {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val dir = File(base.cacheDir, "scan-test-${System.nanoTime()}").also { check(it.mkdir()) }
        val context = object : ContextWrapper(base) {
            override fun getCacheDir() = dir
            override fun getNoBackupFilesDir() = File(dir, "persistent").apply { mkdirs() }
        }
        try {
            val rows = List(10_212) { i ->
                MediaItem(i.toLong(), Uri.parse("content://siftly.test/$i"), "$i.jpg", "image/jpeg",
                    10000L + i / 2, 1, 10, "GalleryTest", 900, 1600)
            }
            DuplicateCache(context).use { db ->
                for (item in rows) {
                    val seed = item.id / 2
                    val random = Random(seed)
                    val sample = DuplicateRules.Sample(random.nextLong(), random.nextLong(), IntArray(64) { random.nextInt() })
                    db.stage(item, Signature("fixture-$seed", listOf(sample)))
                }
                db.commit()
            }
            val start = SystemClock.elapsedRealtime()
            var n = 0
            var first = -1
            val found = mutableMapOf<Long, DuplicateGroup>()
            DuplicateScanner(context, emptySet()).scan(rows) { part ->
                assertEquals(rows.size, part.total)
                assertTrue(part.scanned in n..rows.size)
                if (part.changes.isNotEmpty() && first < 0) first = part.scanned
                found.putAll(part.changes)
                n = part.scanned
            }
            android.util.Log.i("SiftlyScale", "elapsedMs=${SystemClock.elapsedRealtime()-start} n=$n groups=${found.size} first=$first")
            assertEquals(rows.size, n)
            assertTrue(first in 2 until n)
            assertEquals(5106, found.size)
            assertTrue(found.values.all { it.items.size == 2 && it.exact })
            assertEquals(rows.size, found.values.flatMap { it.items }.map { it.id }.toSet().size)
            val warm = SystemClock.elapsedRealtime()
            val updates = mutableListOf<ScanUpdate>()
            DuplicateScanner(context, setOf(1L)).scan(rows.reversed()) { updates.add(it) }
            android.util.Log.i("SiftlyScale", "restoredMs=${SystemClock.elapsedRealtime()-warm} updates=${updates.size}")
            val restored = updates.single()
            assertEquals(rows.size, restored.reused)
            assertEquals(5106, restored.changes.size)
            assertEquals(1L, restored.changes.values.single { g -> g.items.any { it.id == 1L } }.items.first().id)
            // Changing a leader must not let its former cluster absorb a different file with the same ID.
            val changed = rows.first().copy(generation = 1, size = 10001)
            DuplicateCache(context).use { db ->
                db.stage(changed, Signature("fixture-1", listOf(DuplicateRules.Sample(11L, 44L, IntArray(64)))))
                db.commit()
            }
            val partial = mutableMapOf<Long, DuplicateGroup>()
            val subset = listOf(changed) + rows.subList(1, 6)
            DuplicateScanner(context, emptySet()).scan(subset) { partial.putAll(it.changes) }
            assertEquals(setOf(setOf(0L,2L,3L), setOf(4L,5L)), partial.values.map { g -> g.items.map { it.id }.toSet() }.toSet())
            DuplicateCache(context).use { db ->
                val saved = db.snapshot(subset, emptySet())
                assertEquals(6, saved.indexed)
                assertEquals(2, saved.groups.size)
                assertTrue(saved.groups.values.none { g -> g.items.any { it.id == 1L } })
            }
        } finally { dir.deleteRecursively() }
        Unit
    }
}
