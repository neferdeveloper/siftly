package com.swipedelete.app.ui.albums

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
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
import com.swipedelete.app.ui.preview.MediaPreviewDialog
import com.swipedelete.app.utils.AppPreferences
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Swipe screen that operates only on a specific album.
 * Reuses fragment_swipe.xml layout.
 */
class AlbumSwipeFragment : Fragment(R.layout.fragment_swipe) {

    private var _binding: FragmentSwipeBinding? = null
    private val binding get() = _binding!!
    private var player: ExoPlayer? = null
    private var mediaItems: MutableList<MediaItem> = mutableListOf()
    private var currentIndex = 0
    private val currentItem get() = mediaItems.getOrNull(currentIndex)
    private lateinit var prefs: AppPreferences
    private lateinit var repo: MediaRepository

    private var startEventX = 0f
    private var startEventY = 0f
    private var dX = 0f
    private var dY = 0f

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        _binding = FragmentSwipeBinding.bind(view)
        prefs = AppPreferences(requireContext())
        repo = MediaRepository(requireContext())

        val albumName = arguments?.getString("album_name") ?: ""

        // Hide chip row and show album name instead
        binding.filterChips.visibility = View.GONE
        binding.chipDateFilter.visibility = View.GONE
        binding.btnDateFilter.visibility = View.GONE
        binding.btnHideFavorites.visibility = View.GONE

        setupSwipeGesture()
        setupButtons()

        viewLifecycleOwner.lifecycleScope.launch {
            binding.progressLoading.visibility = View.VISIBLE
            val items = repo.loadMediaForAlbum(albumName)
            mediaItems = items.toMutableList()
            binding.progressLoading.visibility = View.GONE
            showCurrentItem()
        }
    }

    private fun showCurrentItem() {
        val item = currentItem
        if (item == null) {
            binding.emptyState.visibility = View.VISIBLE
            binding.swipeCard.visibility = View.GONE
            releasePlayer()
            return
        }

        binding.emptyState.visibility = View.GONE
        binding.swipeCard.visibility = View.VISIBLE
        binding.swipeCard.translationX = 0f
        binding.swipeCard.translationY = 0f
        binding.swipeCard.rotation = 0f
        binding.swipeCard.alpha = 1f
        binding.stampKeep.alpha = 0f
        binding.stampDelete.alpha = 0f
        binding.glowLeft.alpha = 0.15f
        binding.glowRight.alpha = 0.15f

        binding.tvAlbum.text = item.albumName.ifBlank { "Albüm" }
        binding.tvSize.text = item.fileSizeFormatted()
        binding.tvType.text = if (item.isVideo) "Video" else "JPEG"
        binding.tvDate.text = item.dateAddedFormatted()

        if (item.isVideo) showVideo(item) else showImage(item)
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
        Glide.with(this).load(item.uri).into(binding.ivMedia)
    }

    private fun showVideo(item: MediaItem) {
        binding.ivMedia.visibility = View.GONE
        binding.ivBlurBg.visibility = View.GONE
        binding.blurTint.visibility = View.GONE
        binding.playerView.visibility = View.VISIBLE
        if (item.duration > 0) {
            binding.tvVideoDuration.visibility = View.VISIBLE
            val totalSec = item.duration / 1000
            binding.tvVideoDuration.text = String.format("%d:%02d", totalSec / 60, totalSec % 60)
        }
        player?.release()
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
            exo.repeatMode = ExoPlayer.REPEAT_MODE_ONE
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupSwipeGesture() {
        binding.swipeCard.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    dX = v.x - event.rawX
                    dY = v.y - event.rawY
                    startEventX = event.rawX
                    startEventY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val newX = event.rawX + dX
                    val newY = event.rawY + dY
                    v.translationX = newX
                    v.translationY = newY * 0.25f
                    v.rotation = newX / 25f
                    val screenWidth = resources.displayMetrics.widthPixels.toFloat()
                    val threshold = screenWidth * (prefs.swipeThresholdPercent / 100f)
                    val progress = (abs(newX) / threshold).coerceIn(0f, 1f)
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
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val screenWidth = resources.displayMetrics.widthPixels.toFloat()
                    val threshold = screenWidth * (prefs.swipeThresholdPercent / 100f)
                    val deltaX = event.rawX - startEventX
                    val deltaY = event.rawY - startEventY
                    val totalDist = Math.sqrt((deltaX * deltaX + deltaY * deltaY).toDouble()).toFloat()
                    when {
                        deltaX < -threshold -> doSwipeLeft()
                        deltaX > threshold -> doSwipeRight()
                        totalDist < 20f -> { snapBack(v); openPreviewDialog() }
                        else -> snapBack(v)
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun openPreviewDialog() {
        val item = currentItem ?: return
        player?.pause()
        val dialog = MediaPreviewDialog.newInstance(item.uri, item.displayName, item.isVideo)
        dialog.setOnDismissCallback {
            if (currentItem?.isVideo == true) player?.play()
        }
        dialog.show(childFragmentManager, "preview")
    }

    private fun doSwipeLeft() {
        val item = currentItem ?: return
        val screenWidth = resources.displayMetrics.widthPixels.toFloat()
        binding.swipeCard.animate()
            .translationX(-screenWidth * 1.5f).alpha(0f).rotation(-30f)
            .setDuration(280).setInterpolator(AccelerateInterpolator())
            .withEndAction {
                releasePlayer()
                viewLifecycleOwner.lifecycleScope.launch { repo.moveToTrash(item) }
                mediaItems.removeAt(currentIndex)
                if (currentIndex >= mediaItems.size && currentIndex > 0) currentIndex--
                showCurrentItem()
            }.start()
    }

    private fun doSwipeRight() {
        val item = currentItem ?: return
        val screenWidth = resources.displayMetrics.widthPixels.toFloat()
        binding.swipeCard.animate()
            .translationX(screenWidth * 1.5f).alpha(0f).rotation(30f)
            .setDuration(280).setInterpolator(AccelerateInterpolator())
            .withEndAction {
                releasePlayer()
                viewLifecycleOwner.lifecycleScope.launch { repo.skipItem(item) }
                mediaItems.removeAt(currentIndex)
                if (currentIndex >= mediaItems.size && currentIndex > 0) currentIndex--
                showCurrentItem()
            }.start()
    }

    private fun snapBack(v: View) {
        v.animate().translationX(0f).translationY(0f).rotation(0f).alpha(1f)
            .scaleX(1f).scaleY(1f)
            .setDuration(250).setInterpolator(DecelerateInterpolator()).start()
        binding.glowLeft.animate().alpha(0.15f).setDuration(200).start()
        binding.glowRight.animate().alpha(0.15f).setDuration(200).start()
        binding.stampKeep.animate().alpha(0f).setDuration(200).start()
        binding.stampDelete.animate().alpha(0f).setDuration(200).start()
    }

    private fun setupButtons() {
        binding.btnDelete.setOnClickListener { v ->
            v.animate().scaleX(0.85f).scaleY(0.85f).setDuration(80).withEndAction {
                v.animate().scaleX(1f).scaleY(1f).setDuration(120)
                    .setInterpolator(android.view.animation.OvershootInterpolator()).start()
            }.start()
            currentItem?.let { doSwipeLeft() }
        }
        binding.btnKeep.setOnClickListener { v ->
            v.animate().scaleX(0.85f).scaleY(0.85f).setDuration(80).withEndAction {
                v.animate().scaleX(1f).scaleY(1f).setDuration(120)
                    .setInterpolator(android.view.animation.OvershootInterpolator()).start()
            }.start()
            currentItem?.let { doSwipeRight() }
        }
        binding.btnShare.setOnClickListener { currentItem?.let { showShareSheet(it) } }
        binding.btnFavorite.visibility = View.GONE // no favorite in album mode
        binding.btnHideFavorites.visibility = View.GONE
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

    private fun releasePlayer() { player?.release(); player = null }

    override fun onPause() {
        super.onPause()
        player?.pause()
    }
    override fun onResume() { super.onResume(); player?.play() }

    override fun onDestroyView() {
        super.onDestroyView()
        releasePlayer()
        _binding = null
    }
}
