package com.swipedelete.app.ui.trash

import android.app.Activity
import android.content.IntentSender
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.swipedelete.app.R
import com.swipedelete.app.data.model.TrashItem
import com.swipedelete.app.databinding.DialogTrashItemDetailBinding
import com.swipedelete.app.databinding.FragmentTrashBinding
import com.swipedelete.app.utils.AppPreferences
import com.swipedelete.app.utils.FileSizeFormatter
import com.swipedelete.app.utils.LiquidGlass
import com.swipedelete.app.utils.SoundManager
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class TrashFragment : Fragment(R.layout.fragment_trash) {

    private var _binding: FragmentTrashBinding? = null
    private val binding get() = _binding!!
    private var soundManager: SoundManager? = null

    private val viewModel: TrashViewModel by viewModels()
    private lateinit var adapter: TrashAdapter
    private lateinit var prefs: AppPreferences

    // Items waiting for system delete confirmation (Android 11+)
    private var pendingDeleteItems: List<TrashItem> = emptyList()

    // Launcher for system delete permission dialog (Android 11+)
    private lateinit var deletePermissionLauncher: ActivityResultLauncher<IntentSenderRequest>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        deletePermissionLauncher = registerForActivityResult(
            ActivityResultContracts.StartIntentSenderForResult()
        ) { result ->
            viewModel.completePendingDelete(result.resultCode == Activity.RESULT_OK,
                onDone = { context?.let { Toast.makeText(it, R.string.deleted_success, Toast.LENGTH_SHORT).show() } },
                onNeedsPermission = { launchDeletePermission(it, emptyList()) })
            pendingDeleteItems = emptyList()
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        _binding = FragmentTrashBinding.bind(view)
        soundManager = SoundManager(requireContext())
        prefs = AppPreferences(requireContext())

        setupRecyclerView()
        setupButtons()
        observeViewModel()
        LiquidGlass.clipCircleButtons(view)
    }

    private fun setupRecyclerView() {
        adapter = TrashAdapter(
            prefs = prefs,
            onItemClick = { item -> showItemDetail(item) },
            onSelectionChanged = { updateSelectionUI() }
        )
        binding.rvTrash.layoutManager = GridLayoutManager(requireContext(), 2)
        binding.rvTrash.adapter = adapter
        if (binding.rvTrash.itemDecorationCount == 0) {
            val gap = (10 * resources.displayMetrics.density).toInt()
            binding.rvTrash.addItemDecoration(object : RecyclerView.ItemDecoration() {
                override fun getItemOffsets(
                    outRect: android.graphics.Rect,
                    view: View,
                    parent: RecyclerView,
                    state: RecyclerView.State
                ) {
                    val pos = parent.getChildAdapterPosition(view)
                    if (pos == RecyclerView.NO_POSITION) return
                    outRect.bottom = gap
                    if (pos % 2 == 0) outRect.right = gap / 2 else outRect.left = gap / 2
                }
            })
        }
    }

    private fun launchDeletePermission(intentSender: IntentSender, items: List<TrashItem>) {
        pendingDeleteItems = items
        deletePermissionLauncher.launch(
            IntentSenderRequest.Builder(intentSender).build()
        )
    }

    private fun setupButtons() {
        binding.btnSelectMode.setOnClickListener {
            if (adapter.selectionMode) {
                adapter.clearSelection()
                updateSelectionUI()
            } else {
                val first = adapter.currentList.firstOrNull() ?: return@setOnClickListener
                adapter.enterSelectionMode(first)
                updateSelectionUI()
            }
        }

        binding.btnCancelSelect.setOnClickListener {
            adapter.clearSelection()
            updateSelectionUI()
        }

        binding.btnEmptyTrash.setOnClickListener {
            if (adapter.currentList.isEmpty()) return@setOnClickListener
            val ctx = context ?: return@setOnClickListener
            val reclaimable = FileSizeFormatter.format(adapter.currentList.sumOf { it.size })
            AlertDialog.Builder(ctx)
                .setTitle(getString(R.string.confirm_empty_trash_title))
                .setMessage(getString(R.string.confirm_empty_trash_msg_with_size, reclaimable))
                .setPositiveButton(R.string.trash_delete_action) { _, _ ->
                    soundManager?.playTrashEmpty()
                    val itemsToDelete = adapter.currentList.toList()
                    viewModel.emptyTrash(
                        onDone = {
                            if (!isAdded) return@emptyTrash
                            context?.let { c ->
                                Toast.makeText(c, getString(R.string.deleted_success), Toast.LENGTH_SHORT).show()
                            }
                        },
                        onNeedsPermission = { intentSender ->
                            if (isAdded) launchDeletePermission(intentSender, itemsToDelete)
                        }
                    )
                }
                .setNegativeButton(getString(R.string.cancel), null)
                .show().apply {
                    getButton(android.content.DialogInterface.BUTTON_POSITIVE)
                        .setTextColor(context.getColor(R.color.secondary))
                }
        }

        binding.btnRestoreSelected.setOnClickListener {
            val selected = adapter.getSelectedItems()
            if (selected.isEmpty()) return@setOnClickListener
            viewModel.restoreMultiple(selected) {
                if (!isAdded) return@restoreMultiple
                adapter.clearSelection()
                updateSelectionUI()
                context?.let { c ->
                    Toast.makeText(c, getString(R.string.restored_success), Toast.LENGTH_SHORT).show()
                }
            }
        }

        binding.btnDeleteSelected.setOnClickListener {
            val selected = adapter.getSelectedItems()
            if (selected.isEmpty()) return@setOnClickListener
            AlertDialog.Builder(requireContext())
                .setTitle(getString(R.string.confirm_delete_title))
                .setMessage(getString(R.string.confirm_delete_selected_msg, selected.size))
                .setPositiveButton(R.string.trash_delete_action) { _, _ ->
                    viewModel.deleteMultiple(
                        selected,
                        onDone = {
                            if (_binding == null) return@deleteMultiple
                            adapter.clearSelection()
                            updateSelectionUI()
                            context?.let { Toast.makeText(it, R.string.deleted_success, Toast.LENGTH_SHORT).show() }
                        },
                        onNeedsPermission = { intentSender ->
                            if (_binding == null) return@deleteMultiple
                            adapter.clearSelection()
                            updateSelectionUI()
                            launchDeletePermission(intentSender, selected)
                        }
                    )
                }
                .setNegativeButton(getString(R.string.cancel), null)
                .show().apply {
                    getButton(android.content.DialogInterface.BUTTON_POSITIVE)
                        .setTextColor(context.getColor(R.color.secondary))
                }
        }
    }

    private fun observeViewModel() {
        viewModel.error.observe(viewLifecycleOwner) { failed ->
            if (failed == true) {
                Toast.makeText(requireContext(), R.string.operation_failed, Toast.LENGTH_LONG).show()
                viewModel.consumeError()
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.trashItems.collectLatest { items ->
                adapter.submitList(items)
                val size = FileSizeFormatter.format(items.sumOf { it.size })
                binding.tvItemCount.text = getString(R.string.trash_summary, items.size, size)
                binding.emptyState.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
                binding.rvTrash.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
                binding.btnEmptyTrash.visibility = if (items.isEmpty() || adapter.selectionMode) View.GONE else View.VISIBLE
                binding.btnSelectMode.isEnabled = items.isNotEmpty()
                binding.btnSelectMode.alpha = if (items.isEmpty()) 0.4f else 1f
                if (items.isEmpty() && adapter.selectionMode) {
                    adapter.clearSelection()
                    updateSelectionUI()
                }
                updateEmptyTrashButton(items)
            }
        }
    }

    private fun updateSelectionUI() {
        val selectionMode = adapter.selectionMode
        binding.btnEmptyTrash.visibility =
            if (selectionMode || adapter.currentList.isEmpty()) View.GONE else View.VISIBLE
        with(binding.btnSelectMode) {
            isSelected = selectionMode
            setImageResource(if (selectionMode) R.drawable.ic_close else R.drawable.ic_select_items)
            contentDescription = getString(if (selectionMode) R.string.cancel else R.string.trash_select_items)
            tooltipText = contentDescription
        }
        binding.selectionBar.visibility = if (selectionMode) View.VISIBLE else View.GONE
        val count = adapter.getSelectedItems().size
        listOf(binding.btnRestoreSelected, binding.btnDeleteSelected).forEach {
            it.isEnabled = count > 0
            it.alpha = if (count > 0) 1f else 0.4f
        }
        binding.tvSelectedCount.text = getString(R.string.trash_selected, count)
    }

    private fun updateEmptyTrashButton(items: List<TrashItem>) {
        if (items.isEmpty()) {
            binding.btnEmptyTrash.text = getString(R.string.trash_empty_button)
            binding.btnEmptyTrash.isEnabled = false
            return
        }
        val reclaimable = FileSizeFormatter.format(items.sumOf { it.size })
        binding.btnEmptyTrash.text = getString(R.string.trash_empty_button_with_size, reclaimable)
        binding.btnEmptyTrash.isEnabled = true
    }

    private fun showItemDetail(item: TrashItem) {
        val dialog = BottomSheetDialog(requireContext())
        val detailBinding = DialogTrashItemDetailBinding.inflate(layoutInflater)
        detailBinding.root.clipToOutline = true
        detailBinding.btnDetailClose.setOnClickListener { dialog.dismiss() }

        Glide.with(this)
            .load(Uri.parse(item.uri))
            .centerCrop()
            .into(detailBinding.ivPreview)

        detailBinding.tvFileName.text = item.displayName
        val type = if (item.isVideo) "Video" else "Görsel"
        detailBinding.tvDetails.text = "${item.fileSizeFormatted()} · $type · ${item.albumName}"

        val daysLeft = item.daysRemaining(prefs.trashDurationDays)
        detailBinding.tvDaysRemaining.text = if (daysLeft == 0) getString(R.string.trash_awaiting_confirmation)
            else getString(R.string.days_remaining, daysLeft)

        detailBinding.btnRestore.setOnClickListener {
            dialog.dismiss()
            viewModel.restore(item) {
                context?.let { Toast.makeText(it, R.string.restored_success, Toast.LENGTH_SHORT).show() }
            }
        }

        detailBinding.btnDeletePermanent.setOnClickListener {
            dialog.dismiss()
            AlertDialog.Builder(requireContext())
                .setTitle(getString(R.string.confirm_delete_title))
                .setMessage(getString(R.string.confirm_delete_msg))
                .setPositiveButton(R.string.trash_delete_action) { _, _ ->
                    viewModel.deletePermanently(
                        item,
                        onDone = {
                            context?.let { Toast.makeText(it, R.string.deleted_success, Toast.LENGTH_SHORT).show() }
                        },
                        onNeedsPermission = { intentSender ->
                            launchDeletePermission(intentSender, listOf(item))
                        }
                    )
                }
                .setNegativeButton(getString(R.string.cancel), null)
                .show().apply {
                    getButton(android.content.DialogInterface.BUTTON_POSITIVE)
                        .setTextColor(context.getColor(R.color.secondary))
                }
        }

        dialog.setContentView(detailBinding.root)
        dialog.show()
    }

    override fun onResume() {
        super.onResume()
        viewModel.refresh()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        soundManager?.release()
        soundManager = null
        _binding = null
    }
}
