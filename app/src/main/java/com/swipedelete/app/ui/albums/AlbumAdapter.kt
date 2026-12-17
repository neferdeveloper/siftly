package com.swipedelete.app.ui.albums

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.swipedelete.app.R
import com.swipedelete.app.data.repository.MediaRepository
import java.text.NumberFormat
import java.util.Locale

class AlbumAdapter(
    private val albums: List<MediaRepository.AlbumInfo>,
    private val onClick: (MediaRepository.AlbumInfo) -> Unit
) : RecyclerView.Adapter<AlbumAdapter.VH>() {

    private val numberFormat = NumberFormat.getIntegerInstance(Locale("tr", "TR"))

    inner class VH(view: View) : RecyclerView.ViewHolder(view) {
        val cover: ImageView = view.findViewById<ImageView>(R.id.iv_cover).apply { clipToOutline = true }
        val name: TextView = view.findViewById(R.id.tv_album_name)
        val count: TextView = view.findViewById(R.id.tv_album_count)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        return VH(LayoutInflater.from(parent.context).inflate(R.layout.item_album, parent, false))
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val album = albums[position]
        holder.name.text = album.name
        holder.count.text = "${numberFormat.format(album.count)} öğe"
        Glide.with(holder.cover)
            .load(album.coverUri)
            .centerCrop()
            .into(holder.cover)
        holder.itemView.setOnClickListener { onClick(album) }
    }

    override fun getItemCount() = albums.size
}
