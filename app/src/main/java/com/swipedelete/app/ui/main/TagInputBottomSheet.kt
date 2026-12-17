package com.swipedelete.app.ui.main

import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.core.content.getSystemService
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.swipedelete.app.data.db.AppDatabase
import com.swipedelete.app.data.model.MediaItem
import com.swipedelete.app.data.model.TagItem
import com.swipedelete.app.databinding.DialogTagInputBinding
import kotlinx.coroutines.launch

class TagInputBottomSheet : BottomSheetDialogFragment() {

    private var _binding: DialogTagInputBinding? = null
    private val binding get() = _binding!!


    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = DialogTagInputBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        // Show keyboard automatically
        binding.etTag.post {
            if (_binding == null || !isAdded) return@post
            binding.etTag.requestFocus()
            val imm = requireContext().getSystemService<InputMethodManager>()
            imm?.showSoftInput(binding.etTag, InputMethodManager.SHOW_IMPLICIT)
        }

        // Handle Done key on keyboard
        binding.etTag.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_DONE ||
                (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            ) {
                saveTag()
                true
            } else false
        }

        binding.btnAddTag.setOnClickListener { saveTag() }
    }

    private fun saveTag() {
        if (!binding.btnAddTag.isEnabled) return
        val tagText = binding.etTag.text?.toString()?.trim() ?: ""
        if (tagText.isBlank()) {
            binding.etTag.error = "Etiket boş olamaz"
            return
        }

        val db = AppDatabase.getInstance(requireContext())
        val tag = TagItem(
            mediaId = requireArguments().getLong("mediaId"),
            mediaUriString = requireNotNull(requireArguments().getString("uri")),
            tag = tagText
        )
        binding.btnAddTag.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                db.tagDao().insertTag(tag)
                parentFragmentManager.setFragmentResult(RESULT, Bundle().apply { putString("tag", tagText) })
                dismissAllowingStateLoss()
            } catch (_: android.database.SQLException) {
                binding.btnAddTag.isEnabled = true
                binding.etTag.error = getString(com.swipedelete.app.R.string.operation_failed)
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val RESULT = "saved_tag"

        fun newInstance(item: MediaItem) = TagInputBottomSheet().apply {
            arguments = Bundle().apply {
                putLong("mediaId", item.id)
                putString("uri", item.uri.toString())
            }
        }
    }
}
