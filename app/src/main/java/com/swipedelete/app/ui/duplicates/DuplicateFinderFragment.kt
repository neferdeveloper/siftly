package com.swipedelete.app.ui.duplicates

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.swipedelete.app.R
import com.swipedelete.app.data.model.MediaItem
import com.swipedelete.app.data.repository.MediaRepository
import com.swipedelete.app.ui.preview.MediaPreviewDialog
import com.swipedelete.app.utils.FileSizeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import java.security.MessageDigest

class DuplicateFinderFragment : Fragment() {

    private data class Finger(val item: MediaItem, val hash: Long, val aux: Long)

    private lateinit var repo: MediaRepository
    private lateinit var adapter: DuplicateGroupAdapter
    private lateinit var deleteRequestLauncher: ActivityResultLauncher<IntentSenderRequest>

    private var pendingDeleteGroup: DuplicateGroup? = null
    private var pendingDeleteItems: List<MediaItem> = emptyList()
    private var pendingBatch = false
    private var allGroups: MutableList<DuplicateGroup> = mutableListOf()
    private var isAnalyzing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        deleteRequestLauncher = registerForActivityResult(
            ActivityResultContracts.StartIntentSenderForResult()
        ) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val deleted = pendingDeleteItems
                if (pendingBatch) {
                    applyBatchDeletion(deleted)
                } else {
                    val group = pendingDeleteGroup
                    if (group != null && deleted.isNotEmpty()) applyDeletionToGroup(group, deleted)
                }
            }
            pendingDeleteGroup = null
            pendingDeleteItems = emptyList()
            pendingBatch = false
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_duplicate_finder, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        repo = MediaRepository(requireContext())

        view.findViewById<View>(R.id.btn_back).setOnClickListener {
            parentFragmentManager.popBackStack()
        }
        com.swipedelete.app.utils.LiquidGlass.clipCircleButtons(view)

        val rv = view.findViewById<RecyclerView>(R.id.rv_duplicates)
        val progress = view.findViewById<ProgressBar>(R.id.progress)
        val emptyState = view.findViewById<View>(R.id.empty_state)
        val tvSummary = view.findViewById<TextView>(R.id.tv_summary)
        val tvProgressDetail = view.findViewById<TextView>(R.id.tv_progress_detail)
        val btnAnalyze = view.findViewById<View>(R.id.btn_analyze)
        val btnDelete = view.findViewById<TextView>(R.id.btn_delete_selected)

        adapter = DuplicateGroupAdapter(
            groups = allGroups,
            onPreview = { item ->
                if (!isAdded) return@DuplicateGroupAdapter
                MediaPreviewDialog.newInstance(item.uri, item.displayName, item.isVideo)
                    .show(childFragmentManager, "dup_preview")
            },
            onSelectionChanged = { refreshSummary() }
        )
        rv.layoutManager = LinearLayoutManager(requireContext())
        rv.adapter = adapter

        tvSummary.setText(R.string.duplicate_scan_idle)
        tvProgressDetail.visibility = View.GONE
        progress.visibility = View.GONE
        btnAnalyze.visibility = View.VISIBLE
        emptyState.visibility = View.GONE
        rv.visibility = View.GONE
        btnDelete.visibility = View.GONE

        btnAnalyze.setOnClickListener {
            if (!isAnalyzing) startAnalysis(rv, progress, emptyState, tvSummary, tvProgressDetail, btnAnalyze)
        }
        btnDelete.setOnClickListener { deleteSelectedAcrossGroups() }
    }

    private fun startAnalysis(
        rv: RecyclerView,
        progress: ProgressBar,
        emptyState: View,
        tvSummary: TextView,
        tvProgressDetail: TextView,
        btnAnalyze: View
    ) {
        if (isAnalyzing) return
        isAnalyzing = true

        allGroups.clear()
        adapter.notifyDataSetChanged()
        rv.visibility = View.GONE
        emptyState.visibility = View.GONE
        btnAnalyze.visibility = View.GONE
        progress.isIndeterminate = false
        progress.max = 1000
        progress.progress = 0
        progress.visibility = View.VISIBLE
        tvSummary.text = "Galeri taranıyor…"
        tvProgressDetail.visibility = View.VISIBLE
        tvProgressDetail.text = "0 / …"
        view?.findViewById<View>(R.id.summary_card)?.visibility = View.GONE

        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val allMedia = repo.loadMedia()
                if (!isAdded) return@launch
                tvProgressDetail.text = "0 / ${allMedia.size}"
                progress.max = allMedia.size.coerceAtLeast(1)

                val groups = findDuplicatesByHash(allMedia) { scanned, total ->
                    withContext(Dispatchers.Main) {
                        if (isAdded) showScanProgress(progress, tvProgressDetail, scanned, total)
                    }
                }

                // Hash işi bitti: spinner'ı hemen kapat, listeyi bekleme.
                finishScanUi(progress, tvProgressDetail, btnAnalyze, emptyState, rv, groups)
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled } catch (e: Exception) {
                if (isAdded) {
                    progress.visibility = View.GONE
                    tvProgressDetail.visibility = View.GONE
                    btnAnalyze.visibility = View.VISIBLE
                    tvSummary.text = "Tarama başarısız"
                    Toast.makeText(requireContext(), "Hata: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            } finally {
                isAnalyzing = false
            }
        }
    }

    /** Tarama bitene kadar üstte "142 / 860" sayacı ve dolan çubuk. */
    private fun showScanProgress(progress: ProgressBar, detail: TextView, scanned: Int, total: Int) {
        val safeTotal = total.coerceAtLeast(1)
        progress.visibility = View.VISIBLE
        progress.isIndeterminate = false
        progress.max = safeTotal
        progress.progress = scanned.coerceIn(0, safeTotal)
        detail.visibility = View.VISIBLE
        detail.text = "$scanned / $total"
    }

    /** Bulunan grupları anında listeye basar. Sayaç tarama bitene kadar durur. */
    private fun publishGroups(found: List<DuplicateGroup>) {
        if (!isAdded) return
        val root = view ?: return
        val rv = root.findViewById<RecyclerView>(R.id.rv_duplicates)
        val emptyState = root.findViewById<View>(R.id.empty_state)
        val btnAnalyze = root.findViewById<View>(R.id.btn_analyze)
        val merged = mergeInDiscoveryOrder(allGroups.toList(), found)
        allGroups.clear()
        allGroups.addAll(merged)
        adapter.notifyDataSetChanged()
        btnAnalyze.visibility = View.GONE
        if (allGroups.isEmpty()) {
            emptyState.visibility = View.VISIBLE
            rv.visibility = View.GONE
        } else {
            emptyState.visibility = View.GONE
            rv.visibility = View.VISIBLE
        }
        refreshSummary()
    }

    /** İlk bulunan grup üstte kalır. Aynı küme büyürse yeri ve seçimi korunur. */
    private fun mergeInDiscoveryOrder(
        previous: List<DuplicateGroup>,
        found: List<DuplicateGroup>
    ): List<DuplicateGroup> {
        val used = mutableSetOf<Int>()
        val ordered = mutableListOf<DuplicateGroup>()
        for (old in previous) {
            val oldIds = old.items.map { it.id }.toSet()
            val match = found.indexOfFirst { incoming -> incoming.items.any { it.id in oldIds } }
            if (match < 0 || match in used) continue
            used.add(match)
            val incoming = found[match]
            val selected = old.selectedIds
                .filter { id -> incoming.items.any { it.id == id } }
                .toMutableSet()
            ordered.add(incoming.copy(selectedIds = selected))
        }
        found.forEachIndexed { index, group ->
            if (index !in used) ordered.add(group)
        }
        return ordered
    }

    private fun finishScanUi(
        progress: ProgressBar,
        tvProgressDetail: TextView,
        btnAnalyze: View,
        emptyState: View,
        rv: RecyclerView,
        groups: List<DuplicateGroup>
    ) {
        if (!isAdded) return
        progress.visibility = View.GONE
        tvProgressDetail.visibility = View.GONE
        btnAnalyze.visibility = View.GONE
        allGroups.clear()
        allGroups.addAll(groups)
        adapter.notifyDataSetChanged()
        if (groups.isEmpty()) {
            emptyState.visibility = View.VISIBLE
            rv.visibility = View.GONE
        } else {
            emptyState.visibility = View.GONE
            rv.visibility = View.VISIBLE
        }
        refreshSummary()
    }

    /**
     * 1) Aynı boyuttaki dosyaların tam MD5'i birebir kopyayı yakalar (fotoğraf + video).
     * 2) Fotoğraflar dHash + ortalama hash ile gruplanır (Hamming ≤ 10).
     * 3) Videolar süre kovasına alınır; 4 kareden dHash çıkarılıp karşılaştırılır.
     *    Böylece yeniden kodlanmış veya hafif kırpılmış kopyalar da bulunur.
     */
    private suspend fun findDuplicatesByHash(
        items: List<MediaItem>,
        onProgress: suspend (Int, Int) -> Unit
    ): List<DuplicateGroup> = withContext(Dispatchers.Default) {
        val groups = mutableListOf<DuplicateGroup>()
        val claimed = mutableSetOf<Long>()
        val ctx = requireContext().applicationContext
        var lastPublish = 0L

        suspend fun reveal(force: Boolean = false) {
            val now = android.os.SystemClock.elapsedRealtime()
            if (!force && now - lastPublish < 400L) return
            lastPublish = now
            val snapshot = groups.toList()
            withContext(Dispatchers.Main) { publishGroups(snapshot) }
            yield()
        }

        val candidates = items.groupBy { it.size }.filter { it.value.size >= 2 }.values.flatten()
        val videos = items.filter { it.isVideo }
        val workTotal = (candidates.size + items.size + videos.size).coerceAtLeast(1)
        var done = 0
        suspend fun tick() {
            done++
            if (done == 1 || done % 16 == 0 || done == workTotal) {
                onProgress(done.coerceAtMost(workTotal), workTotal)
            }
            if (done % 32 == 0) yield()
        }

        val hashMap = mutableMapOf<String, MutableList<MediaItem>>()
        for (item in candidates) {
            ensureActive()
            tick()
            val hash = computeMd5(ctx, item) ?: continue
            val bucket = hashMap.getOrPut(hash) { mutableListOf() }
            bucket.add(item)
            if (bucket.size == 2) {
                groups.add(DuplicateGroup(bucket.sortedByDescending { it.dateAdded }))
                reveal()
            } else if (bucket.size > 2) {
                val index = groups.indexOfFirst { it.items.firstOrNull()?.let { first -> bucket.any { b -> b.id == first.id } } == true }
                if (index >= 0) {
                    val kept = groups[index].selectedIds
                    groups[index] = DuplicateGroup(
                        bucket.sortedByDescending { it.dateAdded },
                        kept.filter { id -> bucket.any { it.id == id } }.toMutableSet()
                    )
                }
                reveal()
            }
        }
        for (dupes in hashMap.values) {
            if (dupes.size >= 2) claimed.addAll(dupes.map { it.id })
        }

        val fingers = mutableListOf<Finger>()
        for (item in items) {
            ensureActive()
            tick()
            if (item.id in claimed || !item.isImage) continue
            val pair = perceptualHash(ctx, item) ?: continue
            fingers.add(Finger(item, pair.first, pair.second))
        }
        replaceVisualGroups(groups, claimed, unionSimilar(fingers, threshold = 10))
        reveal(force = true)

        val videoFingers = mutableListOf<Finger>()
        for (item in videos) {
            ensureActive()
            tick()
            if (item.id in claimed) continue
            val hash = videoFingerprint(ctx, item) ?: continue
            videoFingers.add(Finger(item, hash, item.duration / 1000L))
        }
        replaceVideoGroups(groups, claimed, unionVideos(videoFingers))

        onProgress(workTotal, workTotal)
        val result = groups.toList()
        withContext(Dispatchers.Main) { publishGroups(result) }
        result
    }

    /** MD5 ile yakalanmamış görsel gruplarını yenisiyle değiştirir. */
    private fun replaceVisualGroups(
        groups: MutableList<DuplicateGroup>,
        claimed: Set<Long>,
        visual: List<DuplicateGroup>
    ) {
        groups.removeAll { group -> group.items.none { it.id in claimed } && group.items.all { it.isImage } }
        groups.addAll(visual)
    }

    private fun replaceVideoGroups(
        groups: MutableList<DuplicateGroup>,
        claimed: Set<Long>,
        visual: List<DuplicateGroup>
    ) {
        groups.removeAll { group -> group.items.none { it.id in claimed } && group.items.all { it.isVideo } }
        groups.addAll(visual)
    }

    private fun unionSimilar(
        fingers: List<Finger>,
        threshold: Int
    ): List<DuplicateGroup> {
        if (fingers.size < 2) return emptyList()
        val parent = IntArray(fingers.size) { it }
        fun find(i: Int): Int {
            var x = i
            while (parent[x] != x) {
                parent[x] = parent[parent[x]]
                x = parent[x]
            }
            return x
        }
        val buckets = fingers.indices.groupBy { fingers[it].hash ushr 52 }
        for (bucket in buckets.values) {
            if (bucket.size > 80) continue
            for (a in bucket.indices) {
                val i = bucket[a]
                var best = -1
                var bestScore = Int.MAX_VALUE
                for (b in bucket.indices) {
                    if (a == b) continue
                    val j = bucket[b]
                    val dHash = DuplicateRules.hamming(fingers[i].hash, fingers[j].hash)
                    val aHash = DuplicateRules.hamming(fingers[i].aux, fingers[j].aux)
                    if (dHash > 6 || aHash > 8 || dHash + aHash > 10) continue
                    val score = dHash + aHash
                    if (score < bestScore) {
                        bestScore = score
                        best = j
                    }
                }
                if (best >= 0) parent[find(i)] = find(best)
            }
        }
        val found = mutableListOf<DuplicateGroup>()
        fingers.indices.groupBy { find(it) }.values.forEach { indexes ->
            if (indexes.size >= 2) found.addAll(splitLooseCluster(indexes.map { fingers[it] }))
        }
        return found
    }

    /**
     * Zincirleme birleşen kümeyi parçalar. Bir üye kümenin geri kalanıyla
     * gerçekten aynı değilse (ekran görüntüsü yığını gibi) ayrı bırakılır.
     */
    private fun splitLooseCluster(members: List<Finger>): List<DuplicateGroup> {
        val remaining = members.toMutableList()
        val split = mutableListOf<DuplicateGroup>()
        while (remaining.isNotEmpty()) {
            val seed = remaining.removeAt(0)
            val cluster = mutableListOf(seed)
            val rest = remaining.iterator()
            while (rest.hasNext()) {
                val other = rest.next()
                val fits = cluster.all { mate ->
                    DuplicateRules.looksSame(other.hash, other.aux, mate.hash, mate.aux)
                }
                if (fits) {
                    cluster.add(other)
                    rest.remove()
                }
            }
            if (cluster.size >= 2) {
                split.add(DuplicateGroup(cluster.map { it.item }.sortedByDescending { it.dateAdded }))
            }
        }
        return split
    }

    private fun unionVideos(fingers: List<Finger>): List<DuplicateGroup> {
        if (fingers.size < 2) return emptyList()
        val parent = IntArray(fingers.size) { it }
        fun find(i: Int): Int {
            var x = i
            while (parent[x] != x) {
                parent[x] = parent[parent[x]]
                x = parent[x]
            }
            return x
        }
        for (i in fingers.indices) {
            for (j in i + 1 until fingers.size) {
                val durationGap = kotlin.math.abs(fingers[i].aux - fingers[j].aux)
                if (durationGap > 3) continue
                if (DuplicateRules.hamming(fingers[i].hash, fingers[j].hash) <= 14) {
                    parent[find(i)] = find(j)
                }
            }
        }
        val found = mutableListOf<DuplicateGroup>()
        fingers.indices.groupBy { find(it) }.values.forEach { indexes ->
            if (indexes.size >= 2) {
                val members = indexes.map { fingers[it].item }.sortedByDescending { it.dateAdded }
                found.add(DuplicateGroup(members))
            }
        }
        return found
    }

    private fun perceptualHash(ctx: android.content.Context, item: MediaItem): Pair<Long, Long>? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(item.uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val sample = 32
            var sampleSize = 1
            while (bounds.outWidth / sampleSize > sample * 4 || bounds.outHeight / sampleSize > sample * 4) {
                sampleSize *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val decoded = ctx.contentResolver.openInputStream(item.uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return null
            val upright = applyExif(decoded, bounds.outWidth, bounds.outHeight, item)
            val dHashBmp = Bitmap.createScaledBitmap(upright, 9, 8, true)
            val aPixels = IntArray(72)
            dHashBmp.getPixels(aPixels, 0, 9, 0, 0, 9, 8)
            val avgBmp = Bitmap.createScaledBitmap(upright, 8, 8, true)
            val bPixels = IntArray(64)
            avgBmp.getPixels(bPixels, 0, 8, 0, 0, 8, 8)
            if (dHashBmp !== upright) dHashBmp.recycle()
            if (avgBmp !== upright) avgBmp.recycle()
            if (upright !== decoded) upright.recycle()
            decoded.recycle()
            DuplicateRules.differenceHash(aPixels, 9, 8) to DuplicateRules.averageHash(bPixels, 8, 8)
        } catch (_: Exception) {
            null
        }
    }

    /** Videonun %15, %40, %65 ve %85 anlarından dHash alıp birleştirir. */
    private fun videoFingerprint(ctx: android.content.Context, item: MediaItem): Long? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(ctx, item.uri)
            val durationUs = (item.duration.takeIf { it > 0 } ?: 0L) * 1000L
            val length = if (durationUs > 0) durationUs else {
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()?.times(1000L) ?: return null
            }
            var mixed = 0L
            listOf(0.15f, 0.40f, 0.65f, 0.85f).forEachIndexed { index, ratio ->
                val frame = retriever.getFrameAtTime(
                    (length * ratio).toLong(),
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                ) ?: return@forEachIndexed
                val scaled = Bitmap.createScaledBitmap(frame, 9, 8, true)
                val pixels = IntArray(72)
                scaled.getPixels(pixels, 0, 9, 0, 0, 9, 8)
                val hash = DuplicateRules.differenceHash(pixels, 9, 8)
                mixed = mixed xor (hash shl (index * 12))
                if (scaled !== frame) scaled.recycle()
                frame.recycle()
            }
            if (mixed == 0L) null else mixed
        } catch (_: Exception) {
            null
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
    }

    /** EXIF yönünü JPEG başlığından okur; ekstra kütüphane gerekmez. */
    private fun applyExif(bitmap: Bitmap, fullWidth: Int, fullHeight: Int, item: MediaItem): Bitmap {
        val orientation = try {
            requireContext().contentResolver.openInputStream(item.uri)?.use { stream ->
                val header = ByteArray(128 * 1024)
                val read = stream.read(header)
                if (read > 0) readJpegOrientation(header, read) else 1
            } ?: 1
        } catch (_: Exception) {
            1
        }
        val matrix = android.graphics.Matrix()
        when (orientation) {
            6 -> matrix.postRotate(90f)
            3 -> matrix.postRotate(180f)
            8 -> matrix.postRotate(270f)
            2 -> matrix.preScale(-1f, 1f)
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun readJpegOrientation(data: ByteArray, length: Int): Int {
        if (length < 4 || data[0] != 0xFF.toByte() || data[1] != 0xD8.toByte()) return 1
        var offset = 2
        while (offset + 4 < length) {
            if (data[offset] != 0xFF.toByte()) break
            val marker = data[offset + 1].toInt() and 0xFF
            val size = ((data[offset + 2].toInt() and 0xFF) shl 8) or (data[offset + 3].toInt() and 0xFF)
            if (marker == 0xE1 && offset + 10 < length) {
                val start = offset + 4
                if (start + 6 < length &&
                    data[start] == 'E'.code.toByte() && data[start + 1] == 'x'.code.toByte()
                ) {
                    return findOrientationTag(data, start + 6, minOf(length, offset + 2 + size))
                }
            }
            if (size < 2) break
            offset += 2 + size
        }
        return 1
    }

    private fun findOrientationTag(data: ByteArray, tiff: Int, end: Int): Int {
        if (tiff + 8 >= end) return 1
        val little = data[tiff] == 'I'.code.toByte()
        fun u16(at: Int): Int {
            if (at + 1 >= end) return 0
            val a = data[at].toInt() and 0xFF
            val b = data[at + 1].toInt() and 0xFF
            return if (little) a or (b shl 8) else (a shl 8) or b
        }
        val ifd = tiff + u16(tiff + 4)
        if (ifd + 2 >= end) return 1
        val count = u16(ifd)
        var entry = ifd + 2
        repeat(count) {
            if (entry + 12 > end) return 1
            if (u16(entry) == 0x0112) return u16(entry + 8)
            entry += 12
        }
        return 1
    }

    /**
     * Compute MD5 hash of a media file's full content.
     * Returns hex string or null if unreadable.
     */
    private fun computeMd5(ctx: android.content.Context, item: MediaItem): String? {
        return try {
            val md = MessageDigest.getInstance("MD5")
            val input = ctx.contentResolver.openInputStream(item.uri) ?: return null
            input.use { stream ->
                val buffer = ByteArray(65536) // 64KB chunks
                var read: Int
                while (stream.read(buffer).also { read = it } != -1) {
                    md.update(buffer, 0, read)
                }
            }
            md.digest().joinToString("") { "%02x".format(it) }
        } catch (_: Exception) {
            null
        }
    }

    private fun deleteSelectedAcrossGroups() {
        val selected = allGroups.flatMap {
            DuplicateRules.itemsToDelete(it.items, it.selectedIds)
        }
        if (selected.isEmpty()) {
            Toast.makeText(requireContext(), getString(R.string.duplicate_no_folder), Toast.LENGTH_SHORT).show()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val pendingIntent = android.provider.MediaStore.createDeleteRequest(
                    requireContext().contentResolver, selected.map { it.uri }
                )
                pendingBatch = true
                pendingDeleteGroup = null
                pendingDeleteItems = selected
                deleteRequestLauncher.launch(
                    IntentSenderRequest.Builder(pendingIntent.intentSender).build()
                )
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled } catch (e: Exception) {
                if (isAdded) Toast.makeText(requireContext(), "Silme başarısız: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        } else {
            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                val removed = selected.filter { item ->
                    try { requireContext().contentResolver.delete(item.uri, null, null) > 0 } catch (_: Exception) { false }
                }
                withContext(Dispatchers.Main) {
                    if (isAdded) {
                        applyBatchDeletion(removed)
                        if (removed.size != selected.size) Toast.makeText(requireContext(), R.string.operation_failed, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun applyBatchDeletion(deleted: List<MediaItem>) {
        val deletedIds = deleted.map { it.id }.toSet()
        val next = mutableListOf<DuplicateGroup>()
        allGroups.forEach { group ->
            val remaining = group.items.filter { it.id !in deletedIds }
            if (remaining.size >= 2) {
                next.add(DuplicateGroup(remaining))
            }
        }
        allGroups.clear()
        allGroups.addAll(next)
        adapter.notifyDataSetChanged()
        refreshSummary()
    }

    private fun applyDeletionToGroup(group: DuplicateGroup, deleted: List<MediaItem>) {
        applyBatchDeletion(deleted)
    }

    private fun refreshSummary() {
        val root = view ?: return
        val tvSummary = root.findViewById<TextView>(R.id.tv_summary)
        val card = root.findViewById<View>(R.id.summary_card)
        val value = root.findViewById<TextView>(R.id.tv_savings_value)
        val action = root.findViewById<TextView>(R.id.btn_delete_selected)
        if (allGroups.isEmpty()) {
            root.findViewById<View>(R.id.empty_state)?.visibility = View.VISIBLE
            root.findViewById<RecyclerView>(R.id.rv_duplicates)?.visibility = View.GONE
            card?.visibility = View.GONE
            action?.visibility = View.GONE
            tvSummary?.text = "Tüm kopyalar temizlendi"
            return
        }
        val totalSavings = allGroups.sumOf { it.savingsBytes }
        val selectedSavings = allGroups.sumOf { it.selectedSavings }
        tvSummary?.text = "${allGroups.size} grup · ${FileSizeFormatter.format(totalSavings)} kurtarılabilir"
        card?.visibility = View.VISIBLE
        value?.text = FileSizeFormatter.format(selectedSavings)
        action?.visibility = if (selectedSavings > 0L) View.VISIBLE else View.GONE
        action?.text = getString(R.string.duplicate_delete_action, FileSizeFormatter.format(selectedSavings))
    }
}