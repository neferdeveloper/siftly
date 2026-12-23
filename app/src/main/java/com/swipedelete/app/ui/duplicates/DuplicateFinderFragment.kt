package com.swipedelete.app.ui.duplicates

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.recyclerview.widget.LinearLayoutManager
import com.swipedelete.app.R
import com.swipedelete.app.data.model.MediaItem
import com.swipedelete.app.databinding.FragmentDuplicateFinderBinding
import com.swipedelete.app.ui.preview.MediaPreviewDialog
import com.swipedelete.app.utils.FileSizeFormatter

class DuplicateFinderFragment : Fragment(R.layout.fragment_duplicate_finder) {
    private val scan: DuplicateScanViewModel by activityViewModels()
    private val allGroups get() = scan.groups.value.orEmpty()
    private val deleteRequestLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        scan.finishDeletion(if (result.resultCode == Activity.RESULT_OK) scan.pendingDeletion else emptyList())
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val binding = FragmentDuplicateFinderBinding.bind(view)
        binding.btnBack.setOnClickListener { parentFragmentManager.popBackStack() }
        com.swipedelete.app.utils.LiquidGlass.clipCircleButtons(view)
        val adapter = DuplicateGroupAdapter(
            groups = emptyList(),
            onPreview = { item ->
                MediaPreviewDialog.newInstance(item.uri, item.displayName, item.isVideo)
                    .show(childFragmentManager, "dup_preview")
            },
            onSelectionChanged = { refreshSummary(binding) }
        )
        binding.rvDuplicates.layoutManager = LinearLayoutManager(requireContext())
        binding.rvDuplicates.itemAnimator = null
        binding.rvDuplicates.adapter = adapter
        scan.restore()
        binding.btnAnalyze.setOnClickListener { scan.start() }
        binding.btnRescan.setOnClickListener { scan.start() }
        binding.btnDeleteSelected.setOnClickListener { deleteSelectedAcrossGroups() }

        scan.groups.observe(viewLifecycleOwner) { groups ->
            adapter.submit(groups)
            refreshSummary(binding)
        }
        var lastPhase: ScanPhase? = null
        scan.progress.observe(viewLifecycleOwner) { status ->
            binding.progress.isVisible = status.running
            binding.progress.isIndeterminate = status.running && status.total == 0
            binding.progress.max = status.total.coerceAtLeast(1)
            binding.progress.progress = status.scanned
            binding.tvProgressDetail.isVisible = status.running || status.phase == ScanPhase.FINISHED || status.phase == ScanPhase.SAVED
            binding.tvProgressDetail.text = when {
                status.phase == ScanPhase.SAVED && status.scanned < status.reused ->
                    getString(R.string.duplicate_resume, status.reused)
                !status.running -> getString(R.string.scan_counts, status.reused, status.total - status.reused)
                status.total == 0 -> getString(R.string.duplicate_preparing)
                else -> getString(R.string.duplicate_progress, status.scanned, status.total, status.reused)
            }
            if (lastPhase != status.phase) {
                lastPhase = status.phase
                refreshSummary(binding)
            }
        }
    }

    private fun refreshSummary(binding: FragmentDuplicateFinderBinding) = with(binding) {
        val phase = scan.progress.value!!.phase
        val groups = allGroups
        val hasGroups = groups.isNotEmpty()
        val resume = phase == ScanPhase.SAVED && !hasGroups
        scanIntro.isVisible = phase == ScanPhase.IDLE || resume
        btnAnalyze.setText(if (resume) R.string.duplicate_continue else R.string.analyze_start)
        btnRescan.isVisible = phase == ScanPhase.FINISHED || phase == ScanPhase.FAILED ||
            (phase == ScanPhase.SAVED && hasGroups)
        emptyState.isVisible = !hasGroups && phase == ScanPhase.FINISHED
        rvDuplicates.isVisible = hasGroups
        summaryCard.isVisible = hasGroups
        var selected = 0L
        var total = 0L
        var hasSelection = false
        for (group in groups) {
            val bytes = group.selectedSavings
            selected += bytes
            total += maxOf(group.savingsBytes, bytes)
            if (group.selectedIds.isNotEmpty()) hasSelection = true
        }
        tvSummary.text = when {
            phase == ScanPhase.FAILED -> getString(R.string.duplicate_failed)
            hasGroups -> getString(R.string.duplicate_summary, groups.size, FileSizeFormatter.format(total))
            phase == ScanPhase.SAVED -> getString(R.string.duplicate_saved)
            phase == ScanPhase.RUNNING -> getString(R.string.duplicate_scanning)
            phase == ScanPhase.FINISHED -> getString(R.string.duplicate_finished)
            else -> getString(R.string.duplicate_scan_idle)
        }
        tvSavingsValue.text = FileSizeFormatter.format(selected)
        btnDeleteSelected.isVisible = hasSelection
        btnDeleteSelected.text = getString(R.string.duplicate_delete_action, tvSavingsValue.text)
    }

    private fun deleteSelectedAcrossGroups() {
        val selected = allGroups.flatMap {
            DuplicateRules.itemsToDelete(it.items, it.selectedIds)
        }
        if (scan.pendingDeletion.isNotEmpty()) return
        val favorites = allGroups.firstOrNull()?.favorites.orEmpty()
        if (selected.isEmpty()) {
            Toast.makeText(requireContext(), getString(R.string.duplicate_no_folder), Toast.LENGTH_SHORT).show()
            return
        }
        val context = requireContext()
        val rows = object : android.widget.BaseAdapter() {
            override fun getCount() = selected.size
            override fun getItem(position: Int) = selected[position]
            override fun getItemId(position: Int) = selected[position].id
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = convertView ?: layoutInflater.inflate(R.layout.item_delete_review, parent, false)
                val item = getItem(position)
                row.findViewById<View>(R.id.duplicate_favorite).visibility =
                    if (item.id in favorites) View.VISIBLE else View.GONE
                row.findViewById<TextView>(R.id.review_name).text = item.displayName
                row.findViewById<TextView>(R.id.review_detail).text =
                    "${item.folderKey} · ${item.fileSizeFormatted()} · ${item.dateAddedFormatted()}" +
                    if (item.id in favorites) " · Favori" else ""
                com.bumptech.glide.Glide.with(row).load(item.uri).centerCrop().into(row.findViewById<android.widget.ImageView>(R.id.review_image))
                return row
            }
        }
        val fullGroups = allGroups.count { it.fullySelected }
        val warning = if (fullGroups == 0) "" else "\n" + getString(R.string.whole_groups_warning, fullGroups)
        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(context)
            .setTitle("${selected.size} dosya kalıcı olarak silinecek$warning")
            .setAdapter(rows, null)
            .setNegativeButton("Vazgeç", null)
            .setPositiveButton("Kalıcı sil") { _, _ -> confirmDeletion(selected) }
            .show()
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setTextColor(context.getColor(R.color.secondary))
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).isAllCaps = false
        dialog.getButton(android.content.DialogInterface.BUTTON_NEGATIVE).isAllCaps = false
        dialog.listView.setOnItemClickListener { _, _, position, _ ->
            val item = selected[position]
            MediaPreviewDialog.newInstance(item.uri, item.displayName, item.isVideo).show(childFragmentManager, "review")
        }
        val lifecycle = viewLifecycleOwner.lifecycle
        val observer = object : androidx.lifecycle.DefaultLifecycleObserver {
            override fun onDestroy(owner: androidx.lifecycle.LifecycleOwner) { dialog.dismiss() }
        }
        lifecycle.addObserver(observer)
        dialog.setOnDismissListener { lifecycle.removeObserver(observer) }
    }

    private fun confirmDeletion(selected: List<MediaItem>) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val pendingIntent = android.provider.MediaStore.createDeleteRequest(
                    requireContext().contentResolver, selected.map { it.uri }
                )
                scan.pendingDeletion = selected
                deleteRequestLauncher.launch(
                    IntentSenderRequest.Builder(pendingIntent.intentSender).build()
                )
            } catch (e: Exception) {
                scan.pendingDeletion = emptyList()
                if (isAdded) Toast.makeText(requireContext(), "Silme başarısız: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        } else {
            scan.deleteLegacy(selected)
        }
    }
}
