package com.swipedelete.app.ui.widget

import android.view.View
import android.widget.ImageView
import androidx.fragment.app.Fragment
import com.bumptech.glide.Glide
import com.bumptech.glide.Priority
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.resource.bitmap.CenterCrop
import com.bumptech.glide.signature.ObjectKey
import com.swipedelete.app.R
import com.swipedelete.app.data.model.MediaItem
import com.swipedelete.app.utils.BlurTransformation
import kotlin.math.roundToInt

/** A fixed preview under the moving card. No decoding or blurring in the touch listener. */
internal fun Fragment.showSwipeBackdrop(item: MediaItem?, revision: Long = 0L) {
    val root = requireView()
    val backdrop = root.findViewById<ImageView>(R.id.swipe_backdrop)
    val wideFill = root.findViewById<ImageView>(R.id.iv_blur_bg)
    val requests = Glide.with(this)
    val wide = item != null && item.isImage && item.height > 0 && item.width > item.height * .85f
    wideFill.visibility = if (wide) View.VISIBLE else View.GONE
    if (!wide) requests.clear(wideFill)
    if (item == null) {
        requests.clear(backdrop)
        backdrop.visibility = View.GONE
        return
    }

    // A single, small still even for video. Keep the visible image/player at its normal resolution.
    val screen = resources.displayMetrics
    val width = backdrop.width.takeIf { it > 0 } ?: screen.widthPixels
    val height = backdrop.height.takeIf { it > 0 } ?: screen.heightPixels
    val scale = 208f / maxOf(width, height, 1)
    val preview = requests.asBitmap()
        .load(item.uri)
        .signature(ObjectKey("${item.generation}:${item.dateModified}:${item.size}:$revision"))
        .priority(Priority.LOW)
        .diskCacheStrategy(DiskCacheStrategy.NONE)
        .override((width * scale).roundToInt().coerceAtLeast(1), (height * scale).roundToInt().coerceAtLeast(1))
        .disallowHardwareConfig()
        .transform(CenterCrop(), BlurTransformation(radius = 10f, sampling = 1))
        .dontAnimate()
    backdrop.visibility = View.VISIBLE
    preview.into(backdrop)
    // The existing letterbox fill can share the same Glide resource on landscape photos.
    if (wide) preview.into(wideFill)
}
