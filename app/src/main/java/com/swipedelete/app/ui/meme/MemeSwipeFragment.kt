package com.swipedelete.app.ui.meme

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem as ExoMediaItem
import androidx.media3.exoplayer.ExoPlayer
import com.bumptech.glide.Glide
import com.google.android.material.textfield.TextInputEditText
import com.swipedelete.app.R
import com.swipedelete.app.data.model.MediaItem
import com.swipedelete.app.data.repository.MediaRepository
import com.swipedelete.app.utils.AppPreferences
import com.swipedelete.app.utils.LiquidGlass
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Meme swipe screen — same as normal swipe but has a tag input at the bottom.
 * Tags entered here are stored in AppPreferences keyed by media ID.
 */
class MemeSwipeFragment : Fragment() {

    private lateinit var repo: MediaRepository
    private lateinit var prefs: AppPreferences
    private var player: ExoPlayer? = null
    private var mediaItems: MutableList<MediaItem> = mutableListOf()
    private var currentIndex = 0
    private val currentItem get() = mediaItems.getOrNull(currentIndex)

    private var startEventX = 0f
    private var startEventY = 0f
    private var dX = 0f
    private var dY = 0f

    // Views
    private lateinit var swipeCard: View
    private lateinit var ivMedia: ImageView
    private lateinit var ivBlurBg: ImageView
    private lateinit var blurTint: View
    private lateinit var playerView: androidx.media3.ui.PlayerView
    private lateinit var stampKeep: View
    private lateinit var stampDelete: View
    private lateinit var glowLeft: View
    private lateinit var glowRight: View
    private lateinit var tvAlbum: TextView
    private lateinit var tvSize: TextView
    private lateinit var tvCounter: TextView
    private lateinit var emptyState: View
    private lateinit var progressLoading: ProgressBar
    private lateinit var etTag: TextInputEditText

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_meme_swipe, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        repo = MediaRepository(requireContext())
        prefs = AppPreferences(requireContext())

        // Bind views
        swipeCard = view.findViewById(R.id.swipe_card)
        ivMedia = view.findViewById(R.id.iv_media)
        ivBlurBg = view.findViewById(R.id.iv_blur_bg)
        blurTint = view.findViewById(R.id.blur_tint)
        playerView = view.findViewById(R.id.player_view)
        stampKeep = view.findViewById(R.id.stamp_keep)
        stampDelete = view.findViewById(R.id.stamp_delete)
        glowLeft = view.findViewById(R.id.glow_left)
        glowRight = view.findViewById(R.id.glow_right)
        tvAlbum = view.findViewById(R.id.tv_album)
        tvSize = view.findViewById(R.id.tv_size)
        tvCounter = view.findViewById(R.id.tv_counter)
        emptyState = view.findViewById(R.id.empty_state)
        progressLoading = view.findViewById(R.id.progress_loading)
        etTag = view.findViewById(R.id.et_tag)

        view.findViewById<View>(R.id.btn_back).setOnClickListener {
            parentFragmentManager.popBackStack()
        }

        view.findViewById<View>(R.id.btn_keep).setOnClickListener { v ->
            v.animate().scaleX(0.85f).scaleY(0.85f).setDuration(80).withEndAction {
                v.animate().scaleX(1f).scaleY(1f).setDuration(120)
                    .setInterpolator(OvershootInterpolator()).start()
            }.start()
            saveTagAndAdvance()
        }

        view.findViewById<View>(R.id.btn_delete).setOnClickListener { v ->
            v.animate().scaleX(0.85f).scaleY(0.85f).setDuration(80).withEndAction {
                v.animate().scaleX(1f).scaleY(1f).setDuration(120)
                    .setInterpolator(OvershootInterpolator()).start()
            }.start()
            advanceWithoutTag()
        }

        view.findViewById<View>(R.id.btn_add_tag).setOnClickListener {
            saveTagAndAdvance()
        }

        LiquidGlass.clipCircleButtons(view)

        etTag.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_DONE ||
                (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)) {
                saveTagAndAdvance()
                true
            } else false
        }

        setupSwipeGesture()
        loadMedia()
    }

    private fun loadMedia() {
        progressLoading.visibility = View.VISIBLE
        viewLifecycleOwner.lifecycleScope.launch {
            mediaItems = repo.loadMedia().toMutableList()
            progressLoading.visibility = View.GONE
            showCurrentItem()
        }
    }

    private fun showCurrentItem() {
        val item = currentItem
        if (item == null) {
            emptyState.visibility = View.VISIBLE
            swipeCard.visibility = View.GONE
            releasePlayer()
            return
        }

        emptyState.visibility = View.GONE
        swipeCard.visibility = View.VISIBLE
        swipeCard.translationX = 0f
        swipeCard.translationY = 0f
        swipeCard.rotation = 0f
        swipeCard.alpha = 1f
        stampKeep.alpha = 0f
        stampDelete.alpha = 0f
        glowLeft.alpha = 0.15f
        glowRight.alpha = 0.15f

        tvAlbum.text = item.albumName.ifBlank { "Tüm medya" }
        tvSize.text = item.fileSizeFormatted()
        tvCounter.text = "${currentIndex + 1} / ${mediaItems.size}"

        // Restore existing tag if any
        val existingTag = prefs.getMemeTag(item.id)
        etTag.setText(existingTag)
        etTag.setSelection(existingTag.length)

        if (item.isVideo) showVideo(item) else showImage(item)
    }

    private fun showImage(item: MediaItem) {
        releasePlayer()
        playerView.visibility = View.GONE
        ivMedia.visibility = View.VISIBLE

        val needsBlur = item.width > 0 && item.height > 0 && (item.width.toFloat() / item.height > 0.85f)
        if (needsBlur) {
            ivBlurBg.visibility = View.VISIBLE
            blurTint.visibility = View.VISIBLE
            Glide.with(this)
                .load(item.uri)
                .transform(
                    com.bumptech.glide.load.resource.bitmap.CenterCrop(),
                    com.swipedelete.app.utils.BlurTransformation(22f, 5)
                )
                .into(ivBlurBg)
        } else {
            ivBlurBg.visibility = View.GONE
            blurTint.visibility = View.GONE
        }
        Glide.with(this).load(item.uri).into(ivMedia)
    }

    private fun showVideo(item: MediaItem) {
        ivMedia.visibility = View.GONE
        ivBlurBg.visibility = View.GONE
        blurTint.visibility = View.GONE
        playerView.visibility = View.VISIBLE
        releasePlayer()
        player = ExoPlayer.Builder(requireContext()).build().also { exo ->
            playerView.player = exo
            exo.setMediaItem(ExoMediaItem.fromUri(item.uri))
            exo.prepare()
            exo.playWhenReady = true
            exo.volume = 0.3f
            exo.repeatMode = ExoPlayer.REPEAT_MODE_ONE
        }
    }

    private fun saveTagAndAdvance() {
        val item = currentItem ?: return
        val tag = etTag.text?.toString()?.trim() ?: ""
        if (tag.isNotEmpty()) {
            prefs.saveMemeTag(item.id, tag)
            Toast.makeText(requireContext(), "\"$tag\" kaydedildi", Toast.LENGTH_SHORT).show()
        }
        // Hide keyboard
        val imm = ContextCompat.getSystemService(requireContext(), InputMethodManager::class.java)
        imm?.hideSoftInputFromWindow(etTag.windowToken, 0)
        etTag.text?.clear()
        animateNext()
    }

    private fun advanceWithoutTag() {
        val imm = ContextCompat.getSystemService(requireContext(), InputMethodManager::class.java)
        imm?.hideSoftInputFromWindow(etTag.windowToken, 0)
        etTag.text?.clear()
        animateNext()
    }

    private fun animateNext() {
        val screenWidth = resources.displayMetrics.widthPixels.toFloat()
        swipeCard.animate()
            .translationX(screenWidth * 1.5f).alpha(0f).rotation(20f)
            .setDuration(260).setInterpolator(AccelerateInterpolator())
            .withEndAction {
                releasePlayer()
                currentIndex++
                showCurrentItem()
            }.start()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupSwipeGesture() {
        swipeCard.setOnTouchListener { v, event ->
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
                    v.translationX = newX
                    v.translationY = (event.rawY + dY) * 0.2f
                    v.rotation = newX / 25f
                    v.scaleX = 1f; v.scaleY = 1f
                    val threshold = resources.displayMetrics.widthPixels * 0.3f
                    val progress = (abs(newX) / threshold).coerceIn(0f, 1f)
                    if (newX < 0) {
                        glowLeft.alpha = 0.15f + progress * 0.65f
                        glowRight.alpha = 0.15f
                        stampDelete.alpha = progress
                        stampKeep.alpha = 0f
                    } else {
                        glowRight.alpha = 0.15f + progress * 0.65f
                        glowLeft.alpha = 0.15f
                        stampKeep.alpha = progress
                        stampDelete.alpha = 0f
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(80).start()
                    val threshold = resources.displayMetrics.widthPixels * 0.3f
                    val deltaX = event.rawX - startEventX
                    when {
                        deltaX > threshold -> saveTagAndAdvance()
                        deltaX < -threshold -> advanceWithoutTag()
                        else -> {
                            v.animate().translationX(0f).translationY(0f)
                                .rotation(0f).alpha(1f).scaleX(1f).scaleY(1f)
                                .setDuration(250).setInterpolator(OvershootInterpolator(1.2f)).start()
                            glowLeft.animate().alpha(0.15f).setDuration(200).start()
                            glowRight.animate().alpha(0.15f).setDuration(200).start()
                            stampKeep.animate().alpha(0f).setDuration(200).start()
                            stampDelete.animate().alpha(0f).setDuration(200).start()
                        }
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun releasePlayer() { player?.release(); player = null }

    override fun onPause() { super.onPause(); player?.pause() }
    override fun onResume() { super.onResume(); player?.play() }

    override fun onDestroyView() {
        super.onDestroyView()
        releasePlayer()
    }
}