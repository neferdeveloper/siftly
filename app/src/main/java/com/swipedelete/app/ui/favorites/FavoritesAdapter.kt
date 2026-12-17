package com.swipedelete.app.ui.favorites

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.swipedelete.app.R
import com.swipedelete.app.data.model.MediaItem
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class FavoritesAdapter(
    private var items: List<MediaItem>,
    private val onClick: (MediaItem, Int) -> Unit
) : RecyclerView.Adapter<FavoritesAdapter.VH>() {

    private val dateFormat = SimpleDateFormat("d MMM", Locale("tr"))

    inner class VH(view: View) : RecyclerView.ViewHolder(view) {
        val image: ImageView = view.findViewById(R.id.iv_thumb)
        val badge: TextView = view.findViewById(R.id.tv_badge)
        val date: TextView = view.findViewById(R.id.tv_date)
    }

    fun submit(next: List<MediaItem>) {
        items = next
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_favorite, parent, false)
        view.clipToOutline = true
        return VH(view)
    }

    override fun getItemCount() = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        Glide.with(holder.itemView).load(item.uri).centerCrop().into(holder.image)
        holder.badge.setText(if (item.isVideo) R.string.favorite_badge_video else R.string.favorite_badge_photo)
        holder.date.text = dateFormat.format(Date(item.dateAdded * 1000))
        holder.itemView.setOnClickListener { onClick(item, holder.bindingAdapterPosition) }
    }
}
