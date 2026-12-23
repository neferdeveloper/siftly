package com.swipedelete.app.ui.main

import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.bumptech.glide.Glide
import com.swipedelete.app.R
import com.swipedelete.app.data.db.AppDatabase
import com.swipedelete.app.data.repository.MediaRepository
import com.swipedelete.app.databinding.FragmentHomeBinding
import com.swipedelete.app.databinding.IncludeHomeCategoryBinding
import com.swipedelete.app.databinding.IncludeHomeToolBinding
import com.swipedelete.app.ui.albums.AlbumFragment
import com.swipedelete.app.ui.duplicates.DuplicateFinderFragment
import com.swipedelete.app.ui.favorites.FavoritesFragment
import com.swipedelete.app.ui.meme.MemeFinderFragment
import com.swipedelete.app.utils.LiquidGlass
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class HomeFragment : Fragment(R.layout.fragment_home) {

    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        _binding = FragmentHomeBinding.bind(view)

        val green = R.drawable.bg_category_green
        val coral = R.drawable.bg_category_coral
        bindCategory(binding.cardPhotos.root, R.drawable.ic_image, R.string.home_photos_title, green)
        bindCategory(binding.cardVideos.root, R.drawable.ic_play, R.string.home_videos_title, green)
        bindCategory(binding.cardFavorites.root, R.drawable.ic_favorite_border, R.string.home_favorites_title, green)
        bindCategory(binding.cardTrashSummary.root, R.drawable.ic_trash, R.string.home_trash_title, coral, R.drawable.ic_arrow_up_right_coral)
        bindTool(binding.cardAlbums.root, R.drawable.ic_folder, R.string.home_albums_title)
        bindTool(binding.cardDuplicates.root, R.drawable.ic_copy, R.string.home_duplicates_title)

        setupCards()
        observeTrashCount()
        if (!com.swipedelete.app.utils.PermissionHelper.hasMediaPermissions(requireContext())) {
            mediaPermissionLauncher.launch(com.swipedelete.app.utils.PermissionHelper.getRequiredPermissions())
        }
        LiquidGlass.clipCircleButtons(view)
    }

    private val mediaPermissionLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { if (_binding != null) { refreshGallery() } }

    override fun onResume() {
        super.onResume()
        if (_binding != null) { refreshGallery() }
    }

    private var refreshJob: Job? = null

    private fun refreshGallery() {
        refreshJob?.cancel()
        val repo = MediaRepository(requireContext().applicationContext)
        refreshJob = viewLifecycleOwner.lifecycleScope.launch {
            val summary = try {
                repo.gallerySummary()
            } catch (_: SecurityException) {
                MediaRepository.GallerySummary(0, 0, 0, null)
            }
            binding.tvMixedCount.text = getString(R.string.home_mixed_count, summary.photos + summary.videos)
            categoryCount(binding.cardPhotos.root).text = getString(R.string.home_media_count, summary.photos)
            categoryCount(binding.cardVideos.root).text = getString(R.string.home_media_count, summary.videos)
            categoryCount(binding.cardFavorites.root).text = getString(R.string.home_kept_count, summary.favorites)
            Glide.with(binding.ivMixedCover)
                .load(summary.cover)
                .centerCrop()
                .placeholder(R.drawable.bg_hero_mixed)
                .error(R.drawable.bg_hero_mixed)
                .into(binding.ivMixedCover)
        }
    }

    private fun bindCategory(
        card: FrameLayout,
        icon: Int,
        title: Int,
        background: Int,
        arrow: Int = R.drawable.ic_arrow_up_right
    ) {
        val row = IncludeHomeCategoryBinding.bind(card)
        row.ivCategoryIcon.setImageResource(icon)
        row.ivCategoryIcon.setColorFilter(when(icon) {
            R.drawable.ic_play -> 0xFFBCAFFF.toInt()
            R.drawable.ic_favorite_border -> 0xFFFFA6A1.toInt()
            R.drawable.ic_trash -> 0xFF9FD2FF.toInt()
            else -> requireContext().getColor(R.color.photo_icon)
        })
        row.ivCategoryArrow.setImageResource(arrow)
        val configuration = resources.configuration
        if (row.ivCategoryArrow.visibility == View.VISIBLE &&
            (configuration.screenWidthDp < 360 || configuration.fontScale > 1.15f)) {
            row.ivCategoryArrow.visibility = View.GONE
            val padding = (7 * resources.displayMetrics.density).toInt()
            (row.ivCategoryIcon.parent as View).setPaddingRelative(padding, 0, padding, 0)
        }
        row.tvCategoryTitle.setText(title)
        card.setBackgroundResource(background)
    }

    private fun bindTool(card: FrameLayout, icon: Int, label: Int) {
        val row = IncludeHomeToolBinding.bind(card)
        row.ivToolIcon.setImageResource(icon)
        row.tvToolLabel.setText(label)
    }

    private fun setupCards() {
        LiquidGlass.press(binding.cardFavorites.root) { open(FavoritesFragment(), "favorites") }
        LiquidGlass.press(binding.cardMixed) { (activity as? MainActivity)?.navigateToSwipe(0) }
        LiquidGlass.press(binding.cardPhotos.root) { (activity as? MainActivity)?.navigateToSwipe(1) }
        LiquidGlass.press(binding.cardVideos.root) { (activity as? MainActivity)?.navigateToSwipe(2) }
        LiquidGlass.press(binding.cardTrashSummary.root) { (activity as? MainActivity)?.navigateToTab(2) }
        LiquidGlass.press(binding.btnCalendar) {
            parentFragmentManager.beginTransaction()
                .replace(R.id.fragment_container, DateRangeFragment())
                .addToBackStack("date_range")
                .commit()
        }
        LiquidGlass.press(binding.cardAlbums.root) { open(AlbumFragment(), "albums") }
        LiquidGlass.press(binding.cardMeme) { open(MemeFinderFragment(), "meme") }
        LiquidGlass.press(binding.cardDuplicates.root) { open(DuplicateFinderFragment(), "duplicates") }
    }

    private fun open(fragment: Fragment, name: String) {
        parentFragmentManager.beginTransaction()
            .setCustomAnimations(
                android.R.anim.slide_in_left,
                android.R.anim.fade_out,
                android.R.anim.fade_in,
                android.R.anim.slide_out_right
            )
            .replace(R.id.fragment_container, fragment)
            .addToBackStack(name)
            .commit()
    }

    private fun observeTrashCount() {
        val dao = AppDatabase.getInstance(requireContext()).trashDao()
        viewLifecycleOwner.lifecycleScope.launch {
            dao.getCount().collectLatest { count ->
                categoryCount(binding.cardTrashSummary.root).text =
                    getString(R.string.home_media_count, count)
            }
        }
    }

    private fun categoryCount(card: View): TextView =
        IncludeHomeCategoryBinding.bind(card).tvCategoryCount

    override fun onDestroyView() {
        super.onDestroyView()
        refreshJob = null
        _binding = null
    }
}

