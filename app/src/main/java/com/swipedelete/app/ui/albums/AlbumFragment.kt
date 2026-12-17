package com.swipedelete.app.ui.albums

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.swipedelete.app.R
import com.swipedelete.app.data.repository.MediaRepository
import kotlinx.coroutines.launch

class AlbumFragment : Fragment() {

    private val albums = mutableListOf<MediaRepository.AlbumInfo>()
    private var adapter: AlbumAdapter? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_albums, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val rv = view.findViewById<RecyclerView>(R.id.rv_albums)
        val progress = view.findViewById<ProgressBar>(R.id.progress)
        val empty = view.findViewById<TextView>(R.id.tv_empty)
        val search = view.findViewById<EditText>(R.id.et_search)
        view.findViewById<View>(R.id.btn_back).setOnClickListener {
            parentFragmentManager.popBackStack()
        }
        view.findViewById<View>(R.id.btn_search).setOnClickListener {
            search.visibility = if (search.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            if (search.visibility == View.VISIBLE) search.requestFocus()
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = apply(s?.toString().orEmpty(), empty)
        })
        rv.layoutManager = LinearLayoutManager(requireContext())
        viewLifecycleOwner.lifecycleScope.launch {
            albums.clear()
            albums.addAll(MediaRepository(requireContext()).loadAlbums())
            progress.visibility = View.GONE
            apply("", empty)
        }
    }

    private fun apply(query: String, empty: TextView) {
        val filtered = albums.filter { query.isBlank() || it.name.contains(query, ignoreCase = true) }
        adapter = AlbumAdapter(filtered) { album ->
            val frag = AlbumSwipeFragment().apply {
                arguments = Bundle().apply { putString("album_name", album.name) }
            }
            parentFragmentManager.beginTransaction()
                .setCustomAnimations(
                    android.R.anim.slide_in_left,
                    android.R.anim.fade_out,
                    android.R.anim.fade_in,
                    android.R.anim.slide_out_right
                )
                .replace(R.id.fragment_container, frag)
                .addToBackStack(null)
                .commit()
        }
        view?.findViewById<RecyclerView>(R.id.rv_albums)?.adapter = adapter
        empty.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
    }
}
