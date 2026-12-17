package com.swipedelete.app.ui.meme

import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.signature.ObjectKey
import com.swipedelete.app.R
import com.swipedelete.app.data.model.MediaItem
import com.swipedelete.app.data.search.ResultItem
import com.swipedelete.app.data.search.Source
import com.swipedelete.app.databinding.ItemMemeThumbBinding

internal class MemeAdapter(
    private val onClick: (MediaItem) -> Unit,
    private val onOptions: (MediaItem) -> Unit,
    private val onFavorite: (MediaItem) -> Unit
) : ListAdapter<ResultItem, MemeAdapter.VH>(object : DiffUtil.ItemCallback<ResultItem>() {
    override fun areItemsTheSame(oldItem: ResultItem, newItem: ResultItem) = oldItem.item.uri == newItem.item.uri
    override fun areContentsTheSame(oldItem: ResultItem, newItem: ResultItem) = oldItem == newItem
}) {
    private var favorites = emptySet<Long>()

    fun setFavoriteIds(ids: Set<Long>) {
        val previous = favorites
        favorites = ids
        currentList.forEachIndexed { index, result ->
            if ((result.item.id in previous) != (result.item.id in ids)) notifyItemChanged(index)
        }
    }

    class VH(val binding: ItemMemeThumbBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        VH(ItemMemeThumbBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) = with(holder.binding) {
        root.clipToOutline = true
        val (item, match) = getItem(position)
        val context = root.context
        val fav = item.id in favorites
        btnMemeFavorite.setImageResource(if (fav) R.drawable.ic_favorite else R.drawable.ic_favorite_border)
        btnMemeFavorite.setColorFilter(if (fav) 0xFFFFD700.toInt() else android.graphics.Color.WHITE)
        btnMemeFavorite.contentDescription = context.getString(
            if (fav) R.string.meme_favorite_remove else R.string.meme_favorite_add
        )
        playOverlay.isVisible = item.isVideo
        if (item.isVideo) playOverlay.text = DateUtils.formatElapsedTime(item.duration / 1000)
        val reason = when (match.source) {
            Source.TAG -> R.string.meme_source_tag
            Source.FILE -> R.string.meme_source_file
            Source.CAPTION -> R.string.meme_source_caption
            Source.SCENE -> R.string.meme_source_scene
            Source.NONE -> null
        }?.let { context.getString(it) }
        tvReason.isVisible = reason != null
        tvReason.text = if (match.partial) context.getString(R.string.meme_partial, reason) else reason
        root.contentDescription = listOfNotNull(item.displayName, tvReason.text.takeIf { reason != null }).joinToString(", ")
        Glide.with(ivThumb).load(item.uri).signature(ObjectKey(item.dateModified)).centerCrop().into(ivThumb)
        btnMemeFavorite.setOnClickListener { onFavorite(item) }
        btnOptions.setOnClickListener { onOptions(item) }
        root.setOnClickListener { onClick(item) }
        root.setOnLongClickListener { onOptions(item); true }
    }
}
