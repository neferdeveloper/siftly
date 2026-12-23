package com.swipedelete.app.ui.favorites

import android.os.Bundle
import android.view.View
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import com.swipedelete.app.R
import com.swipedelete.app.data.repository.MediaRepository
import com.swipedelete.app.databinding.FragmentFavoritesBinding
import com.swipedelete.app.ui.main.bindLibrarySearch
import kotlinx.coroutines.launch

class FavoritesFragment : Fragment(R.layout.fragment_favorites) {
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val binding = FragmentFavoritesBinding.bind(view)
        binding.btnBack.setOnClickListener { parentFragmentManager.popBackStack() }
        bindLibrarySearch(binding.btnSearch, binding.etSearch)
        binding.rvFavorites.layoutManager = GridLayoutManager(requireContext(), 2)
        viewLifecycleOwner.lifecycleScope.launch {
            val favorites = MediaRepository(requireContext()).loadFavorites()
            val adapter = FavoritesAdapter(emptyList()) { item, _ ->
                val index = favorites.indexOfFirst { it.uri == item.uri }
                if (index >= 0) parentFragmentManager.beginTransaction()
                    .setCustomAnimations(android.R.anim.fade_in, android.R.anim.fade_out)
                    .replace(R.id.fragment_container, FavoritesSwipeFragment.newInstance(index))
                    .addToBackStack("fav_swipe")
                    .commit()
            }
            binding.rvFavorites.adapter = adapter
            fun filter() {
                val query = binding.etSearch.text.toString().trim()
                val matches = favorites.filter {
                    it.displayName.contains(query, true) || it.albumName.contains(query, true)
                }
                adapter.submit(matches)
                binding.rvFavorites.isVisible = matches.isNotEmpty()
                binding.emptyState.isVisible = favorites.isEmpty()
                binding.tvFavoriteDesc.isVisible = favorites.isNotEmpty()
                binding.tvFavoriteDesc.text = if (matches.isEmpty()) getString(R.string.favorites_none)
                    else getString(R.string.favorite_desc, matches.size)
            }
            binding.etSearch.doAfterTextChanged { filter() }
            filter()
        }
    }
}
