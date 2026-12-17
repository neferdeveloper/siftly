package com.swipedelete.app.ui.preview

import android.app.Dialog
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import androidx.fragment.app.DialogFragment
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import com.bumptech.glide.Glide
import com.swipedelete.app.R
import com.swipedelete.app.databinding.DialogMediaPreviewBinding

/**
 * Full-screen animated popup for previewing photos (with pinch-zoom) and videos.
 * Opens with a smooth scale+fade-in animation, closes with scale+fade-out.
 * Background is blurred/dimmed using WindowManager blur (API 31+) or dark overlay.
 */
class MediaPreviewDialog : DialogFragment() {

    private var _binding: DialogMediaPreviewBinding? = null
    private val binding get() = _binding!!

    private var player: ExoPlayer? = null
    private var onDismissCallback: (() -> Unit)? = null

    companion object {
        private const val ARG_URI = "arg_uri"
        private const val ARG_TITLE = "arg_title"
        private const val ARG_IS_VIDEO = "arg_is_video"

        fun newInstance(uri: Uri, title: String, isVideo: Boolean): MediaPreviewDialog {
            return MediaPreviewDialog().apply {
                arguments = Bundle().apply {
                    putString(ARG_URI, uri.toString())
                    putString(ARG_TITLE, title)
                    putBoolean(ARG_IS_VIDEO, isVideo)
                }
            }
        }
    }

    fun setOnDismissCallback(callback: () -> Unit) {
        onDismissCallback = callback
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val dialog = super.onCreateDialog(savedInstanceState)
        dialog.window?.apply {
            requestFeature(Window.FEATURE_NO_TITLE)
            setBackgroundDrawableResource(android.R.color.transparent)
            addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            statusBarColor = android.graphics.Color.TRANSPARENT
            navigationBarColor = android.graphics.Color.TRANSPARENT

            // Enable background blur (Android 12+)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                attributes = attributes?.apply {
                    blurBehindRadius = 24
                }
            }
        }
        return dialog
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = DialogMediaPreviewBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setWindowAnimations(R.style.PopupAnimation)
            setDimAmount(0.85f)
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val uriStr = arguments?.getString(ARG_URI) ?: run { dismiss(); return }
        val uri = Uri.parse(uriStr)
        val isVideo = arguments?.getBoolean(ARG_IS_VIDEO, false) ?: false

        binding.btnPopupClose.setOnClickListener { dismiss() }
        binding.root.setOnClickListener { dismiss() }
        binding.ivZoom.setOnClickListener { }
        binding.playerViewPopup.setOnClickListener { }

        if (isVideo) {
            binding.tvZoomPercent.visibility = View.GONE
            binding.tvZoomHint.visibility = View.GONE
            showVideo(uri)
        } else {
            binding.tvZoomPercent.visibility = View.VISIBLE
            binding.tvZoomHint.visibility = View.VISIBLE
            binding.ivZoom.onZoomChanged = {
                if (_binding != null) {
                    binding.tvZoomPercent.text = getString(
                        R.string.preview_zoom_percent,
                        binding.ivZoom.zoomPercent()
                    )
                    binding.tvZoomHint.visibility = View.GONE
                }
            }
            showImage(uri)
        }
    }

    private fun showImage(uri: Uri) {
        binding.playerViewPopup.visibility = View.GONE
        binding.ivZoom.visibility = View.VISIBLE
        Glide.with(binding.ivZoom)
            .load(uri)
            .dontTransform()
            .into(binding.ivZoom)
    }

    private fun showVideo(uri: Uri) {
        binding.ivZoom.visibility = View.GONE
        binding.playerViewPopup.visibility = View.VISIBLE

        player = ExoPlayer.Builder(requireContext()).build().also { exo ->
            binding.playerViewPopup.player = exo
            exo.setMediaItem(MediaItem.fromUri(uri))
            exo.prepare()
            exo.playWhenReady = true
        }
    }

    override fun onPause() {
        super.onPause()
        player?.pause()
    }

    override fun onResume() {
        super.onResume()
        player?.play()
    }

    override fun onDismiss(dialog: android.content.DialogInterface) {
        super.onDismiss(dialog)
        onDismissCallback?.invoke()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        player?.release()
        player = null
        _binding = null
    }
}