package com.swipedelete.app.ui.duplicates

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.resource.bitmap.CenterCrop
import com.bumptech.glide.load.resource.bitmap.RoundedCorners
import com.swipedelete.app.R
import com.swipedelete.app.data.model.MediaItem
import com.swipedelete.app.utils.FileSizeFormatter

data class DuplicateGroup(
    val items: List<MediaItem>,
    val selectedIds: MutableSet<Long> = mutableSetOf()
) {
    val savingsBytes: Long get() = items.sumOf { it.size } - (items.maxOfOrNull { it.size } ?: 0L)

    val selectedSavings: Long
        get() = DuplicateRules.selectedSavings(items, selectedIds)

    val folderLabels: String
        get() = items.map { it.folderDisplay }.distinct().joinToString(" · ")
}

class DuplicateGroupAdapter(
    private val groups: List<DuplicateGroup>,
    private val onPreview: (MediaItem) -> Unit,
    private val onSelectionChanged: () -> Unit
) : RecyclerView.Adapter<DuplicateGroupAdapter.VH>() {

    inner class VH(view: View) : RecyclerView.ViewHolder(view) {
        val tvLabel: TextView = view.findViewById(R.id.tv_group_label)
        val tvSelectAll: TextView = view.findViewById(R.id.tv_select_all)
        val tvSavings: TextView = view.findViewById(R.id.tv_savings)
        val tvFolders: TextView = view.findViewById(R.id.tv_folders)
        val tvSelection: TextView = view.findViewById(R.id.tv_selection)
        val llThumbs: LinearLayout = view.findViewById(R.id.ll_thumbs)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_duplicate_group, parent, false)
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val group = groups[position]
        val ctx = holder.itemView.context
        holder.tvLabel.text = ctx.getString(R.string.duplicate_group_count, group.items.size)
        val allSelected = group.items.all { it.id in group.selectedIds }
        holder.tvSelectAll.text = ctx.getString(
            if (allSelected) R.string.duplicate_clear_group else R.string.duplicate_select_group
        )
        holder.tvSelectAll.setOnClickListener {
            if (group.items.all { it.id in group.selectedIds }) group.selectedIds.clear()
            else group.selectedIds.addAll(group.items.map { it.id })
            bindSelection(holder, group)
            onSelectionChanged()
        }
        holder.tvSavings.text = FileSizeFormatter.format(group.selectedSavings)
        holder.tvFolders.text = group.folderLabels
        holder.tvFolders.visibility = if (group.folderLabels.isBlank()) View.GONE else View.VISIBLE

        val deleting = DuplicateRules.itemsToDelete(group.items, group.selectedIds)
        val deletingIds = deleting.map { it.id }.toSet()
        holder.tvSelection.text = if (deleting.isEmpty()) {
            ctx.getString(R.string.duplicate_selection_hint)
        } else {
            ctx.getString(R.string.duplicate_selected_count, deleting.size)
        }

        holder.llThumbs.removeAllViews()
        val inflater = LayoutInflater.from(ctx)
        group.items.forEach { item ->
            val thumb = inflater.inflate(R.layout.item_duplicate_thumb, holder.llThumbs, false)
            thumb.tag = item.id
            val image = thumb.findViewById<ImageView>(R.id.iv_thumb)
            val stroke = thumb.findViewById<View>(R.id.thumb_stroke)
            val folder = thumb.findViewById<TextView>(R.id.tv_folder)
            val check = thumb.findViewById<ImageView>(R.id.iv_check)
            val willDelete = item.id in deletingIds
            stroke.setBackgroundResource(
                if (willDelete) R.drawable.bg_thumb_delete else R.drawable.bg_thumb_keep
            )
            folder.text = item.folderDisplay
            check.visibility = if (willDelete) View.VISIBLE else View.GONE
            val play = thumb.findViewById<ImageView>(R.id.iv_play)
            play.visibility = if (item.isVideo) View.VISIBLE else View.GONE
            val radius = (16 * ctx.resources.displayMetrics.density).toInt()
            Glide.with(ctx).load(item.uri)
                .transform(CenterCrop(), RoundedCorners(radius))
                .into(image)
            thumb.setOnClickListener {
                if (item.id in group.selectedIds) group.selectedIds.remove(item.id)
                else group.selectedIds.add(item.id)
                bindSelection(holder, group)
                onSelectionChanged()
            }
            thumb.setOnLongClickListener {
                onPreview(item)
                true
            }
            holder.llThumbs.addView(thumb)
        }
    }

    /** Seçimi küçük resimleri yeniden yüklemeden günceller. */
    private fun bindSelection(holder: VH, group: DuplicateGroup) {
        val ctx = holder.itemView.context
        val allSelected = group.items.isNotEmpty() && group.items.all { it.id in group.selectedIds }
        holder.tvSelectAll.text = ctx.getString(
            if (allSelected) R.string.duplicate_clear_group else R.string.duplicate_select_group
        )
        holder.tvSavings.text = FileSizeFormatter.format(group.selectedSavings)
        val deletingIds = DuplicateRules.itemsToDelete(group.items, group.selectedIds).map { it.id }.toSet()
        holder.tvSelection.text = if (deletingIds.isEmpty()) {
            ctx.getString(R.string.duplicate_selection_hint)
        } else {
            ctx.getString(R.string.duplicate_selected_count, deletingIds.size)
        }
        for (index in 0 until holder.llThumbs.childCount) {
            val thumb = holder.llThumbs.getChildAt(index)
            val id = thumb.tag as? Long ?: continue
            val willDelete = id in deletingIds
            thumb.findViewById<View>(R.id.thumb_stroke).setBackgroundResource(
                if (willDelete) R.drawable.bg_thumb_delete else R.drawable.bg_thumb_keep
            )
            thumb.findViewById<View>(R.id.iv_check).visibility =
                if (willDelete) View.VISIBLE else View.GONE
        }
    }

    override fun getItemCount() = groups.size
}
