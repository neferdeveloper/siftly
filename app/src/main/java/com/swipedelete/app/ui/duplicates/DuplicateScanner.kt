package com.swipedelete.app.ui.duplicates

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.SystemClock
import android.webkit.MimeTypeMap
import com.swipedelete.app.data.model.MediaItem
import com.swipedelete.app.ui.duplicates.DuplicateRules.Sample
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal data class ScanUpdate(val scanned: Int, val total: Int, val changes: Map<Long, DuplicateGroup>, val reused: Int, val known: Int = reused)

internal class DuplicateScanner(private val ctx: Context, private val favorites: Set<Long>) {
    private companion object {
        const val MAX_TRACK_BYTES = 12L * 1024 * 1024
    }

    private class Cluster(val id: Long) {
        val members = mutableListOf<MediaItem>()
        val variants = mutableListOf<Signature>()
        val representatives = mutableListOf<MediaItem>()
        var lastProbe = -1
    }

    private data class ExactKey(val video: Boolean, val size: Long, val digest: String)

    // Workers only read files. One collector owns all mutable indices and emits immutable snapshots.
    suspend fun scan(items: List<MediaItem>, publish: suspend (ScanUpdate) -> Unit) = withContext(Dispatchers.IO) {
        val photos = HashMap<Int, MutableList<Cluster>>()
        val videos = HashMap<Long, MutableList<Cluster>>()
        val byDigest = hashMapOf<ExactKey, Cluster>()
        val dirty = linkedMapOf<Long, Cluster>()
        val restored = hashMapOf<Long, Cluster>()
        val memberships = hashMapOf<Long, Long>()
        var known = 0
        var done = 0
        var reused = 0
        var last = 0L
        var first = true
        suspend fun flush(force: Boolean = false) {
            val now = SystemClock.elapsedRealtime()
            if (!force && now - last < 140 && !(first && dirty.isNotEmpty())) return
            if (dirty.isNotEmpty()) first = false
            val delta = dirty.mapValues { (_, group) ->
                val only = group.variants.singleOrNull()
                duplicateGroup(group.members, only?.digest != null, favorites)
            }
            dirty.clear()
            last = now
            publish(ScanUpdate(done, items.size, delta, reused, known))
        }

        val lowRam = ctx.getSystemService(android.app.ActivityManager::class.java).isLowRamDevice
        val workers = if (lowRam || Build.VERSION.SDK_INT < 27) 1
            else (Runtime.getRuntime().availableProcessors() - 1).coerceIn(2, 4)
        val videoDecoders = Semaphore(minOf(workers, 2))
        suspend fun complete(item: MediaItem, sig: Signature): Signature {
            if (sig.frames.size != 2) return sig
            return videoDecoders.withPermit { video(item, sig.digest, sig.duration, sig.frames) } ?: sig
        }

        // Only seek again if a matching end suggests a trim and comparing
        // relative positions failed. Both interior frames must align to that end.
        suspend fun matchesVideo(a: MediaItem, sa: Signature, b: MediaItem, sb: Signature): Boolean {
            if (DuplicateRules.similarVideo(sa.frames, sb.frames, sa.duration, sb.duration)) return true
            if (sa.duration == sb.duration || sa.frames.size != 4 || sb.frames.size != 4 ||
                !DuplicateRules.nearDuration(sa.duration, sb.duration)) return false
            val (longer, shorter) = if (sa.duration > sb.duration) sa to sb else sb to sa
            val source = if (sa.duration > sb.duration) a else b
            for (edge in 0..1) {
                if (!DuplicateRules.similar(longer.frames[edge], shorter.frames[edge])) continue
                val offset = if (edge == 0) 0L else longer.duration - shorter.duration
                val aligned = videoDecoders.withPermit {
                    video(source, null, shorter.duration, longer.frames.take(2), offsetMs = offset)
                } ?: continue
                if ((2..3).all { DuplicateRules.similar(aligned.frames[it], shorter.frames[it]) }) return true
            }
            return false
        }

        suspend fun accept(batch: Batch, cache: DuplicateCache, prior: Long? = null): Signature {
            val item = batch.item
            var sig = batch.signature
            val digestKey = sig.digest?.let { ExactKey(item.isVideo, item.size, it) }
            val exact = digestKey?.let(byDigest::get)
            val cluster = exact ?: prior?.let(restored::get) ?: if (sig.frames.isEmpty()) Cluster(item.id) else {
                val second = sig.duration / 1500
                val bands = if (item.isVideo) IntArray(0) else DuplicateRules.bands(sig.frames.first().edges)
                val candidates = if (item.isVideo)
                    (second-1..second+1).asSequence().flatMap { videos[it].orEmpty() }
                else bands.asSequence().flatMap { photos[it].orEmpty() }
                var match: Cluster? = null
                // Completed groups have already passed every pairwise check, including
                // expensive trim alignment. Only compare files outside that snapshot.
                if (prior == null) for (candidate in candidates) {
                    // A photo can hit seven bands. Avoid building a HashSet for every file.
                    if (candidate.lastProbe == done) continue
                    candidate.lastProbe = done
                    if (item.isVideo) {
                        val firstSig = candidate.variants.first()
                        if (!DuplicateRules.possibleVideo(sig.frames, firstSig.frames, sig.duration, firstSig.duration)) continue
                        sig = complete(item, sig)
                        if (sig.frames.size != 4) break
                        if (firstSig.frames.size == 2) {
                            // A partial cluster can only contain byte-identical copies.
                            val full = complete(candidate.members.first(), firstSig)
                            if (full.frames.size != 4) continue
                            candidate.variants[0] = full
                            candidate.members.forEach { cache.stage(it, full) }
                        }
                    }
                    if (candidate.variants.indices.all { i ->
                            val other = candidate.variants[i]
                            if (item.isVideo) matchesVideo(item, sig, candidate.representatives[i], other)
                            else DuplicateRules.similar(sig.frames.first(), other.frames.first())
                        }) {
                        match = candidate
                        break
                    }
                }
                match ?: Cluster(item.id).also { created ->
                    if (item.isVideo) videos.getOrPut(second) { mutableListOf() }.add(created)
                    else for (band in bands) photos.getOrPut(band) { mutableListOf() }.add(created)
                }
            }
            if (prior != null) restored[prior] = cluster
            memberships[item.id] = cluster.id
            cluster.members.add(item)
            if (exact == null) {
                cluster.variants.add(sig)
                if (item.isVideo) cluster.representatives.add(item)
                if (digestKey != null) byDigest[digestKey] = cluster
            } else if (cluster.variants.size == 1) sig = cluster.variants.first()
            if (cluster.members.size > 1) dirty[cluster.id] = cluster
            done++
            return sig
        }

        DuplicateCache(ctx).use { cache ->
            val snapshot = cache.snapshot(items, favorites)
            if (snapshot.indexed == items.size) {
                publish(ScanUpdate(items.size, items.size, snapshot.groups, items.size))
                return@withContext
            }
            val valid = items.filter { consistentType(it) }
            done = items.size - valid.size
            val saved = cache.load(valid)
            known = saved.size
            // Resolve only the missing metadata. A single broken clip must not force
            // frame extraction for every otherwise unique video in the gallery.
            val missing = hashMapOf<Long, Long>()
            for (item in valid) {
                ensureActive()
                if (item.isVideo && item.duration <= 0) {
                    missing[item.id] = saved[item.id]?.duration?.takeIf { it > 0 } ?: readDuration(item)
                }
            }
            fun duration(item: MediaItem) = missing[item.id] ?: item.duration
            val times = valid.filter { it.isVideo }.map(::duration).filter { it > 0 }.sorted()
            fun needsFrames(item: MediaItem): Boolean {
                val ms = duration(item)
                if (ms <= 0) return false
                val pos = times.binarySearch(ms)
                return (pos > 0 && DuplicateRules.nearDuration(times[pos-1], ms)) ||
                    (pos >= 0 && pos < times.lastIndex && DuplicateRules.nearDuration(ms, times[pos+1]))
            }

            val buckets = valid.groupBy { it.isVideo to (it.size.takeIf { size -> size > 0 } ?: -it.id) }
                .values.sortedBy { group ->
                    when {
                        group.size > 1 -> 0
                        group.first().id in saved -> 1
                        group.first().isImage -> 2
                        else -> 3
                    }
                }
            val results = Channel<Batch>(8)
            // If there is already a plausible match, finish all four frames while
            // the retriever is open. Otherwise defer the last two seeks.
            val probes = mutableMapOf<Long, MutableList<Signature>>()
            fun remember(probe: Signature): Boolean = synchronized(probes) {
                val key = probe.duration / 1500
                val possible = (key-1..key+1).any { slot ->
                    probes[slot]?.any { DuplicateRules.possibleVideo(probe.frames, it.frames, probe.duration, it.duration) } == true
                }
                probes.getOrPut(key) { mutableListOf() }.add(probe)
                possible
            }
            // Replay saved signatures before opening new files. Formerly unique files
            // may now need their first byte digest or video probes.
            val photoJobs = mutableListOf<Pair<Boolean, List<MediaItem>>>()
            val videoJobs = mutableListOf<Pair<Boolean, List<MediaItem>>>()
            val resume = mutableListOf<Batch>()
            val cachedCopies = hashMapOf<ExactKey, Signature>()
            for (bucket in buckets) {
                val needDigest = bucket.size > 1
                val pending = bucket.filter { item ->
                    ensureActive()
                    val old = saved[item.id]
                    if (old == null || (needDigest && old.digest == null) ||
                        (old.frames.isEmpty() && (item.isImage || needsFrames(item)))) {
                        true
                    } else {
                        if (item.isVideo && old.frames.isNotEmpty()) {
                            // Seed without running the same video comparisons twice.
                            probes.getOrPut(old.duration / 1500) { mutableListOf() }.add(old)
                        }
                        val prior = cache.previous[item.id]
                        if (prior == null) resume.add(Batch(item, old))
                        else {
                            accept(Batch(item, old), cache, prior)
                            reused++
                        }
                        false
                    }
                }
                if (pending.isNotEmpty()) {
                    if (needDigest) for (item in bucket) {
                        val sig = saved[item.id] ?: continue
                        if (sig.digest != null && sig.frames.isNotEmpty()) {
                            cachedCopies[ExactKey(item.isVideo, item.size, sig.digest)] = sig
                        }
                    }
                    val jobs = if (pending.first().isVideo) videoJobs else photoJobs
                    jobs.add(needDigest to pending)
                }
            }
            // Only checkpoint complete clusters. A formerly unique file might still
            // be queued for additional probes, so don't reassign its old key early.
            val canCheckpoint = cache.previous.keys.all { it in memberships }
            var lastSave = SystemClock.elapsedRealtime()
            fun saveProgress() {
                if (!canCheckpoint) return
                val now = SystemClock.elapsedRealtime()
                if (now - lastSave < 2000) return
                cache.checkpoint(memberships)
                lastSave = now
            }
            if (reused > 0) flush(true)
            // Unfinished scans and 1.8 upgrades already have signatures, but no membership yet.
            for (batch in resume) {
                ensureActive()
                val actual = accept(batch, cache)
                if (actual.frames.size > batch.signature.frames.size) cache.stage(batch.item, actual)
                reused++
                saveProgress()
                flush()
            }
            if (resume.isNotEmpty()) flush(true)
            // Small re-exports can have different file sizes but exactly the same
            // encoded video. Share visual samples only, never the file digest.
            val repeatedLengths = videoJobs.asSequence().flatMap { it.second }
                .filter { it.size in 1..MAX_TRACK_BYTES }
                .groupingBy(::duration).eachCount().filterValues { it > 1 }.keys
            val decoded = ConcurrentHashMap<String, Signature>()
            // Start costly video work alongside images instead of leaving all
            // frame seeks to the tail. Other workers can help once photos finish.
            val photoIndex = AtomicInteger()
            val videoIndex = AtomicInteger()
            fun nextPhoto() = photoJobs.getOrNull(photoIndex.getAndIncrement())
            fun nextVideo() = videoJobs.getOrNull(videoIndex.getAndIncrement())
            launch {
                coroutineScope {
                    repeat(workers) { worker ->
                        launch {
                            val buffer by lazy { ByteBuffer.allocateDirect(512 * 1024) }
                            while (isActive) {
                                val job = if (worker == 0 && workers > 1) nextVideo() ?: nextPhoto()
                                    else nextPhoto() ?: nextVideo()
                                val (needDigest, group) = job ?: break
                                val seen = hashMapOf<String, Signature>()
                                for (item in group) {
                                    ensureActive()
                                    val old = saved[item.id]
                                    val sha = old?.digest ?: if (needDigest) digest(ctx, item) else null
                                    val identical = sha?.let {
                                        seen[it] ?: cachedCopies[ExactKey(item.isVideo, item.size, it)]
                                    }
                                    val sig = when {
                                        identical != null -> identical
                                        old != null && old.frames.isNotEmpty() -> old.copy(digest = sha).also { if (item.isVideo) remember(it) }
                                        item.isImage -> Signature(sha, listOfNotNull(photo(item)))
                                        needsFrames(item) -> videoDecoders.withPermit {
                                            val ms = duration(item)
                                            val track = if (Build.VERSION.SDK_INT >= 28 && ms in repeatedLengths &&
                                                item.size in 1..MAX_TRACK_BYTES) trackKey(item, ms, buffer) else null
                                            val prior = track?.let(decoded::get)
                                            if (prior != null) prior.copy(digest = sha)
                                            else {
                                                val fresh = video(item, sha, ms, checkProbe = ::remember) ?: Signature(sha)
                                                if (track != null && fresh.frames.size == 4) decoded[track] = fresh
                                                fresh
                                            }
                                        }
                                        else -> Signature(sha, duration = duration(item))
                                    }
                                    if (sha != null) seen[sha] = sig
                                    results.send(Batch(item, sig))
                                }
                            }
                        }
                    }
                }
                results.close()
            }
            var finished = false
            try {
                for (batch in results) {
                    ensureActive()
                    val actual = accept(batch, cache)
                    val prev = saved[batch.item.id]
                    if (prev != null) reused++
                    if (prev == null || prev.digest != actual.digest || prev.frames.size != actual.frames.size ||
                        prev.duration != actual.duration)
                        cache.stage(batch.item, actual)
                    saveProgress()
                    flush()
                }
                finished = true
            } finally {
                if (finished || canCheckpoint) cache.checkpoint(memberships) else cache.commit()
            }
            flush(true)
        }
    }

    private class Batch(val item: MediaItem, val signature: Signature)

    @androidx.annotation.RequiresApi(28)
    private suspend fun trackKey(item: MediaItem, duration: Long, buffer: ByteBuffer): String? {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(ctx, item.uri, null)
            val index = (0 until extractor.trackCount).singleOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            } ?: return null
            val format = extractor.getTrackFormat(index)
            val md = MessageDigest.getInstance("SHA-256")
            val rotation = if (format.containsKey(MediaFormat.KEY_ROTATION)) format.getInteger(MediaFormat.KEY_ROTATION) else 0
            md.update("$duration|${item.width}x${item.height}|$rotation|${format.getString(MediaFormat.KEY_MIME)}".toByteArray())
            for (i in 0..2) format.getByteBuffer("csd-$i")?.let { md.update(it.duplicate()) }
            extractor.selectTrack(index)
            val header = ByteBuffer.allocate(12)
            var samples = 0
            while (extractor.sampleTime >= 0) {
                currentCoroutineContext().ensureActive()
                val length = extractor.sampleSize
                if (length <= 0 || length > buffer.capacity()) return null
                buffer.clear()
                if (extractor.readSampleData(buffer, 0).toLong() != length) return null
                header.clear()
                header.putLong(extractor.sampleTime).putInt(length.toInt())
                md.update(header.array())
                buffer.position(0)
                buffer.limit(length.toInt())
                md.update(buffer)
                samples++
                if (!extractor.advance()) break
            }
            if (samples < 4) null else android.util.Base64.encodeToString(md.digest(), android.util.Base64.NO_WRAP)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { null }
        finally { extractor.release() }
    }

    // Do not make deletion suggestions for contradictory MediaStore rows.
    private fun consistentType(item: MediaItem): Boolean {
        if (!item.isImage && !item.isVideo) return false
        if (item.isImage && item.duration > 0) return false
        if (item.uri.authority == "media") {
            when (item.uri.pathSegments.getOrNull(1)) {
                "images" -> if (!item.isImage) return false
                "video" -> if (!item.isVideo) return false
            }
        }
        val extension = item.displayName.substringAfterLast('.', "").lowercase()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: return true
        return !(item.isVideo && mime.startsWith("image/") || item.isImage && mime.startsWith("video/"))
    }

    private fun readDuration(item: MediaItem): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(ctx, item.uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) { 0L }
        finally { try { retriever.release() } catch (_: Exception) {} }
    }

    private fun photo(item: MediaItem): Sample? = try {
        // The platform applies EXIF during decode. Avoid three content provider opens per image.
        val bmp = if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, item.uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSampleSize(sampleSize(info.size.width, info.size.height))
            }
        } else legacyPhoto(item)
        bmp?.let { try { sampleFrame(it) } finally { it.recycle() } }
    } catch (_: Exception) { null }

    private fun sampleSize(w: Int, h: Int): Int {
        var n = 1
        while (maxOf(w, h) / n > 160) n *= 2
        return n
    }

    private fun legacyPhoto(item: MediaItem): Bitmap? {
        return ctx.contentResolver.openFileDescriptor(item.uri, "r")?.use { descriptor ->
            val fd = descriptor.fileDescriptor
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFileDescriptor(fd, null, options)
            options.inSampleSize = sampleSize(options.outWidth, options.outHeight)
            options.inJustDecodeBounds = false
            val orientation = runCatching { ExifInterface(fd).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }.getOrDefault(1)
            val image = BitmapFactory.decodeFileDescriptor(fd, null, options) ?: return null
            val matrix = Matrix()
            when (orientation) {
                6 -> matrix.postRotate(90f)
                3 -> matrix.postRotate(180f)
                8 -> matrix.postRotate(270f)
                2 -> matrix.preScale(-1f, 1f)
                else -> return image
            }
            Bitmap.createBitmap(image, 0, 0, image.width, image.height, matrix, true).also {
                if (it !== image) image.recycle()
            }
        }
    }

    private fun sampleFrame(upright: Bitmap): DuplicateRules.Sample {
        // Average areas instead of isolated bilinear samples. Interior texture
        // otherwise moves in and out of each sample during JPEG resizing.
        val scaled = Bitmap.createScaledBitmap(upright, 72, 64, true)
        val raw = IntArray(72 * 64)
        scaled.getPixels(raw, 0, 72, 0, 0, 72, 64)
        if (scaled !== upright) scaled.recycle()
        fun average(cols: Int): IntArray {
            val w = 72 / cols
            val n = w * 8
            return IntArray(cols * 8) { i ->
                val start = i / cols * 8 * 72 + i % cols * w
                var r = 0
                var g = 0
                var b = 0
                for (y in 0 until 8) for (x in 0 until w) {
                    val c = raw[start + y * 72 + x]
                    r += (c ushr 16) and 255
                    g += (c ushr 8) and 255
                    b += c and 255
                }
                ((r / n) shl 16) or ((g / n) shl 8) or (b / n)
            }
        }
        val pixels = average(8)
        return DuplicateRules.Sample(DuplicateRules.differenceHash(average(9), 9, 8),
            DuplicateRules.averageHash(pixels, 8, 8), pixels)
    }

    private suspend fun video(
        item: MediaItem, sha: String?, duration: Long, initial: List<Sample> = emptyList(),
        checkProbe: (Signature) -> Boolean = { true }, offsetMs: Long = 0L
    ): Signature? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(ctx, item.uri)
            val frames = initial.toMutableList()
            val points = DuplicateRules.videoTimesUs(duration)
            for (i in initial.size until points.size) {
                currentCoroutineContext().ensureActive()
                val time = points[i] + offsetMs * 1000
                val frame = if (Build.VERSION.SDK_INT >= 27) {
                    retriever.getScaledFrameAtTime(time, MediaMetadataRetriever.OPTION_CLOSEST, 128, 128)
                } else retriever.getFrameAtTime(time, MediaMetadataRetriever.OPTION_CLOSEST)
                if (frame == null) return null
                try { frames.add(sampleFrame(frame)) } finally { frame.recycle() }
                if (frames.size == 2) {
                    val probe = Signature(sha, frames.toList(), duration)
                    if (!checkProbe(probe)) return probe
                }
            }
            Signature(sha, frames, duration)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { null }
        finally { try { retriever.release() } catch (_: Exception) {} }
    }

    private suspend fun digest(ctx: android.content.Context, item: MediaItem): String? {
        return try {
            val md = MessageDigest.getInstance("SHA-256")
            val input = ctx.contentResolver.openInputStream(item.uri) ?: return null
            input.use { stream ->
                val buffer = ByteArray(65536) // 64KB chunks
                var length = 0L
                var read: Int
                while (stream.read(buffer).also { read = it } != -1) {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    md.update(buffer, 0, read)
                    length += read
                }
                if (length <= 0 || length != item.size) return null
            }
            android.util.Base64.encodeToString(md.digest(), android.util.Base64.NO_WRAP)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (_: Exception) {
            null
        }
    }

}

internal fun duplicateGroup(items: List<MediaItem>, exact: Boolean, favorites: Set<Long>): DuplicateGroup {
    val ordered = items.sortedWith(compareByDescending<MediaItem> { it.id in favorites }
        .thenByDescending { it.duration }.thenByDescending { it.width.toLong() * it.height }
        .thenByDescending { it.size }.thenBy { it.dateAdded })
    return DuplicateGroup(ordered, exact = exact, favorites = favorites)
}
