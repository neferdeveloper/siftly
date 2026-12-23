package com.swipedelete.app.ui.main

import android.app.Activity
import android.widget.EditText
import android.widget.ImageView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import com.swipedelete.app.R
import com.swipedelete.app.data.model.MediaItem
import com.swipedelete.app.databinding.FragmentSwipeBinding
import com.swipedelete.app.ui.edit.EditMediaActivity

fun Fragment.bindLibrarySearch(button: ImageView, field: EditText) {
    button.setOnClickListener {
        val keyboard = WindowInsetsControllerCompat(requireActivity().window, field)
        field.isVisible = !field.isVisible
        button.setImageResource(if (field.isVisible) R.drawable.ic_close else R.drawable.ic_search)
        if (field.isVisible) {
            field.requestFocus()
            keyboard.show(WindowInsetsCompat.Type.ime())
        } else {
            field.text.clear()
            field.clearFocus()
            keyboard.hide(WindowInsetsCompat.Type.ime())
        }
    }
}

/** Keep the shared swipe toolbar functional in both album and favorite collections. */
class CollectionControls(private val fragment: Fragment, private val current: () -> MediaItem?,
                         onEdited: () -> Unit) {
    private val edit = fragment.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == Activity.RESULT_OK && fragment.view != null) onEdited()
    }

    fun bind(binding: FragmentSwipeBinding, title: String) {
        binding.collectionBack.apply {
            isVisible = true
            text = title
            contentDescription = fragment.getString(R.string.album_back) + ", " + title
            setOnClickListener { fragment.parentFragmentManager.popBackStack() }
        }
        val manager = fragment.childFragmentManager
        manager.setFragmentResultListener(TagInputBottomSheet.RESULT, fragment.viewLifecycleOwner) { _, _ ->
            android.widget.Toast.makeText(fragment.requireContext(), R.string.tag_added, android.widget.Toast.LENGTH_SHORT).show()
        }
        binding.btnTag.setOnClickListener {
            current()?.let { TagInputBottomSheet.newInstance(it).show(manager, "tag_input") }
        }
        binding.btnAddToAlbum.setOnClickListener {
            current()?.let { AddToAlbumBottomSheet.newInstance(it.uri).show(manager, "album") }
        }
        binding.btnEdit.setOnClickListener {
            current()?.takeUnless { it.isVideo }?.let {
                edit.launch(EditMediaActivity.newIntent(fragment.requireContext(), it.uri, it.id))
            }
        }
    }
}
