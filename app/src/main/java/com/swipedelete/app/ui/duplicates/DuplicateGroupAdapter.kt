package com.swipedelete.app.ui.duplicates

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.recyclerview.widget.LinearLayoutManager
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
    val selectedIds: MutableSet<Long> = mutableSetOf(),
    val exact: Boolean = false,
    val favorites: Set<Long> = emptySet()
) {
    val fullySelected get() = items.isNotEmpty() && items.all { it.id in selectedIds }
    val extras = items.drop(1).filterNot { it.id in favorites }.map { it.id }
    val savingsBytes: Long = items.drop(1).filterNot { it.id in favorites }.sumOf { it.size }

    val selectedSavings: Long
        get() = if (selectedIds.isEmpty()) 0 else items.sumOf { if (it.id in selectedIds) it.size else 0L }

    val folderLabels: String
        get() = items.map { it.folderDisplay }.distinct().joinToString(" · ")
}

class DuplicateGroupAdapter(
    groups: List<DuplicateGroup>,
    private val onPreview: (MediaItem) -> Unit,
    private val onSelectionChanged: () -> Unit
) : RecyclerView.Adapter<DuplicateGroupAdapter.VH>() {
    private var groups = groups

    // Scans append groups and replace only the rows that gained a member.
    fun submit(next: List<DuplicateGroup>) {
        val old = groups
        groups = next
        if (next.size < old.size) {
            notifyDataSetChanged()
            return
        }
        for (i in old.indices) if (old[i] !== next[i]) notifyItemChanged(i)
        if (next.size > old.size) notifyItemRangeInserted(old.size, next.size - old.size)
    }

    inner class VH(view: View) : RecyclerView.ViewHolder(view) {
        val tvLabel: TextView = view.findViewById(R.id.tv_group_label)
        val tvSelectAll: TextView = view.findViewById(R.id.tv_select_all)
        val selectEveryCopy: TextView = view.findViewById(R.id.select_every_copy)
        val tvSavings: TextView = view.findViewById(R.id.tv_savings)
        val tvFolders: TextView = view.findViewById(R.id.tv_folders)
        val tvSelection: TextView = view.findViewById(R.id.tv_selection)
        val strip: RecyclerView = view.findViewById(R.id.ll_thumbs)
        val thumbs = Thumbs(this)
        init {
            strip.layoutManager = LinearLayoutManager(view.context, RecyclerView.HORIZONTAL, false)
            strip.itemAnimator = null
            strip.adapter = thumbs
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_duplicate_group, parent, false)
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val group = groups[position]
        holder.selectEveryCopy.setOnClickListener {
            group.items.mapTo(group.selectedIds) { it.id }
            bindSelection(holder, group)
            onSelectionChanged()
        }
        val kind = (if (group.exact) "Birebir" else "Benzer") +
            (if (group.items.first().isVideo) " video" else " fotoğraf")
        holder.tvLabel.text = "$kind · ${group.items.size}"
        holder.tvSelectAll.setOnClickListener {
            if (group.selectedIds.isNotEmpty()) group.selectedIds.clear()
            else group.selectedIds.addAll(group.extras)
            bindSelection(holder, group)
            onSelectionChanged()
        }
        holder.tvFolders.text = group.folderLabels
        holder.tvFolders.visibility = if (group.folderLabels.isBlank()) View.GONE else View.VISIBLE

        holder.thumbs.bind(group)
        bindSelection(holder, group)
    }

    class Thumb(view: View) : RecyclerView.ViewHolder(view)

    inner class Thumbs(private val owner: VH) : RecyclerView.Adapter<Thumb>() {
        private var bound: DuplicateGroup? = null
        init { setHasStableIds(true) }
        fun bind(group: DuplicateGroup) {
            val old = bound?.items?.firstOrNull()?.id
            if (old != null && group.items.none { it.id == old }) owner.strip.scrollToPosition(0)
            bound = group
            notifyDataSetChanged()
        }
        override fun getItemId(position: Int) = requireNotNull(bound).items[position].id
        override fun getItemCount() = bound?.items?.size ?: 0
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Thumb(LayoutInflater.from(parent.context).inflate(R.layout.item_duplicate_thumb, parent, false))

        override fun onBindViewHolder(holder: Thumb, position: Int) {
            val group = requireNotNull(bound)
            val item = group.items[position]
            val thumb = holder.itemView
            val ctx = thumb.context
            val image = thumb.findViewById<ImageView>(R.id.iv_thumb)
            val length = if (item.isVideo && item.duration > 0)
                android.text.format.DateUtils.formatElapsedTime(item.duration / 1000) + " · " else ""
            thumb.findViewById<TextView>(R.id.tv_folder).text = item.displayName + "\n" + length + item.fileSizeFormatted()
            thumb.findViewById<ImageView>(R.id.iv_play).visibility = if (item.isVideo) View.VISIBLE else View.GONE
            val radius = (16 * ctx.resources.displayMetrics.density).toInt()
            Glide.with(thumb).load(item.uri).transform(CenterCrop(), RoundedCorners(radius)).into(image)
            thumb.setOnClickListener {
                if (bound !== group) return@setOnClickListener
                if (!group.selectedIds.remove(item.id)) {
                    group.selectedIds.add(item.id)
                }
                bindSelection(owner, group)
                onSelectionChanged()
            }
            thumb.setOnLongClickListener { onPreview(item); true }
            decision(thumb, group, item)
        }

        override fun onBindViewHolder(holder: Thumb, position: Int, payloads: MutableList<Any>) {
            if (payloads.isEmpty()) onBindViewHolder(holder, position)
            else bound?.let { decision(holder.itemView, it, it.items[position]) }
        }
    }

    private fun decision(thumb: View, group: DuplicateGroup, item: MediaItem) {
        val willDelete = item.id in group.selectedIds
        val label = thumb.findViewById<TextView>(R.id.decision)
        label.text = if (willDelete) "Silinecek" else "Kalacak"
        label.backgroundTintList = android.content.res.ColorStateList.valueOf(thumb.context.getColor(
            if (willDelete) R.color.secondary else R.color.accent_text))
        val favorite = item.id in group.favorites
        thumb.findViewById<View>(R.id.duplicate_favorite).visibility = if (favorite) View.VISIBLE else View.GONE
        val favoriteHint = if (favorite) ", " + thumb.context.getString(R.string.favorite_badge_photo) else ""
        thumb.contentDescription = "${item.displayName}$favoriteHint, ${label.text}"
        thumb.findViewById<View>(R.id.thumb_stroke).setBackgroundResource(
            if (willDelete) R.drawable.bg_thumb_delete else R.drawable.bg_thumb_keep
        )
        thumb.findViewById<View>(R.id.iv_check).visibility = if (willDelete) View.VISIBLE else View.GONE
    }

    /** Seçimi küçük resimleri yeniden yüklemeden günceller. */
    private fun bindSelection(holder: VH, group: DuplicateGroup) {
        val ctx = holder.itemView.context
        val allSelected = group.selectedIds.isNotEmpty()
        holder.tvSelectAll.visibility = if (allSelected || group.extras.isNotEmpty()) View.VISIBLE else View.GONE
        holder.tvSelectAll.text = ctx.getString(
            if (allSelected) R.string.duplicate_clear_group else R.string.duplicate_select_group
        )
        holder.tvSavings.text = FileSizeFormatter.format(group.selectedSavings)
        val deletingIds = group.selectedIds
        val full = group.fullySelected
        holder.selectEveryCopy.visibility = if (full) View.GONE else View.VISIBLE
        holder.tvSelection.setTextColor(ctx.getColor(if (full) R.color.secondary else R.color.accent_text))
        holder.tvSelection.text = if (full) {
            ctx.getString(R.string.all_copies_warning)
        } else if (deletingIds.isEmpty()) {
            ctx.getString(R.string.duplicate_selection_hint)
        } else {
            ctx.getString(R.string.duplicate_selected_count, deletingIds.size)
        }
        holder.thumbs.notifyItemRangeChanged(0, group.items.size, "decision")
    }

    override fun getItemCount() = groups.size
}
