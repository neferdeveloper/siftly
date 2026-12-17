package com.swipedelete.app.ui.main

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.Toast
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem as ExoMediaItem
import androidx.media3.exoplayer.ExoPlayer
import com.bumptech.glide.Glide
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.swipedelete.app.R
import com.swipedelete.app.data.model.MediaItem
import com.swipedelete.app.data.repository.MediaRepository
import com.swipedelete.app.databinding.FragmentSwipeBinding
import com.swipedelete.app.ui.edit.EditMediaActivity
import com.swipedelete.app.ui.preview.MediaPreviewDialog
import com.swipedelete.app.utils.AppPreferences
import com.swipedelete.app.utils.LiquidGlass
import kotlinx.coroutines.launch
import java.util.Calendar
import kotlin.math.abs

class SwipeFragment : Fragment(R.layout.fragment_swipe) {

    private var _binding: FragmentSwipeBinding? = null
    private val binding get() = _binding!!

    private val viewModel: SwipeViewModel by viewModels()
    private var player: ExoPlayer? = null
    private var currentItem: MediaItem? = null
    private lateinit var prefs: AppPreferences
    private var selectedChip = -1  // -1=not set yet, 0=all, 1=photos, 2=videos
    private var soundManager: com.swipedelete.app.utils.SoundManager? = null

    private var startEventX = 0f
    private var startEventY = 0f
    private var dX = 0f
    private var dY = 0f

    // Pending favorite state waiting for system dialog confirmation (Android 11+)
    private var pendingFavoriteState: Boolean = false
    private var favoriteDialogOpen = false
    private var hideFavorites = false

    // Launcher for Android 11+ system favorite dialog
    private val favoritePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        favoriteDialogOpen = false
        if (result.resultCode == Activity.RESULT_OK) {
            updateFavoriteButton(pendingFavoriteState)
        } else {
            val item = currentItem ?: return@registerForActivityResult
            refreshFavorite(item)
        }
    }

    // Launcher for EditMediaActivity result
    private val editMediaLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val data = result.data ?: return@registerForActivityResult
            val updatedUriStr = data.getStringExtra(EditMediaActivity.RESULT_UPDATED_URI)
            val isOverwrite = data.getBooleanExtra("overwrite", false)

            if (isOverwrite && updatedUriStr != null) {
                // Reload the current image from the updated URI — clear Glide cache first
                val updatedUri = Uri.parse(updatedUriStr)
                Glide.get(requireContext()).clearMemory()
                Glide.with(this)
                    .load(updatedUri)
                    .skipMemoryCache(true)
                    .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.NONE)
                    .signature(com.bumptech.glide.signature.ObjectKey(System.currentTimeMillis()))
                    .into(binding.ivMedia)
                Glide.with(this)
                    .load(updatedUri)
                    .skipMemoryCache(true)
                    .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.NONE)
                    .signature(com.bumptech.glide.signature.ObjectKey(System.currentTimeMillis()))
                    .transform(
                        com.bumptech.glide.load.resource.bitmap.CenterCrop(),
                        com.swipedelete.app.utils.BlurTransformation(22f, 5)
                    )
                    .into(binding.ivBlurBg)
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        _binding = FragmentSwipeBinding.bind(view)
        prefs = AppPreferences(requireContext())
        soundManager = com.swipedelete.app.utils.SoundManager(requireContext())

        val initialFilter = arguments?.getInt("initial_filter", 0) ?: 0
        val fromDate = arguments?.takeIf { it.containsKey("from_date") }?.getLong("from_date")
        val toDate = arguments?.takeIf { it.containsKey("to_date") }?.getLong("to_date")

        setupChips()
        setupSwipeGesture()
        setupButtons()
        observeViewModel()
        LiquidGlass.clipCircleButtons(view)

        if (com.swipedelete.app.utils.PermissionHelper.hasMediaPermissions(requireContext())) {
            if (fromDate != null && toDate != null) {
                showChip(initialFilter)
                applyDateFilter(fromDate, toDate)
            } else {
                selectChip(initialFilter)
            }
        } else {
            requestMediaPermissions()
        }
    }

    // ─────────────────────────────────────────────
    // Chip selection (filter type)
    // ─────────────────────────────────────────────

    private fun setupChips() {
        binding.chipMixed.setOnClickListener { selectChip(0) }
        binding.chipPhotos.setOnClickListener { selectChip(1) }
        binding.chipVideos.setOnClickListener { selectChip(2) }
        binding.btnDateFilter.setOnClickListener {
            parentFragmentManager.beginTransaction()
                .replace(R.id.fragment_container, DateRangeFragment())
                .addToBackStack("date_range")
                .commit()
        }
        binding.btnHideFavorites.setOnClickListener { toggleHideFavorites() }
        binding.chipDateFilter.setOnCloseIconClickListener { clearDateFilter() }
        binding.btnDoneHome.setOnClickListener {
            (activity as? MainActivity)?.navigateToTab(0)
        }
    }

    private fun selectChip(index: Int) {
        if (selectedChip == index) return
        showChip(index)
        releasePlayer()
        viewModel.loadMedia(filterFor(index))
    }

    private fun showChip(index: Int) {
        selectedChip = index
        val primary = android.graphics.Color.WHITE
        val inactive = ContextCompat.getColor(requireContext(), R.color.on_surface_variant)
        val chips = listOf(binding.chipMixed, binding.chipPhotos, binding.chipVideos)
        val activeChip = chips[index]

        chips.forEachIndexed { i, chip ->
            if (i != index) {
                chip.animate()
                    .scaleX(0.88f).scaleY(0.88f)
                    .setDuration(120)
                    .withEndAction {
                        chip.setBackgroundResource(android.R.color.transparent)
                        chip.setTextColor(inactive)
                        chip.animate().scaleX(1f).scaleY(1f)
                            .setDuration(150)
                            .setInterpolator(android.view.animation.OvershootInterpolator(1.5f))
                            .start()
                    }.start()
            }
        }

        activeChip.animate()
            .scaleX(0.85f).scaleY(0.85f)
            .setDuration(80)
            .withEndAction {
                activeChip.setBackgroundResource(R.drawable.bg_filter_active)
                activeChip.setTextColor(primary)
                activeChip.animate()
                    .scaleX(1.12f).scaleY(1.12f)
                    .setDuration(200)
                    .setInterpolator(android.view.animation.DecelerateInterpolator(2f))
                    .withEndAction {
                        activeChip.animate()
                            .scaleX(1f).scaleY(1f)
                            .setDuration(120)
                            .setInterpolator(android.view.animation.OvershootInterpolator(2f))
                            .start()
                    }.start()
            }.start()
    }

    private fun filterFor(index: Int) = when (index) {
        1 -> MediaRepository.MediaFilter.IMAGES
        2 -> MediaRepository.MediaFilter.VIDEOS
        else -> MediaRepository.MediaFilter.ALL
    }

    // ─────────────────────────────────────────────
    // Observe ViewModel
    // ─────────────────────────────────────────────

    private fun observeViewModel() {
        viewModel.error.observe(viewLifecycleOwner) { failed ->
            if (failed == true) {
                Toast.makeText(requireContext(), R.string.operation_failed, Toast.LENGTH_LONG).show()
                viewModel.consumeError()
            }
        }
        viewModel.isLoading.observe(viewLifecycleOwner) { loading ->
            binding.progressLoading.visibility = if (loading) View.VISIBLE else View.GONE
        }
        viewModel.mediaItems.observe(viewLifecycleOwner) { _ -> showCurrentItem() }
        viewModel.currentIndex.observe(viewLifecycleOwner) { _ -> showCurrentItem() }
        viewModel.canUndo.observe(viewLifecycleOwner) { can ->
            (activity as? MainActivity)?.setUndoAvailable(can)
        }
    }

    fun undoLastSwipe() {
        if (!isAdded || _binding == null) return
        viewModel.undo {
            context?.let { Toast.makeText(it, R.string.undo_done, Toast.LENGTH_SHORT).show() }
        }
    }

    // ─────────────────────────────────────────────
    // Display current media item
    // ─────────────────────────────────────────────

    private fun showCurrentItem() {
        if (!isAdded || _binding == null) return
        val item = viewModel.currentItem()
        currentItem = item

        if (item == null) {
            binding.tvDoneChip.text = getString(
                R.string.swipe_done_chip,
                viewModel.keptCount,
                viewModel.trashedCount
            )
            binding.emptyState.alpha = 0f
            binding.emptyState.translationY = 40f
            binding.emptyState.visibility = View.VISIBLE
            binding.emptyState.animate()
                .alpha(1f).translationY(0f)
                .setDuration(350)
                .setInterpolator(android.view.animation.DecelerateInterpolator(2f))
                .start()
            binding.swipeCard.visibility = View.GONE
            releasePlayer()
            return
        }

        binding.emptyState.visibility = View.GONE
        binding.swipeCard.visibility = View.VISIBLE

        // Card entrance: scale from 0.92 + translateY 60dp -> 1.0 + 0
        binding.swipeCard.scaleX = 0.92f
        binding.swipeCard.scaleY = 0.92f
        binding.swipeCard.translationY = 60f
        binding.swipeCard.translationX = 0f
        binding.swipeCard.rotation = 0f
        binding.swipeCard.alpha = 0f

        binding.swipeCard.animate()
            .scaleX(1f).scaleY(1f)
            .translationY(0f)
            .alpha(1f)
            .setDuration(380)
            .setInterpolator(android.view.animation.DecelerateInterpolator(2.2f))
            .start()

        binding.stampKeep.alpha = 0f
        binding.stampDelete.alpha = 0f
        binding.glowLeft.alpha = 0.15f
        binding.glowRight.alpha = 0.15f

        binding.tvAlbum.text = item.albumName.ifBlank { "Bilinmiyor" }
        binding.tvSize.text = item.fileSizeFormatted()
        binding.tvType.text = if (item.isVideo) "Video" else "JPEG"
        binding.tvDate.text = item.dateAddedFormatted()

        // Edit button only for images
        binding.btnEdit.visibility = if (item.isVideo) View.INVISIBLE else View.VISIBLE

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            refreshFavorite(item)
        }

        if (item.isVideo) showVideo(item) else showImage(item)
    }

    private fun refreshFavorite(item: MediaItem) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val favorite = viewModel.isItemFavorited(item)
                if (_binding != null && currentItem?.uri == item.uri) updateFavoriteButton(favorite)
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { if (_binding != null) updateFavoriteButton(false) }
        }
    }

    private fun updateFavoriteButton(isFavorited: Boolean) {
        binding.btnFavorite.setImageResource(
            if (isFavorited) R.drawable.ic_favorite else R.drawable.ic_favorite_border
        )
    }

    private fun showImage(item: MediaItem) {
        releasePlayer()
        binding.playerView.visibility = View.GONE
        binding.ivMedia.visibility = View.VISIBLE
        binding.tvVideoDuration.visibility = View.GONE

        val needsBlurBg = item.width > 0 && item.height > 0 && (item.width.toFloat() / item.height > 0.85f)

        if (needsBlurBg) {
            binding.ivBlurBg.visibility = View.VISIBLE
            binding.blurTint.visibility = View.VISIBLE
            Glide.with(this)
                .load(item.uri)
                .transform(
                    com.bumptech.glide.load.resource.bitmap.CenterCrop(),
                    com.swipedelete.app.utils.BlurTransformation(22f, 5)
                )
                .into(binding.ivBlurBg)
        } else {
            binding.ivBlurBg.visibility = View.GONE
            binding.blurTint.visibility = View.GONE
        }

        Glide.with(this)
            .load(item.uri)
            .into(binding.ivMedia)
    }

    private fun showVideo(item: MediaItem) {
        binding.ivMedia.visibility = View.GONE
        binding.ivBlurBg.visibility = View.GONE
        binding.blurTint.visibility = View.GONE
        binding.playerView.visibility = View.VISIBLE

        if (item.duration > 0) {
            binding.tvVideoDuration.visibility = View.VISIBLE
            binding.tvVideoDuration.text = formatDuration(item.duration)
        }

        releasePlayer()
        if (!isAdded || _binding == null) return
        // Don't take audio focus. A favorite write briefly ducks the stream;
        // with focus enabled the player ducks to silence and snaps back.
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        player = ExoPlayer.Builder(requireContext()).build().also { exo ->
            exo.setAudioAttributes(audioAttributes, /* handleAudioFocus = */ false)
            binding.playerView.player = exo
            exo.setMediaItem(ExoMediaItem.fromUri(item.uri))
            exo.prepare()
            exo.playWhenReady = true
            exo.volume = 1f
            exo.repeatMode = ExoPlayer.REPEAT_MODE_ONE
        }
    }

    private fun formatDuration(ms: Long): String {
        val totalSec = ms / 1000
        return String.format("%d:%02d", totalSec / 60, totalSec % 60)
    }

    // ─────────────────────────────────────────────
    // Swipe gesture
    // ─────────────────────────────────────────────

    @SuppressLint("ClickableViewAccessibility")
    private fun setupSwipeGesture() {
        binding.swipeCard.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    dX = v.x - event.rawX
                    dY = v.y - event.rawY
                    startEventX = event.rawX
                    startEventY = event.rawY
                    v.animate().scaleX(0.97f).scaleY(0.97f).setDuration(80).start()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val newX = event.rawX + dX
                    val newY = event.rawY + dY
                    val screenWidth = resources.displayMetrics.widthPixels.toFloat()
                    val threshold = screenWidth * (prefs.swipeThresholdPercent / 100f)

                    // Determine dominant direction: horizontal or vertical
                    val deltaX = event.rawX - startEventX
                    val deltaY = event.rawY - startEventY
                    val isVerticalSwipe = abs(deltaY) > abs(deltaX) * 1.5f

                    if (isVerticalSwipe && deltaY < 0) {
                        // Swipe UP gesture: move card up, show favorite stamp
                        v.translationX = 0f
                        v.translationY = newY * 0.35f
                        v.rotation = 0f
                        v.scaleX = 1f
                        v.scaleY = 1f

                        val upProgress = (abs(deltaY) / threshold).coerceIn(0f, 1f)
                        binding.stampFavorite.alpha = upProgress
                        binding.stampKeep.alpha = 0f
                        binding.stampDelete.alpha = 0f
                        binding.glowLeft.alpha = 0.15f
                        binding.glowRight.alpha = 0.15f
                    } else {
                        // Horizontal swipe
                        v.translationX = newX
                        v.translationY = newY * 0.25f
                        v.rotation = newX / 25f
                        v.scaleX = 1f
                        v.scaleY = 1f

                        val progress = (abs(newX) / threshold).coerceIn(0f, 1f)
                        binding.stampFavorite.alpha = 0f
                        if (newX < 0) {
                            binding.glowLeft.alpha = 0.15f + progress * 0.65f
                            binding.glowRight.alpha = 0.15f
                            binding.stampDelete.alpha = progress
                            binding.stampKeep.alpha = 0f
                        } else {
                            binding.glowRight.alpha = 0.15f + progress * 0.65f
                            binding.glowLeft.alpha = 0.15f
                            binding.stampKeep.alpha = progress
                            binding.stampDelete.alpha = 0f
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(80).start()
                    val screenWidth = resources.displayMetrics.widthPixels.toFloat()
                    val threshold = screenWidth * (prefs.swipeThresholdPercent / 100f)
                    val deltaX = event.rawX - startEventX
                    val deltaY = event.rawY - startEventY
                    val totalDist = Math.sqrt((deltaX * deltaX + deltaY * deltaY).toDouble()).toFloat()
                    val isVerticalSwipe = abs(deltaY) > abs(deltaX) * 1.5f

                    when {
                        isVerticalSwipe && deltaY < -threshold * 0.7f -> doSwipeUp()
                        deltaX < -threshold -> doSwipeLeft()
                        deltaX > threshold -> doSwipeRight()
                        totalDist < 20f -> {
                            snapBack(v)
                            v.postDelayed({ openPreviewDialog() }, 120)
                        }
                        else -> snapBack(v)
                    }
                    true
                }
                else -> false
            }
        }
    }

    /** Swipe UP: toggle favorite + bounce card back with overshoot */
    private fun doSwipeUp() {
        val item = currentItem ?: return
        // Animate card flying up briefly then bouncing back
        binding.swipeCard.animate()
            .translationY(-120f)
            .setDuration(150)
            .setInterpolator(AccelerateInterpolator())
            .withEndAction {
                if (!isAdded || _binding == null) return@withEndAction
                // Bounce back with overshoot spring
                binding.swipeCard.animate()
                    .translationY(0f)
                    .translationX(0f)
                    .rotation(0f)
                    .alpha(1f)
                    .scaleX(1f).scaleY(1f)
                    .setDuration(420)
                    .setInterpolator(OvershootInterpolator(2.8f))
                    .start()
                binding.stampFavorite.animate().alpha(0f).setDuration(300).start()
                binding.glowLeft.animate().alpha(0.15f).setDuration(200).start()
                binding.glowRight.animate().alpha(0.15f).setDuration(200).start()

                // Trigger favorite toggle
                viewModel.toggleFavorite(
                    item,
                    onSuccess = { isFav -> updateFavoriteButton(isFav) },
                    onNeedsPermission = { intentSender, isFav ->
                        pendingFavoriteState = isFav
                        favoritePermissionLauncher.launch(
                            IntentSenderRequest.Builder(intentSender).build()
                        )
                    }
                )
            }.start()
    }

    private fun openPreviewDialog() {
        val item = currentItem ?: return
        player?.pause()
        val dialog = MediaPreviewDialog.newInstance(item.uri, item.displayName, item.isVideo)
        dialog.setOnDismissCallback {
            if (currentItem?.isVideo == true) {
                player?.play()
            }
        }
        dialog.show(childFragmentManager, "media_preview")
    }

    private fun doSwipeLeft() {
        val item = currentItem ?: return
        soundManager?.playSwipeLeft()
        val screenWidth = resources.displayMetrics.widthPixels.toFloat()
        binding.swipeCard.animate()
            .translationX(-screenWidth * 1.5f)
            .alpha(0f).rotation(-30f)
            .setDuration(280)
            .setInterpolator(AccelerateInterpolator())
            .withEndAction {
                if (!isAdded || _binding == null) return@withEndAction
                releasePlayer()
                viewModel.swipeLeft(item)
            }.start()
    }

    private fun doSwipeRight() {
        val item = currentItem ?: return
        soundManager?.playSwipeRight()
        val screenWidth = resources.displayMetrics.widthPixels.toFloat()
        binding.swipeCard.animate()
            .translationX(screenWidth * 1.5f)
            .alpha(0f).rotation(30f)
            .setDuration(280)
            .setInterpolator(AccelerateInterpolator())
            .withEndAction {
                if (!isAdded || _binding == null) return@withEndAction
                releasePlayer()
                viewModel.swipeRight(item)
            }
            .start()
    }

    private fun snapBack(v: View) {
        v.animate()
            .translationX(0f).translationY(0f)
            .rotation(0f).alpha(1f)
            .scaleX(1f).scaleY(1f)
            .setDuration(250)
            .setInterpolator(OvershootInterpolator(1.2f)).start()
        binding.glowLeft.animate().alpha(0.15f).setDuration(200).start()
        binding.glowRight.animate().alpha(0.15f).setDuration(200).start()
        binding.stampKeep.animate().alpha(0f).setDuration(200).start()
        binding.stampDelete.animate().alpha(0f).setDuration(200).start()
        binding.stampFavorite.animate().alpha(0f).setDuration(200).start()
    }

    // ─────────────────────────────────────────────
    // Buttons
    // ─────────────────────────────────────────────

    private fun setupButtons() {
        binding.btnDelete.setOnClickListener { v ->
            v.animate().scaleX(0.85f).scaleY(0.85f).setDuration(80).withEndAction {
                v.animate().scaleX(1f).scaleY(1f).setDuration(120)
                    .setInterpolator(OvershootInterpolator()).start()
            }.start()
            currentItem?.let { doSwipeLeft() }
        }
        binding.btnKeep.setOnClickListener { v ->
            v.animate().scaleX(0.85f).scaleY(0.85f).setDuration(80).withEndAction {
                v.animate().scaleX(1f).scaleY(1f).setDuration(120)
                    .setInterpolator(OvershootInterpolator()).start()
            }.start()
            currentItem?.let { doSwipeRight() }
        }
        binding.btnFavorite.setOnClickListener { v ->
            v.animate().scaleX(1.3f).scaleY(1.3f).setDuration(100).withEndAction {
                v.animate().scaleX(1f).scaleY(1f).setDuration(150)
                    .setInterpolator(OvershootInterpolator()).start()
            }.start()
            val item = currentItem ?: return@setOnClickListener
            viewModel.toggleFavorite(
                item,
                onSuccess = { isFav -> updateFavoriteButton(isFav) },
                onNeedsPermission = { intentSender, isFav ->
                    pendingFavoriteState = isFav
                    favoriteDialogOpen = true
                    favoritePermissionLauncher.launch(
                        IntentSenderRequest.Builder(intentSender).build()
                    )
                }
            )
        }

        childFragmentManager.setFragmentResultListener(TagInputBottomSheet.RESULT, viewLifecycleOwner) { _, result ->
            val tag = result.getString("tag")
            Toast.makeText(requireContext(), "\"$tag\" etiketi eklendi", Toast.LENGTH_SHORT).show()
        }

        // Tag button (only visible in KARIŞIK mode)
        binding.btnTag.setOnClickListener { v ->
            v.animate().scaleX(1.2f).scaleY(1.2f).setDuration(80).withEndAction {
                v.animate().scaleX(1f).scaleY(1f).setDuration(120)
                    .setInterpolator(OvershootInterpolator()).start()
            }.start()
            val item = currentItem ?: return@setOnClickListener
            TagInputBottomSheet.newInstance(item).show(childFragmentManager, "tag_input")
        }

        // Add to Album button
        binding.btnAddToAlbum.setOnClickListener { v ->
            v.animate().scaleX(1.2f).scaleY(1.2f).setDuration(80).withEndAction {
                v.animate().scaleX(1f).scaleY(1f).setDuration(120)
                    .setInterpolator(OvershootInterpolator()).start()
            }.start()
            val item = currentItem ?: return@setOnClickListener
            val sheet = AddToAlbumBottomSheet.newInstance(item.uri)
            sheet.show(childFragmentManager, "add_to_album")
        }

        // Edit button (only for images)
        binding.btnEdit.setOnClickListener { v ->
            v.animate().scaleX(1.2f).scaleY(1.2f).setDuration(80).withEndAction {
                v.animate().scaleX(1f).scaleY(1f).setDuration(120)
                    .setInterpolator(OvershootInterpolator()).start()
            }.start()
            val item = currentItem ?: return@setOnClickListener
            if (item.isVideo) {
                Toast.makeText(requireContext(), "Video düzenleme desteklenmiyor", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            // Pause video if any and open edit
            player?.pause()
            val intent = EditMediaActivity.newIntent(requireContext(), item.uri, item.id)
            editMediaLauncher.launch(intent)
        }

        binding.btnShare.setOnClickListener { v ->
            v.animate().scaleX(1.2f).scaleY(1.2f).setDuration(80).withEndAction {
                v.animate().scaleX(1f).scaleY(1f).setDuration(120)
                    .setInterpolator(OvershootInterpolator()).start()
            }.start()
            currentItem?.let { showShareSheet(it) }
        }
    }

    private fun showShareSheet(item: MediaItem) {
        if (!isAdded) return
        val sheet = BottomSheetDialog(requireContext())
        val sheetView = layoutInflater.inflate(R.layout.bottom_sheet_share, null)
        sheet.setContentView(sheetView)
        sheetView.findViewById<View>(R.id.btn_action_share).setOnClickListener {
            sheet.dismiss()
            shareCurrent(item)
        }
        sheetView.findViewById<View>(R.id.btn_action_copy).setOnClickListener {
            sheet.dismiss()
            copyCurrent(item)
        }
        sheet.show()
    }

    private fun copyCurrent(item: MediaItem) {
        try {
            val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newUri(requireContext().contentResolver, item.displayName, item.uri))
            if (isAdded) Toast.makeText(requireContext(), R.string.copied, Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            if (isAdded) Toast.makeText(requireContext(), R.string.copy_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun toggleHideFavorites() {
        hideFavorites = !hideFavorites
        binding.btnHideFavorites.setBackgroundResource(
            if (hideFavorites) R.drawable.bg_filter_icon_active else R.drawable.bg_glass_circle
        )
        binding.btnHideFavorites.contentDescription = getString(
            if (hideFavorites) R.string.show_favorites else R.string.hide_favorites
        )
        viewModel.setHideFavorites(hideFavorites)
    }

    private fun shareCurrent(item: MediaItem) {
        try {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = item.mimeType.ifBlank { "*/*" }
                putExtra(Intent.EXTRA_STREAM, item.uri)
                clipData = ClipData.newRawUri(item.displayName, item.uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(send, getString(R.string.share)))
        } catch (_: Exception) {
            if (isAdded) Toast.makeText(requireContext(), R.string.share_failed, Toast.LENGTH_SHORT).show()
        }
    }

    // ─────────────────────────────────────────────
    // Date filter
    // ─────────────────────────────────────────────

    private fun applyDateFilter(from: Long, to: Long) {
        val sdf = java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale("tr"))
        binding.chipDateFilter.text = getString(
            R.string.date_range_label,
            sdf.format(java.util.Date(from)),
            sdf.format(java.util.Date(to))
        )
        binding.chipDateFilter.visibility = View.VISIBLE
        viewModel.loadMedia(fromDate = from, toDate = to)
    }

    private fun clearDateFilter() {
        binding.chipDateFilter.visibility = View.GONE
        viewModel.loadMedia(fromDate = null, toDate = null)
    }

    // ─────────────────────────────────────────────
    // Permissions
    // ─────────────────────────────────────────────

    private fun requestMediaPermissions() {
        requestPermissions(com.swipedelete.app.utils.PermissionHelper.getRequiredPermissions(), REQ_PERMISSIONS)
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PERMISSIONS) {
            if (com.swipedelete.app.utils.PermissionHelper.hasMediaPermissions(requireContext())) {
                val filter = if (selectedChip < 0) 0 else selectedChip
                selectChip(filter)
            } else {
                Toast.makeText(requireContext(), getString(R.string.permission_denied), Toast.LENGTH_LONG).show()
            }
        }
    }

    // ─────────────────────────────────────────────
    // Lifecycle
    // ─────────────────────────────────────────────

    private fun releasePlayer() {
        player?.release()
        player = null
    }

    override fun onPause() {
        super.onPause()
        // Favori onayı sistem penceresi açınca fragment bir an duraklar.
        // Videoyu orada durdurursak ses kesilip pencere kapanınca geri gelir.
        if (!favoriteDialogOpen) player?.pause()
    }

    override fun onResume() {
        super.onResume()
        if (favoriteDialogOpen) return
        if (childFragmentManager.findFragmentByTag("media_preview") == null) {
            player?.play()
        }
    }

    override fun onDestroyView() {
        (activity as? MainActivity)?.setUndoAvailable(false)
        super.onDestroyView()
        releasePlayer()
        soundManager?.release()
        soundManager = null
        _binding = null
    }

    companion object {
        private const val REQ_PERMISSIONS = 1001
    }
}
