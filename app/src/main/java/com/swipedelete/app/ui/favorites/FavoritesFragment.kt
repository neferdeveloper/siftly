package com.swipedelete.app.ui.favorites

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.swipedelete.app.R
import com.swipedelete.app.data.repository.MediaRepository
import kotlinx.coroutines.launch

class FavoritesFragment : Fragment() {

    private lateinit var recyclerView: RecyclerView
    private lateinit var emptyView: View

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_favorites, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        recyclerView = view.findViewById(R.id.rv_favorites)
        emptyView = view.findViewById(R.id.empty_state)

        view.findViewById<View>(R.id.btn_back).setOnClickListener {
            parentFragmentManager.popBackStack()
        }
        com.swipedelete.app.utils.LiquidGlass.clipCircleButtons(view)

        loadFavorites()
    }

    private fun loadFavorites() {
        viewLifecycleOwner.lifecycleScope.launch {
            val repo = MediaRepository(requireContext())
            val favorites = repo.loadFavorites()
            if (favorites.isEmpty()) {
                emptyView.visibility = View.VISIBLE
                recyclerView.visibility = View.GONE
            } else {
                emptyView.visibility = View.GONE
                recyclerView.visibility = View.VISIBLE
                view?.findViewById<android.widget.TextView>(R.id.tv_favorite_desc)?.text =
                    getString(R.string.favorite_desc, favorites.size)
                recyclerView.layoutManager = GridLayoutManager(requireContext(), 2)
                recyclerView.adapter = FavoritesAdapter(favorites) { _, index ->
                    // Open swipe screen starting at the tapped item index
                    val swipeFragment = FavoritesSwipeFragment.newInstance(startIndex = index)
                    parentFragmentManager.beginTransaction()
                        .setCustomAnimations(
                            android.R.anim.fade_in,
                            android.R.anim.fade_out,
                            android.R.anim.fade_in,
                            android.R.anim.fade_out
                        )
                        .replace(R.id.fragment_container, swipeFragment)
                        .addToBackStack("fav_swipe")
                        .commit()
                }
            }
        }
    }
}