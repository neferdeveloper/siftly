package com.swipedelete.app.ui.meme

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.swipedelete.app.R
import com.swipedelete.app.data.model.MediaItem
import com.swipedelete.app.data.repository.MediaRepository
import com.swipedelete.app.data.search.Filter
import com.swipedelete.app.data.search.Library
import com.swipedelete.app.data.search.MemeQuery
import com.swipedelete.app.data.search.MemeRepository
import com.swipedelete.app.databinding.FragmentMemeFinderBinding
import com.swipedelete.app.ui.main.TagInputBottomSheet
import com.swipedelete.app.ui.preview.MediaPreviewDialog
import com.swipedelete.app.utils.PermissionHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MemeFinderFragment : Fragment(R.layout.fragment_meme_finder) {
    private var views: FragmentMemeFinderBinding? = null
    private val binding get() = checkNotNull(views)
    private lateinit var repo: MemeRepository
    private val adapter = MemeAdapter(
        onClick = { item ->
            MediaPreviewDialog.newInstance(item.uri, item.displayName, item.isVideo)
                .show(childFragmentManager, "meme_preview")
        },
        onOptions = ::showMediaActionsSheet, onFavorite = ::toggleFavorite
    )
    private var library: Library? = null
    private var filter = Filter.ALL
    private val activeTags = mutableSetOf<String>()
    private var favoriteIds = mutableSetOf<Long>()
    private var loadJob: Job? = null
    private var searchJob: Job? = null
    private var scanJob: Job? = null
    private val permissionLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { if (views != null) load() }

    private var pendingFavoriteId: Long? = null
    private var pendingFavoriteValue = false
    private val favoriteLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val id = pendingFavoriteId
        pendingFavoriteId = null
        if (result.resultCode == android.app.Activity.RESULT_OK && id != null) {
            if (pendingFavoriteValue) favoriteIds.add(id) else favoriteIds.remove(id)
            if (views != null) updateFavorites()
        }
    }


    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        views = FragmentMemeFinderBinding.bind(view)
        repo = MemeRepository(requireContext().applicationContext)
        savedInstanceState?.let {
            filter = Filter.valueOf(it.getString("filter", Filter.ALL.name))
            activeTags.addAll(it.getStringArrayList("tags").orEmpty())
        }
        childFragmentManager.setFragmentResultListener(TagInputBottomSheet.RESULT, viewLifecycleOwner) { _, _ -> load() }
        binding.btnBack.setOnClickListener { parentFragmentManager.popBackStack() }
        binding.btnSwipeMeme.setOnClickListener {
            parentFragmentManager.beginTransaction()
                .replace(R.id.fragment_container, MemeSwipeFragment())
                .addToBackStack(null).commit()
        }
        binding.rvMemes.apply {
            layoutManager = GridLayoutManager(context, (resources.configuration.screenWidthDp / 170).coerceIn(2, 6))
            adapter = this@MemeFinderFragment.adapter
            itemAnimator = null
        }
        binding.etSearch.doAfterTextChanged {
            binding.btnClear.isVisible = !it.isNullOrEmpty()
            search(debounce = true)
        }
        binding.etSearch.setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_SEARCH) return@setOnEditorActionListener false
            WindowCompat.getInsetsController(requireActivity().window, view).hide(WindowInsetsCompat.Type.ime())
            binding.etSearch.clearFocus()
            search()
            true
        }
        binding.btnClear.setOnClickListener { binding.etSearch.text.clear() }
        binding.btnReset.setOnClickListener {
            activeTags.clear()
            filter = Filter.ALL
            renderChips()
            search()
        }
        binding.btnScan.setOnClickListener {
            if (scanJob != null) scanJob?.cancel() else scanOptions()
        }
        binding.btnRetry.setOnClickListener {
            if (PermissionHelper.hasMediaPermissions(requireContext())) load()
            else permissionLauncher.launch(PermissionHelper.getRequiredPermissions())
        }
        ViewCompat.setOnApplyWindowInsetsListener(view) { _, insets ->
            val typing = insets.isVisible(WindowInsetsCompat.Type.ime())
            val compact = resources.configuration.screenHeightDp < 520
            binding.scanPanel.isVisible = !typing
            binding.topBar.isVisible = !typing || !compact
            binding.tagScroll.isVisible = !typing || !compact
            binding.resultBar.isVisible = !typing
            requireActivity().findViewById<View>(R.id.bottom_nav_blur).isVisible = !typing
            insets
        }
    }

    override fun onStart() {
        super.onStart()
        load()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("filter", filter.name)
        outState.putStringArrayList("tags", ArrayList(activeTags))
    }

    private fun load() {
        loadJob?.cancel()
        searchJob?.cancel()
        binding.btnScan.isEnabled = false
        binding.progress.isVisible = true
        binding.emptyState.isVisible = false
        loadJob = viewLifecycleOwner.lifecycleScope.launch {
            val data = try {
                repo.load()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                library = null
                adapter.submitList(emptyList())
                binding.progress.isVisible = false
                binding.emptyState.isVisible = true
                binding.emptyTitle.setText(R.string.meme_load_error)
                binding.emptyTip.isVisible = false
                binding.btnRetry.isVisible = true
                return@launch
            }
            library = data
            favoriteIds = data.favorites.toMutableSet()
            adapter.setFavoriteIds(data.favorites)
            binding.scanStatus.text = getString(R.string.meme_scan_summary, data.scanned, data.entries.size)
            binding.btnScan.isEnabled = data.entries.isNotEmpty()
            if (scanJob != null) binding.btnScan.setText(R.string.meme_stop)
            else binding.btnScan.setText(if (data.scanned == data.entries.size) R.string.meme_manage else R.string.meme_scan)
            renderChips()
            search(resetScroll = false)
        }
    }

    private fun renderChips() {
        val group = binding.chipGroupTags
        group.removeAllViews()
        fun chip(label: String, selected: Boolean, click: () -> Unit) {
            val context = group.context
            val chip = Chip(context).apply {
                text = label
                isCheckable = true
                isCheckedIconVisible = false
                isChecked = selected
                setEnsureMinTouchTargetSize(true)
                setTextColor(context.getColor(if (selected) R.color.background else R.color.text_primary))
                chipBackgroundColor = ColorStateList.valueOf(context.getColor(
                    if (selected) R.color.primary else R.color.surface_elevated
                ))
                setOnClickListener { click(); renderChips(); search() }
            }
            group.addView(chip)
        }
        val titles = listOf(R.string.meme_all, R.string.home_videos_title, R.string.home_photos_title, R.string.home_favorites_title)
        Filter.values().forEach { type ->
            chip(getString(titles[type.ordinal]), type == filter) {
                filter = type
                if (type == Filter.ALL) activeTags.clear()
            }
        }
        val tags = library?.tags.orEmpty() + activeTags + listOf("WhatsApp", "Telegram", "Screenshot", "Download", "Komik", "Trend", "Twitter")
        for (tag in tags.distinctBy { it.lowercase() }) {
            chip(tag, tag in activeTags) { if (!activeTags.add(tag)) activeTags.remove(tag) }
        }
    }

    private fun search(debounce: Boolean = false, resetScroll: Boolean = true) {
        val data = library ?: return
        searchJob?.cancel()
        searchJob = viewLifecycleOwner.lifecycleScope.launch {
            if (debounce) delay(180)
            val raw = binding.etSearch.text.toString()
            val filtered = filter != Filter.ALL || activeTags.isNotEmpty()
            val results = data.find(MemeQuery(raw, activeTags), filter, favoriteIds.toSet())
            binding.progress.isVisible = false
            binding.emptyState.isVisible = results.isEmpty()
            binding.emptyTitle.setText(if (data.entries.isEmpty()) R.string.meme_no_media else R.string.meme_no_results)
            binding.emptyTip.isVisible = data.entries.isNotEmpty()
            binding.btnRetry.isVisible = data.entries.isEmpty()
            binding.btnReset.isVisible = filtered
            binding.resultCount.text = getString(
                if (raw.isBlank() && !filtered) R.string.meme_browse else R.string.meme_count, results.size
            )
            adapter.submitList(results) {
                if (resetScroll) views?.rvMemes?.scrollToPosition(0)
            }
        }
    }

    private fun scanOptions() {
        val data = library ?: return
        val sheet = BottomSheetDialog(requireContext())
        val panel = com.swipedelete.app.databinding.SheetSceneScanBinding.inflate(layoutInflater)
        sheet.setContentView(panel.root)
        if (data.scanned == data.entries.size) panel.scanInfo.setText(R.string.meme_scanned_all)
        for (video in listOf(true, false)) {
            val items = data.entries.asSequence().filter { !it.scanned && it.item.isVideo == video }
                .take(MemeRepository.BATCH_SIZE).map { it.item }.toList()
            if (items.isEmpty()) continue
            val label = getString(if (video) R.string.meme_scan_video else R.string.meme_scan_photo, items.size)
            val button = if (video) panel.scanVideos else panel.scanPhotos
            button.isVisible = true
            button.text = label
            button.setOnClickListener {
                sheet.dismiss()
                startScan(items)
            }
        }
        panel.clearScan.isVisible = data.scanned > 0
        panel.clearScan.setOnClickListener {
            sheet.dismiss()
            confirmClear()
        }
        sheet.show()
    }

    private fun confirmClear() {
        MaterialAlertDialogBuilder(requireContext())
            .setMessage(R.string.meme_clear_desc)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.meme_clear) { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    try {
                        repo.clear()
                    } catch (error: android.database.SQLException) {
                        toast(getString(R.string.operation_failed))
                    }
                    load()
                }
            }.show()
    }

    private fun startScan(items: List<MediaItem>) {
        binding.btnScan.setText(R.string.meme_stop)
        binding.scanStatus.text = getString(R.string.meme_scanning, 0, items.size)
        scanJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                repo.scan(items).collect { progress ->
                    binding.scanStatus.text = getString(R.string.meme_scanning, progress.done, progress.total)
                    if (progress.done == progress.total && progress.failed > 0) {
                        toast(getString(R.string.meme_failed, progress.failed))
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: MemeRepository.PowerLimit) {
                toast(getString(R.string.meme_power))
            } catch (_: Exception) {
                toast(getString(R.string.meme_scan_error))
            } finally {
                scanJob = null
                if (views != null && isResumed) load()
            }
        }
    }

    private fun toast(message: String) = Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show()

    private fun updateFavorites() {
        adapter.setFavoriteIds(favoriteIds.toSet())
        if (filter == Filter.FAVORITES) search(resetScroll = false)
    }

    override fun onStop() {
        scanJob?.cancel()
        super.onStop()
    }

    override fun onDestroyView() {
        requireActivity().findViewById<View>(R.id.bottom_nav_blur).isVisible = true
        ViewCompat.setOnApplyWindowInsetsListener(binding.root, null)
        binding.rvMemes.adapter = null
        adapter.submitList(null)
        views = null
        library = null
        super.onDestroyView()
    }

    private fun toggleFavorite(item: MediaItem) {
        viewLifecycleOwner.lifecycleScope.launch {
            when (val result = repo.media.toggleFavorite(item)) {
                is MediaRepository.FavoriteResult.Success -> {
                    if (result.isFavorited) {
                        favoriteIds.add(item.id)
                    } else {
                        favoriteIds.remove(item.id)
                    }
                    updateFavorites()
                }
                is MediaRepository.FavoriteResult.NeedsPermission -> {
                    pendingFavoriteId = item.id
                    pendingFavoriteValue = result.isFavorited
                    favoriteLauncher.launch(androidx.activity.result.IntentSenderRequest.Builder(result.intentSender).build())
                }
                is MediaRepository.FavoriteResult.Error -> {
                    if (isAdded) Toast.makeText(requireContext(), "İşlem başarısız", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun showMediaActionsSheet(item: MediaItem) {
        if (!isAdded) return
        val sheet = BottomSheetDialog(requireContext())
        val sheetView = LayoutInflater.from(requireContext())
            .inflate(R.layout.bottom_sheet_share, null)
        sheet.setContentView(sheetView)

        sheetView.findViewById<View>(R.id.btn_action_share).setOnClickListener {
            sheet.dismiss()
            shareMedia(item)
        }
        sheetView.findViewById<View>(R.id.btn_action_copy).setOnClickListener {
            sheet.dismiss()
            copyToClipboard(item)
        }

        sheetView.findViewById<View>(R.id.btn_action_tag).apply { isVisible = true }.setOnClickListener {
            sheet.dismiss()
            TagInputBottomSheet.newInstance(item)
                .show(childFragmentManager, "add_tag")
        }
        sheet.show()
    }

    private fun copyToClipboard(item: MediaItem) {
        try {
            val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = ClipData.newUri(requireContext().contentResolver, item.displayName, item.uri)
            clipboard.setPrimaryClip(clip)
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled } catch (e: Exception) {
            if (isAdded) Toast.makeText(requireContext(), "Kopyalama başarısız", Toast.LENGTH_SHORT).show()
        }
    }

    private fun shareMedia(item: MediaItem) {
        try {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = item.mimeType
                putExtra(Intent.EXTRA_STREAM, item.uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "Paylaş"))
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled } catch (e: Exception) {
            if (isAdded) Toast.makeText(requireContext(), "Paylaşım başarısız", Toast.LENGTH_SHORT).show()
        }
    }
}
