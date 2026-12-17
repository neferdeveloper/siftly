package com.swipedelete.app.ui.trash

import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.swipedelete.app.R
import com.swipedelete.app.data.model.TrashItem
import com.swipedelete.app.databinding.ItemTrashBinding
import com.swipedelete.app.utils.AppPreferences

class TrashAdapter(
    private val prefs: AppPreferences,
    private val onItemClick: (TrashItem) -> Unit,
    private val onItemLongClick: (TrashItem) -> Unit
) : ListAdapter<TrashItem, TrashAdapter.ViewHolder>(DIFF) {

    private val selectedIds = mutableSetOf<Long>()
    var selectionMode = false
        private set

    fun getSelectedItems(): List<TrashItem> =
        currentList.filter { it.mediaId in selectedIds }

    fun clearSelection() {
        selectedIds.clear()
        selectionMode = false
        notifyDataSetChanged()
    }

    fun selectAll() {
        selectedIds.addAll(currentList.map { it.mediaId })
        notifyDataSetChanged()
    }

    fun enterSelectionMode(item: TrashItem) {
        selectionMode = true
        selectedIds.add(item.mediaId)
        notifyDataSetChanged()
    }

    inner class ViewHolder(val binding: ItemTrashBinding) : RecyclerView.ViewHolder(binding.root) {
        init { binding.ivThumbnail.clipToOutline = true }

        fun bind(item: TrashItem) {
            val isSelected = item.mediaId in selectedIds
            binding.card.alpha = if (selectionMode && !isSelected) 0.6f else 1f
            binding.checkbox.visibility = if (selectionMode) View.VISIBLE else View.GONE
            binding.checkbox.isChecked = isSelected

            Glide.with(binding.ivThumbnail)
                .load(Uri.parse(item.uri))
                .centerCrop()
                .placeholder(android.R.color.darker_gray)
                .into(binding.ivThumbnail)

            // Video icon
            binding.ivVideoIcon.visibility = if (item.isVideo) View.VISIBLE else View.GONE

            // Days remaining badge
            val trashDays = prefs.trashDurationDays
            val daysLeft = item.daysRemaining(trashDays)
            binding.tvDaysRemaining.text = if (daysLeft == 0) {
                binding.root.context.getString(R.string.deleted_today)
            } else {
                binding.root.context.getString(R.string.days_remaining, daysLeft)
            }
            binding.tvDaysRemaining.setBackgroundResource(R.drawable.bg_chip_coral)
            binding.tvDaysRemaining.setTextColor(
                binding.root.context.getColor(if (daysLeft <= 1) R.color.secondary else R.color.primary)
            )

            // File info
            binding.tvFileSize.text = item.fileSizeFormatted()
            binding.tvName.text = item.displayName

            binding.root.setOnClickListener {
                if (selectionMode) {
                    if (isSelected) selectedIds.remove(item.mediaId) else selectedIds.add(item.mediaId)
                    notifyItemChanged(adapterPosition)
                    if (selectedIds.isEmpty()) clearSelection()
                } else {
                    onItemClick(item)
                }
            }
            binding.root.setOnLongClickListener {
                if (!selectionMode) {
                    enterSelectionMode(item)
                    onItemLongClick(item)
                }
                true
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        return ViewHolder(ItemTrashBinding.inflate(LayoutInflater.from(parent.context), parent, false))
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    companion object {
        val DIFF = object : DiffUtil.ItemCallback<TrashItem>() {
            override fun areItemsTheSame(a: TrashItem, b: TrashItem) = a.mediaId == b.mediaId
            override fun areContentsTheSame(a: TrashItem, b: TrashItem) = a == b
        }
    }
}
